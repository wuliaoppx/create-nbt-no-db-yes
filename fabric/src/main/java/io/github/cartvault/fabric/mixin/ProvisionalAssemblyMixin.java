package io.github.cartvault.fabric.mixin;

import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import io.github.cartvault.fabric.CartPlacement;
import net.minecraft.world.entity.Entity;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AbstractContraptionEntity.class, remap = false)
abstract class ProvisionalAssemblyMixin {
    @Inject(method = "remove", at = @At("HEAD"), remap = true)
    private void cartVault$skipActorStopDuringTransfer(Entity.RemovalReason reason, CallbackInfo callback) {
        AbstractContraptionEntity assembly = (AbstractContraptionEntity) (Object) this;
        if (CartPlacement.shouldSkipActorStop(assembly)) {
            ((ContraptionActorStopAccessor) (Object) assembly).cartVault$setSkipActorStop(true);
        }
    }

    // Let stopRiding detach the passenger, but never materialize unpaid cargo during an add hook.
    @WrapMethod(method = "disassemble")
    private void cartVault$guardDisassembly(Operation<Void> original) {
        AbstractContraptionEntity assembly = (AbstractContraptionEntity) (Object) this;
        if (CartPlacement.blockDisassembly(assembly)) {
            return;
        }
        try {
            original.call();
        } finally {
            CartPlacement.finishDisassembly(assembly);
        }
    }
}
