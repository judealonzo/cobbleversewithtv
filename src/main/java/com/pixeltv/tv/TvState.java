package com.pixeltv.tv;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The complete state of one TV: settings, which screen is showing, where the cursor is,
 * loaded video lists, and the shared playback clock.
 * <p>
 * <b>The server owns this object.</b> Remote presses are sent to the server, applied by
 * {@link TvOs}, and the result is pushed to every nearby player through the vanilla block
 * entity update packet. Clients never change it themselves, which is what keeps every
 * player's screen identical.
 */
public final class TvState {
    public enum Screen { LAUNCHER, APP }
    public enum YtPage { BROWSE, SEARCH, PLAYER, SETTINGS }
    public enum YtView { HOME, HISTORY }

    public static final String[] THEMES = {"interface", "trainer", "midnight"};
    /** Home screen layouts: "claude" = side rail + app row; "jude" = big preview + app dock at the bottom. */
    public static final String[] LAYOUTS = {"claude", "jude"};
    public static final float MIN_TILT = -15f, MAX_TILT = 35f;
    public static final int MAX_HISTORY = 15;
    public static final int MAX_SHELVES = 8;

    public record Shelf(String title, String query, List<VideoEntry> items, String status) {
        NbtCompound toNbt() {
            NbtCompound n = new NbtCompound();
            n.putString("title", title);
            n.putString("query", query);
            n.putString("status", status);
            n.put("items", VideoEntry.listToNbt(items));
            return n;
        }

        static Shelf fromNbt(NbtCompound n) {
            return new Shelf(n.getString("title"), n.getString("query"),
                    VideoEntry.listFromNbt(n, "items"), n.getString("status"));
        }
    }

    public record HistoryEntry(VideoEntry video, double position) { }

    /** One remote press (or typed text) for a website app; every client replays these in order. */
    public record WebEvent(int seq, String kind, String data) { }

    public static final int MAX_WEB_EVENTS = 24, MAX_WEB_HISTORY = 30;

    /**
     * A small notification in the TV's top-right corner (os.js slides it in and out). The id keeps
     * it the same card on every screen while it's up; the kind picks its icon.
     */
    public record Toast(int id, String kind, String text, String sub, long untilMs) { }

    public static final long TOAST_MS = 3500;
    public static final int MAX_TOASTS = 3;

    // ---------------------------------------------------------------- settings (saved)
    public boolean powered = false;
    public String theme = THEMES[0];
    public String layout = LAYOUTS[0];
    public int volume = 60;
    public boolean muted = false;
    public float tilt = 8f;
    public boolean autoplay = true;
    public boolean locked = false;
    /**
     * With a shader pack on, draw the picture on top of the finished frame while someone watches
     * with the remote or zoomed in (keeps its real colours and frame rate). Off if it misbehaves.
     */
    public boolean cleanPicture = true;
    /** How dark the room gets in "Zoom to TV" (percent). */
    public int dim = 60;
    public boolean captions = false;
    public UUID owner = null;
    public String ownerName = "";

    // ---------------------------------------------------------------- navigation
    public long poweredAtMs = 0;
    public Screen screen = Screen.LAUNCHER;
    public boolean railFocused = false;
    public int railIndex = 0;          // 0 = Home tab, 1 = Settings tab
    public int homeRow = 0;            // 0 = app row, 1 = continue watching
    public int appIndex = 0;
    public int historyIndex = 0;
    public int settingsIndex = 0;
    /** True while a settings row is being changed (OK enters / leaves this mode). */
    public boolean settingsEditing = false;
    public String appId = "";
    public long appOpenedAtMs = 0;

    // YouTube app
    public YtPage ytPage = YtPage.BROWSE;
    public YtView ytView = YtView.HOME;
    public boolean ytRailFocused = false;
    public int ytRailIndex = 1;        // 0 = Search, 1 = Home, 2 = History, 3 = Settings
    public int ytSettingsIndex = 0;
    public int shelfIndex = 0;
    public int[] shelfItem = new int[MAX_SHELVES];

