package vaultsmoke;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vaultprobe.SmokeChecks;

@Mixin(MinecraftServer.class)
abstract class SmokeTickMixin {
    @Unique private boolean vaultSmoke$done;

    @Inject(method = "tickServer", at = @At("RETURN"))
    private void vaultSmoke$verify(CallbackInfo callback) {
        if (vaultSmoke$done || !((Object) this instanceof DedicatedServer server)) {
            return;
        }
        try {
            if (!SmokeChecks.runWhenReady(server)) {
                return;
            }
            System.out.println("CART_VAULT_SMOKE_PASS");
        } catch (Exception | AssertionError | LinkageError failure) {
            System.err.println("CART_VAULT_SMOKE_FAILED");
            failure.printStackTrace();
        }
        vaultSmoke$done = true;
        server.halt(false);
    }
}
