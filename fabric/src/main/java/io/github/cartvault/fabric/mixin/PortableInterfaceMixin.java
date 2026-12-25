package io.github.cartvault.fabric.mixin;

import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import io.github.cartvault.fabric.CartVault;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PortableStorageInterfaceBlockEntity.class, remap = false)
abstract class PortableInterfaceMixin implements CartVault.InterfaceLink {
    @Shadow protected Entity connectedEntity;
    @Shadow protected abstract void stopTransferring();

    @Inject(method = "startTransferringTo", at = @At("HEAD"))
    private void cartVault$track(Contraption next, float distance, CallbackInfo callback) {
        if (connectedEntity == next.entity) return;
        if (connectedEntity instanceof OrientedContraptionEntity old && old.level() instanceof ServerLevel) {
            CartVault.forgetInterface(old, this);
        }
        if (next instanceof MountedContraption && next.entity instanceof OrientedContraptionEntity assembly
            && assembly.level() instanceof ServerLevel) {
            CartVault.rememberInterface(assembly, this);
        }
    }

    @Inject(method = "stopTransferring", at = @At("HEAD"))
    private void cartVault$forget(CallbackInfo callback) {
        if (connectedEntity instanceof OrientedContraptionEntity old && old.level() instanceof ServerLevel) {
            CartVault.forgetInterface(old, this);
        }
    }

    @Override
    public void cartVault$disconnectIfOwned(OrientedContraptionEntity assembly) {
        // Virtual dispatch clears Fly's item or fluid wrapper before notifying neighbours.
        if (connectedEntity == assembly) stopTransferring();
    }
}
