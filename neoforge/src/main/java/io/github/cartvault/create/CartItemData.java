package io.github.cartvault.create;

import java.io.IOException;
import java.util.UUID;

import com.simibubi.create.AllDataComponents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public final class CartItemData {
    private static final String REFERENCE_KEY = "cart_vault";

    private CartItemData() {}

    static CompoundTag inline(ItemStack stack) {
        return stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
    }

    static void reference(ItemStack stack, UUID id) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.putUUID(REFERENCE_KEY, id));
        stack.remove(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
    }

    static Tag namedReference(ItemStack stack, AbstractMinecart cart) {
        stack.set(DataComponents.CUSTOM_NAME, cart.getCustomName());
        return stack.saveOptional(cart.level().registryAccess());
    }

    public static boolean hasReference(ItemStack stack) {
        // Explicit inline data takes precedence for legacy items and items restored from backups.
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(REFERENCE_KEY)
            && !stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
    }

    public static boolean hasPayload(ItemStack stack) {
        return stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA) || hasReference(stack);
    }

    static UUID referenceId(ItemStack stack) throws IOException {
        if (stack.has(AllDataComponents.MINECRAFT_CONTRAPTION_DATA)) {
            return null;
        }
        CompoundTag reference = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!reference.hasUUID(REFERENCE_KEY)) {
            throw new IOException("Invalid minecart contraption reference");
        }
        return reference.getUUID(REFERENCE_KEY);
    }
}
