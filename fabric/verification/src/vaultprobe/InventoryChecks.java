package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.content.equipment.toolbox.ToolboxInventory;
import com.zurrtum.create.content.logistics.vault.ItemVaultBlockEntity;
import com.zurrtum.create.infrastructure.config.AllConfigs;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

import java.util.ArrayList;
import java.util.List;

import static vaultprobe.SmokeChecks.RAIL;
import static vaultprobe.SmokeChecks.check;
import static vaultprobe.SmokeChecks.diamonds;

record InventoryChecks(SmokeChecks smoke, ServerLevel level, PayloadChecks payloads) {
    void verify() throws Exception {
        toolboxes();
        fixedSlots(Blocks.DISPENSER, "dispenser", 9);
        fixedSlots(Blocks.DROPPER, "dropper", 9);
        fixedSlots(Blocks.BLUE_SHULKER_BOX, "shulker", 27);
        vaultSizing();
    }

    private void toolboxes() throws Exception {
        var fixture = smoke.assemble(Blocks.BARREL);
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var expected = new ArrayList<Tag>();
        // One filled toolbox, one previously emptied (filter retained), and an unused control.
        for (int slot = 0; slot < 3; slot++) {
            var box = new ItemStack(AllBlocks.RED_TOOLBOX.asItem());
            box.set(DataComponents.CUSTOM_NAME, Component.literal("Workshop " + slot));
            var contents = new ToolboxInventory(null);
            if (slot != 2) {
                contents.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
                if (slot == 1) {
                    contents.setItem(0, ItemStack.EMPTY);
                }
                check(contents.filters.getFirst().is(Items.IRON_INGOT), "fixture filter was not retained");
            }
            box.set(AllDataComponents.TOOLBOX_INVENTORY, contents);
            var encoded = ItemStack.CODEC.encodeStart(ops, box).getOrThrow();
            expected.add(encoded);
            fixture.inventory().setItem(slot, ItemStack.CODEC.parse(ops, encoded).getOrThrow());
        }
        checkToolboxes(fixture.inventory(), expected);
        smoke.restore(smoke.capture(fixture), Direction.NORTH, "toolbox-filled-filtered-empty", cart -> {
            checkToolboxes(cart.inventory(), expected);
            cart.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            checkToolboxes(barrel, expected);
            clear(barrel);
        });
    }

    private void checkToolboxes(Container barrel, List<Tag> expected) {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        check(barrel.getContainerSize() == 27, "toolbox barrel size");
        for (int i = 0; i < barrel.getContainerSize(); i++) {
            var item = barrel.getItem(i);
            if (i >= expected.size()) {
                check(item.isEmpty(), "unexpected extra toolbox in slot " + i);
                continue;
            }
            // ItemStack.matches uses reference-sensitive filter equality here. Compare persistent content instead.
            check(expected.get(i).equals(ItemStack.CODEC.encodeStart(ops, item).getOrThrow()), "toolbox data in slot " + i);
            var contents = item.get(AllDataComponents.TOOLBOX_INVENTORY);
            check(contents.countItem(Items.IRON_INGOT) == (i == 0 ? 5 : 0)
                && contents.filters.getFirst().is(Items.IRON_INGOT) == (i != 2), "toolbox contents/filter in slot " + i);
        }
    }

    private void fixedSlots(Block block, String label, int size) throws Exception {
        var fixture = smoke.assemble(block);
        fixture.inventory().setItem(0, diamonds()); // Keep this slot valid even in the shortened sample.
        var reference = smoke.capture(fixture);
        payloads.inventory(reference, label, size);
        smoke.restore(reference, Direction.NORTH, label + "-" + size + "-slots", cart -> {
            check(cart.inventory().getContainerSize() == size && ItemStack.matches(cart.inventory().getItem(0), diamonds()),
                label + ": mounted inventory");
            cart.assembly().disassemble();
            check(level.getBlockState(RAIL.above()).is(block), label + ": restored block");
            var inventory = (Container) level.getBlockEntity(RAIL.above());
            check(inventory.getContainerSize() == size && ItemStack.matches(inventory.getItem(0), diamonds())
                && inventory.countItem(Items.DIAMOND) == 17, label + ": restored diamonds");
            clear(inventory);
        });
    }

    private void vaultSizing() throws Exception {
        var capacity = AllConfigs.server().logistics.vaultCapacity;
        int original = capacity.get();
        check(original > 2, "expected at least three vault slots");
        var full = vault(original, true);
        var lowOnly = vault(original, false);
        payloads.inventory(full, "vault", 0);
        try {
            capacity.set(original / 2);
            smoke.rejectBoth(full, "vault-shrink-occupied");
            restoreVault(lowOnly, original / 2, -1, "vault-shrink-empty-tail");
        } finally {
            capacity.set(original);
        }
        restoreVault(full, original, original - 1, "vault-capacity-retry");
        try {
            capacity.set(original + 1);
            restoreVault(full, original + 1, original - 1, "vault-expand");
        } finally {
            capacity.set(original);
        }
    }

    private ItemStack vault(int size, boolean fillLast) throws Exception {
        var fixture = smoke.assemble(AllBlocks.ITEM_VAULT);
        var inventory = fixture.inventory();
        check(inventory.getContainerSize() == size, "original vault size");
        inventory.setItem(0, new ItemStack(Items.EMERALD, 3));
        if (fillLast) {
            inventory.setItem(size - 1, diamonds());
        }
        return smoke.capture(fixture);
    }

    private void restoreVault(ItemStack reference, int capacity, int diamondSlot, String label) {
        smoke.restore(reference, Direction.NORTH, label, cart -> {
            var mounted = cart.inventory();
            check(mounted.getContainerSize() <= capacity, "a retired vault slot is still writable in transit");
            checkVault(mounted, diamondSlot);
            cart.assembly().disassemble();
            var vault = (ItemVaultBlockEntity) level.getBlockEntity(RAIL.above());
            var inventory = vault.getInventoryOfBlock();
            check(inventory.getContainerSize() == capacity, "world vault size after configuration change");
            checkVault(inventory, diamondSlot);
            clear(inventory);
        });
    }

    private static void checkVault(Container inventory, int diamondSlot) {
        check(inventory.getContainerSize() > Math.max(0, diamondSlot), "vault lost an occupied slot");
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var expected = i == 0 ? new ItemStack(Items.EMERALD, 3) : i == diamondSlot ? diamonds() : ItemStack.EMPTY;
            check(ItemStack.matches(expected, inventory.getItem(i)), "wrong vault content at slot " + i);
        }
    }

    private void clear(Container inventory) {
        inventory.clearContent();
        level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
    }
}
