package io.github.cartvault.fabric.mixin;

import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecartFurnace.class)
public interface FurnaceFuelAccessor {
    @Accessor("fuel") int cartVault$getFuel();
    @Accessor("fuel") void cartVault$setFuel(int ticks);
}
