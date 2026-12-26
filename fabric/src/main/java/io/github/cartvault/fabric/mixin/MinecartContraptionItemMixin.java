package io.github.cartvault.fabric.mixin;

import com.mojang.logging.LogUtils;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.sugar.Cancellable;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import io.github.cartvault.fabric.CartPlacement;
import io.github.cartvault.fabric.CartVault;
import io.github.cartvault.fabric.PlacementSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.slf4j.Logger;

@Mixin(value = MinecartContraptionItem.class, remap = false)
abstract class MinecartContraptionItemMixin {
    private static final Logger LOGGER = LogUtils.getLogger();

    @WrapMethod(method = "wrenchCanBeUsedToPickUpMinecartContraptions")
    private static InteractionResult cartVault$finishPickupReservation(Player player, InteractionHand hand, Entity entity,
        Operation<InteractionResult> original) {
        OrientedContraptionEntity assembly = CartPlacement.pickupAssemblyForTarget(entity);
        boolean alreadyInProgress = assembly != null && CartPlacement.isPickupInProgress(assembly);
        try {
            InteractionResult result = original.call(player, hand, entity);
            if (assembly != null && !alreadyInProgress && result == InteractionResult.SUCCESS
                && !CartPlacement.normalizePickupReference(assembly)) {
                LOGGER.error("Could not confirm one delivered minecart reference after pickup of {}", assembly.getUUID());
            }
            return result;
        } catch (RuntimeException failure) {
            if (assembly == null || !CartPlacement.pickupRemovalFailed(assembly)) {
                throw failure;
            }
            CartPlacement.rollbackFailedPickupReference(assembly);
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.pickup_failed",
                "Could not save the full minecart contraption. Check the server log.").withStyle(ChatFormatting.RED));
            return InteractionResult.FAIL;
        } finally {
            if (assembly != null && !alreadyInProgress) {
                CartPlacement.finishPickup(assembly);
            }
        }
    }

    @WrapOperation(method = "wrenchCanBeUsedToPickUpMinecartContraptions", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;discard()V"))
    private static void cartVault$retryPickupRemoval(Entity entity, Operation<Void> original) {
        cartVault$discardWithRetry(entity, original);
    }

    @WrapOperation(method = "wrenchCanBeUsedToPickUpMinecartContraptions", at = @At(value = "INVOKE",
        target = "Lcom/zurrtum/create/content/contraptions/OrientedContraptionEntity;discard()V"))
    private static void cartVault$retryAssemblyRemoval(OrientedContraptionEntity entity, Operation<Void> original) {
        cartVault$discardWithRetry(entity, original);
    }

    @Unique
    private static void cartVault$discardWithRetry(Entity entity, Operation<Void> original) {
        for (int attempt = 1; attempt <= 2 && entity.level().getEntity(entity.getId()) == entity; attempt++) {
            CartPlacement.allowPickupRemoval(entity);
            try {
                original.call(entity);
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to remove picked-up minecart entity {} (attempt {})", entity.getUUID(), attempt, failure);
            }
        }
        if (entity.level().getEntity(entity.getId()) == entity) {
            CartPlacement.revokePickupRemoval(entity);
            LOGGER.error("Pickup removal left entity {} registered after retries", entity.getUUID());
            if (entity instanceof OrientedContraptionEntity assembly && CartPlacement.failPickupRemoval(assembly)) {
                throw new IllegalStateException("Could not remove the picked-up minecart contraption");
            }
        }
    }

    @Inject(method = "wrenchCanBeUsedToPickUpMinecartContraptions", cancellable = true,
        at = @At(value = "INVOKE", target =
            "Lcom/zurrtum/create/content/contraptions/Contraption;stop(Lnet/minecraft/world/level/Level;)V"))
    private static void cartVault$beforeStop(Player player, InteractionHand hand, Entity entity,
        CallbackInfoReturnable<InteractionResult> callback, @Local AbstractMinecart cart,
        @Local OrientedContraptionEntity assembly) {
        if (!CartPlacement.beginPickup(assembly)) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.pickup_failed",
                "Could not save the full minecart contraption. Check the server log.").withStyle(ChatFormatting.RED));
            callback.setReturnValue(InteractionResult.FAIL);
            return;
        }
        if (!cartVault$canPickup(player, cart, assembly)) {
            CartPlacement.finishPickup(assembly);
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }

    @Unique
    private static boolean cartVault$canPickup(Player player, AbstractMinecart cart, OrientedContraptionEntity assembly) {
        if (CartPlacement.isPending(assembly) || CartPlacement.approvedDisassembly(assembly)
            || CartPlacement.hasUnsafeContraptionCoupling(cart)
            || !cart.isAlive() || !assembly.isAlive() || assembly.getVehicle() != cart) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.delivery_failed",
                "Could not deliver the minecart contraption to your inventory.").withStyle(ChatFormatting.RED));
            return false;
        }
        if (cart instanceof MinecartChest chest && (chest.getContainerLootTable() != null || !chest.isEmpty())) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.chest_not_empty",
                "Empty the minecart's own chest before picking up the contraption.").withStyle(ChatFormatting.RED));
            return false;
        }
        if (cartVault$hasBearingChild(assembly)) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.bearing_attached",
                "Disassemble the attached bearing contraption before pickup.").withStyle(ChatFormatting.RED));
            return false;
        }
        if (player.getInventory().getFreeSlot() < 0) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.inventory_full",
                "Free an inventory slot before picking up the minecart contraption.").withStyle(ChatFormatting.RED));
            return false;
        }
        return true;
    }

    @Unique
    private static boolean cartVault$hasBearingChild(OrientedContraptionEntity assembly) {
        var parent = assembly.getContraption();
        for (Entity passenger : assembly.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity && parent.getBearingPosOf(passenger.getUUID()) != null) {
                return true;
            }
        }
        // Mirror Fly's onEntityInitialize: a linked child exists even before its first ride.
        return !assembly.level().getEntitiesOfClass(OrientedContraptionEntity.class,
            assembly.getBoundingBox().inflate(1), child -> child != assembly && child.isAlive()
                && parent.getBearingPosOf(child.getUUID()) != null).isEmpty();
    }

    @WrapOperation(method = "wrenchCanBeUsedToPickUpMinecartContraptions", at = @At(value = "INVOKE", target =
        "Lcom/zurrtum/create/content/contraptions/mounted/MinecartContraptionItem;create(Lnet/minecraft/world/entity/EntityType;Lcom/zurrtum/create/content/contraptions/OrientedContraptionEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack cartVault$storeBeforePickup(EntityType<?> type, OrientedContraptionEntity entity,
        Operation<ItemStack> original, @Local(argsOnly = true) Player player,
        @Cancellable CallbackInfoReturnable<InteractionResult> callback) {
        ItemStack item = CartVault.capture((ServerLevel) player.level(), entity, () -> original.call(type, entity));
        if (item.isEmpty()) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.pickup_failed",
                "Could not save the full minecart contraption. Check the server log.").withStyle(ChatFormatting.RED));
            callback.setReturnValue(InteractionResult.FAIL);
        }
        return item;
    }

    @Inject(method = "create", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/storage/TagValueOutput;buildResult()Lnet/minecraft/nbt/CompoundTag;"))
    private static void cartVault$checkEncoding(EntityType<?> type, OrientedContraptionEntity entity,
        CallbackInfoReturnable<ItemStack> callback, @Local ProblemReporter.ScopedCollector problems) {
        CartVault.checkPickupOutput(entity, problems);
    }

    @WrapOperation(method = "wrenchCanBeUsedToPickUpMinecartContraptions", at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/entity/player/Inventory;placeItemBackInInventory(Lnet/minecraft/world/item/ItemStack;)V"))
    private static void cartVault$confirmDelivery(Inventory inventory, ItemStack item, Operation<Void> original,
        @Local(argsOnly = true) Player player, @Local AbstractMinecart cart, @Local OrientedContraptionEntity assembly,
        @Cancellable CallbackInfoReturnable<InteractionResult> callback) {
        // Recheck after actor/advancement callbacks. The new UUID cannot merge with an existing stack.
        if (!cartVault$canPickup(player, cart, assembly)) {
            callback.setReturnValue(InteractionResult.FAIL);
            return;
        }
        int slot = inventory.getFreeSlot();
        if (slot >= 0) {
            try {
                original.call(inventory, item.copy());
            } catch (RuntimeException failure) {
                CartPlacement.rollbackPickupReference(inventory, item);
                player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.delivery_failed",
                    "Could not deliver the minecart contraption to your inventory.").withStyle(ChatFormatting.RED));
                callback.setReturnValue(InteractionResult.FAIL);
                return;
            }
            if (ItemStack.matches(item, inventory.getItem(slot))) {
                CartPlacement.rememberPickupReference(assembly, inventory, slot, item);
                CartVault.disconnectPickupInterfaces(assembly);
                return;
            }
        }
        CartPlacement.rollbackPickupReference(inventory, item);
        player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.delivery_failed",
            "Could not deliver the minecart contraption to your inventory.").withStyle(ChatFormatting.RED));
        callback.setReturnValue(InteractionResult.FAIL);
    }

    @Inject(method = "useOn", cancellable = true, at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private void cartVault$place(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback,
        @Local AbstractMinecart cart) {
        Player player = context.getPlayer();
        PlacementSource input = PlacementSource.hand(context.getItemInHand(), player, context.getHand());
        CartPlacement result = CartPlacement.place((ServerLevel) context.getLevel(), input, cart,
            player == null ? null : player.getDirection());
        if (result == CartPlacement.UNMANAGED) {
            return;
        }
        if (result == CartPlacement.SUCCESS) {
            callback.setReturnValue(InteractionResult.SUCCESS);
            return;
        }
        if (player != null) {
            player.sendOverlayMessage(result.failureMessage().copy().withStyle(ChatFormatting.RED));
            if (player instanceof ServerPlayer serverPlayer && serverPlayer.connection != null && input.slot() >= 0) {
                // Unmodified Create Fly clients predict shrink even if the server rejected placement.
                Inventory inventory = player.getInventory();
                serverPlayer.connection.send(inventory.createInventoryUpdatePacket(input.slot()));
            }
        }
        callback.setReturnValue(InteractionResult.FAIL);
    }

    @Inject(method = "useOn", cancellable = true, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"))
    private void cartVault$leaveClientStackAlone(UseOnContext context,
        CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide() && CartVault.hasReference(context.getItemInHand())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
