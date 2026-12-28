package io.github.cartvault.create.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import io.github.cartvault.create.CartItemData;
import io.github.cartvault.create.CartTransfer;
import io.github.cartvault.create.PlacementSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockSource;
import net.minecraft.core.BlockSourceImpl;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;

@Mixin(targets = "com.simibubi.create.content.contraptions.mounted.MinecartContraptionItem$1")
abstract class MinecartDispenserMixin {
    @Inject(method = "execute", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
        locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true)
    private void cartVault$dispenseFromVault(BlockSource source, ItemStack stack, CallbackInfoReturnable<ItemStack> callback,
                                            Direction facing, Level world, double x, double y, double z, BlockPos rail,
                                            BlockState state, RailShape shape, double offset, AbstractMinecart cart) {
        if (CartItemData.hasPayload(stack) && world instanceof ServerLevel level) {
            PlacementSource input = PlacementSource.dispenser(stack, source instanceof BlockSourceImpl
                && source.getEntity() instanceof DispenserBlockEntity dispenser ? dispenser : null);
            CartTransfer.place(level, input, cart, facing);
            callback.setReturnValue(input.remainder());
        }
    }
}
