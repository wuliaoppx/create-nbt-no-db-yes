package io.github.cartvault.create.mixin;

import io.github.cartvault.create.CartTransfer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractMinecart.class)
abstract class UnsafeMinecartDamageMixin {
    @Inject(method = "destroy(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"), cancellable = true)
    private void cartVault$keepUnsafeMinecartPair(DamageSource source, CallbackInfo callback) {
        if (CartTransfer.shouldPreserveUnsafeMountedPair((AbstractMinecart) (Object) this)) {
            callback.cancel();
        }
    }
}
