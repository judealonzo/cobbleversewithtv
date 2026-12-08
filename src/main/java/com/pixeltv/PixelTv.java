package com.pixeltv;

import com.pixeltv.config.ServerConfig;
import com.pixeltv.net.ServerNet;
import com.pixeltv.registry.ModRegistry;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PixelTv implements ModInitializer {
    public static final String MOD_ID = "pixeltv";
    public static final Logger LOGGER = LoggerFactory.getLogger("JudeTV");

    /** Replaced by the client initializer; a no-op on dedicated servers. */
    public static ClientHooks clientHooks = new ClientHooks() { };

    public static Identifier id(String path) {
        return Identifier.of(MOD_ID, path);
    }

    @Override
    public void onInitialize() {
        ServerConfig.load();
        ModRegistry.init();
        ServerNet.register();
        com.pixeltv.net.VersionCheck.register();
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> ServerNet.forget(handler.player.getUuid()));
        try {
            com.pixeltv.update.ServerUpdater.init();
        } catch (Throwable t) {
            LOGGER.warn("JudeTV updater couldn't start", t);
        }
        LOGGER.info("JudeTV ready");
    }
}
