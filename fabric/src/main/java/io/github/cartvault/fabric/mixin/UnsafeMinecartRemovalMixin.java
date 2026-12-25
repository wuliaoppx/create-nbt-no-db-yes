package io.github.cartvault.fabric.mixin;

import io.github.cartvault.fabric.CartPlacement;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class UnsafeMinecartRemovalMixin {
    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void cartVault$keepUnsafeMinecartPairAlive(Entity.RemovalReason reason, CallbackInfo callback) {
        if (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED) {
            if (CartPlacement.consumePickupRemoval((Entity) (Object) this)) {
                return;
            }
            if (CartPlacement.shouldPreserveUnsafeMountedAssembly((Entity) (Object) this)
                || (Object) this instanceof AbstractMinecart cart && CartPlacement.shouldPreserveUnsafeMountedPair(cart)) {
                callback.cancel();
            }
        }
    }
}
