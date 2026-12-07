package com.pixeltv.youtube;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.pixeltv.tv.VideoEntry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns YouTube's web ("innertube") JSON into {@link VideoEntry} lists.
 * <p>
 * YouTube reshuffles this JSON often, so instead of walking a fixed path we search the whole
 * tree for the two card shapes it currently uses ({@code videoRenderer} and the newer
 * {@code lockupViewModel}). That keeps search working through most layout changes.
 */
public final class YouTubeParser {
    public record Page(List<VideoEntry> videos, String continuation) { }

    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern URL_ID = Pattern.compile(
            "(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/|embed/|live/|v/)|youtu\\.be/)([A-Za-z0-9_-]{11})");

    public static Page parseSearch(JsonElement root) {
        Map<String, VideoEntry> found = new LinkedHashMap<>();
        String[] continuation = {""};
        walk(root, found, continuation, false);
        return new Page(new ArrayList<>(found.values()), continuation[0]);
    }

    private static void walk(JsonElement el, Map<String, VideoEntry> out, String[] cont, boolean inShorts) {
        if (el == null || el.isJsonNull()) return;
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) walk(e, out, cont, inShorts);
            return;
        }
        if (!el.isJsonObject()) return;
        JsonObject o = el.getAsJsonObject();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            String key = e.getKey();
            JsonElement value = e.getValue();
            switch (key) {
                case "videoRenderer" -> {
                    if (!inShorts && value.isJsonObject()) add(out, fromVideoRenderer(value.getAsJsonObject()));
                }
                case "lockupViewModel" -> {
                    if (!inShorts && value.isJsonObject()) add(out, fromLockup(value.getAsJsonObject()));
                }
                case "continuationItemRenderer" -> {
                    String token = findString(value, "token");
                    if (!token.isEmpty()) cont[0] = token;
                }
                // Shorts shelves, ads and "people also search" carousels are skipped.
                case "reelShelfRenderer", "shortsLockupViewModel", "reelItemRenderer", "adSlotRenderer",
                     "promotedSparklesWebRenderer", "searchPyvRenderer", "horizontalCardListRenderer" -> { }
                default -> walk(value, out, cont, inShorts);
            }
        }
    }

    private static void add(Map<String, VideoEntry> out, VideoEntry v) {
        if (v != null && ID.matcher(v.id()).matches() && !v.title().isEmpty()) out.putIfAbsent(v.id(), v);
    }

    static VideoEntry fromVideoRenderer(JsonObject r) {
        String id = str(r, "videoId");
        String title = text(r.get("title"));
        String channel = text(r.get("ownerText"));
        if (channel.isEmpty()) channel = text(r.get("longBylineText"));
        if (channel.isEmpty()) channel = text(r.get("shortBylineText"));
        String length = text(r.get("lengthText"));
        String views = text(r.get("shortViewCountText"));
        if (views.isEmpty()) views = text(r.get("viewCountText"));
        String age = text(r.get("publishedTimeText"));
        boolean live = length.isEmpty() && (r.toString().contains("LIVE_NOW") || r.toString().contains("\"LIVE\""));
        return new VideoEntry(id, title, channel, VideoEntry.parseClock(length), views, age, live);
    }

    static VideoEntry fromLockup(JsonObject r) {
        String type = str(r, "contentType");
        if (!type.isEmpty() && !type.contains("VIDEO")) return null;
        String id = str(r, "contentId");
        JsonObject meta = obj(obj(r, "metadata"), "lockupMetadataViewModel");
        String title = text(obj(meta, "title"));
        if (title.isEmpty()) title = findString(meta.get("title"), "content");

        List<String> parts = new ArrayList<>();
        JsonArray rows = arr(obj(obj(meta, "metadata"), "contentMetadataViewModel"), "metadataRows");
        for (JsonElement row : rows) {
            for (JsonElement part : arr(row.isJsonObject() ? row.getAsJsonObject() : null, "metadataParts")) {
                String t = part.isJsonObject() ? findString(part.getAsJsonObject().get("text"), "content") : "";
                if (!t.isEmpty()) parts.add(t);
            }
        }
        String channel = parts.size() > 0 ? parts.get(0) : "";
        String views = parts.size() > 1 ? parts.get(1) : "";
        String age = parts.size() > 2 ? parts.get(2) : "";

        String badge = findBadge(r.get("contentImage"));
        boolean live = badge.equalsIgnoreCase("LIVE");
        int duration = live ? 0 : VideoEntry.parseClock(badge);
        return new VideoEntry(id, title, channel, duration, views, age, live);
    }

    /** Pulls a video ID out of a pasted YouTube link (or a bare 11-character ID). */
    public static String extractVideoId(String query) {
        if (query == null) return null;
        String q = query.strip();
        Matcher m = URL_ID.matcher(q);
        if (m.find()) return m.group(1);
        // A bare ID: only if it doesn't look like an ordinary word.
        if (ID.matcher(q).matches() && q.matches(".*[0-9_-].*") && !q.equals(q.toLowerCase())) return q;
        return null;
    }

    public static VideoEntry parsePlayerDetails(JsonObject root, String id) {
        JsonObject d = obj(root, "videoDetails");
        if (d.size() == 0) return null;
        int length = 0;
        try {
            length = Integer.parseInt(str(d, "lengthSeconds"));
        } catch (NumberFormatException ignored) { }
        boolean live = d.has("isLive") && d.get("isLive").getAsBoolean();
        String views = str(d, "viewCount");
        if (!views.isEmpty()) views = compactCount(views) + " views";
        return new VideoEntry(id, str(d, "title"), str(d, "author"), live ? 0 : length, views, "", live);
    }

    static String compactCount(String digits) {
        try {
            long n = Long.parseLong(digits);
            if (n >= 1_000_000_000L) return String.format(java.util.Locale.ROOT, "%.1fB", n / 1e9);
            if (n >= 1_000_000L) return String.format(java.util.Locale.ROOT, "%.1fM", n / 1e6);
            if (n >= 1_000L) return String.format(java.util.Locale.ROOT, "%.1fK", n / 1e3);
            return Long.toString(n);
        } catch (NumberFormatException e) {
            return digits;
        }
    }

    // ---------------------------------------------------------------- JSON helpers

    /** YouTube text is either {"simpleText": "..."} or {"runs": [{"text": "..."}, ...]}. */
    static String text(JsonElement el) {
        if (el == null || !el.isJsonObject()) return el != null && el.isJsonPrimitive() ? el.getAsString() : "";
        JsonObject o = el.getAsJsonObject();
        if (o.has("simpleText")) return o.get("simpleText").getAsString();
        if (o.has("content") && o.get("content").isJsonPrimitive()) return o.get("content").getAsString();
        StringBuilder sb = new StringBuilder();
        for (JsonElement run : arr(o, "runs")) {
            if (run.isJsonObject() && run.getAsJsonObject().has("text")) sb.append(run.getAsJsonObject().get("text").getAsString());
        }
        return sb.toString();
    }

    private static String findBadge(JsonElement el) {
        if (el == null) return "";
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) {
                String s = findBadge(e);
                if (!s.isEmpty()) return s;
            }
            return "";
        }
        if (!el.isJsonObject()) return "";
        JsonObject o = el.getAsJsonObject();
        if (o.has("thumbnailBadgeViewModel")) {
            return findString(o.get("thumbnailBadgeViewModel"), "text");
        }
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            String s = findBadge(e.getValue());
            if (!s.isEmpty()) return s;
        }
        return "";
    }

    /** First string value stored under {@code key} anywhere inside {@code el}. */
    static String findString(JsonElement el, String key) {
        if (el == null) return "";
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) {
                String s = findString(e, key);
                if (!s.isEmpty()) return s;
            }
            return "";
        }
        if (!el.isJsonObject()) return "";
        JsonObject o = el.getAsJsonObject();
        JsonElement direct = o.get(key);
        if (direct != null && direct.isJsonPrimitive()) return direct.getAsString();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            String s = findString(e.getValue(), key);
            if (!s.isEmpty()) return s;
        }
        return "";
    }

    static String str(JsonObject o, String key) {
        if (o == null) return "";
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    static JsonObject obj(JsonObject o, String key) {
        if (o == null) return new JsonObject();
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    static JsonArray arr(JsonObject o, String key) {
        if (o == null) return new JsonArray();
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    /** Decodes the few HTML entities the Data API puts in titles. */
    public static String unescapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&amp;", "&");
    }

    private YouTubeParser() { }
}
