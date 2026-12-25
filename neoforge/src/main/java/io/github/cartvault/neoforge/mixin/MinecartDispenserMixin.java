package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.sugar.Local;

import io.github.cartvault.neoforge.CartPayloads;
import io.github.cartvault.neoforge.CartTransfer;
import io.github.cartvault.neoforge.PlacementSource;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;

@Mixin(targets = "com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem$1")
abstract class MinecartDispenserMixin {
    @Inject(method = "execute", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"), cancellable = true)
    private void cartVault$dispenseFromVault(BlockSource source, ItemStack stack, CallbackInfoReturnable<ItemStack> callback,
                                            @Local AbstractMinecart cart, @Local Direction facing) {
        if (CartPayloads.hasPayload(stack)) {
            PlacementSource input = PlacementSource.dispenser(stack, source);
            CartTransfer.place(source.level(), input, cart, facing);
            callback.setReturnValue(input.remainder());
        }
    }
}
