package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import net.minecraft.world.entity.Entity;

import io.github.cartvault.neoforge.CartTransfer;

@Mixin(value = AbstractContraptionEntity.class, remap = false)
abstract class ProvisionalAssemblyMixin {
    @Inject(method = "remove", at = @At("HEAD"), remap = true)
    private void cartVault$skipActorStopDuringTransfer(Entity.RemovalReason reason, CallbackInfo callback) {
        AbstractContraptionEntity assembly = (AbstractContraptionEntity) (Object) this;
        if (CartTransfer.isPending(assembly)) {
            ((ContraptionActorStopAccessor) (Object) assembly).cartVault$setSkipActorStop(true);
        }
    }

    // Let stopRiding detach the passenger, but never materialize unpaid cargo during an add hook.
    @WrapMethod(method = "disassemble")
    private void cartVault$guardDisassembly(Operation<Void> original) {
        AbstractContraptionEntity assembly = (AbstractContraptionEntity) (Object) this;
        if (CartTransfer.blockDisassembly(assembly)) {
            return;
        }
        try {
            original.call();
        } finally {
            CartTransfer.finishDisassembly(assembly);
        }
    }
}
