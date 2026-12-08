package com.pixeltv.client;

import net.minecraft.util.Identifier;

/**
 * A live picture for one TV. The only implementation is the MCEF (Chromium) one in
 * {@code com.pixeltv.client.mcef}; this interface keeps everything else from loading MCEF
 * classes, so the game still starts (with a "please install MCEF" screen) when MCEF is missing.
 */
public interface TvScreen {
    /** True once the TV page has loaded and can take state updates. */
    boolean isReady();

    /** True once the page has drawn at least once, so its texture is safe to show. */
    boolean hasPicture();

    /** A texture id usable with DrawContext / RenderLayers. */
    Identifier texture();

    /** The raw OpenGL texture (0 until the first paint). */
    int glTextureId();

    int width();

    int height();

    /** Run JavaScript in the TV page. */
    void runPage(String js);

    /**
     * Keep the YouTube player on the shared timeline.
     *
     * @param target  seconds the video should be at right now (negative = live, don't seek)
     * @param playing whether it should be playing
     * @param volume  0..1
     * @param captions whether YouTube captions should be showing
     */
    void syncVideo(double target, boolean playing, double volume, boolean captions, String videoId);

    /**
     * Open the website app whose home page is {@code appUrl} (starting at
     * {@code currentUrl}), or close it ({@code appUrl} null). Idempotent.
     *
     * @param mouse  can be browsed with mouse and keyboard in fullscreen
     * @param remote the remote's arrows move a highlight around the site
     */
    void setWebApp(@org.jetbrains.annotations.Nullable String appUrl, String currentUrl, boolean mouse, boolean remote);

    @org.jetbrains.annotations.Nullable
    WebAppView webApp();

    /** Tell the TV OS page whether the website app has a picture yet (it shows a splash until then). */
    void setWebReady(boolean ready);

    /** Whether anyone (this player) can see the picture right now; hidden TVs skip copying frames. */
    default void setLive(boolean live) {
    }

    /** One line about the picture's health, for the log. */
    default String describe() {
        return "";
    }

    /** Goes up whenever the picture changes (-1 = unknown). */
    default long pictureVersion() {
        return -1;
    }

    /** Once a second: keep the page's clock in step (and check the page is still alive). */
    default void heartbeat(long serverNow) {
        runPage("window.pixeltv&&pixeltv.clock(" + serverNow + ")");
    }

    /**
     * Non-null when this picture has stopped working (Chromium's tab crashed, or the page stopped
     * answering) and should be thrown away and made again. Says why, for the log.
     */
    @org.jetbrains.annotations.Nullable
    default String brokenReason() {
        return null;
    }

    void close();
}
