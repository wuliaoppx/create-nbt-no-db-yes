package io.github.cartvault.fabric.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.cartvault.fabric.CartPlacement;
import io.github.cartvault.fabric.PlacementSource;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem$1", remap = false)
abstract class MinecartDispenserBehaviorMixin {
    @Inject(method = "execute", cancellable = true, at = @At(value = "INVOKE", target =
        "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private void cartVault$dispense(BlockSource source, ItemStack item, CallbackInfoReturnable<ItemStack> callback,
        @Local AbstractMinecart cart, @Local Direction facing) {
        PlacementSource input = PlacementSource.dispenser(item, source);
        if (CartPlacement.place(source.level(), input, cart, facing) != CartPlacement.UNMANAGED) {
            callback.setReturnValue(input.remainder());
        }
    }
}
