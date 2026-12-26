package vaultsmoke;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vaultprobe.FailureGate;

@Mixin(Entity.class)
abstract class RemovalFailureGateMixin {
    @Inject(method = "remove", at = @At("HEAD"))
    private void vaultSmoke$throwBeforePickupRemoval(Entity.RemovalReason reason, CallbackInfo callback) {
        if (FailureGate.throwBeforePickupRemoval((Entity) (Object) this)) {
            throw new IllegalStateException("Smoke: injected pickup removal failure");
        }
    }
}
