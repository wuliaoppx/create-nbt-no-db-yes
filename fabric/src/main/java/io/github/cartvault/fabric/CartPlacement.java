package io.github.cartvault.fabric;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.NoSuchFileException;

/** One server-side commit point for hand and dispenser placements. */
public enum CartPlacement {
    UNMANAGED, SUCCESS, MISSING, INVALID, CART_REJECTED, MOUNT_REJECTED, ASSEMBLY_REJECTED;

    private static final Logger LOGGER = LogUtils.getLogger();

    public static CartPlacement place(ServerLevel level, ItemStack item, @Nullable AbstractMinecart cart,
        @Nullable Direction facing) {
        CartPayload payload;
        try {
            payload = CartVault.load(level, item);
        } catch (NoSuchFileException exception) {
            LOGGER.warn("Missing minecart contraption record: {}", exception.getFile());
            return MISSING;
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("Could not restore minecart contraption", exception);
            return INVALID;
        }
        if (payload == null) {
            return UNMANAGED; // A plain Create item with neither an inline payload nor a reference.
        }
        if (cart == null) {
            return CART_REJECTED;
        }

        OrientedContraptionEntity assembly = null;
        CartPlacement stage = CART_REJECTED;
        try {
            if (!level.addFreshEntity(cart) || !registered(level, cart)) {
                return stage;
            }
            stage = MOUNT_REJECTED;
            assembly = facing == null
                ? OrientedContraptionEntity.create(level, payload.contraption(), payload.orientation())
                : OrientedContraptionEntity.createAtYaw(level, payload.contraption(), payload.orientation(), facing.toYRot());
            if (!assembly.startRiding(cart) || assembly.getVehicle() != cart || !cart.hasPassenger(assembly)) {
                return stage;
            }
            stage = ASSEMBLY_REJECTED;
            assembly.setPos(cart.getX(), cart.getY(), cart.getZ());
            if (!level.addFreshEntity(assembly) || !registered(level, assembly) || !registered(level, cart)
                || assembly.getVehicle() != cart || !cart.hasPassenger(assembly)) {
                return stage;
            }
            item.shrink(1);
            stage = SUCCESS;
            return stage;
        } catch (RuntimeException exception) {
            LOGGER.warn("Minecart contraption placement failed at {}", stage, exception);
            return stage;
        } finally {
            if (stage != SUCCESS) {
                // Entity.setRemoved marks the assembly dead *before* stopRiding. A live dismount
                // places its blocks in the world. These provisional entities must not stop actors
                // or emit inventory drops either, even if an add hook threw after registration.
                try {
                    if (assembly != null && !assembly.isRemoved()) {
                        assembly.setRemoved(Entity.RemovalReason.DISCARDED);
                    }
                } finally {
                    if (!cart.isRemoved()) {
                        cart.setRemoved(Entity.RemovalReason.DISCARDED);
                    }
                }
            }
        }
    }

    private static boolean registered(ServerLevel level, Entity entity) {
        return entity.isAlive() && level.getEntity(entity.getId()) == entity;
    }

    public Component failureMessage() {
        return switch (this) {
            case MISSING -> Component.translatableWithFallback("cart_vault.record_missing",
                "Minecart contraption record not found. Check the world backup.");
            case INVALID -> Component.translatableWithFallback("cart_vault.placement_failed",
                "Could not read the full minecart contraption. Check the server log.");
            case MOUNT_REJECTED -> Component.translatableWithFallback("cart_vault.mount_failed",
                "The contraption could not mount the minecart.");
            case CART_REJECTED, ASSEMBLY_REJECTED -> Component.translatableWithFallback("cart_vault.spawn_failed",
                "The minecart contraption could not be added to the world.");
            default -> throw new IllegalStateException("Not a placement failure: " + this);
        };
    }
}
