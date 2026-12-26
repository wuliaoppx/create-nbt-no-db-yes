package io.github.cartvault.fabric.mixin;

import java.util.UUID;

import com.zurrtum.create.AllItems;
import com.zurrtum.create.content.contraptions.OrientedContraptionEntity;
import com.zurrtum.create.content.contraptions.minecart.capability.CapabilityMinecartController;
import com.zurrtum.create.content.contraptions.minecart.capability.MinecartController;
import io.github.cartvault.fabric.LandingChecks;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Player.class, priority = 1100)
abstract class MinecartCouplingInteractionMixin {
    @Inject(method = "interactOn", at = @At("HEAD"), cancellable = true)
    private void cartVault$guardUnsafeCoupling(Entity entity, InteractionHand hand, Vec3 hit,
        CallbackInfoReturnable<InteractionResult> callback) {
        Player player = (Player) (Object) this;
        if (player.level().isClientSide() || !player.getItemInHand(hand).is(AllItems.WRENCH)
            || !(entity instanceof AbstractMinecart minecart)) {
            return;
        }
        MinecartController controller = CapabilityMinecartController.getIfPresent(player.level(), minecart.getUUID());
        if (controller == null) {
            return;
        }
        for (boolean forward : new boolean[] {true, false}) {
            UUID coupledId = controller.getCoupledCart(forward);
            if (coupledId == null) {
                continue;
            }
            MinecartController coupled = CapabilityMinecartController.getIfPresent(player.level(), coupledId);
            if (coupled != null && (controller.hasContraptionCoupling(forward) || coupled.hasContraptionCoupling(!forward))
                && (hasUnsafeAssembly(controller) || hasUnsafeAssembly(coupled))) {
                callback.setReturnValue(InteractionResult.FAIL);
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
