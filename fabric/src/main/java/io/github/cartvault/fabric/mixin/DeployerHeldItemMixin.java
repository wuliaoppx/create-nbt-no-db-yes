package io.github.cartvault.fabric.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.kinetics.deployer.DeployerMovementBehaviour;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DeployerMovementBehaviour.class, remap = false)
abstract class DeployerHeldItemMixin {
    // Only reached after Create Fly has restored the fake player and read its actual hand.
    // Clearing at HEAD would erase the serialized item needed to initialize that player.
    @Inject(method = "writeExtraData", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z"))
    private void cartVault$clearEmptyHand(MovementContext context, CallbackInfo callback, @Local ItemStack hand) {
        if (context.contraption instanceof MountedContraption && context.world instanceof ServerLevel && hand.isEmpty()) {
            context.data.remove("HeldItem");
        }
    }
}
