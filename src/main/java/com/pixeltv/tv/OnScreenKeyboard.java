package com.pixeltv.tv;

import com.google.gson.JsonArray;

/**
 * The on-screen keyboard grid used by the YouTube search page. The server navigates it and
 * the layout is sent to the page with every state push, so the two can never disagree.
 */
public final class OnScreenKeyboard {
    public static final int COLS = 7;
    public static final String[] ROWS = {
            "abcdefg",
            "hijklmn",
            "opqrstu",
            "vwxyz-'",
            "1234567",
            "890.&?!",
    };
    /** Special keys on the last row. */
    public static final String[] SPECIAL = {"SPACE", "DEL", "CLEAR", "SEARCH"};
    public static final int SPECIAL_ROW = ROWS.length;
    public static final int KEY_COUNT = ROWS.length * COLS + SPECIAL.length;

    public static int rowOf(int index) {
        return index < ROWS.length * COLS ? index / COLS : SPECIAL_ROW;
    }

    public static int colOf(int index) {
        return index < ROWS.length * COLS ? index % COLS : index - ROWS.length * COLS;
    }

    /** Move within the grid; returns the new index or -1 when moving off the left/right edge. */
    public static int move(int index, RemoteButton dir) {
        int row = rowOf(index), col = colOf(index);
        switch (dir) {
            case LEFT -> {
                if (col == 0) return -1;
                return row == SPECIAL_ROW ? index - 1 : index - 1;
            }
            case RIGHT -> {
                int rowLen = row == SPECIAL_ROW ? SPECIAL.length : COLS;
                if (col >= rowLen - 1) return -2;
                return index + 1;
            }
            case UP -> {
                if (row == 0) return index;
                if (row == SPECIAL_ROW) {
                    int c = Math.min(COLS - 1, (col * COLS + COLS / 2) / SPECIAL.length);
                    return (SPECIAL_ROW - 1) * COLS + c;
                }
                return index - COLS;
            }
            case DOWN -> {
                if (row == SPECIAL_ROW) return index;
                if (row == SPECIAL_ROW - 1) {
                    int s = Math.min(SPECIAL.length - 1, col * SPECIAL.length / COLS);
                    return ROWS.length * COLS + s;
                }
                return index + COLS;
            }
            default -> {
                return index;
            }
        }
    }

    /** The character for a regular key, or null for a special key. */
    public static String charAt(int index) {
        if (index < 0 || index >= ROWS.length * COLS) return null;
        return String.valueOf(ROWS[index / COLS].charAt(index % COLS));
    }

    public static String specialAt(int index) {
        int s = index - ROWS.length * COLS;
        return s >= 0 && s < SPECIAL.length ? SPECIAL[s] : null;
    }

    public static JsonArray layoutJson() {
        JsonArray rows = new JsonArray();
        for (String r : ROWS) {
            JsonArray row = new JsonArray();
            for (char c : r.toCharArray()) row.add(String.valueOf(c));
            rows.add(row);
        }
        JsonArray special = new JsonArray();
        for (String s : SPECIAL) special.add(s);
        rows.add(special);
        return rows;
    }

    private OnScreenKeyboard() { }
}
