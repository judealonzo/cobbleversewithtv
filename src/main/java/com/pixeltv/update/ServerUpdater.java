package com.pixeltv.update;

import com.pixeltv.PixelTv;
import com.pixeltv.config.ServerConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Dedicated servers update themselves: a new GitHub release is downloaded and put in place of the
 * old jar when the server stops, so the next restart runs it. Operators get a chat note.
 */
public final class ServerUpdater {
    private static volatile MinecraftServer server;
    private static volatile String readyVersion = "";

    private ServerUpdater() { }

    public static void init() {
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.SERVER) return; // clients: ClientUpdater
        if (FabricLoader.getInstance().isDevelopmentEnvironment()) return;
        Updates.resumePendingSwap();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> server = null);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> {
            String v = readyVersion;
            if (!v.isEmpty() && s.getPlayerManager().isOperator(handler.player.getGameProfile())) {
                tell(handler.player, v);
            }
        });
        if (!ServerConfig.get().autoUpdate) {
            PixelTv.LOGGER.info("JudeTV auto-update is off (autoUpdate in config/pixeltv-server.json)");
            return;
        }
        ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "JudeTV updates");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(ServerUpdater::check, 15, Updates.CHECK_EVERY_MS / 1000, TimeUnit.SECONDS);
    }

    private static void check() {
        try {
            Updates.Release r = Updates.fetchLatest(ServerConfig.get().updateRepo, Updates.installedVersion());
            if (r == null || r.version().equals(readyVersion)) return;
            Updates.install(r);
            readyVersion = r.version();
            PixelTv.LOGGER.info("JudeTV {} downloaded; it loads the next time the server restarts", r.version());
            MinecraftServer s = server;
            if (s != null) {
                s.execute(() -> {
                    for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) {
                        if (s.getPlayerManager().isOperator(p.getGameProfile())) tell(p, r.version());
                    }
                });
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            PixelTv.LOGGER.info("JudeTV: couldn't check for updates ({})", e.toString());
        }
    }

    private static void tell(ServerPlayerEntity p, String version) {
        p.sendMessage(Text.literal("[JudeTV] Version " + version + " is downloaded and loads the next time the server restarts.")
                .formatted(Formatting.GOLD), false);
    }
}
