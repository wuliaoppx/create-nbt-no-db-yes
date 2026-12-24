package vaultsmoke;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vaultprobe.FailureGate;

@Mixin(ServerLevel.class)
abstract class SpawnGateMixin {
    @Inject(method = "addFreshEntity", at = @At("HEAD"), cancellable = true)
    private void vaultSmoke$rejectSpawn(Entity entity, CallbackInfoReturnable<Boolean> callback) {
        if (FailureGate.rejectSpawn(entity)) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "addFreshEntity", at = @At("RETURN"))
    private void vaultSmoke$afterSpawn(Entity entity, CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValueZ()) {
            FailureGate.afterSpawn(entity);
        }
    }
}
