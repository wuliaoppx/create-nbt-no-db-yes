package io.github.cartvault.forge.mixin;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;
import com.simibubi.create.content.contraptions.minecart.MinecartCouplingItem;
import com.simibubi.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.simibubi.create.content.contraptions.minecart.capability.MinecartController;
import io.github.cartvault.forge.LandingChecks;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = MinecartCouplingItem.class, remap = false)
abstract class MinecartCouplingItemMixin {
    @Inject(method = "onWrenchInteractOnMinecart", at = @At("HEAD"), cancellable = true, remap = false)
    private static void cartVault$guardUnsafeContraptionCoupling(PlayerInteractEvent.EntityInteract event,
            AbstractMinecart minecart, Player player, MinecartController controller,
            CallbackInfoReturnable<Boolean> callback) {
        if (event.getLevel().isClientSide) {
            return;
        }

        for (boolean forward : new boolean[] {true, false}) {
            var coupledId = controller.getCoupledCart(forward);
            if (coupledId == null) {
                continue;
            }
            MinecartController coupled = CapabilityMinecartController.getIfPresent(event.getLevel(), coupledId);
            if (coupled == null || !controller.hasContraptionCoupling(forward)
                    && !coupled.hasContraptionCoupling(!forward)) {
                continue;
            }
            if (hasUnsafeAssembly(controller) || hasUnsafeAssembly(coupled)) {
                event.setCancellationResult(InteractionResult.FAIL);
                event.setCanceled(true);
                callback.setReturnValue(false);
                return;
            }
        }
    }

    private static boolean hasUnsafeAssembly(MinecartController controller) {
        AbstractMinecart cart = controller.cart();
        if (cart == null) {
            return false;
        }
        for (Entity passenger : cart.getPassengers()) {
            if (passenger instanceof OrientedContraptionEntity assembly && !LandingChecks.safe(assembly)) {
                return true;
            }
        }
        return false;
    }
}
