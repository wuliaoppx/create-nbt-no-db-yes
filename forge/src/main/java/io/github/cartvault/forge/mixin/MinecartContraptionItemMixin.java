package io.github.cartvault.forge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem;

import io.github.cartvault.forge.CartPayloads;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecart.Type;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;

@Mixin(MinecartContraptionItem.class)
abstract class MinecartContraptionItemMixin {
    @Redirect(method = "wrenchCanBeUsedToPickUpMinecartContraptions", remap = false, at = @At(value = "INVOKE", remap = false,
        target = "Lcom/simibubi/create/content/contraptions/mounted/MinecartContraptionItem;create(Lnet/minecraft/world/entity/vehicle/AbstractMinecart$Type;Lcom/simibubi/create/content/contraptions/OrientedContraptionEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack cartVault$saveBeforePickup(Type type, OrientedContraptionEntity entity) {
        return CartPayloads.externalize(MinecartContraptionItem.create(type, entity), entity);
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
        locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true)
    private void cartVault$placeFromVault(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback,
                                         Level world, BlockPos rail, BlockState state, ItemStack stack,
                                         RailShape shape, double height, AbstractMinecart cart, Player player) {
        if (!CartPayloads.hasReference(stack) || !(world instanceof ServerLevel level)) {
            return;
        }
        if (CartPayloads.place(level, stack, cart, player == null ? null : player.getDirection())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        } else {
            if (player != null) {
                player.displayClientMessage(Component.translatable("cart_vault.missing_payload"), true);
            }
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"), cancellable = true)
    private void cartVault$leavePredictionToServer(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        if (context.getLevel().isClientSide && CartPayloads.hasReference(context.getItemInHand())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
        }
    }
}
