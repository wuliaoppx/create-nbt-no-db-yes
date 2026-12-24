package vaultsmoke;

import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import vaultprobe.SmokeChecks;

@Mixin(DedicatedServer.class)
public abstract class DedicatedServerSmoke {
    @Inject(method = "initServer", at = @At("RETURN"))
    private void vaultSmoke$run(CallbackInfoReturnable<Boolean> callback) {
        var server = (DedicatedServer) (Object) this;
        try {
            if (!callback.getReturnValueZ()) {
                throw new AssertionError("Dedicated server initialization failed");
            }
            SmokeChecks.prepare(server);
        } catch (Exception | AssertionError | LinkageError failure) {
            System.err.println("CART_VAULT_SMOKE_FAILED");
            failure.printStackTrace();
            server.halt(false);
        }
    }
}
