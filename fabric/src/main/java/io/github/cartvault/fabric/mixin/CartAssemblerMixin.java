package io.github.cartvault.fabric.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.mounted.CartAssemblerBlock;
import com.zurrtum.create.content.contraptions.mounted.CartAssemblerBlockEntity;

import io.github.cartvault.fabric.LandingChecks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.Level;

@Mixin(value = CartAssemblerBlockEntity.class, remap = false)
abstract class CartAssemblerMixin {
    // Check the station's intended rotation before it changes yaw or removes a coupling.
    @Inject(method = "disassemble", at = @At("HEAD"), cancellable = true)
    private void cartVault$checkStation(Level level, BlockPos pos, AbstractMinecart cart, CallbackInfo callback) {
        if (!(level instanceof ServerLevel) || !(cart.getFirstPassenger() instanceof OrientedContraptionEntity assembly)) {
            return;
        }
        var station = (CartAssemblerBlockEntity) (Object) this;
        float yaw = assembly.getCouplingId() == null
            ? CartAssemblerBlock.getHorizontalDirection(station.getBlockState()).toYRot() : assembly.yaw;
        if (!LandingChecks.safe(assembly, yaw)) {
            callback.cancel();
        }
    }
}
