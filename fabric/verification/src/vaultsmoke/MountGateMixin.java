package vaultsmoke;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vaultprobe.FailureGate;

@Mixin(Entity.class)
abstract class MountGateMixin {
    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true)
    private void vaultSmoke$rejectMount(Entity vehicle, CallbackInfoReturnable<Boolean> callback) {
        if (FailureGate.rejectMount((Entity) (Object) this, vehicle)) {
            callback.setReturnValue(false);
        }
    }
}
