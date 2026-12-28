package io.github.cartvault.create;

import java.io.IOException;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;

public final class CartItemData {
    private static final String INLINE_KEY = "Contraption";
    private static final String REFERENCE_KEY = "cart_vault";

    private CartItemData() {}

    static CompoundTag inline(ItemStack stack) {
        CompoundTag data = stack.getTag();
        return data != null && data.contains(INLINE_KEY, Tag.TAG_COMPOUND) ? data.getCompound(INLINE_KEY) : null;
    }

    static void reference(ItemStack stack, UUID id) {
        CompoundTag data = stack.getOrCreateTag();
        data.putUUID(REFERENCE_KEY, id);
        data.remove(INLINE_KEY);
    }

    static CompoundTag namedReference(ItemStack stack, AbstractMinecart cart) {
        stack.setHoverName(cart.getCustomName());
        return stack.serializeNBT();
    }

    public static boolean hasReference(ItemStack stack) {
        CompoundTag data = stack.getTag();
        return data != null && !data.contains(INLINE_KEY) && data.contains(REFERENCE_KEY);
    }

    public static boolean hasPayload(ItemStack stack) {
        CompoundTag data = stack.getTag();
        return data != null && (data.contains(INLINE_KEY) || data.contains(REFERENCE_KEY));
    }

    static UUID referenceId(ItemStack stack) throws IOException {
        CompoundTag data = stack.getTag();
        if (data != null && data.contains(INLINE_KEY)) {
            return null;
        }
        if (data == null || !data.hasUUID(REFERENCE_KEY)) {
            throw new IOException("Invalid minecart contraption reference");
        }
        return data.getUUID(REFERENCE_KEY);
    }
}
