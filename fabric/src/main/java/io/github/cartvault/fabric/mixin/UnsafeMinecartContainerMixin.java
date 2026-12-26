package io.github.cartvault.fabric.mixin;

import io.github.cartvault.fabric.CartPlacement;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecartContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractMinecartContainer.class)
abstract class UnsafeMinecartContainerMixin {
    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void cartVault$preserveUnsafeContainerCart(Entity.RemovalReason reason, CallbackInfo callback) {
        if ((reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)
            && CartPlacement.shouldPreserveUnsafeMountedPair((AbstractMinecart) (Object) this)) {
            callback.cancel();
        }
    }

    @Inject(method = "destroy(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;)V",
        at = @At("HEAD"), cancellable = true)
    private void cartVault$preserveUnsafeContainerCart(ServerLevel level, DamageSource source, CallbackInfo callback) {
        if (CartPlacement.shouldPreserveUnsafeMountedPair((AbstractMinecart) (Object) this)) {
            callback.cancel();
        }
    }
}
