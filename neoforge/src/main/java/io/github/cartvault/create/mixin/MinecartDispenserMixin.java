package io.github.cartvault.create.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.sugar.Local;

import io.github.cartvault.create.CartItemData;
import io.github.cartvault.create.CartTransfer;
import io.github.cartvault.create.PlacementSource;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;

@Mixin(targets = "com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem$1")
abstract class MinecartDispenserMixin {
    @Inject(method = "execute", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"), cancellable = true)
    private void cartVault$dispenseFromVault(BlockSource source, ItemStack stack, CallbackInfoReturnable<ItemStack> callback,
                                            @Local AbstractMinecart cart, @Local Direction facing) {
        if (CartItemData.hasPayload(stack)) {
            DispenserBlockEntity dispenser = source.blockEntity();
            PlacementSource input = PlacementSource.dispenser(stack, dispenser != null
                && dispenser.getLevel() == source.level() && dispenser.getLootTable() == null ? dispenser : null);
            CartTransfer.place(source.level(), input, cart, facing);
            callback.setReturnValue(input.remainder());
        }
    }
}
