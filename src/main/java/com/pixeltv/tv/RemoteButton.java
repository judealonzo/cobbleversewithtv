package com.pixeltv.tv;

/** Every button on the TV remote. Sent to the server as its ordinal. */
public enum RemoteButton {
    UP, DOWN, LEFT, RIGHT, OK, BACK, HOME,
    PLAY_PAUSE, REWIND, FAST_FORWARD,
    VOL_UP, VOL_DOWN, MUTE,
    POWER,
    // added in JudeTV OS 0.2 (kept at the end so older ordinals don't change)
    CAPTIONS, HIDE_UI;

    private static final RemoteButton[] VALUES = values();

    public static RemoteButton byId(int id) {
        return id >= 0 && id < VALUES.length ? VALUES[id] : null;
    }

    public boolean isNavigation() {
        return this == UP || this == DOWN || this == LEFT || this == RIGHT;
    }
}
