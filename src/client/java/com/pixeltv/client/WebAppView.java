package com.pixeltv.client;

import com.pixeltv.tv.TvState;
import net.minecraft.util.Identifier;

/**
 * A website app (like anime.nexus) open on one TV: a second Chromium tab that the TV shows instead
 * of the OS page once it has a picture. Like the rest of the TV, it only follows the server's
 * state: it replays everyone's remote
 * presses in order, and if this player is the "leader" it reports the resulting page, highlight
 * and video time back so the others can line up with it.
 */
public interface WebAppView {
    boolean hasPicture();

    Identifier texture();

    int glTextureId();

    int width();

    int height();

    /**
     * Follow the server's state. Called on every state update (with {@code ticks < 0}) and every
     * client tick.
     *
     * @param volume TV volume for this player (0..1, distance and sliders applied)
     * @param leader whether this player's browser is the one reporting for everyone
     */
    void update(TvState s, long serverNow, double volume, boolean leader, int ticks);

    /**
     * True while the site shows this player its "verify you are human" page (Cloudflare). Each
     * player has to pass it on their own TV; the TV then tells them how.
     */
    /** Why the site couldn't load on this player's TV (a network error), or null. */
    @org.jetbrains.annotations.Nullable
    default String loadError() {
        return null;
    }

    default long pictureVersion() {
        return -1;
    }

    default boolean needsVerification() {
        return false;
    }

    /** True while the highlighted thing on the page is a text box (so the keyboard types into it). */
    boolean inputFocused();

    /** True while it's a password box: typing then stays on this player's own TV. */
    boolean passwordFocused();

    /** Type into this player's own browser only (never sent to the server). */
    void typeLocally(String text);

    /** Backspace / Enter on this player's own browser only. */
    void keyLocally(boolean enter);

    /**
     * Your own mouse/keyboard on the site (fullscreen). Applied to your browser straight away and
     * relayed so everyone else's copy does the same. Mouse positions are in CSS pixels (1280 x 720).
     * See {@link com.pixeltv.net.WebInput} for the kinds.
     */
    void localInput(int kind, int a, int b, double c);

    /** Someone else's mouse/keyboard input, relayed by the server. Skipped if we're on another page. */
    void mirror(int kind, int a, int b, double c, String pageKey);

    void close();
}
