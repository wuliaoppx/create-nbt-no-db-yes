package io.github.cartvault.neoforge;

import io.github.cartvault.storage.CartStore;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod("cart_vault")
public final class CartVault {
    public CartVault() {
        NeoForge.EVENT_BUS.addListener(CartVault::afterTick);
        NeoForge.EVENT_BUS.addListener(CartVault::serverStopped);
    }

    private static void afterTick(ServerTickEvent.Post event) {
        CartStore.expireIdleEntries();
    }

    private static void serverStopped(ServerStoppedEvent event) {
        CartStore.closeServer(event.getServer());
    }
}
