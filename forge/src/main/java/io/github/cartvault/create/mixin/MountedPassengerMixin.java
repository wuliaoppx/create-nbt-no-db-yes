package io.github.cartvault.create.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;

import io.github.cartvault.create.CartTransfer;

@Mixin(value = OrientedContraptionEntity.class, remap = false)
abstract class MountedPassengerMixin {
    // stopRiding unconditionally detaches after disassemble, even if disassembly was canceled.
    // Keep the live pair together, but allow removal and provisional placement rollback.
    @Inject(method = {"stopRiding", "m_8127_"}, at = @At("HEAD"), cancellable = true)
    private void cartVault$keepMounted(CallbackInfo callback) {
        var assembly = (OrientedContraptionEntity) (Object) this;
        if (CartTransfer.shouldPreservePickupMount(assembly) || CartTransfer.shouldPreserveUnsafeMountedAssembly(assembly)) {
            callback.cancel();
        }
    }
}
