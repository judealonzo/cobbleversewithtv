package com.pixeltv.tv;

import java.util.Locale;

/** Rows of the Settings tab, in display order. Press OK on a row to edit it, OK/Back again to finish. */
public enum TvSetting {
    THEME("Theme", true),
    LAYOUT("Layout", true),
    VOLUME("Volume", true),
    TILT("Screen tilt", true),
    DIM("Zoom dimming", true),
    CLEAN("Shader picture fix", true),
    LOCK("Who can use the remote", true),
    ABOUT("About", false);

    public static final String OS_NAME = "JudeTV OS";
    /** The mod's own version (from the jar; GitHub releases set it), e.g. "1.8" for 1.8.0. */
    public static final String OS_VERSION = detectVersion();

    private static String detectVersion() {
        // Reflection keeps this class free of Fabric so the OS logic can be tested on its own.
        try {
            Class<?> loaderClass = Class.forName("net.fabricmc.loader.api.FabricLoader");
            Class<?> containerClass = Class.forName("net.fabricmc.loader.api.ModContainer");
            Class<?> metaClass = Class.forName("net.fabricmc.loader.api.metadata.ModMetadata");
            Class<?> versionClass = Class.forName("net.fabricmc.loader.api.Version");
            Object loader = loaderClass.getMethod("getInstance").invoke(null);
            Object found = ((java.util.Optional<?>) loaderClass.getMethod("getModContainer", String.class).invoke(loader, "pixeltv")).orElse(null);
            if (found != null) {
                Object meta = containerClass.getMethod("getMetadata").invoke(found);
                Object version = metaClass.getMethod("getVersion").invoke(meta);
                String v = (String) versionClass.getMethod("getFriendlyString").invoke(version);
                return v.endsWith(".0") && v.chars().filter(c -> c == '.').count() == 2 ? v.substring(0, v.length() - 2) : v;
            }
        } catch (Throwable ignored) {
            // not running inside Minecraft (tests)
        }
        return "dev";
    }

    public final String label;
    public final boolean adjustable;

    TvSetting(String label, boolean adjustable) {
        this.label = label;
        this.adjustable = adjustable;
    }

    private static final TvSetting[] VALUES = values();

    public static TvSetting get(int index) {
        return VALUES[Math.max(0, Math.min(VALUES.length - 1, index))];
    }

    public static int count() {
        return VALUES.length;
    }

    public String valueText(TvState s) {
        return switch (this) {
            case THEME -> themeName(s.theme);
            case LAYOUT -> layoutName(s.layout);
            case VOLUME -> s.muted ? "Muted" : String.valueOf(s.volume);
            case TILT -> String.format(Locale.ROOT, "%.1f°", s.tilt);
            case DIM -> s.dim == 0 ? "Off" : s.dim + "%";
            case CLEAN -> s.cleanPicture ? "On" : "Off";
            case LOCK -> s.locked ? "Owner only" + (s.ownerName.isEmpty() ? "" : " (" + s.ownerName + ")") : "Everyone";
            case ABOUT -> OS_NAME + " " + OS_VERSION;
        };
    }

    public static String layoutName(String id) {
        return "jude".equals(id) ? "Jude's version" : "Claude's version";
    }

    public static String themeName(String id) {
        return switch (id) {
            case "interface" -> "Interface (Default)";
            case "trainer" -> "Trainer";
            case "midnight" -> "Midnight";
            default -> id;
        };
    }
}
