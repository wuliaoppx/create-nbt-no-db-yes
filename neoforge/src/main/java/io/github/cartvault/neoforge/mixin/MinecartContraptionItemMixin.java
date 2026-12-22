package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;

import io.github.cartvault.neoforge.CartPayloads;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;

@Mixin(MinecartContraptionItem.class)
abstract class MinecartContraptionItemMixin {
    @ModifyExpressionValue(method = "wrenchCanBeUsedToPickUpMinecartContraptions", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/contraptions/mounted/MinecartContraptionItem;create(Lnet/minecraft/world/entity/vehicle/AbstractMinecart$Type;Lcom/simibubi/create/content/contraptions/OrientedContraptionEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack cartVault$saveBeforePickup(ItemStack stack, @Local OrientedContraptionEntity entity) {
        return CartPayloads.externalize(stack, entity);
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"), cancellable = true)
    private void cartVault$placeFromVault(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback,
                                         @Local AbstractMinecart cart) {
        ItemStack stack = context.getItemInHand();
        if (!CartPayloads.hasReference(stack)) {
            return;
        }

        Player player = context.getPlayer();
        ServerLevel level = (ServerLevel) context.getLevel();
        if (CartPayloads.place(level, stack, cart, player == null ? null : player.getDirection())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        } else {
            if (player != null) {
                player.displayClientMessage(Component.translatable("cart_vault.missing_payload"), true);
            }
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"), cancellable = true)
    private void cartVault$leavePredictionToServer(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide && CartPayloads.hasReference(context.getItemInHand())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
