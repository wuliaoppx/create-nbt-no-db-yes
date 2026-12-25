package io.github.cartvault.neoforge;

import java.io.IOException;

import com.simibubi.create.content.contraptions.OrientedContraptionEntity;

import io.github.cartvault.neoforge.mixin.FurnaceFuelAccessor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.vehicle.AbstractMinecart;

/** Carry only remaining burn time, never the vehicle UUID, passengers or old push direction. */
final class CartFuel {
    private static final String KEY = "cart_vault:fuel_ticks";

    private CartFuel() {}

    static void save(CompoundTag payload, OrientedContraptionEntity entity) throws IOException {
        if (entity.getVehicle() instanceof FurnaceFuelAccessor furnace) {
            int ticks = furnace.cartVault$getFuel();
            if (ticks != 0) payload.putInt(KEY, ticks);
            read(payload);
        }
    }

    static int read(CompoundTag payload) throws IOException {
        if (!payload.contains(KEY)) return 0; // Pre-0.2.2 records did not store the vehicle's fuel.
        int ticks = payload.getInt(KEY);
        if (!payload.contains(KEY, Tag.TAG_INT) || ticks < 0 || ticks > Short.MAX_VALUE) {
            throw new IOException("Invalid furnace minecart fuel");
        }
        return ticks;
    }

    static void restore(int ticks, AbstractMinecart cart) {
        if (ticks == 0) return;
        if (!(cart instanceof FurnaceFuelAccessor furnace)) {
            throw new IllegalArgumentException("Stored fuel requires a furnace minecart");
        }
        furnace.cartVault$setFuel(ticks);
    }
}
