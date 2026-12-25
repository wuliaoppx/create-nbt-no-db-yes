package io.github.cartvault.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.kinetics.deployer.DeployerMovingInteraction;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = DeployerMovingInteraction.class, remap = false)
abstract class DeployerMovingInteractionMixin {
    // Both Fly players implement DeployerPlayer. Once initialized, the player owns the inventory;
    // creating a second one from the now-empty block data loses the first player's items.
    @ModifyExpressionValue(method = "handlePlayerInteraction(Lnet/minecraft/world/entity/player/Player;"
        + "Lnet/minecraft/world/InteractionHand;Lnet/minecraft/core/BlockPos;"
        + "Lcom/zurrtum/create/content/contraptions/AbstractContraptionEntity;)Z",
        at = @At(value = "CONSTANT", args = "classValue=com.zurrtum.create.content.kinetics.deployer.DeployerFakePlayer"),
        require = 1, allow = 1)
    private boolean cartVault$reuseDeployerPlayer(boolean original, @Local MovementContext context) {
        return original || (context.world instanceof ServerLevel && context.contraption instanceof MountedContraption
            && context.temporaryData instanceof DeployerPlayer);
    }
}
