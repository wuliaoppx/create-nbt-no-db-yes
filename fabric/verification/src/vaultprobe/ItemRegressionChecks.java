package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.AllItems;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import com.zurrtum.create.content.equipment.toolbox.ToolboxInventory;
import com.zurrtum.create.content.logistics.box.PackageItem;
import com.zurrtum.create.content.logistics.packager.PackagerBlockEntity;
import com.zurrtum.create.foundation.item.ItemHelper;
import io.github.cartvault.fabric.CartVault;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.MapPostProcessing;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.nio.file.Files;
import java.nio.file.Path;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;
import static vaultprobe.SmokeChecks.BASE;
import static vaultprobe.SmokeChecks.RAIL;
import static vaultprobe.SmokeChecks.check;

record ItemRegressionChecks(SmokeChecks smoke, ServerLevel level, ServerPlayer player, Path folder) {
    void verify() throws Exception {
        packager(false);
        packager(true);
        var filter = AllItems.FILTER.getDefaultInstance();
        var handler = AllItems.FILTER.getFilterItemHandler(filter);
        handler.setItem(3, toolbox()); // Leave gaps before the ghost sample.
        filter.set(AllDataComponents.FILTER_ITEMS, ItemHelper.containerContentsFromHandler(handler));
        // Fly's getFilterItemHandler uses nonEmptyItemCopyStream and packs gaps to the left.
        // Inspect the persisted sample component, not a freshly reconstructed menu.
        var samples = filter.get(AllDataComponents.FILTER_ITEMS).allItemsCopyStream().toList();
        check(samples.size() == 4 && samples.get(3).get(AllDataComponents.TOOLBOX_INVENTORY)
            .countItem(Items.IRON_INGOT) == 5, "filled sample in filter slot 3");
        cargo(filter, "item-filter-toolbox");
        sand(false);
        sand(true);
        player.getInventory().setSelectedSlot(0);
    }

    private ItemStack toolbox() {
        var stack = new ItemStack(AllBlocks.RED_TOOLBOX.asItem());
        var contents = new ToolboxInventory(null);
        contents.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
        stack.set(AllDataComponents.TOOLBOX_INVENTORY, contents);
        return stack;
    }

    private void packager(boolean filled) throws Exception {
        var source = BASE.north(4).above();
        var machine = source.east();
        level.setBlockAndUpdate(source, Blocks.BARREL.defaultBlockState());
        var input = (BarrelBlockEntity) level.getBlockEntity(source);
        input.setItem(0, filled ? toolbox() : new ItemStack(Items.STONE, 32));
        level.setBlockAndUpdate(machine, AllBlocks.PACKAGER.defaultBlockState()
            .setValue(BlockStateProperties.FACING, Direction.EAST));
        var pack = (PackagerBlockEntity) level.getBlockEntity(machine);
        pack.tick();
        pack.targetInventory.findNewCapability();
        pack.attemptToSend();
        var parcel = pack.heldBox;
        check(input.isEmpty() && PackageItem.isPackage(parcel), "real packager consumed input");
        pack.heldBox = ItemStack.EMPTY;
        var item = PackageItem.getContents(parcel).getItem(0);
        if (filled) {
            check(item.is(AllBlocks.RED_TOOLBOX.asItem()) && item.getCount() == 1
                && item.get(AllDataComponents.TOOLBOX_INVENTORY).countItem(Items.IRON_INGOT) == 5, "parcel toolbox");
        } else {
            check(item.is(Items.STONE) && item.getCount() == 32, "parcel stone");
        }
        level.setBlockAndUpdate(machine, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(source, Blocks.AIR.defaultBlockState());
        cargo(parcel, filled ? "item-packager-toolbox" : "item-packager-stone");
    }

    private void sand(boolean interrupt) throws Exception {
        player.getInventory().clearContent();
        player.getInventory().setSelectedSlot(0);
        player.setItemInHand(MAIN_HAND, AllItems.SAND_PAPER.getDefaultInstance());
        player.setItemInHand(OFF_HAND, AllItems.ROSE_QUARTZ.getDefaultInstance());
        player.getInventory().setItem(1, AllItems.WRENCH.getDefaultInstance());
        AllItems.SAND_PAPER.use(level, player, MAIN_HAND);
        check(player.isUsingItem() && player.getOffhandItem().isEmpty()
            && player.getMainHandItem().has(AllDataComponents.SAND_PAPER_POLISHING), "polishing started");
        if (interrupt) player.stopUsingItem(); else player.releaseUsingItem();
        player.getInventory().setSelectedSlot(1);
        player.releaseUsingItem();
        var paper = player.getInventory().removeItemNoUpdate(0);
        check(paper.has(AllDataComponents.SAND_PAPER_POLISHING) == interrupt, "polishing state");
        player.getInventory().clearContent();
        cargo(paper, interrupt ? "item-sand-switch" : "item-sand-release");
    }

    private void cargo(ItemStack item, String label) throws Exception {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var expected = ItemStack.CODEC.encodeStart(ops, item).getOrThrow();
        var decoded = ItemStack.CODEC.parse(ops, expected).getOrThrow();
        check(expected.equals(ItemStack.CODEC.encodeStart(ops, decoded).getOrThrow()), label + ": exact fixture");
        level.setBlockAndUpdate(BASE.above(), Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) level.getBlockEntity(BASE.above())).setItem(0, item);
        var cart = smoke.mountExisting(EntityType.MINECART);
        var live = cart.inventory().getItem(0);
        check(expected.equals(ItemStack.CODEC.encodeStart(ops, live).getOrThrow()), label + ": assembled");
        if (live.has(AllDataComponents.FILTER_ITEMS) || live.has(AllDataComponents.SAND_PAPER_POLISHING)) {
            // A full ItemStack codec fallback alone would wrongly accept this unrelated transient component.
            var stale = MinecartContraptionItem.create(EntityType.MINECART, cart.assembly());
            long before = recordCount();
            live.set(DataComponents.MAP_POST_PROCESSING, MapPostProcessing.SCALE);
            check(expected.equals(ItemStack.CODEC.encodeStart(ops, live).getOrThrow()), "transient control");
            check(CartVault.capture(level, cart.assembly(), () -> stale).isEmpty() && recordCount() == before,
                label + ": published stale transient item");
            cart.checkMounted(level);
            live.remove(DataComponents.MAP_POST_PROCESSING);
        }
        smoke.restore(smoke.capture(cart), Direction.NORTH, label, restored -> {
            check(expected.equals(ItemStack.CODEC.encodeStart(ops, restored.inventory().getItem(0)).getOrThrow()),
                label + ": cold inventory");
            restored.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            check(expected.equals(ItemStack.CODEC.encodeStart(ops, barrel.getItem(0)).getOrThrow()), label + ": disassembled");
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private long recordCount() throws Exception {
        try (var entries = Files.list(folder)) {
            return entries.filter(path -> path.toString().endsWith(".nbt")).count();
        }
    }
}
