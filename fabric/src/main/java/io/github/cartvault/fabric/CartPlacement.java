package io.github.cartvault.fabric;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.actors.psi.PortableStorageInterfaceMovement;
import com.zurrtum.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/** One server-side commit point for hand and dispenser placements. */
public enum CartPlacement {
    UNMANAGED, SUCCESS, MISSING, INVALID, CART_REJECTED, MOUNT_REJECTED, ASSEMBLY_REJECTED, UNSAFE_LANDING, SOURCE_CHANGED;

    private static final Logger LOGGER = LogUtils.getLogger();
    // Identity, not UUID or a thread-wide flag: callbacks can place or disassemble other carts.
    private static final Map<Entity, Boolean> PENDING = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Entity, Boolean> PICKUP_REMOVALS = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Entity, Integer> APPROVED_DISASSEMBLY = Collections.synchronizedMap(new IdentityHashMap<>());

    public static boolean blockDisassembly(Entity assembly) {
        Entity pending = pendingAssembly(assembly);
        if (pending == null && PENDING.containsKey(assembly)) {
            pending = assembly;
        }
        if (pending != null) {
            return PENDING.replace(pending, true) != null;
        }
        if (approvedDisassembly(assembly)) {
            approveDisassembly(assembly);
            return false;
        }
        OrientedContraptionEntity root = mountedRoot(assembly);
        if (!(root == null ? LandingChecks.safe(assembly) : LandingChecks.safe(root))) {
            return true;
        }
        approveDisassembly(assembly);
        return false;
    }

    public static boolean isPending(Entity assembly) {
        return pendingAssembly(assembly) != null;
    }

    private static Entity pendingAssembly(Entity entity) {
        Map<Entity, Boolean> visited = new IdentityHashMap<>();
        while (entity instanceof OrientedContraptionEntity assembly && visited.put(entity, true) == null) {
            if (PENDING.containsKey(assembly)) {
                return assembly;
            }
            entity = assembly.getVehicle();
        }
        return null;
    }

    private static OrientedContraptionEntity mountedRoot(Entity entity) {
        Map<Entity, Boolean> visited = new IdentityHashMap<>();
        while (entity instanceof OrientedContraptionEntity assembly && visited.put(entity, true) == null) {
            if (assembly.getVehicle() instanceof AbstractMinecart) {
                return assembly;
            }
            entity = assembly.getVehicle();
        }
        return null;
    }

    public static boolean shouldPreserveUnsafeMountedPair(AbstractMinecart cart) {
        if (!cart.isAlive() || !(cart.getFirstPassenger() instanceof OrientedContraptionEntity assembly)
            || assembly.getVehicle() != cart || isPending(assembly) || approvedDisassembly(assembly)) {
            return false;
        }
        return !LandingChecks.safe(assembly);
    }

    public static boolean shouldPreserveUnsafeMountedAssembly(Entity entity) {
        if (approvedDisassembly(entity)) {
            return false;
        }
        OrientedContraptionEntity root = mountedRoot(entity);
        return root != null && root.isAlive() && root.getVehicle() instanceof AbstractMinecart cart && cart.isAlive()
            && !isPending(root) && !LandingChecks.safe(root);
    }

    public static void finishDisassembly(Entity entity) {
        synchronized (APPROVED_DISASSEMBLY) {
            Integer depth = APPROVED_DISASSEMBLY.get(entity);
            if (depth == null || depth <= 1) {
                APPROVED_DISASSEMBLY.remove(entity);
            } else {
                APPROVED_DISASSEMBLY.put(entity, depth - 1);
            }
        }
    }

    private static void approveDisassembly(Entity entity) {
        synchronized (APPROVED_DISASSEMBLY) {
            APPROVED_DISASSEMBLY.merge(entity, 1, Integer::sum);
        }
    }

    private static boolean approvedDisassembly(Entity entity) {
        Map<Entity, Boolean> visited = new IdentityHashMap<>();
        synchronized (APPROVED_DISASSEMBLY) {
            while (entity != null && visited.put(entity, true) == null) {
                if (APPROVED_DISASSEMBLY.containsKey(entity)) {
                    return true;
                }
                entity = entity instanceof OrientedContraptionEntity assembly ? assembly.getVehicle() : null;
            }
            return false;
        }
    }

    public static void allowPickupRemoval(OrientedContraptionEntity assembly) {
        synchronized (PICKUP_REMOVALS) {
            PICKUP_REMOVALS.put(assembly, true);
            if (assembly.getVehicle() != null) {
                PICKUP_REMOVALS.put(assembly.getVehicle(), true);
            }
        }
    }

    public static boolean consumePickupRemoval(Entity entity) {
        synchronized (PICKUP_REMOVALS) {
            return PICKUP_REMOVALS.remove(entity) != null;
        }
    }

