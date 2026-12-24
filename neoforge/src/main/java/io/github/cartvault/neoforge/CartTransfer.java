package io.github.cartvault.neoforge;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.UUID;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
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
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** The only commit points are delivery to a free inventory slot and a fully mounted world entity. */
public final class CartTransfer {
    private static final Logger LOGGER = LogUtils.getLogger();

    private CartTransfer() {
    }

    public static boolean hasRoom(PlayerInteractEvent.EntityInteract event) {
        if (event.getEntity().getInventory().getFreeSlot() >= 0) {
            return true;
        }
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        event.getEntity().displayClientMessage(Component.translatable("cart_vault.inventory_full"), true);
        return false;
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
        assembly.discard();
        cart.discard();
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (assembly.getContraption().getBlocks().size() > 200) {
            AllAdvancements.CART_PICKUP.awardTo(player);
        }
    }

    public static InteractionResult place(ServerLevel level, ItemStack stack, AbstractMinecart cart, Direction facing, Player player) {
        OrientedContraptionEntity assembly = null;
        boolean committed = false;
        String stage = "cart_vault.invalid_payload";
        String source = "malformed reference";
        try {
            UUID id = CartPayloads.referenceId(stack);
            source = id == null ? "inline" : id.toString();
            CompoundTag payload = CartPayloads.load(level, stack, id);
            Contraption contraption = ContraptionChecks.decode(level, payload, null);
            Direction orientation = Direction.valueOf(payload.getString("InitialOrientation"));
            assembly = facing == null
                ? OrientedContraptionEntity.create(level, contraption, orientation)
                : OrientedContraptionEntity.createAtYaw(level, contraption, orientation, facing.toYRot());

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
            if (!level.addFreshEntity(assembly) || !registered(level, assembly) || !registered(level, cart)
                || assembly.getVehicle() != cart || cart.getFirstPassenger() != assembly) {
                return reject(player, stage, source);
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
            if (!committed) {
                // setRemoved marks the assembly dead *before* stopRiding. A live dismount places blocks.
                if (assembly != null) {
                    discard(assembly);
                }
                discard(cart);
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