    // search
    public String searchText = "";
    public boolean searchInResults = false;
    public int keyIndex = 0;
    public int resultIndex = 0;
    public String searchStatus = "idle";    // idle | loading | done | error
    public String searchedQuery = "";
    public String searchContinuation = "";

    // player
    public VideoEntry video = null;
    public boolean playing = false;
    public long anchorServerMs = 0;
    public double anchorPos = 0;
    public int queueIndex = -1;
    public YtPage returnPage = YtPage.BROWSE;
    public int playerRow = 0;          // 0 = transport controls, 1 = up next
    public int controlIndex = 2;       // restart, -10, play/pause, +10, next
    public int upNextIndex = 0;
    public long overlayUntilMs = 0;
    /** When the volume (or mute) last changed: the TV shows its volume bar for a moment after. */
    public long volumeShownAtMs = 0;
    /** Set by the remote's "hide" button: keeps the player bar hidden (even while paused). */
    public boolean overlayHidden = false;

    /** Weather app data, refreshed by the server while the app is open. */
    public WeatherInfo weather = null;

    // ---------------------------------------------------------------- content (big lists)
    public List<Shelf> shelves = new ArrayList<>();
    public List<VideoEntry> results = new ArrayList<>();
    public List<HistoryEntry> history = new ArrayList<>();
    public List<VideoEntry> queue = new ArrayList<>();

    // ---------------------------------------------------------------- website apps
    /** The page everyone should be on (reported by the leader's browser, or set by the OS). */
    public String webUrl = "";
    /** Bumped when the OS itself sends everyone to webUrl (opening the app, Back). */
    public int webUrlSeq = 0;
    /** Pages visited, for the remote's Back button. */
    public List<String> webHistory = new ArrayList<>();
    /** Recent presses, replayed by every client in order. */
    public List<WebEvent> webEvents = new ArrayList<>();
    public int webEventSeq = 0;
    /**
     * The player whose browser reports what happened (new page, focus, video time). It's whoever
     * pressed a button last; if they leave, the next browser to speak up takes over.
     */
    public UUID webLeader = null;
    public String webLeaderName = "";
    /** Server time of the leader's last sign of life (not synced). */
    public long webLeaderSeenMs = 0;
    /** Where the leader's highlight is, and after which event. */
    public String webFocus = "";
    public int webFocusSeq = 0;
    /** Shared video clock for the website's player (key = the page it's on). */
    public String webVideoKey = "";
    public boolean webPlaying = false;
    public double webAnchorPos = 0;
    public long webAnchorMs = 0;

    // ---------------------------------------------------------------- misc
    public List<Toast> toasts = new ArrayList<>();
    public int toastSeq = 0;
    /** When someone last closed the notifications with the remote's hide button (they leave quickly). */
    public long toastsClearedAtMs = 0;
    /** Bumped on every change; clients use it to know when to repaint. */
    public int rev = 0;

    // ================================================================= playback clock

    /** Shared video position, in seconds, at the given server time. */
    public double positionAt(long serverMs) {
        if (video == null) return 0;
        double pos = anchorPos;
        if (playing && serverMs > anchorServerMs) pos += (serverMs - anchorServerMs) / 1000.0;
        if (video.durationSec() > 0) pos = Math.min(pos, video.durationSec());
        return Math.max(0, pos);
    }

    /** Where the website's video should be at the given server time. */
    public double webPositionAt(long serverMs) {
        double pos = webAnchorPos;
        if (webPlaying && serverMs > webAnchorMs) pos += (serverMs - webAnchorMs) / 1000.0;
        return Math.max(0, pos);
    }

    public void clearWebVideo() {
        webVideoKey = "";
        webPlaying = false;
        webAnchorPos = 0;
        webAnchorMs = 0;
    }

