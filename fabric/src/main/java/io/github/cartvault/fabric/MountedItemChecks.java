package io.github.cartvault.fabric;

import com.mojang.serialization.DynamicOps;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.content.equipment.toolbox.ToolboxInventory;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.function.Predicate;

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
            || stack.has(AllDataComponents.LINKED_CONTROLLER_ITEMS) || stack.has(DataComponents.CONTAINER)
            || stack.has(DataComponents.BUNDLE_CONTENTS);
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
            || type == DataComponents.CONTAINER || type == DataComponents.BUNDLE_CONTENTS) && a.has(type);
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
            && contents(a.get(DataComponents.CONTAINER), b.get(DataComponents.CONTAINER), depth + 1)
            && bundle(a.get(DataComponents.BUNDLE_CONTENTS), b.get(DataComponents.BUNDLE_CONTENTS), depth + 1)
            && toolbox(a.get(AllDataComponents.TOOLBOX_INVENTORY), b.get(AllDataComponents.TOOLBOX_INVENTORY), depth + 1);
    }

    private boolean bundle(@Nullable BundleContents a, @Nullable BundleContents b, int depth) throws IOException {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.size() != b.size()) {
            return false;
        }
        for (int slot = 0; slot < a.size(); slot++) {
            if (!compare(a.items().get(slot).create(), b.items().get(slot).create(), depth)) {
                return false;
            }
        }
        return true;
    }

    private boolean contents(@Nullable ItemContainerContents a, @Nullable ItemContainerContents b, int depth)
        throws IOException {
        if (a == null || b == null) {
            return a == b;
        }
        // Filtering out empty slots would make a moved item or ghost sample compare equal.
        var left = a.allItemsCopyStream().iterator();
        var right = b.allItemsCopyStream().iterator();
        while (left.hasNext()) {
            if (!right.hasNext() || !compare(left.next(), right.next(), depth)) {
                return false;
            }
        }
        return !right.hasNext();
    }

    private boolean toolbox(@Nullable ToolboxInventory a, @Nullable ToolboxInventory b, int depth) throws IOException {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.getContainerSize() != b.getContainerSize() || a.filters.size() != 8 || b.filters.size() != 8) {
            return false;
        }
        for (int slot = 0; slot < a.getContainerSize(); slot++) {
            if (!compare(a.getItem(slot), b.getItem(slot), depth)) {
                return false;
            }
        }
        for (int slot = 0; slot < a.filters.size(); slot++) {
            if (!compare(a.filters.get(slot), b.filters.get(slot), depth)) {
                return false;
            }
        }
        // ToolboxInventory.equals compares filter identities and the owning block entity,
        // not the persistent inventory. Keep the independent exact codec check as well.
        return ToolboxInventory.CODEC.encodeStart(ops, a).getOrThrow(IOException::new)
            .equals(ToolboxInventory.CODEC.encodeStart(ops, b).getOrThrow(IOException::new));
    }
}
