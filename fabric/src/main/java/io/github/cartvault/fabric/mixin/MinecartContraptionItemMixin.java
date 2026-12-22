package io.github.cartvault.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem;
import io.github.cartvault.fabric.CartVault;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = MinecartContraptionItem.class, remap = false)
abstract class MinecartContraptionItemMixin {
    @Inject(method = "wrenchCanBeUsedToPickUpMinecartContraptions", cancellable = true,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z"))
    private static void cartVault$storeBeforePickup(Player player, InteractionHand hand, Entity entity,
        CallbackInfoReturnable<InteractionResult> callback, @Local(ordinal = 1) ItemStack generatedStack) {
        if (player.level() instanceof ServerLevel level && !CartVault.store(level, generatedStack)) {
            player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.pickup_failed",
                "Create:NBT No! DB Yes! could not save the minecart contraption.").withStyle(ChatFormatting.RED));
            callback.setReturnValue(InteractionResult.FAIL);
        }
    }

    @Inject(method = "useOn", cancellable = true, at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;createMinecart(Lnet/minecraft/world/level/Level;DDDLnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/EntitySpawnReason;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;"))
    private void cartVault$resolveBeforePlacement(UseOnContext context,
        CallbackInfoReturnable<InteractionResult> callback, @Share("placement") LocalRef<CartVault.Placement> placement) {
        var prepared = CartVault.forPlacement((ServerLevel) context.getLevel(), context.getItemInHand());
        if (prepared == null) {
            Player player = context.getPlayer();
            if (player != null) {
                player.sendOverlayMessage(Component.translatableWithFallback("cart_vault.placement_failed",
                    "Create:NBT No! DB Yes! could not load the minecart contraption.").withStyle(ChatFormatting.RED));
            }
            callback.setReturnValue(InteractionResult.FAIL);
        } else {
            placement.set(prepared);
        }
    }

    @WrapOperation(method = "useOn", at = @At(value = "INVOKE", target =
        "Lcom/zurrtum/create/content/contraptions/mounted/MinecartContraptionItem;addContraptionToMinecart(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;Lnet/minecraft/core/Direction;)V"))
    private void cartVault$attach(Level level, ItemStack stack, AbstractMinecart cart, @Nullable Direction facing,
        Operation<Void> original, @Share("placement") LocalRef<CartVault.Placement> placement) {
        var prepared = placement.get();
        prepared.attach(() -> original.call(level, prepared.item(), cart, facing));
    }

    @WrapOperation(method = "addContraptionToMinecart", at = @At(value = "INVOKE", target =
        "Lcom/zurrtum/create/content/contraptions/Contraption;fromData(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/storage/ValueInput;Z)Lcom/zurrtum/create/content/contraptions/Contraption;"))
    private static Contraption cartVault$reuseDecodedContraption(Level level, ValueInput data, boolean spawnData,
        Operation<Contraption> original, @Local(argsOnly = true) ItemStack stack) {
        Contraption decoded = CartVault.decodedFor(stack);
        return decoded != null ? decoded : original.call(level, data, spawnData);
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
