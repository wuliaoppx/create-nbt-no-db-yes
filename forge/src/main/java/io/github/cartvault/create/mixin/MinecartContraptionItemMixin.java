package io.github.cartvault.create.mixin;

import java.util.List;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;

import io.github.cartvault.create.CartItemData;
import io.github.cartvault.create.CartTransfer;
import io.github.cartvault.create.PlacementSource;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

@Mixin(MinecartContraptionItem.class)
abstract class MinecartContraptionItemMixin {
    @WrapMethod(method = "wrenchCanBeUsedToPickUpMinecartContraptions", remap = false)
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

    @Inject(method = "wrenchCanBeUsedToPickUpMinecartContraptions", remap = false, cancellable = true,
        locals = LocalCapture.CAPTURE_FAILHARD, at = @At(value = "INVOKE", remap = false,
            target = "Lcom/simibubi/create/content/contraptions/Contraption;stop(Lnet/minecraft/world/level/Level;)V"))
    private static void cartVault$beforeStop(PlayerInteractEvent.EntityInteract event, CallbackInfo callback,
                                             Entity target, Player player, ItemStack wrench, AbstractMinecart cart,
                                             Type type, List<Entity> passengers, OrientedContraptionEntity assembly) {
        if (!CartTransfer.reservePickup(event.getEntity(), cart, assembly)) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
            callback.cancel();
        }
    }

    @Inject(method = "wrenchCanBeUsedToPickUpMinecartContraptions", remap = false, cancellable = true,
        locals = LocalCapture.CAPTURE_FAILHARD, at = @At(value = "INVOKE", remap = false,
            target = "Lcom/simibubi/create/content/contraptions/mounted/MinecartContraptionItem;create(Lnet/minecraft/world/entity/vehicle/AbstractMinecart$Type;Lcom/simibubi/create/content/contraptions/OrientedContraptionEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private static void cartVault$pickup(PlayerInteractEvent.EntityInteract event, CallbackInfo callback,
                                         Entity target, Player player, ItemStack wrench, AbstractMinecart cart,
                                         Type type, List<Entity> passengers, OrientedContraptionEntity assembly) {
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        event.setCancellationResult(CartTransfer.pickup(event.getEntity(), cart, assembly));
        callback.cancel();
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
        locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true)
    private void cartVault$placeFromVault(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback,
                                         Level world, BlockPos rail, BlockState state, ItemStack stack,
                                         RailShape shape, double height, AbstractMinecart cart, Player player) {
        if (!CartItemData.hasPayload(stack) || !(world instanceof ServerLevel level)) {
            return;
        }
        PlacementSource input = PlacementSource.hand(stack, player, context.getHand());
        callback.setReturnValue(CartTransfer.place(level, input, cart, player == null ? null : player.getDirection()));
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"), cancellable = true)
    private void cartVault$leavePredictionToServer(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide && CartItemData.hasPayload(context.getItemInHand())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
