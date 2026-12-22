package io.github.cartvault.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import io.github.cartvault.fabric.CartVault;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.zurrtum.create.content.contraptions.mounted.MinecartContraptionItem$1", remap = false)
abstract class MinecartDispenserBehaviorMixin {
    @Inject(method = "execute", cancellable = true, at = @At(value = "INVOKE", target =
        "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;createMinecart(Lnet/minecraft/world/level/Level;DDDLnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/EntitySpawnReason;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;"))
    private void cartVault$resolveBeforeDispensing(BlockSource source, ItemStack item,
        CallbackInfoReturnable<ItemStack> callback, @Share("placement") LocalRef<CartVault.Placement> placement) {
        var prepared = CartVault.forPlacement(source.level(), item);
        if (prepared == null) {
            callback.setReturnValue(item);
        } else {
            placement.set(prepared);
        }
    }

    @WrapOperation(method = "execute", at = @At(value = "INVOKE", target =
        "Lcom/zurrtum/create/content/contraptions/mounted/MinecartContraptionItem;addContraptionToMinecart(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;Lnet/minecraft/core/Direction;)V"))
    private void cartVault$attach(Level level, ItemStack stack, AbstractMinecart cart, Direction facing,
        Operation<Void> original, @Share("placement") LocalRef<CartVault.Placement> placement) {
        var prepared = placement.get();
        prepared.attach(() -> original.call(level, prepared.item(), cart, facing));
    }
}