    /** Shows a notification under any that are already up; past three, the oldest one leaves. */
    public void toast(String kind, String text, String sub, long nowMs) {
        toasts.removeIf(t -> t.untilMs() <= nowMs);
        toasts.add(new Toast(++toastSeq, kind, text, sub == null ? "" : sub, nowMs + TOAST_MS));
        while (toasts.size() > MAX_TOASTS) toasts.remove(0);
    }

    /**
     * Like {@link #toast}, but if a notification of one of these kinds is still up it's updated in
     * place (same card, same spot, fresh timer) instead of stacking another one, e.g. captions
     * toggled on and off again.
     */
    public void replaceToast(Set<String> kinds, String kind, String text, String sub, long nowMs) {
        toasts.removeIf(t -> t.untilMs() <= nowMs);
        for (int i = 0; i < toasts.size(); i++) {
            Toast t = toasts.get(i);
            if (kinds.contains(t.kind())) {
                int keep = t.id();
                toasts.set(i, new Toast(keep, kind, text, sub == null ? "" : sub, nowMs + TOAST_MS));
                toasts.removeIf(o -> kinds.contains(o.kind()) && o.id() != keep);
                return;
            }
        }
        toast(kind, text, sub, nowMs);
    }

    public boolean toastsShowing(long nowMs) {
        for (Toast t : toasts) if (t.untilMs() > nowMs) return true;
        return false;
    }

    /** The remote's hide button: every notification closes at once, for everyone watching. */
    public void dismissToasts(long nowMs) {
        toasts.clear();
        toastsClearedAtMs = nowMs;
    }

    public String nextLayout(int dir) {
        int i = 0;
        for (int k = 0; k < LAYOUTS.length; k++) if (LAYOUTS[k].equals(layout)) i = k;
        return LAYOUTS[Math.floorMod(i + dir, LAYOUTS.length)];
    }

    public String nextTheme(int dir) {
        int i = 0;
        for (int k = 0; k < THEMES.length; k++) if (THEMES[k].equals(theme)) i = k;
        return THEMES[Math.floorMod(i + dir, THEMES.length)];
    }

    /** The list the YouTube browse page is showing right now. */
    public List<Shelf> visibleShelves() {
        if (ytView == YtView.HISTORY) {
            List<VideoEntry> items = new ArrayList<>();
            for (HistoryEntry h : history) items.add(h.video());
            return List.of(new Shelf("Watch history", "", items, "done"));
        }
        return shelves;
    }

    // ================================================================= NBT

