package io.github.cartvault.neoforge;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.data.ContraptionPickupLimiting;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;
import com.simibubi.create.foundation.advancement.AllAdvancements;

import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** The only commit points are delivery to a free inventory slot and a fully mounted world entity. */
public final class CartTransfer {
    private static final Logger LOGGER = LogUtils.getLogger();
    // Identity, not UUID or a thread-wide flag: callbacks can place or disassemble other carts.
    private static final Map<Entity, Boolean> PENDING = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Entity, Integer> APPROVED_DISASSEMBLY = Collections.synchronizedMap(new IdentityHashMap<>());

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

    public static boolean canPickup(PlayerInteractEvent.EntityInteract event, AbstractMinecart cart,
                                    OrientedContraptionEntity assembly) {
        String reason;
        if (PENDING.containsKey(assembly)) {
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

    private static boolean hasBearingChild(OrientedContraptionEntity assembly) {
        Contraption parent = assembly.getContraption();
        for (Entity passenger : assembly.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity && parent.getBearingPosOf(passenger.getUUID()) != null) {
                return true;
            }
        }
        // Create spawns the child immediately but only attaches it in onEntityInitialize.
        // Match that lookup before the first tick; a stale UUID alone is not a live child.
        return assembly.tickCount == 0 && !assembly.level().getEntitiesOfClass(OrientedContraptionEntity.class,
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
            reference.set(DataComponents.CUSTOM_NAME, cart.getCustomName());
            Tag item = reference.saveOptional(event.getLevel().registryAccess());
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
        inventory.setItem(slot, reference);
        if (!ItemStack.matches(inventory.getItem(slot), reference)) {
            player.displayClientMessage(Component.translatable("cart_vault.delivery_failed"), true);
            return;
        }
        inventory.setChanged();
        PENDING.put(assembly, true);
        try {
            assembly.discard();
            cart.discard();
        } catch (RuntimeException failure) {
            LOGGER.warn("Failed to remove minecart after pickup at {}", cart.blockPosition(), failure);
            if (assembly.isAlive() && inventory.getItem(slot) == reference) {
                inventory.setItem(slot, ItemStack.EMPTY);
                inventory.setChanged();
            }
            player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
            return;
        } finally {
            PENDING.remove(assembly);
        }
        if (!assembly.isRemoved() || !cart.isRemoved()) {
            LOGGER.warn("Minecart pickup cleanup did not remove both entities at {}", cart.blockPosition());
            if (assembly.isAlive() && inventory.getItem(slot) == reference) {
                inventory.setItem(slot, ItemStack.EMPTY);
                inventory.setChanged();
            }
            player.displayClientMessage(Component.translatable("cart_vault.pickup_failed"), true);
            return;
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
            CompoundTag inline = id == null ? stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA).copy() : null;
            Contraption contraption = decoded.contraption();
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
                || inline != null && !inline.equals(stack.get(AllDataComponents.MINECRAFT_CONTRAPTION_DATA))) {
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
                        discard(assembly);
                    }
                    discard(cart);
                }
            } finally {
                PENDING.remove(assembly);
            }
        }
    }

    private static boolean registered(ServerLevel level, Entity entity) {
        return entity.isAlive() && level.getEntity(entity.getUUID()) == entity;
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

    private static InteractionResult reject(Player player, String message, String source) {
        LOGGER.debug("Minecart placement rejected for {}: {}", source, message);
        if (player != null) {
            player.displayClientMessage(Component.translatable(message), true);
        }
        return InteractionResult.FAIL;
    }
}
