package io.github.cartvault.neoforge.mixin;

import io.github.cartvault.neoforge.CartTransfer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.AbstractMinecartContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractMinecartContainer.class)
abstract class UnsafeMinecartContainerMixin {
    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void cartVault$preserveUnsafeContainerCart(Entity.RemovalReason reason, CallbackInfo callback) {
        if ((reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
            && CartTransfer.shouldPreserveUnsafeMountedPair((AbstractMinecart) (Object) this)) {
            callback.cancel();
        }
    }

    @Inject(method = "destroy(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"), cancellable = true)
    private void cartVault$preserveUnsafeContainerCart(DamageSource source, CallbackInfo callback) {
        if (CartTransfer.shouldPreserveUnsafeMountedPair((AbstractMinecart) (Object) this)) {
            callback.cancel();
        }
    }
}
