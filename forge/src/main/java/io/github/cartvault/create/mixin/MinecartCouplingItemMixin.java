package io.github.cartvault.create.mixin;

import com.simibubi.create.AllItems;
import com.simibubi.create.content.contraptions.minecart.MinecartCouplingItem;
import io.github.cartvault.create.CartTransfer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MinecartCouplingItem.class, remap = false)
abstract class MinecartCouplingItemMixin {
    @Inject(method = "handleInteractionWithMinecart", at = @At("HEAD"), cancellable = true, remap = false)
    private static void cartVault$guardUnsafeContraptionCoupling(PlayerInteractEvent.EntityInteract event,
        CallbackInfo callback) {
        if (event.getLevel().isClientSide || !(event.getTarget() instanceof AbstractMinecart cart)
            || !AllItems.WRENCH.isIn(event.getEntity().getItemInHand(event.getHand()))
            || !CartTransfer.hasUnsafeContraptionCoupling(cart)) {
            return;
        }
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        callback.cancel();
    }
}
