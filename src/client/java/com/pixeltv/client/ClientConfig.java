package com.pixeltv.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.pixeltv.PixelTv;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** config/pixeltv-client.json — per-player preferences. */
public final class ClientConfig {
    /** Resolution the TV picture is rendered at. 1920x1080 is sharpest; 1280x720 is lighter on slower PCs. */
    public int screenWidth = 1920;
    public int screenHeight = 1080;
    /** Smooth the picture when viewed from a distance or at an angle (mipmaps + anisotropic filtering). */
    public boolean smoothFiltering = true;
    /** How many TVs may have a live picture at once (each is a small Chromium tab). */
    public int maxActiveTvs = 3;
    /** TVs further than this (blocks) are switched to a still picture and go silent. */
    public double activeRange = 48;
    /** Volume is full within this many blocks of the screen... */
    public double fullVolumeDistance = 5;
    /** ...and fades to silent at this distance. */
    public double silentDistance = 36;
    /** Your personal multiplier on top of the TV's volume (0-2). */
    public double volumeMultiplier = 1.0;
    /**
     * "My own volume" in the TV's right-click menu: when on, every TV plays at ownVolumeLevel for
     * you only, whatever the TV's shared volume is. Turning it off goes back to the TV's volume.
     */
    public boolean ownVolume = false;
    /** 0-100, used while ownVolume is on. */
    public int ownVolumeLevel = 50;
    /**
     * With a shader pack on, draw the TV picture again on top of the finished frame while you watch
     * with the remote open or zoomed in (keeps its real colours and frame rate). Off if it misbehaves.
     */
    public boolean shaderPictureFix = true;
    /** How dark everything around the TV gets in "Zoom to TV" (percent, 0 = off, up to 90). */
    public int zoomDim = 60;
    /** Rough share of the screen height the TV fills in "Zoom to TV" mode. */
    public double zoomScreenFill = 0.72;
    /** Show the remote on screen while watching. */
    public boolean showRemote = true;
    /** Allow a game controller to drive the remote. */
    public boolean gamepad = true;
    /**
     * Let the TVs' browser use the graphics card. Set to false if TV pictures crash, go black or
     * freeze (seen on some Linux setups and older GPUs); pages then draw on the CPU instead.
     * Takes effect after restarting Minecraft.
     */
    public boolean browserGpu = true;
    /** Look for new JudeTV releases on GitHub and offer to install them. */
    public boolean autoUpdate = true;
    /** Where JudeTV releases come from (GitHub owner/name). */
    public String updateRepo = com.pixeltv.update.Updates.DEFAULT_REPO;
    /** The JudeTV version that ran last time (to say "JudeTV updated" once after an update). */
    public String lastRunVersion = "";


    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static ClientConfig instance;

    public static ClientConfig get() {
        if (instance == null) load();
        return instance;
    }

    public static void load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("pixeltv-client.json");
        ClientConfig cfg = null;
        if (Files.exists(path)) {
            try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                cfg = GSON.fromJson(r, ClientConfig.class);
            } catch (Exception e) {
                PixelTv.LOGGER.error("Could not read {}", path, e);
            }
        }
        instance = cfg == null ? new ClientConfig() : cfg;
        save();
    }

    public static void save() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("pixeltv-client.json");
        try (Writer w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(instance, w);
        } catch (Exception e) {
            PixelTv.LOGGER.warn("Could not write {}", path, e);
        }
    }

    private ClientConfig() { }
}
