package io.github.cartvault.forge;

import io.github.cartvault.storage.CartStore;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.common.Mod;

@Mod("cart_vault")
public final class CartVault {
    public CartVault() {
        MinecraftForge.EVENT_BUS.addListener(CartVault::afterTick);
        MinecraftForge.EVENT_BUS.addListener(CartVault::serverStopped);
    }

    private static void afterTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            CartStore.expireIdleEntries();
        }
    }

    private static void serverStopped(ServerStoppedEvent event) {
        CartStore.closeServer(event.getServer());
    }
}
