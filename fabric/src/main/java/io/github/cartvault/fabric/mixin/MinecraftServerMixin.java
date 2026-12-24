package io.github.cartvault.fabric.mixin;

import java.util.function.BooleanSupplier;

import io.github.cartvault.storage.CartStore;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MinecraftServer.class, remap = false)
abstract class MinecraftServerMixin {
    @Inject(method = "tickServer", at = @At("HEAD"))
    private void cartVault$expireIdleEntries(BooleanSupplier hasTimeLeft, CallbackInfo callback) {
        CartStore.expireIdleEntries();
    }

    @Inject(method = "stopServer", at = @At("TAIL"))
    private void cartVault$clearServerCache(CallbackInfo callback) {
        CartStore.closeServer(this);
    }
}
