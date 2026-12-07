package com.pixeltv.client.mcef;

import com.pixeltv.PixelTv;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The scripts JudeTV runs inside websites ({@code assets/pixeltv/web/kit/*.js}). Read through
 * {@link LocalWebScheme#read}, so a resource pack or a just-downloaded release ({@link WebFiles})
 * can replace them without a restart.
 */
final class Kit {
    private static final ConcurrentHashMap<String, String> CACHE = new ConcurrentHashMap<>();
    private static volatile int cachedFor = -1;

    private Kit() { }

    static String remote() {
        return get("remote.js");
    }

    static String video() {
        return get("video.js");
    }

    static String clean() {
        return get("clean.js");
    }

    static String ytsync() {
        return get("ytsync.js");
    }

    /** Run in every frame the moment it starts loading: opens shadow roots, starts clean-up. */
    static String early() {
        return get("pre.js") + "\n;" + clean();
    }

    private static String get(String name) {
        int gen = WebFiles.generation();
        if (gen != cachedFor) {
            CACHE.clear();
            cachedFor = gen;
        }
        return CACHE.computeIfAbsent(name, n -> {
            byte[] b = LocalWebScheme.read("kit/" + n);
            if (b == null) {
                PixelTv.LOGGER.error("JudeTV: couldn't load web/kit/{}", n);
                return "";
            }
            return new String(b, StandardCharsets.UTF_8);
        });
    }
}