    public void writeNbt(NbtCompound n, boolean includeContent) {
        n.putBoolean("powered", powered);
        n.putString("theme", theme);
        n.putString("layout", layout);
        n.putInt("volume", volume);
        n.putBoolean("muted", muted);
        n.putFloat("tilt", tilt);
        n.putBoolean("autoplay", autoplay);
        n.putBoolean("locked", locked);
        n.putBoolean("cleanPicture", cleanPicture);
        n.putInt("dim", dim);
        n.putBoolean("captions", captions);
        if (owner != null) n.putUuid("owner", owner);
        n.putString("ownerName", ownerName);

        n.putLong("poweredAt", poweredAtMs);
        n.putString("screen", screen.name());
        n.putBoolean("railFocused", railFocused);
        n.putInt("railIndex", railIndex);
        n.putInt("homeRow", homeRow);
        n.putInt("appIndex", appIndex);
        n.putInt("historyIndex", historyIndex);
        n.putInt("settingsIndex", settingsIndex);
        n.putBoolean("settingsEditing", settingsEditing);
        n.putString("appId", appId);
        n.putLong("appOpenedAt", appOpenedAtMs);

        n.putString("ytPage", ytPage.name());
        n.putString("ytView", ytView.name());
        n.putBoolean("ytRailFocused", ytRailFocused);
        n.putInt("ytRailIndex", ytRailIndex);
        n.putInt("ytSettingsIndex", ytSettingsIndex);
        n.putInt("shelfIndex", shelfIndex);
        n.putIntArray("shelfItem", shelfItem);

        n.putString("searchText", searchText);
        n.putBoolean("searchInResults", searchInResults);
        n.putInt("keyIndex", keyIndex);
        n.putInt("resultIndex", resultIndex);
        n.putString("searchStatus", searchStatus);
        n.putString("searchedQuery", searchedQuery);
        n.putString("searchCont", searchContinuation);

        if (video != null) n.put("video", video.toNbt());
        n.putBoolean("playing", playing);
        n.putLong("anchorMs", anchorServerMs);
        n.putDouble("anchorPos", anchorPos);
        n.putInt("queueIndex", queueIndex);
        n.putString("returnPage", returnPage.name());
        n.putInt("playerRow", playerRow);
        n.putInt("controlIndex", controlIndex);
        n.putInt("upNextIndex", upNextIndex);
        n.putLong("overlayUntil", overlayUntilMs);
        n.putBoolean("overlayHidden", overlayHidden);
        n.putLong("volumeAt", volumeShownAtMs);
        n.putString("webUrl", webUrl);
        n.putInt("webUrlSeq", webUrlSeq);
        n.putString("webHist", String.join("\n", webHistory));
        NbtList we = new NbtList();
        for (WebEvent e : webEvents) {
            NbtCompound ec = new NbtCompound();
            ec.putInt("s", e.seq());
            ec.putString("k", e.kind());
            ec.putString("d", e.data());
            we.add(ec);
        }
        n.put("webEvents", we);
        n.putInt("webEventSeq", webEventSeq);
        if (webLeader != null) n.putUuid("webLeader", webLeader);
        n.putString("webLeaderName", webLeaderName);
        n.putString("webFocus", webFocus);
        n.putInt("webFocusSeq", webFocusSeq);
        n.putString("webVideoKey", webVideoKey);
        n.putBoolean("webPlaying", webPlaying);
        n.putDouble("webAnchorPos", webAnchorPos);
        n.putLong("webAnchorMs", webAnchorMs);
        if (weather != null) n.put("weather", weather.toNbt());

        NbtList toastList = new NbtList();
        for (Toast t : toasts) {
            NbtCompound tc = new NbtCompound();
            tc.putInt("i", t.id());
            tc.putString("k", t.kind());
            tc.putString("t", t.text());
            if (!t.sub().isEmpty()) tc.putString("s", t.sub());
            tc.putLong("u", t.untilMs());
            toastList.add(tc);
        }
        n.put("toasts", toastList);
        n.putInt("toastSeq", toastSeq);
        n.putLong("toastsCleared", toastsClearedAtMs);
        n.putInt("rev", rev);

        if (includeContent) {
            NbtCompound c = new NbtCompound();
            NbtList sh = new NbtList();
            for (Shelf s : shelves) sh.add(s.toNbt());
            c.put("shelves", sh);
            c.put("results", VideoEntry.listToNbt(results));
            c.put("queue", VideoEntry.listToNbt(queue));
            NbtList hist = new NbtList();
            for (HistoryEntry h : history) {
                NbtCompound hc = h.video().toNbt();
                hc.putDouble("pos", h.position());
                hist.add(hc);
            }
            c.put("history", hist);
            n.put("content", c);
        }
    }

