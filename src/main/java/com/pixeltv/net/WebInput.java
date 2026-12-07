package com.pixeltv.net;

/**
 * Kinds of mouse/keyboard input on a website app ({@link Payloads.WebInputC2S}).
 * Mouse positions (a, b) are in the page's CSS pixels: every TV lays the site out 1280 x 720.
 */
public final class WebInput {
    /** a, b = position. */
    public static final int MOVE = 0;
    /** a, b = position, c = mouse button (0 left, 1 right, 2 middle). */
    public static final int DOWN = 1, UP = 2;
    /** a, b = position, c = wheel amount (Minecraft's scroll units). */
    public static final int WHEEL = 3;
    /** a = GLFW key code, b = modifiers, c = scan code. */
    public static final int KEY_DOWN = 4, KEY_UP = 5;
    /** a = character, b = modifiers. */
    public static final int CHAR = 6;
    /** a, b = the page's scroll position (keeps everyone's scrolling lined up). */
    public static final int SCROLL = 7;
    /** a = -1 for back a page, +1 for forward (like a browser's back and forward buttons). */
    public static final int NAV = 8;
    public static final int MAX_KIND = 8;

    private WebInput() { }
}
