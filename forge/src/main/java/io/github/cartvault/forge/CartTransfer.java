package io.github.cartvault.forge;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceMovement;
import com.simibubi.create.content.contraptions.data.ContraptionPickupLimiting;
import com.simibubi.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.simibubi.create.content.contraptions.minecart.capability.MinecartController;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.foundation.advancement.AllAdvancements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

/** The only commit points are delivery to a free inventory slot and a fully mounted world entity. */
public final class CartTransfer {
    private static final Logger LOGGER = LogUtils.getLogger();
    // Identity, not UUID or a thread-wide flag: callbacks can place or disassemble other carts.
    private static final Map<Entity, Boolean> PENDING = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Entity, Boolean> PICKUP_IN_PROGRESS = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Set<Entity> DISASSEMBLING = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    private CartTransfer() {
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

    private static boolean approvedDisassembly(Entity entity) {
        Map<Entity, Boolean> visited = new IdentityHashMap<>();
        while (entity != null && visited.put(entity, true) == null) {
            if (DISASSEMBLING.contains(entity)) {
                return true;
            }
            entity = entity instanceof OrientedContraptionEntity assembly ? assembly.getVehicle() : null;
        }
        return false;
    }

    public static boolean canPickup(PlayerInteractEvent.EntityInteract event, AbstractMinecart cart,
                                    OrientedContraptionEntity assembly) {
        String reason;
        if (PENDING.containsKey(assembly) || approvedDisassembly(assembly) || hasUnsafeContraptionCoupling(cart)) {
            reason = "cart_vault.pickup_failed";
        } else if (cart instanceof MinecartChest chest && (chest.getLootTable() != null || !chest.isEmpty())) {
            reason = "cart_vault.chest_not_empty";
        } else if (hasBearingChild(assembly)) {
            reason = "cart_vault.bearing_attached";
        } else if (event.getEntity().getInventory().getFreeSlot() < 0) {
            reason = "cart_vault.inventory_full";
        } else {
            return true;
        }
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        event.getEntity().displayClientMessage(Component.translatable(reason), true);
        return false;
    }

    public static boolean reservePickup(PlayerInteractEvent.EntityInteract event, AbstractMinecart cart,
                                        OrientedContraptionEntity assembly) {
        synchronized (PICKUP_IN_PROGRESS) {
            if (PICKUP_IN_PROGRESS.putIfAbsent(assembly, true) != null) {
                event.setCancellationResult(InteractionResult.FAIL);
                event.setCanceled(true);
                event.getEntity().displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
                return false;
            }
        }
        if (canPickup(event, cart, assembly)) {
            return true;
        }
        finishPickup(assembly);
        return false;
    }

    public static void finishPickup(Entity assembly) {
        PICKUP_IN_PROGRESS.remove(assembly);
    }

    public static boolean isPickupInProgress(Entity assembly) {
        return PICKUP_IN_PROGRESS.containsKey(assembly);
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

    public static boolean shouldPreservePickupMount(Entity entity) {
        if (PICKUP_IN_PROGRESS.isEmpty() || !entity.isAlive()) {
            return false;
        }
        OrientedContraptionEntity root = mountedRoot(entity);
        return root != null && root.isAlive() && root.getVehicle() instanceof AbstractMinecart cart && cart.isAlive()
            && PICKUP_IN_PROGRESS.containsKey(root) && !PENDING.containsKey(root);
    }

    public static OrientedContraptionEntity pickupAssemblyForTarget(Entity target) {
        Entity cartEntity = target instanceof OrientedContraptionEntity ? target.getVehicle() : target;
        if (cartEntity instanceof AbstractMinecart cart && cart.getFirstPassenger() instanceof OrientedContraptionEntity assembly) {
            return assembly;
        }
        return null;
    }

    private static boolean hasBearingChild(OrientedContraptionEntity assembly) {
        Contraption parent = assembly.getContraption();
        for (Entity passenger : assembly.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity && parent.getBearingPosOf(passenger.getUUID()) != null) {
                return true;
            }
        }
        return !assembly.level().getEntitiesOfClass(OrientedContraptionEntity.class,
            assembly.getBoundingBox().inflate(1), child -> child != assembly && child.isAlive()
                && parent.getBearingPosOf(child.getUUID()) != null).isEmpty();
    }

    public static void pickup(PlayerInteractEvent.EntityInteract event, AbstractMinecart cart, OrientedContraptionEntity assembly) {
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        Player player = event.getEntity();
        ItemStack reference;
        try {
            reference = CartPayloads.externalize(MinecartContraptionItem.create(cart.getMinecartType(), assembly), assembly);
            if (reference.isEmpty()) {
                player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
                return;
            }
            reference.setHoverName(cart.getCustomName());
            CompoundTag item = reference.serializeNBT();
            NbtBudget.check(item);
            if (ContraptionPickupLimiting.isTooLargeForPickup(item)) {
                player.displayClientMessage(Component.translatable("create.contraption.minecart_contraption_too_big"), true);
                return;
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Failed to prepare minecart pickup at {}", cart.blockPosition(), failure);
            player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
            return;
        }

        // stopMoving and modded codecs can run callbacks. Check again, then avoid the void toss fallback.
        if (!canPickup(event, cart, assembly)) {
            return;
        }
        Inventory inventory = player.getInventory();
        int slot = inventory.getFreeSlot();
        if (slot < 0 || !cart.isAlive() || !assembly.isAlive() || assembly.getVehicle() != cart || reference.getCount() != 1) {
            player.displayClientMessage(Component.translatable("cart_vault.delivery_failed"), true);
            return;
        }
        ItemStack recovery = reference.copy();
        try {
            inventory.setItem(slot, reference);
            if (!ItemStack.matches(inventory.getItem(slot), reference)) {
                rollbackReference(inventory, slot, reference, recovery);
                player.displayClientMessage(Component.translatable("cart_vault.delivery_failed"), true);
                return;
            }
            inventory.setChanged();
        } catch (RuntimeException failure) {
            rollbackReference(inventory, slot, reference, recovery);
            LOGGER.warn("Minecart contraption inventory delivery failed at {}", cart.blockPosition(), failure);
            player.displayClientMessage(Component.translatable("cart_vault.delivery_failed"), true);
            return;
        }
        ServerLevel level = (ServerLevel) assembly.level();
        PENDING.put(assembly, true);
        try {
            try {
                assembly.removeVehicle();
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to detach minecart contraption after pickup at {}", cart.blockPosition(), failure);
            }
            if (assembly.getVehicle() == cart || cart.getPassengers().contains(assembly)) {
                rollbackReference(inventory, slot, reference, recovery);
                player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
                return;
            }
            if (!normalizeReference(inventory, slot, recovery)) {
                rollbackReference(inventory, slot, reference, recovery);
                if (!restoreMountedPair(assembly, cart, cart.blockPosition())) {
                    LOGGER.error("Could not restore minecart after duplicate-reference cleanup at {}", cart.blockPosition());
                }
                player.displayClientMessage(Component.translatable("cart_vault.delivery_failed"), true);
                return;
            }
            if (removeAssemblyFromLevel(level, assembly, cart.blockPosition())) {
                discardFromLevel(level, cart, cart.blockPosition(), "minecart");
            } else {
                if (restoreMountedPair(assembly, cart, cart.blockPosition())) {
                    rollbackReference(inventory, slot, reference, recovery);
                } else if (assembly.isAlive()) {
                    rollbackReference(inventory, slot, reference, recovery);
                    LOGGER.error("Minecart pickup cleanup kept a live assembly at {} after reference rollback",
                        cart.blockPosition());
                } else {
                    LOGGER.error("Minecart pickup cleanup left an unmounted assembly at {} with its reference retained",
                        cart.blockPosition());
                }
                player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
                return;
            }
            if (!removedFromLevel(level, cart)) {
                LOGGER.error("Minecart pickup cleanup left the base cart at {} with its reference retained", cart.blockPosition());
                player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
                return;
            }
            if (!normalizeReference(inventory, slot, recovery)) {
                LOGGER.error("Could not confirm one delivered minecart reference after cleanup at {}", cart.blockPosition());
            }
        } finally {
            PENDING.remove(assembly);
        }
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (assembly.getContraption().getBlocks().size() > 200) {
            AllAdvancements.CART_PICKUP.awardTo(player);
        }
    }

    public static InteractionResult place(ServerLevel level, PlacementSource input, AbstractMinecart cart, Direction facing) {
        ItemStack stack = input.stack();
        Player player = input.player();
        OrientedContraptionEntity assembly = null;
        boolean committed = false;
        String stage = "cart_vault.invalid_payload";
        String source = "malformed reference";
        try {
            if (!input.ownsStack(level)) {
                return reject(player, "cart_vault.source_changed", source);
            }
            int count = stack.getCount();
            UUID id = CartPayloads.referenceId(stack);
            source = id == null ? "inline" : id.toString();
            var decoded = CartPayloads.loadChecked(level, stack, id);
            // Copy legacy data only after its depth and size have passed validation.
            CompoundTag inline = id == null ? stack.getTag().getCompound("Contraption").copy() : null;
            Contraption contraption = decoded.contraption();
            contraption.getActors().stream()
                .filter(actor -> MovementBehaviour.REGISTRY.get(actor.getLeft().state()) instanceof PortableStorageInterfaceMovement)
                .forEach(actor -> actor.getRight().firstMovement = true);
            Direction orientation = decoded.orientation();
            CartFuel.restore(decoded.fuel(), cart);
            assembly = facing == null
                ? OrientedContraptionEntity.create(level, contraption, orientation)
                : OrientedContraptionEntity.createAtYaw(level, contraption, orientation, facing.toYRot());
            PENDING.put(assembly, false);

            stage = "cart_vault.cart_rejected";
            if (!level.addFreshEntity(cart) || !registered(level, cart)) {
                return reject(player, stage, source);
            }
            stage = "cart_vault.mount_rejected";
            if (!assembly.startRiding(cart) || assembly.getVehicle() != cart || cart.getFirstPassenger() != assembly) {
                return reject(player, stage, source);
            }
            stage = "cart_vault.assembly_rejected";
            assembly.setPos(cart.getX(), cart.getY(), cart.getZ());
            if (!LandingChecks.safe(assembly)) {
                return reject(player, "cart_vault.unsafe_landing", source);
            }
            if (!level.addFreshEntity(assembly)) {
                return reject(player, stage, source);
            }
            stage = "cart_vault.source_changed";
            if (!input.ownsStack(level) || stack.getCount() != count || !Objects.equals(id, CartPayloads.referenceId(stack))
                || inline != null && !inline.equals(stack.getTag().get("Contraption"))) {
                return reject(player, stage, source);
            }
            // Recheck after even the source lookup: modded inventory getters can run callbacks.
            stage = "cart_vault.assembly_rejected";
            if (!registered(level, assembly) || !registered(level, cart) || assembly.getVehicle() != cart
                || cart.getFirstPassenger() != assembly || !Boolean.FALSE.equals(PENDING.get(assembly))) {
                return reject(player, stage, source);
            }
            if (!LandingChecks.safe(assembly)) {
                return reject(player, "cart_vault.unsafe_landing", source);
            }
            stack.shrink(1);
            committed = true;
            return InteractionResult.SUCCESS;
        } catch (NoSuchFileException missing) {
            LOGGER.warn("Missing minecart contraption record {} in {}", source, level.dimension().location());
            return reject(player, "cart_vault.missing_payload", source);
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Minecart placement failed for {} ({}) at {} in {}", source, stage, cart.blockPosition(),
                level.dimension().location(), failure);
            return reject(player, stage, source);
        } finally {
            try {
                if (!committed) {
                    // Bypass actor stop and inventory drops; keep the guard through removal callbacks.
                    if (assembly != null) {
                        discardFromLevel(level, assembly, cart.blockPosition(), "rejected minecart contraption");
                    }
                    discardFromLevel(level, cart, cart.blockPosition(), "rejected minecart");
                }
            } finally {
                PENDING.remove(assembly);
            }
        }
    }

    private static boolean registered(ServerLevel level, Entity entity) {
        return entity.isAlive() && level.getEntity(entity.getUUID()) == entity;
    }

    private static boolean removedFromLevel(ServerLevel level, Entity entity) {
        return level.getEntity(entity.getUUID()) != entity;
    }

    private static boolean discardFromLevel(ServerLevel level, Entity entity, BlockPos position, String label) {
        for (int attempt = 1; attempt <= 2 && !removedFromLevel(level, entity); attempt++) {
            try {
                entity.discard();
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to remove {} after pickup at {} (attempt {})", label, position, attempt, failure);
            }
        }
        return removedFromLevel(level, entity);
    }

    private static boolean removeAssemblyFromLevel(ServerLevel level, Entity entity, BlockPos position) {
        for (int attempt = 1; attempt <= 2 && !removedFromLevel(level, entity); attempt++) {
            try {
                entity.discard();
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to remove minecart contraption after pickup at {} (attempt {})", position, attempt, failure);
            }
        }
        return removedFromLevel(level, entity);
    }

    private static void rollbackReference(Inventory inventory, int slot, ItemStack reference, ItemStack recovery) {
        UUID id;
        try {
            id = CartPayloads.referenceId(recovery);
        } catch (IOException | RuntimeException failure) {
            id = null;
        }
        boolean changed = false;
        for (var compartment : List.of(inventory.items, inventory.armor, inventory.offhand)) {
            for (int index = 0; index < compartment.size(); index++) {
                ItemStack candidate = compartment.get(index);
                boolean matches = candidate == reference;
                if (!matches && id != null && candidate.getItem() instanceof MinecartContraptionItem
                    && CartPayloads.hasReference(candidate)) {
                    try {
                        matches = id.equals(CartPayloads.referenceId(candidate));
                    } catch (IOException | RuntimeException ignored) {
                        matches = false;
                    }
                }
                if (matches) {
                    compartment.set(index, ItemStack.EMPTY);
                    changed = true;
                }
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

    private static boolean normalizeReference(Inventory inventory, int slot, ItemStack recoveryReference) {
        UUID id;
        try {
            id = CartPayloads.referenceId(recoveryReference);
        } catch (IOException | RuntimeException failure) {
            return false;
        }
        int keptCompartment = -1;
        int keptIndex = -1;
        boolean changed = false;
        for (var compartment : List.of(inventory.items, inventory.armor, inventory.offhand)) {
            for (int index = 0; index < compartment.size(); index++) {
                ItemStack candidate = compartment.get(index);
                if (!(candidate.getItem() instanceof MinecartContraptionItem
                    && CartPayloads.hasReference(candidate) && matchesReference(candidate, id))) {
                    continue;
                }
                int containerSlot = compartment == inventory.items ? index
                    : compartment == inventory.armor ? inventory.items.size() + index
                    : inventory.items.size() + inventory.armor.size() + index;
                if (keptIndex < 0 || containerSlot == slot) {
                    if (keptIndex >= 0) {
                        compartmentAt(inventory, keptCompartment).set(keptIndex, ItemStack.EMPTY);
                        changed = true;
                    }
                    keptCompartment = compartment == inventory.items ? 0 : compartment == inventory.armor ? 1 : 2;
                    keptIndex = index;
                    if (candidate.getCount() != 1) {
                        candidate.setCount(1);
                        changed = true;
                    }
                } else {
                    compartment.set(index, ItemStack.EMPTY);
                    changed = true;
                }
            }
        }
        if (keptIndex < 0) {
            ItemStack recovered = recoveryReference.copy();
            recovered.setCount(1);
            int restoreSlot = slot >= 0 && slot < inventory.items.size() && inventory.items.get(slot).isEmpty()
                ? slot : inventory.getFreeSlot();
            if (restoreSlot < 0) {
                return false;
            }
            try {
                inventory.setItem(restoreSlot, recovered);
                inventory.setChanged();
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not restore a minecart reference after a removal callback", failure);
                return false;
            }
            return countReferences(inventory, id) == 1;
        }
        if (changed) {
            try {
                inventory.setChanged();
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not notify inventory after removing duplicate minecart references", failure);
            }
        }
        return countReferences(inventory, id) == 1;
    }

    private static List<ItemStack> compartmentAt(Inventory inventory, int compartment) {
        return switch (compartment) {
            case 0 -> inventory.items;
            case 1 -> inventory.armor;
            case 2 -> inventory.offhand;
            default -> throw new IllegalArgumentException("Unknown inventory compartment");
        };
    }

    private static int countReferences(Inventory inventory, UUID id) {
        int count = 0;
        for (var compartment : List.of(inventory.items, inventory.armor, inventory.offhand)) {
            for (ItemStack candidate : compartment) {
                if (candidate.getItem() instanceof MinecartContraptionItem && CartPayloads.hasReference(candidate)
                    && matchesReference(candidate, id)) {
                    count += candidate.getCount();
                }
            }
        }
        return count;
    }

    private static boolean matchesReference(ItemStack item, UUID id) {
        try {
            return id.equals(CartPayloads.referenceId(item));
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    private static boolean restoreMountedPair(OrientedContraptionEntity assembly, AbstractMinecart cart, BlockPos position) {
        if (assembly.isAlive() && cart.isAlive() && assembly.getVehicle() == null) {
            try {
                assembly.startRiding(cart);
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to restore minecart after interrupted pickup at {}", position, failure);
            }
        }
        return assembly.isAlive() && cart.isAlive() && assembly.getVehicle() == cart && cart.getFirstPassenger() == assembly;
    }

    private static InteractionResult reject(Player player, String message, String source) {
        LOGGER.debug("Minecart placement rejected for {}: {}", source, message);
        if (player != null) {
            player.displayClientMessage(Component.translatable(message), true);
        }
        return InteractionResult.FAIL;
    }
}
