package io.github.cartvault.fabric;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.AllDataComponents;
import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.actors.psi.PortableStorageInterfaceMovement;
import com.zurrtum.create.content.kinetics.base.BlockBreakingMovementBehaviour;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import com.zurrtum.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.zurrtum.create.content.contraptions.minecart.capability.MinecartController;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One server-side commit point for hand and dispenser placements. */
public enum CartPlacement {
    UNMANAGED, SUCCESS, MISSING, INVALID, CART_REJECTED, MOUNT_REJECTED, ASSEMBLY_REJECTED, UNSAFE_LANDING, SOURCE_CHANGED;

    private static final Logger LOGGER = LogUtils.getLogger();
    // Identity, not UUID or a thread-wide flag: callbacks can place or disassemble other carts.
    private static final Map<Entity, Boolean> PENDING = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Entity, Boolean> PICKUP_REMOVALS = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Entity, PickupTransaction> PICKUP_IN_PROGRESS = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Set<Entity> DISASSEMBLING = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    private static final class PickupTransaction {
        private final Entity cart;
        private Inventory inventory;
        private ItemStack reference;
        private int slot = -1;
        private boolean assemblyRemovalFailed;

        private PickupTransaction(Entity cart) {
            this.cart = cart;
        }
    }

    public static boolean blockDisassembly(Entity assembly) {
        Entity pending = pendingAssembly(assembly);
        if (pending == null && PENDING.containsKey(assembly)) {
            pending = assembly;
        }
        if (pending != null) {
            return PENDING.replace(pending, true) != null;
        }
        if (DISASSEMBLING.contains(assembly) || PICKUP_IN_PROGRESS.containsKey(assembly)) {
            return true;
        }
        OrientedContraptionEntity root = mountedRoot(assembly);
        if (root != null && PICKUP_IN_PROGRESS.containsKey(root)) {
            return true;
        }
        if (!approvedDisassembly(assembly) && !LandingChecks.safe(root == null ? assembly : root)) {
            return true;
        }
        return !DISASSEMBLING.add(assembly);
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
        if (!cart.isAlive()) {
            return false;
        }
        if (cart.getFirstPassenger() instanceof OrientedContraptionEntity assembly && assembly.getVehicle() == cart
            && !isPending(assembly) && !approvedDisassembly(assembly) && !LandingChecks.safe(assembly)) {
            return true;
        }
        return hasUnsafeContraptionCoupling(cart);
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
        DISASSEMBLING.remove(entity);
    }

    public static boolean approvedDisassembly(Entity entity) {
        Map<Entity, Boolean> visited = new IdentityHashMap<>();
        while (entity != null && visited.put(entity, true) == null) {
            if (DISASSEMBLING.contains(entity)) {
                return true;
            }
            entity = entity instanceof OrientedContraptionEntity assembly ? assembly.getVehicle() : null;
        }
        return false;
    }

    public static boolean isDisassemblyApproved(Entity entity) {
        return approvedDisassembly(entity);
    }

