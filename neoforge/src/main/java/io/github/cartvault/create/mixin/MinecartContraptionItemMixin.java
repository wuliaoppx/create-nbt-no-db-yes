package io.github.cartvault.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;

import io.github.cartvault.create.CartItemData;
import io.github.cartvault.create.CartTransfer;
import io.github.cartvault.create.PlacementSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@Mixin(MinecartContraptionItem.class)
abstract class MinecartContraptionItemMixin {
    @WrapMethod(method = "wrenchCanBeUsedToPickUpMinecartContraptions")
    private static void cartVault$finishPickupReservation(PlayerInteractEvent.EntityInteract event, Operation<Void> original) {
        OrientedContraptionEntity assembly = CartTransfer.pickupAssemblyForTarget(event.getTarget());
        boolean alreadyInProgress = assembly != null && CartTransfer.isPickupInProgress(assembly);
        try {
            original.call(event);
        } finally {
            if (assembly != null && !alreadyInProgress) {
                CartTransfer.finishPickup(assembly);
            }
        }
    }

    @Inject(method = "wrenchCanBeUsedToPickUpMinecartContraptions", cancellable = true, at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/contraptions/Contraption;stop(Lnet/minecraft/world/level/Level;)V"))
    private static void cartVault$beforeStop(PlayerInteractEvent.EntityInteract event, CallbackInfo callback,
                                             @Local AbstractMinecart cart, @Local OrientedContraptionEntity assembly) {
        if (!CartTransfer.reservePickup(event.getEntity(), cart, assembly)) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
            callback.cancel();
        }
    }

    @Inject(method = "wrenchCanBeUsedToPickUpMinecartContraptions", cancellable = true, at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/contraptions/mounted/MinecartContraptionItem;create(Lnet/minecraft/world/entity/vehicle/AbstractMinecart$Type;Lcom/simibubi/create/content/contraptions/OrientedContraptionEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private static void cartVault$pickup(PlayerInteractEvent.EntityInteract event, CallbackInfo callback,
                                         @Local AbstractMinecart cart, @Local OrientedContraptionEntity assembly) {
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        event.setCancellationResult(CartTransfer.pickup(event.getEntity(), cart, assembly));
        callback.cancel();
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"), cancellable = true)
    private void cartVault$placeFromVault(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback,
                                         @Local AbstractMinecart cart) {
        ItemStack stack = context.getItemInHand();
        if (!CartItemData.hasPayload(stack)) {
            return;
        }

        Player player = context.getPlayer();
        ServerLevel level = (ServerLevel) context.getLevel();
        PlacementSource input = PlacementSource.hand(stack, player, context.getHand());
        callback.setReturnValue(CartTransfer.place(level, input, cart, player == null ? null : player.getDirection()));
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"), cancellable = true)
    private void cartVault$leavePredictionToServer(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide && CartItemData.hasPayload(context.getItemInHand())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