    public void readNbt(NbtCompound n) {
        powered = n.getBoolean("powered");
        theme = n.contains("theme") ? n.getString("theme") : THEMES[0];
        if (!java.util.Arrays.asList(THEMES).contains(theme)) theme = THEMES[0];
        layout = n.contains("layout") ? n.getString("layout") : LAYOUTS[0];
        volume = n.contains("volume") ? n.getInt("volume") : 60;
        muted = n.getBoolean("muted");
        tilt = n.contains("tilt") ? n.getFloat("tilt") : 8f;
        autoplay = !n.contains("autoplay") || n.getBoolean("autoplay");
        locked = n.getBoolean("locked");
        cleanPicture = !n.contains("cleanPicture") || n.getBoolean("cleanPicture");
        dim = n.contains("dim") ? n.getInt("dim") : 60;
        captions = n.getBoolean("captions");
        owner = n.containsUuid("owner") ? n.getUuid("owner") : null;
        ownerName = n.getString("ownerName");

        poweredAtMs = n.getLong("poweredAt");
        screen = parse(Screen.class, n.getString("screen"), Screen.LAUNCHER);
        railFocused = n.getBoolean("railFocused");
        railIndex = n.getInt("railIndex");
        homeRow = n.getInt("homeRow");
        appIndex = n.getInt("appIndex");
        historyIndex = n.getInt("historyIndex");
        settingsIndex = Math.max(0, Math.min(TvSetting.count() - 1, n.getInt("settingsIndex")));
        settingsEditing = n.getBoolean("settingsEditing");
        appId = n.getString("appId");
        appOpenedAtMs = n.getLong("appOpenedAt");

        ytPage = parse(YtPage.class, n.getString("ytPage"), YtPage.BROWSE);
        ytView = parse(YtView.class, n.getString("ytView"), YtView.HOME);
        ytRailFocused = n.getBoolean("ytRailFocused");
        ytRailIndex = n.contains("ytRailIndex") ? n.getInt("ytRailIndex") : 1;
        ytSettingsIndex = n.getInt("ytSettingsIndex");
        shelfIndex = n.getInt("shelfIndex");
        int[] si = n.getIntArray("shelfItem");
        shelfItem = new int[MAX_SHELVES];
        System.arraycopy(si, 0, shelfItem, 0, Math.min(si.length, MAX_SHELVES));

        searchText = n.getString("searchText");
        searchInResults = n.getBoolean("searchInResults");
        keyIndex = n.getInt("keyIndex");
        resultIndex = n.getInt("resultIndex");
        searchStatus = n.contains("searchStatus") ? n.getString("searchStatus") : "idle";
        searchedQuery = n.getString("searchedQuery");
        searchContinuation = n.getString("searchCont");

        video = n.contains("video", NbtElement.COMPOUND_TYPE) ? VideoEntry.fromNbt(n.getCompound("video")) : null;
        playing = n.getBoolean("playing");
        anchorServerMs = n.getLong("anchorMs");
        anchorPos = n.getDouble("anchorPos");
        queueIndex = n.contains("queueIndex") ? n.getInt("queueIndex") : -1;
        returnPage = parse(YtPage.class, n.getString("returnPage"), YtPage.BROWSE);
        playerRow = n.getInt("playerRow");
        controlIndex = n.contains("controlIndex") ? n.getInt("controlIndex") : 2;
        upNextIndex = n.getInt("upNextIndex");
        overlayUntilMs = n.getLong("overlayUntil");
        overlayHidden = n.getBoolean("overlayHidden");
        volumeShownAtMs = n.getLong("volumeAt");
        webUrl = n.getString("webUrl");
        webUrlSeq = n.getInt("webUrlSeq");
        String wh = n.getString("webHist");
        webHistory = wh.isEmpty() ? new ArrayList<>() : new ArrayList<>(List.of(wh.split("\n")));
        webEvents = new ArrayList<>();
        NbtList wel = n.getList("webEvents", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < wel.size(); i++) {
            NbtCompound ec = wel.getCompound(i);
            webEvents.add(new WebEvent(ec.getInt("s"), ec.getString("k"), ec.getString("d")));
        }
        webEventSeq = n.getInt("webEventSeq");
        webLeader = n.containsUuid("webLeader") ? n.getUuid("webLeader") : null;
        webLeaderName = n.getString("webLeaderName");
        webFocus = n.getString("webFocus");
        webFocusSeq = n.getInt("webFocusSeq");
        webVideoKey = n.getString("webVideoKey");
        webPlaying = n.getBoolean("webPlaying");
        webAnchorPos = n.getDouble("webAnchorPos");
        webAnchorMs = n.getLong("webAnchorMs");
        weather = n.contains("weather", NbtElement.COMPOUND_TYPE) ? WeatherInfo.fromNbt(n.getCompound("weather")) : null;

        toasts = new ArrayList<>();
        NbtList tl = n.getList("toasts", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < tl.size(); i++) {
            NbtCompound tc = tl.getCompound(i);
            toasts.add(new Toast(tc.getInt("i"), tc.getString("k"), tc.getString("t"), tc.getString("s"), tc.getLong("u")));
        }
        toastSeq = n.getInt("toastSeq");
        toastsClearedAtMs = n.getLong("toastsCleared");
        rev = n.getInt("rev");

        // Content is only included when it changed (or on full loads); otherwise keep what we have.
        if (n.contains("content", NbtElement.COMPOUND_TYPE)) {
            NbtCompound c = n.getCompound("content");
            shelves = new ArrayList<>();
            NbtList sh = c.getList("shelves", NbtElement.COMPOUND_TYPE);
            for (int i = 0; i < sh.size(); i++) shelves.add(Shelf.fromNbt(sh.getCompound(i)));
            results = VideoEntry.listFromNbt(c, "results");
            queue = VideoEntry.listFromNbt(c, "queue");
            history = new ArrayList<>();
            NbtList hist = c.getList("history", NbtElement.COMPOUND_TYPE);
            for (int i = 0; i < hist.size(); i++) {
                NbtCompound hc = hist.getCompound(i);
                history.add(new HistoryEntry(VideoEntry.fromNbt(hc), hc.getDouble("pos")));
            }
        }
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return fallback;
        }
    }

    // ================================================================= JSON for the TV page

    /**
     * Serialises the state for the in-game browser page. {@code serverNowMs} lets the page
     * line its clocks up with the server.
     */
    public JsonObject toJson(long serverNowMs) {
        JsonObject o = new JsonObject();
        o.addProperty("rev", rev);
        o.addProperty("serverNow", serverNowMs);
        o.addProperty("powered", powered);
        o.addProperty("poweredAt", poweredAtMs);
        o.addProperty("theme", theme);
        o.addProperty("layout", layout);
        o.addProperty("volume", volume);
        o.addProperty("muted", muted);
        o.addProperty("webLeaderName", webLeaderName);
        o.addProperty("volumeAt", volumeShownAtMs);
        o.addProperty("tilt", tilt);
        o.addProperty("autoplay", autoplay);
        o.addProperty("locked", locked);
        o.addProperty("cleanPicture", cleanPicture);
        o.addProperty("dim", dim);
        o.addProperty("ownerName", ownerName);
        o.addProperty("osName", TvSetting.OS_NAME);
        o.addProperty("osVersion", TvSetting.OS_VERSION);

        o.addProperty("screen", screen.name());
        o.addProperty("railFocused", railFocused);
        o.addProperty("railIndex", railIndex);
        o.addProperty("homeRow", homeRow);
        o.addProperty("appIndex", appIndex);
        o.addProperty("historyIndex", historyIndex);
        o.addProperty("settingsIndex", settingsIndex);
        o.addProperty("settingsEditing", settingsEditing);
        o.addProperty("appId", appId);
        o.addProperty("appOpenedAt", appOpenedAtMs);

        JsonArray apps = new JsonArray();
        for (TvApps.App a : TvApps.APPS) {
            JsonObject ao = new JsonObject();
            ao.addProperty("id", a.id());
            ao.addProperty("name", a.name());
            ao.addProperty("placeholder", a.placeholder());
            ao.addProperty("description", a.description());
            if (a.url() != null) ao.addProperty("url", a.url());
            apps.add(ao);
        }
        o.add("apps", apps);

        JsonArray settings = new JsonArray();
        for (TvSetting setting : TvSetting.values()) {
            JsonObject so = new JsonObject();
            so.addProperty("id", setting.name());
            so.addProperty("label", setting.label);
            so.addProperty("value", setting.valueText(this));
            so.addProperty("adjustable", setting.adjustable);
            settings.add(so);
        }
        o.add("settings", settings);

        JsonObject yt = new JsonObject();
        yt.addProperty("page", ytPage.name());
        yt.addProperty("view", ytView.name());
        yt.addProperty("railFocused", ytRailFocused);
        yt.addProperty("railIndex", ytRailIndex);
        yt.addProperty("settingsIndex", ytSettingsIndex);
        JsonArray ytSettings = new JsonArray();
        String[][] rows = {{"Autoplay next video", autoplay ? "On" : "Off"}, {"Captions", captions ? "On" : "Off"}};
        for (String[] r : rows) {
            JsonObject ro = new JsonObject();
            ro.addProperty("label", r[0]);
            ro.addProperty("value", r[1]);
            ytSettings.add(ro);
        }
        yt.add("settings", ytSettings);
        yt.addProperty("shelfIndex", shelfIndex);
        JsonArray si = new JsonArray();
        for (int v : shelfItem) si.add(v);
        yt.add("shelfItem", si);
        JsonArray shelfJson = new JsonArray();
        for (Shelf s : visibleShelves()) {
            JsonObject so = new JsonObject();
            so.addProperty("title", s.title());
            so.addProperty("status", s.status());
            JsonArray items = new JsonArray();
            for (VideoEntry v : s.items()) items.add(v.toJson());
            so.add("items", items);
            shelfJson.add(so);
        }
        yt.add("shelves", shelfJson);

        JsonObject search = new JsonObject();
        search.addProperty("text", searchText);
        search.addProperty("inResults", searchInResults);
        search.addProperty("keyIndex", keyIndex);
        search.addProperty("resultIndex", resultIndex);
        search.addProperty("status", searchStatus);
        search.addProperty("query", searchedQuery);
        search.add("keyboard", OnScreenKeyboard.layoutJson());
        search.addProperty("cols", OnScreenKeyboard.COLS);
        JsonArray res = new JsonArray();
        for (VideoEntry v : results) res.add(v.toJson());
        search.add("results", res);
        yt.add("search", search);

        JsonObject player = new JsonObject();
        if (video != null) player.add("video", video.toJson());
        player.addProperty("playing", playing);
        player.addProperty("anchorMs", anchorServerMs);
        player.addProperty("anchorPos", anchorPos);
        player.addProperty("position", positionAt(serverNowMs));
        player.addProperty("row", playerRow);
        player.addProperty("controlIndex", controlIndex);
        player.addProperty("upNextIndex", upNextIndex);
        player.addProperty("overlayUntil", overlayUntilMs);
        player.addProperty("overlayHidden", overlayHidden);
        player.addProperty("captions", captions);
        player.addProperty("queueIndex", queueIndex);
        JsonArray q = new JsonArray();
        for (VideoEntry v : queue) q.add(v.toJson());
        player.add("queue", q);
        yt.add("player", player);
        o.add("yt", yt);

        JsonArray hist = new JsonArray();
        for (HistoryEntry h : history) {
            JsonObject ho = h.video().toJson();
            ho.addProperty("resume", h.position());
            hist.add(ho);
        }
        o.add("history", hist);
        if (weather != null) o.add("weather", weather.toJson());

        JsonArray toastJson = new JsonArray();
        for (Toast t : toasts) {
            if (t.untilMs() < serverNowMs) continue;
            JsonObject tj = new JsonObject();
            tj.addProperty("id", t.id());
            tj.addProperty("kind", t.kind());
            tj.addProperty("text", t.text());
            tj.addProperty("sub", t.sub());
            tj.addProperty("until", t.untilMs());
            toastJson.add(tj);
        }
        o.add("toasts", toastJson);
        o.addProperty("toastsClearedAt", toastsClearedAtMs);
        return o;
    }
}