    public static boolean hasUnsafeContraptionCoupling(AbstractMinecart cart) {
        MinecartController controller = CapabilityMinecartController.getIfPresent(cart.level(), cart.getUUID());
        if (controller == null) {
            return false;
        }
        for (boolean forward : new boolean[] {true, false}) {
            UUID coupledId = controller.getCoupledCart(forward);
            if (coupledId == null) {
                continue;
            }
            MinecartController coupled = CapabilityMinecartController.getIfPresent(cart.level(), coupledId);
            if (coupled != null && (controller.hasContraptionCoupling(forward) || coupled.hasContraptionCoupling(!forward))
                && (hasUnsafeAssembly(controller) || hasUnsafeAssembly(coupled))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasUnsafeAssembly(MinecartController controller) {
        AbstractMinecart cart = controller.cart();
        if (cart == null) {
            return false;
        }
        for (Entity passenger : cart.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity assembly && !LandingChecks.safe(assembly)) {
                return true;
            }
        }
        return false;
    }

    public static void allowPickupRemoval(OrientedContraptionEntity assembly) {
        allowPickupRemoval((Entity) assembly);
        if (assembly.getVehicle() != null) {
            allowPickupRemoval(assembly.getVehicle());
        }
    }

    public static void allowPickupRemoval(Entity entity) {
        synchronized (PICKUP_REMOVALS) {
            PICKUP_REMOVALS.put(entity, true);
        }
    }

    public static boolean beginPickup(OrientedContraptionEntity assembly) {
        synchronized (PICKUP_IN_PROGRESS) {
            return PICKUP_IN_PROGRESS.putIfAbsent(assembly, new PickupTransaction(assembly.getVehicle())) == null;
        }
    }

    public static OrientedContraptionEntity pickupAssemblyForTarget(Entity entity) {
        Entity cartEntity = entity instanceof OrientedContraptionEntity ? entity.getVehicle() : entity;
        if (cartEntity instanceof AbstractMinecart cart && cart.getFirstPassenger() instanceof OrientedContraptionEntity assembly) {
            return assembly;
        }
        return null;
    }

    public static boolean isPickupInProgress(OrientedContraptionEntity assembly) {
        return PICKUP_IN_PROGRESS.containsKey(assembly);
    }

    public static boolean shouldPreservePickupMount(Entity entity) {
        if (PICKUP_IN_PROGRESS.isEmpty() || !entity.isAlive()) {
            return false;
        }
        OrientedContraptionEntity root = mountedRoot(entity);
        return root != null && root.isAlive() && root.getVehicle() instanceof AbstractMinecart cart && cart.isAlive()
            && PICKUP_IN_PROGRESS.containsKey(root) && !PENDING.containsKey(root);
    }

    public static void finishPickup(OrientedContraptionEntity assembly) {
        PickupTransaction transaction;
        synchronized (PICKUP_IN_PROGRESS) {
            transaction = PICKUP_IN_PROGRESS.remove(assembly);
        }
        revokePickupRemoval(assembly);
        if (transaction != null && transaction.cart != null) {
            revokePickupRemoval(transaction.cart);
        }
    }

    public static void rememberPickupReference(OrientedContraptionEntity assembly, Inventory inventory, int slot,
        ItemStack reference) {
        synchronized (PICKUP_IN_PROGRESS) {
            PickupTransaction transaction = PICKUP_IN_PROGRESS.get(assembly);
            if (transaction != null) {
                transaction.inventory = inventory;
                transaction.slot = slot;
                transaction.reference = reference.copy();
            }
        }
    }

    public static boolean normalizePickupReference(OrientedContraptionEntity assembly) {
        PickupTransaction transaction;
        synchronized (PICKUP_IN_PROGRESS) {
            transaction = PICKUP_IN_PROGRESS.get(assembly);
        }
        if (transaction == null || transaction.inventory == null || transaction.reference == null) {
            return true;
        }
        UUID id;
        try {
            id = CartVault.referenceId(transaction.reference);
        } catch (RuntimeException failure) {
            return false;
        }
        if (id == null) {
            return false;
        }
        int keptSlot = -1;
        boolean changed = false;
        for (int slot = 0; slot < transaction.inventory.getContainerSize(); slot++) {
            ItemStack candidate = transaction.inventory.getItem(slot);
            if (!(candidate == transaction.reference || matchesPickupReference(candidate, id))) {
                continue;
            }
            if (keptSlot < 0 || slot == transaction.slot) {
                if (keptSlot >= 0) {
                    transaction.inventory.setItem(keptSlot, ItemStack.EMPTY);
                    changed = true;
                }
                keptSlot = slot;
                if (candidate.getCount() != 1) {
                    candidate.setCount(1);
                    changed = true;
                }
            } else {
                transaction.inventory.setItem(slot, ItemStack.EMPTY);
                changed = true;
            }
        }
        if (changed) {
            try {
                transaction.inventory.setChanged();
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not notify inventory after normalizing a minecart reference", failure);
            }
        }
        if (keptSlot < 0) {
            ItemStack recovered = transaction.reference.copy();
            recovered.setCount(1);
            int restoreSlot = transaction.slot >= 0 && transaction.slot < transaction.inventory.getContainerSize()
                && transaction.inventory.getItem(transaction.slot).isEmpty()
                ? transaction.slot : transaction.inventory.getFreeSlot();
            if (restoreSlot < 0) {
                return false;
            }
            try {
                transaction.inventory.setItem(restoreSlot, recovered);
                transaction.inventory.setChanged();
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not restore a minecart reference after a removal callback", failure);
                return false;
            }
        }
        return countPickupReferences(transaction.inventory, id) == 1;
    }

    private static int countPickupReferences(Inventory inventory, UUID id) {
        int count = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack candidate = inventory.getItem(slot);
            if (matchesPickupReference(candidate, id)) {
                count += candidate.getCount();
            }
        }
        return count;
    }

    private static boolean matchesPickupReference(ItemStack candidate, UUID id) {
        try {
            return candidate.getItem() instanceof MinecartContraptionItem && CartVault.hasReference(candidate)
                && id.equals(CartVault.referenceId(candidate));
        } catch (RuntimeException failure) {
            return false;
        }
    }

    public static boolean failPickupRemoval(OrientedContraptionEntity assembly) {
        synchronized (PICKUP_IN_PROGRESS) {
            PickupTransaction transaction = PICKUP_IN_PROGRESS.get(assembly);
            if (transaction == null) {
                return false;
            }
            transaction.assemblyRemovalFailed = true;
            return true;
        }
    }

    public static boolean pickupRemovalFailed(OrientedContraptionEntity assembly) {
        synchronized (PICKUP_IN_PROGRESS) {
            PickupTransaction transaction = PICKUP_IN_PROGRESS.get(assembly);
            return transaction != null && transaction.assemblyRemovalFailed;
        }
    }

    public static void rollbackFailedPickupReference(OrientedContraptionEntity assembly) {
        PickupTransaction transaction;
        synchronized (PICKUP_IN_PROGRESS) {
            transaction = PICKUP_IN_PROGRESS.get(assembly);
        }
        if (transaction == null || transaction.inventory == null || transaction.reference == null) {
            return;
        }
        if (!assembly.isAlive() || assembly.level().getEntity(assembly.getId()) != assembly
            || transaction.cart == null || !transaction.cart.isAlive()
            || transaction.cart.level().getEntity(transaction.cart.getId()) != transaction.cart
            || assembly.getVehicle() != transaction.cart || !transaction.cart.hasPassenger(assembly)) {
            LOGGER.error("Kept delivered minecart reference after incomplete pickup removal for {}", assembly.getUUID());
            return;
        }
        try {
            rollbackPickupReference(transaction.inventory, transaction.reference);
        } catch (RuntimeException failure) {
            LOGGER.error("Could not roll back delivered minecart reference after interrupted pickup for {}", assembly.getUUID(), failure);
        }
    }

    public static boolean shouldSkipActorStop(Entity entity) {
        return isPending(entity) || PICKUP_REMOVALS.containsKey(entity);
    }

    public static void rollbackPickupReference(Inventory inventory, ItemStack reference) {
        UUID id = CartVault.referenceId(reference);
        boolean changed = false;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack candidate = inventory.getItem(slot);
            if (candidate == reference || id != null && candidate.getItem() instanceof MinecartContraptionItem
                && CartVault.hasReference(candidate)
                && id.equals(CartVault.referenceId(candidate))) {
                inventory.setItem(slot, ItemStack.EMPTY);
                changed = true;
            }
        }
        if (changed) {
            try {
                inventory.setChanged();
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not notify inventory after rolling back a minecart reference", failure);
            }
        }
    }

    public static boolean consumePickupRemoval(Entity entity) {
        synchronized (PICKUP_REMOVALS) {
            return PICKUP_REMOVALS.remove(entity) != null;
        }
    }

    public static void revokePickupRemoval(Entity entity) {
        synchronized (PICKUP_REMOVALS) {
            PICKUP_REMOVALS.remove(entity);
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
                        discardFromLevel(level, assembly, "rejected minecart contraption");
                    }
                    discardFromLevel(level, cart, "rejected minecart");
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

    private static boolean registered(ServerLevel level, Entity entity) {
        return entity.isAlive() && level.getEntity(entity.getId()) == entity;
    }

    private static boolean discardFromLevel(ServerLevel level, Entity entity, String label) {
        for (int attempt = 1; attempt <= 2 && level.getEntity(entity.getId()) == entity; attempt++) {
            try {
                entity.discard();
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to remove {} during placement rollback (attempt {})", label, attempt, failure);
            }
        }
        boolean removed = level.getEntity(entity.getId()) != entity;
        if (!removed) {
            LOGGER.error("Placement rollback left {} {} registered", label, entity.getUUID());
        }
        return removed;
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
