package io.github.cartvault.create.mixin;

import io.github.cartvault.create.CartTransfer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class UnsafeMinecartRemovalMixin {
    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void cartVault$keepUnsafeMinecartPairAlive(Entity.RemovalReason reason, CallbackInfo callback) {
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) {
            return;
        }
        if ((Object) this instanceof AbstractMinecart cart && CartTransfer.shouldPreserveUnsafeMountedPair(cart)
            || CartTransfer.shouldPreserveUnsafeMountedAssembly((Entity) (Object) this)) {
            callback.cancel();
        }
    }
}