    public static CartPlacement place(ServerLevel level, PlacementSource input, @Nullable AbstractMinecart cart,
        @Nullable Direction facing) {
        ItemStack item = input.stack();
        ItemStack expected;
        CartPayload payload;
        try {
            expected = item.copy();
            payload = CartVault.load(level, item);
            // Component maps are copy-on-write, but Create's inline CompoundTag is mutable.
            CompoundTag inline = expected.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA);
            if (inline != null) {
                expected.set(AllDataComponents.MINECRAFT_CONTRAPTION_DATA, inline.copy());
            }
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
        CartPlacement stage = INVALID;
        try {
            if (!input.ownsStack(level)) {
                return SOURCE_CHANGED;
            }
            resumeActorsAfterRelocation(payload);
            CartFuel.restore(payload.fuel(), cart);
            stage = CART_REJECTED;
            if (!level.addFreshEntity(cart) || !registered(level, cart)) {
                return stage;
            }
            stage = MOUNT_REJECTED;
            assembly = facing == null
                ? OrientedContraptionEntity.create(level, payload.contraption(), payload.orientation())
                : OrientedContraptionEntity.createAtYaw(level, payload.contraption(), payload.orientation(), facing.toYRot());
            PENDING.put(assembly, false);
            if (!assembly.startRiding(cart) || assembly.getVehicle() != cart || !cart.hasPassenger(assembly)) {
                return stage;
            }
            stage = ASSEMBLY_REJECTED;
            assembly.setPos(cart.getX(), cart.getY(), cart.getZ());
            if (!LandingChecks.safe(assembly)) {
                return UNSAFE_LANDING;
            }
            if (!level.addFreshEntity(assembly)) {
                return stage;
            }
            stage = SOURCE_CHANGED;
            if (!input.ownsStack(level) || !ItemStack.matches(expected, item)) {
                return stage;
            }
            // Recheck after even the source lookup: modded inventory getters can run callbacks.
            stage = ASSEMBLY_REJECTED;
            if (!registered(level, assembly) || !registered(level, cart) || assembly.getVehicle() != cart
                || !cart.hasPassenger(assembly) || !Boolean.FALSE.equals(PENDING.get(assembly))) {
                return stage;
            }
            if (!LandingChecks.safe(assembly)) {
                return UNSAFE_LANDING;
            }
            item.shrink(1);
            stage = SUCCESS;
            return stage;
        } catch (RuntimeException exception) {
            LOGGER.warn("Minecart contraption placement failed at {}", stage, exception);
            return stage;
        } finally {
            try {
                if (stage != SUCCESS) {
                    // Bypass actor stop and inventory drops; keep the guard through removal callbacks.
                    if (assembly != null) {
                        discard(assembly);
                    }
                    discard(cart);
                }
            } finally {
                PENDING.remove(assembly);
            }
        }
    }

    private static void resumeActorsAfterRelocation(CartPayload payload) {
        for (var actor : payload.contraption().getActors()) {
            var context = actor.getRight();
            var behaviour = MovementBehaviour.REGISTRY.get(context.state);
            if (behaviour instanceof PortableStorageInterfaceMovement) {
                context.firstMovement = true;
            }
            if (!(behaviour instanceof BlockBreakingMovementBehaviour)
                || context.data.contains("BreakingPos")
                || !context.data.contains("LastPos")
                || !(context.data.get("WaitingTicks") instanceof IntTag waiting)
                || waiting.value() < 0 || waiting.value() > 10) {
                continue;
            }
            context.data.remove("WaitingTicks");
            context.data.remove("LastPos");
            if (!context.data.contains("BreakingPos")) {
                context.stall = false;
            }
        }
    }

    private static void discard(Entity entity) {
        try {
            if (!entity.isRemoved()) {
                entity.setRemoved(Entity.RemovalReason.DISCARDED);
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Failed to clean up rejected minecart placement: {}", entity.getUUID(), failure);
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
            case UNSAFE_LANDING -> Component.translatableWithFallback("cart_vault.unsafe_landing",
                "Cannot safely disassemble here. Check height, orientation and storage capacity. The item was kept.");
            case MOUNT_REJECTED -> Component.translatableWithFallback("cart_vault.mount_failed",
                "The contraption could not mount the minecart.");
            case CART_REJECTED, ASSEMBLY_REJECTED -> Component.translatableWithFallback("cart_vault.spawn_failed",
                "The minecart contraption could not be added to the world.");
            case SOURCE_CHANGED -> Component.translatableWithFallback("cart_vault.source_changed",
                "The item or its slot changed. Minecart placement was canceled.");
            default -> throw new IllegalStateException("Not a placement failure: " + this);
        };
    }
}
