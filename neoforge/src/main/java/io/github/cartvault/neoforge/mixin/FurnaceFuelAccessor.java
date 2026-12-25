package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.entity.vehicle.MinecartFurnace;

@Mixin(MinecartFurnace.class)
public interface FurnaceFuelAccessor {
    @Accessor("fuel") int cartVault$getFuel();
    @Accessor("fuel") void cartVault$setFuel(int ticks);
}
