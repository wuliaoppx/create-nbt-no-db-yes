package io.github.cartvault.fabric.mixin;

import io.github.cartvault.fabric.CartPlacement;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VehicleEntity.class)
abstract class UnsafeMinecartDamageMixin {
    @Inject(method = "hurtServer", at = @At("HEAD"), cancellable = true)
    private void cartVault$keepUnsafeMinecartPair(ServerLevel level, DamageSource source, float amount,
        CallbackInfoReturnable<Boolean> callback) {
        if ((Object) this instanceof AbstractMinecart cart && CartPlacement.shouldPreserveUnsafeMountedPair(cart)) {
            callback.setReturnValue(false);
        }
    }
}
