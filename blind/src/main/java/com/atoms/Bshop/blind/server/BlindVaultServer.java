package com.atoms.Bshop.blind.server;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

public final class BlindVaultServer {
    private static int tickCounter = 0;

    private BlindVaultServer() {}

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            tickCounter = 0;
            BlindVaultEngine.onServerStarted(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(BlindVaultEngine::onServerStopping);
        ServerTickEvents.END_SERVER_TICK.register(BlindVaultServer::onServerTick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (handler.player != null) {
                BlindVaultEngine.syncPlayer(handler.player);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (handler.player != null) {
                BlindVaultEngine.onLogout(handler.player);
            }
        });
    }

    private static void onServerTick(MinecraftServer server) {
        BlindVaultEngine.onServerTick(server);
        if (++tickCounter >= 20) {
            tickCounter = 0;
            BlindVaultEngine.tickServerSecond(server);
        }
    }
}
