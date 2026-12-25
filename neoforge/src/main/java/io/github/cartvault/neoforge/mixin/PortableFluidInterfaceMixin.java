package io.github.cartvault.neoforge.mixin;

import com.simibubi.create.content.contraptions.actors.psi.PortableFluidInterfaceBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(targets = "com.simibubi.create.content.contraptions.actors.psi.PortableFluidInterfaceBlockEntity$InterfaceFluidHandler", remap = false)
abstract class PortableFluidInterfaceMixin {
    @Redirect(method = "fill", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/contraptions/actors/psi/PortableFluidInterfaceBlockEntity;isConnected()Z"))
    private boolean cartVault$requireLiveConnection(PortableFluidInterfaceBlockEntity station) {
        return station.canTransfer();
    }
}
