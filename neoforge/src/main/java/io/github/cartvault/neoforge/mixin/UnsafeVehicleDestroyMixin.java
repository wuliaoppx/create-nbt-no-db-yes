package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.cartvault.neoforge.CartTransfer;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.item.Item;

@Mixin(VehicleEntity.class)
abstract class UnsafeVehicleDestroyMixin {
    @Inject(method = "destroy(Lnet/minecraft/world/item/Item;)V", at = @At("HEAD"), cancellable = true)
    private void cartVault$keepUnsafeMinecartPair(Item item, CallbackInfo callback) {
        if ((Object) this instanceof AbstractMinecart cart && CartTransfer.shouldPreserveUnsafeMountedPair(cart)) {
            callback.cancel();
        }
    }
}
