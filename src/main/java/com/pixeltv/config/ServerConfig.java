package com.pixeltv.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.pixeltv.PixelTv;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** config/pixeltv-server.json — read by the server (and the integrated server in singleplayer). */
public final class ServerConfig {
    public static final class ShelfDef {
        public String title;
        public String query;

        public ShelfDef() { }

        public ShelfDef(String title, String query) {
            this.title = title;
            this.query = query;
        }
    }

    /** Optional YouTube Data API v3 key. Empty = use YouTube's public web search endpoint. */
    public String youtubeApiKey = "";
    public String region = "US";
    public String language = "en";
    /** Sent to YouTube's web endpoint; bump it if searches start failing. */
    public String innertubeClientVersion = "2.20251201.01.00";
    /** Players further than this many blocks from a TV can't press its buttons. */
    public double maxControlDistance = 32;
    /** Rows shown on the YouTube app's Home page. Each row is a search. */
    public List<ShelfDef> homeShelves = new ArrayList<>(List.of(
            new ShelfDef("Music", "music video"),
            new ShelfDef("Minecraft", "minecraft"),
            new ShelfDef("Pokémon", "pokemon"),
            new ShelfDef("Gaming", "gaming highlights"),
            new ShelfDef("Chill & Lo-fi", "lofi hip hop"),
            new ShelfDef("Nature", "nature 4k relaxing")
    ));
    /** Minutes a search result is reused before asking YouTube again. */
    public int cacheMinutes = 20;
    /**
     * Dedicated servers: download new JudeTV releases from GitHub and put them in the mods folder
     * by themselves (they load the next time the server restarts).
     */
    public boolean autoUpdate = true;
    /** The GitHub repository JudeTV releases come from (owner/name). */
    public String updateRepo = com.pixeltv.update.Updates.DEFAULT_REPO;
    /**
     * Players whose JudeTV is older than this can't join (they're told how to update). Empty = no
     * check. 1.10.1 is the first version that can tell the server which version it is.
     */
    public String minClientVersion = "1.10.1";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static ServerConfig instance;

    public static ServerConfig get() {
        if (instance == null) load();
        return instance;
    }

    public static void load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("pixeltv-server.json");
        ServerConfig cfg = null;
        if (Files.exists(path)) {
            try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                cfg = GSON.fromJson(r, ServerConfig.class);
            } catch (Exception e) {
                PixelTv.LOGGER.error("Could not read {}, using defaults", path, e);
            }
        }
        if (cfg == null) cfg = new ServerConfig();
        if (cfg.homeShelves == null) cfg.homeShelves = new ArrayList<>();
        instance = cfg;
        try (Writer w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(cfg, w);
        } catch (Exception e) {
            PixelTv.LOGGER.warn("Could not write {}", path, e);
        }
    }
}
