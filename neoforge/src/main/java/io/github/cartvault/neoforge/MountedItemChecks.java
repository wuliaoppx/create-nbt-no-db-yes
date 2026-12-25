package io.github.cartvault.neoforge;

import java.io.IOException;
import java.util.function.Predicate;

import com.mojang.serialization.DynamicOps;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.equipment.toolbox.ToolboxInventory;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;

/** Compare live stacks as well as the mounted storage's independent exact codec round trip. */
final class MountedItemChecks {
    // Each nested stack costs at least the parent stack, components and component value in NBT.
    private static final int MAX_NESTING = Tag.MAX_DEPTH / 3;
    private int remainingSlots = 4 * 1024 * 1024;
    private final DynamicOps<Tag> ops;

    private MountedItemChecks(DynamicOps<Tag> ops) {
        this.ops = ops;
    }

    static boolean sameItem(ItemStack a, ItemStack b, DynamicOps<Tag> ops) throws IOException {
        if (a.isEmpty() || !special(a)) {
            return ItemStack.matches(a, b);
        }
        return new MountedItemChecks(ops).compare(a, b, 0);
    }

    private static boolean special(ItemStack stack) {
        return stack.has(AllDataComponents.TOOLBOX_INVENTORY) || stack.has(AllDataComponents.SAND_PAPER_POLISHING)
            || stack.has(AllDataComponents.PACKAGE_CONTENTS) || stack.has(AllDataComponents.FILTER_ITEMS)
            || stack.has(AllDataComponents.LINKED_CONTROLLER_ITEMS) || stack.has(net.minecraft.core.component.DataComponents.CONTAINER)
            || stack.has(net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS);
    }

    private boolean compare(ItemStack a, ItemStack b, int depth) throws IOException {
        if (depth > MAX_NESTING || remainingSlots-- <= 0) {
            return false;
        }
        if (a.isEmpty() || !special(a)) {
            return ItemStack.matches(a, b);
        }
        if (!ItemStack.isSameItem(a, b) || a.getCount() != b.getCount()) {
            return false;
        }
        // Only omit components that we actually compare below. In particular, keep unrelated
        // transient components in the comparison even though they would not survive encoding.
        Predicate<DataComponentType<?>> handled = type -> (type == AllDataComponents.TOOLBOX_INVENTORY
            || type == AllDataComponents.SAND_PAPER_POLISHING || type == AllDataComponents.PACKAGE_CONTENTS
            || type == AllDataComponents.FILTER_ITEMS || type == AllDataComponents.LINKED_CONTROLLER_ITEMS
            || type == net.minecraft.core.component.DataComponents.CONTAINER
            || type == net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS) && a.has(type);
        if (!a.getComponentsPatch().forget(handled).equals(b.getComponentsPatch().forget(handled))) {
            return false;
        }
        // SandPaperItemComponent.equals expects a raw stack rather than another component.
        var first = a.get(AllDataComponents.SAND_PAPER_POLISHING);
        var second = b.get(AllDataComponents.SAND_PAPER_POLISHING);
        if ((first == null) != (second == null) || first != null && !compare(first.item(), second.item(), depth + 1)) {
            return false;
        }
        return contents(a.get(AllDataComponents.PACKAGE_CONTENTS), b.get(AllDataComponents.PACKAGE_CONTENTS), depth + 1)
            && contents(a.get(AllDataComponents.FILTER_ITEMS), b.get(AllDataComponents.FILTER_ITEMS), depth + 1)
            && contents(a.get(AllDataComponents.LINKED_CONTROLLER_ITEMS), b.get(AllDataComponents.LINKED_CONTROLLER_ITEMS), depth + 1)
            && contents(a.get(net.minecraft.core.component.DataComponents.CONTAINER),
                b.get(net.minecraft.core.component.DataComponents.CONTAINER), depth + 1)
            && bundle(a.get(net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS),
                b.get(net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS), depth + 1)
            && toolbox(a.get(AllDataComponents.TOOLBOX_INVENTORY), b.get(AllDataComponents.TOOLBOX_INVENTORY), depth + 1);
    }

    private boolean bundle(BundleContents a, BundleContents b, int depth) throws IOException {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.size() != b.size()) {
            return false;
        }
        var first = a.items().iterator();
        var second = b.items().iterator();
        while (first.hasNext()) {
            if (!second.hasNext() || !compare(first.next(), second.next(), depth)) {
                return false;
            }
        }
        return !second.hasNext();
    }

    private boolean contents(ItemContainerContents a, ItemContainerContents b, int depth) throws IOException {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.getSlots() != b.getSlots()) {
            return false;
        }
        for (int slot = 0; slot < a.getSlots(); slot++) {
            if (!compare(a.getStackInSlot(slot), b.getStackInSlot(slot), depth)) {
                return false;
            }
        }
        return true;
    }

    private boolean toolbox(ToolboxInventory a, ToolboxInventory b, int depth) throws IOException {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.getSlots() != b.getSlots()) {
            return false;
        }
        for (int slot = 0; slot < a.getSlots(); slot++) {
            if (!compare(a.getStackInSlot(slot), b.getStackInSlot(slot), depth)) {
                return false;
            }
        }
        // ToolboxInventory.equals compares filter identities and omits the contents. Its codec
        // includes both the occupied slots and all eight (otherwise inaccessible) filters.
        Tag encoded = ToolboxInventory.CODEC.encodeStart(ops, a).getOrThrow(IOException::new);
        return encoded instanceof CompoundTag box && box.getList("filters", Tag.TAG_COMPOUND).size() == 8
            && encoded.equals(ToolboxInventory.CODEC.encodeStart(ops, b).getOrThrow(IOException::new));
    }
}
