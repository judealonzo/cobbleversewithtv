package com.pixeltv.tv;

import com.google.gson.JsonObject;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

import java.util.ArrayList;
import java.util.List;

/**
 * One YouTube video as shown on a card. Everything here comes from the server's search,
 * so every client renders exactly the same list.
 *
 * @param durationSec 0 when unknown (or live)
 */
public record VideoEntry(String id, String title, String channel, int durationSec,
                         String views, String age, boolean live) {

    public static final int MAX_TITLE = 120;

    public VideoEntry {
        id = id == null ? "" : id;
        title = clip(title, MAX_TITLE);
        channel = clip(channel, 60);
        views = clip(views, 40);
        age = clip(age, 40);
    }

    public VideoEntry withDuration(int seconds) {
        return new VideoEntry(id, title, channel, seconds, views, age, live);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        s = s.strip();
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    public NbtCompound toNbt() {
        NbtCompound n = new NbtCompound();
        n.putString("id", id);
        n.putString("t", title);
        n.putString("c", channel);
        n.putInt("d", durationSec);
        n.putString("v", views);
        n.putString("a", age);
        n.putBoolean("l", live);
        return n;
    }

    public static VideoEntry fromNbt(NbtCompound n) {
        return new VideoEntry(n.getString("id"), n.getString("t"), n.getString("c"), n.getInt("d"),
                n.getString("v"), n.getString("a"), n.getBoolean("l"));
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("title", title);
        o.addProperty("channel", channel);
        o.addProperty("duration", durationSec);
        o.addProperty("views", views);
        o.addProperty("age", age);
        o.addProperty("live", live);
        return o;
    }

    public static NbtList listToNbt(List<VideoEntry> list) {
        NbtList out = new NbtList();
        for (VideoEntry v : list) out.add(v.toNbt());
        return out;
    }

    public static List<VideoEntry> listFromNbt(NbtCompound parent, String key) {
        List<VideoEntry> out = new ArrayList<>();
        NbtList l = parent.getList(key, NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < l.size(); i++) out.add(fromNbt(l.getCompound(i)));
        return out;
    }

    /** "1:02:03" / "4:05" -> seconds; 0 if unparseable. */
    public static int parseClock(String s) {
        if (s == null || s.isBlank()) return 0;
        String[] parts = s.strip().split(":");
        int total = 0;
        try {
            for (String p : parts) total = total * 60 + Integer.parseInt(p.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
        return total;
    }

    /** ISO-8601 duration as used by the YouTube Data API ("PT1H2M3S") -> seconds. */
    public static int parseIsoDuration(String s) {
        if (s == null || !s.startsWith("P")) return 0;
        int total = 0, num = 0;
        boolean inTime = false;
        for (char ch : s.substring(1).toCharArray()) {
            if (ch == 'T') { inTime = true; continue; }
            if (Character.isDigit(ch)) { num = num * 10 + (ch - '0'); continue; }
            switch (ch) {
                case 'D' -> total += num * 86400;
                case 'H' -> total += num * 3600;
                case 'M' -> total += inTime ? num * 60 : 0;
                case 'S' -> total += num;
                default -> { }
            }
            num = 0;
        }
        return total;
    }
}
