package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;

import io.github.cartvault.neoforge.CartTransfer;

@Mixin(value = AbstractContraptionEntity.class, remap = false)
abstract class ProvisionalAssemblyMixin {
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
