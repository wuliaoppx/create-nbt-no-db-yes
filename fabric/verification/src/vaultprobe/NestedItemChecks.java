package vaultprobe;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.AllItems;
import com.zurrtum.create.content.equipment.toolbox.ToolboxInventory;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

import java.util.ArrayList;
import java.util.List;

import static vaultprobe.SmokeChecks.RAIL;
import static vaultprobe.SmokeChecks.check;

record NestedItemChecks(SmokeChecks smoke, ServerLevel level) {
    void verify() throws Exception {
        container(5, 5, "shulker-toolbox-slot-5");
        container(2, 2, "shulker-toolbox-slot-2-count-2");
        bundle("bundle-toolbox-order");
        linkedController(10, "linked-controller-frequency-slot-5");
        ok("nested-item-components");
    }

    private void container(int sampleSlot, int ironCount, String label) throws Exception {
        var item = new ItemStack(Items.SHULKER_BOX);
        var contents = emptySlots(9);
        contents.set(sampleSlot, toolbox(ironCount));
        item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
        cargo(item, label, sampleSlot, ironCount);
    }

    private void bundle(String label) throws Exception {
        var bundle = new ItemStack(Items.BUNDLE);
        var contents = new BundleContents(List.of(
            ItemStackTemplate.fromNonEmptyStack(new ItemStack(Items.STONE, 4)),
            ItemStackTemplate.fromNonEmptyStack(toolbox(3)),
            ItemStackTemplate.fromNonEmptyStack(new ItemStack(Items.IRON_INGOT, 2))));
        bundle.set(DataComponents.BUNDLE_CONTENTS, contents);
        cargo(bundle, label, -1, 3);
    }

    private void linkedController(int sampleSlot, String label) throws Exception {
        var controller = new ItemStack(AllItems.LINKED_CONTROLLER);
        var contents = emptySlots(12);
        contents.set(sampleSlot, toolbox(7));
        controller.set(AllDataComponents.LINKED_CONTROLLER_ITEMS, ItemContainerContents.fromItems(contents));
        cargo(controller, label, sampleSlot, 7);
    }

    private ItemStack toolbox(int ironCount) {
        var toolbox = new ItemStack(AllBlocks.RED_TOOLBOX.asItem());
        var contents = new ToolboxInventory(null);
        contents.setItem(0, new ItemStack(Items.IRON_INGOT, ironCount));
        toolbox.set(AllDataComponents.TOOLBOX_INVENTORY, contents);
        return toolbox;
    }

    private List<ItemStack> emptySlots(int size) {
        var contents = new ArrayList<ItemStack>(size);
        for (int slot = 0; slot < size; slot++) {
            contents.add(ItemStack.EMPTY);
        }
        return contents;
    }

    private void cargo(ItemStack item, String label, int sampleSlot, int ironCount) throws Exception {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var expected = ItemStack.CODEC.encodeStart(ops, item).getOrThrow();
        level.setBlockAndUpdate(SmokeChecks.BASE.above(), Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) level.getBlockEntity(SmokeChecks.BASE.above())).setItem(0, item);
        var fixture = smoke.mountExisting(net.minecraft.world.entity.EntityType.MINECART);
        var encodedLive = ItemStack.CODEC.encodeStart(ops, fixture.inventory().getItem(0)).getOrThrow();
        check(expected.equals(encodedLive), label + ": live nested sample preserved before pickup");
        var reference = smoke.capture(fixture);
        check(!reference.isEmpty(), label + ": legal nested sample was rejected on pickup");
        smoke.restore(reference, Direction.NORTH, label, cart -> {
            var restored = cart.inventory().getItem(0);
            check(expected.equals(ItemStack.CODEC.encodeStart(ops, restored).getOrThrow()),
                label + ": cold nested sample exact slots and count");
            var nested = restored.get(DataComponents.CONTAINER);
            if (nested != null) {
                var slots = nested.allItemsCopyStream().toList();
                check(slots.size() > sampleSlot && slots.get(sampleSlot).get(AllDataComponents.TOOLBOX_INVENTORY)
                    .getItem(0).getCount() == ironCount, label + ": sample index and count");
            }
            cart.assembly().disassemble();
            var barrel = (BarrelBlockEntity) level.getBlockEntity(RAIL.above());
            check(expected.equals(ItemStack.CODEC.encodeStart(ops, barrel.getItem(0)).getOrThrow()),
                label + ": disassembled nested sample exact");
            barrel.clearContent();
            level.setBlockAndUpdate(RAIL.above(), Blocks.AIR.defaultBlockState());
        });
    }

    private static void ok(String label) {
        SmokeChecks.ok(label);
    }
}
