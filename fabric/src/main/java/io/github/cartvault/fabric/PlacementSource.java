package io.github.cartvault.fabric;

import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import org.jspecify.annotations.Nullable;

/** Capture the actual source by identity, never by searching for an equivalent UUID item. */
public record PlacementSource(ItemStack stack, @Nullable Player player, @Nullable InteractionHand hand,
    @Nullable Container owner, int slot) {
    public static PlacementSource hand(ItemStack stack, @Nullable Player player, InteractionHand hand) {
        if (player == null) {
            return unbound(stack);
        }
        Inventory inventory = player.getInventory();
        int slot = hand == InteractionHand.OFF_HAND ? Inventory.SLOT_OFFHAND : inventory.getSelectedSlot();
        // A modded player may implement a hand outside the vanilla inventory.
        return new PlacementSource(stack, player, hand, inventory, slot >= 0 && inventory.getItem(slot) == stack ? slot : -1);
    }

    public static PlacementSource dispenser(ItemStack stack, BlockSource source) {
        DispenserBlockEntity dispenser = source.blockEntity();
        if (dispenser != null && dispenser.getLevel() == source.level() && dispenser.getLootTable() == null) {
            for (int slot = 0; slot < dispenser.getContainerSize(); slot++) {
                if (dispenser.getItem(slot) == stack) {
                    return new PlacementSource(stack, null, null, dispenser, slot);
                }
            }
        }
        // Create's moving dispensers and other virtual callers can supply a detached stack.
        return unbound(stack);
    }

    private static PlacementSource unbound(ItemStack stack) {
        return new PlacementSource(stack, null, null, null, -1);
    }

    boolean ownsStack(ServerLevel level) {
        if (player != null && (player.getItemInHand(hand) != stack || slot >= 0 && player.getInventory() != owner)) {
            return false;
        }
        if (owner instanceof DispenserBlockEntity dispenser
            && (dispenser.isRemoved() || level.getBlockEntity(dispenser.getBlockPos()) != dispenser)) {
            return false;
        }
        return !stack.isEmpty() && remainder() == stack;
    }

    /** Vanilla writes the return value back to the original slot, even on failure. */
    public ItemStack remainder() {
        return slot < 0 ? stack : owner.getItem(slot);
    }
}
