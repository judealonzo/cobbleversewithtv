package com.pixeltv.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The TV operating system. Runs <b>only on the server</b>: every remote press from every
 * player comes through {@link #press}, mutates the {@link TvState}, and the new state is
 * broadcast. Because there is a single copy of the logic and a single copy of the state,
 * players cannot drift apart.
 */
public final class TvOs {

    /** Things the OS asks of the block entity that owns it. */
    public interface Host {
        TvState state();

        /** Server wall clock in milliseconds. */
        long now();

        void requestShelves(boolean force);

        void requestSearch(String query, boolean append, boolean focusResults);

        /** Debounced "search as you type". */
        void scheduleSearch();

        void requestDetails(String videoId);

        void tiltChanged();

        /** Refresh the Weather app's snapshot of the world's weather right away. */
        void requestWeather();
    }

    /** Who pressed the button. {@code admin} = owner or server operator. */
    public record Actor(String name, UUID uuid, boolean admin) {
        public static final Actor SYSTEM = new Actor("TV", null, true);
    }

    public static final long START_DELAY_MS = 1200;   // everyone loads the video, then starts together
    public static final long RESUME_DELAY_MS = 350;
    public static final long SEEK_DELAY_MS = 450;
    public static final long OVERLAY_MS = 4500;
    public static final int RESULT_COLS = 3;
    public static final int CONTROL_COUNT = 6;          // restart, -10, play/pause, +10, next, captions
    public static final int YT_RAIL_COUNT = 4;          // search, home, history, settings
    public static final int YT_SETTINGS_COUNT = 2;      // autoplay, captions
    public static final float TILT_STEP = 2.5f;

    public static final int TEXT_SET = 0, TEXT_APPEND = 1, TEXT_BACKSPACE = 2, TEXT_SUBMIT = 3;
    /** Kinds of report a website app's browser sends back (see {@link #webReport}). */
    public static final int WEB_HEARTBEAT = 0, WEB_URL = 1, WEB_FOCUS = 2, WEB_VIDEO = 3;
    public static final int MAX_WEB_URL = 2048;
    /** The leader's browser must check in this often, or someone else takes over. */
    public static final long WEB_LEADER_TIMEOUT_MS = 15_000;
    public static final int MAX_SEARCH_LEN = 80;

    private final Host host;
    private final TvState s;
    private final long now;
    private final Actor who;
    /** True when a big list changed (search results, history, queue...). */
    private boolean content;
    private boolean changed;

    private TvOs(Host host, Actor who) {
        this.host = host;
        this.s = host.state();
        this.now = host.now();
        this.who = who;
    }

    public record Result(boolean changed, boolean content) { }

    // ================================================================= entry points

    public static Result press(Host host, RemoteButton button, Actor who) {
        TvOs os = new TvOs(host, who);
        os.changed = true;
        os.handle(button);
        return new Result(os.changed, os.content);
    }

    public static Result text(Host host, int op, String text, Actor who) {
        TvOs os = new TvOs(host, who);
        os.handleText(op, text);
        return new Result(os.changed, os.content);
    }

    /** The TV's volume for everyone, set directly (the slider in the right-click menu). */
    public static Result setVolume(Host host, int volume, Actor who) {
        TvOs os = new TvOs(host, who);
        int v = Math.max(0, Math.min(100, volume));
        if (v == os.s.volume && !os.s.muted) return new Result(false, false);
        os.setVolume(v);
        return new Result(true, false);
    }

    public static Result setTilt(Host host, float tilt, Actor who) {
        TvOs os = new TvOs(host, who);
        os.applyTilt(tilt);
        os.changed = true;
        return new Result(true, false);
    }

    /**
     * A player's YouTube player couldn't play the current video (usually because its owner
     * turned off embedding). Every player would hit the same wall, so skip it for everyone.
     */
    public static Result videoFailed(Host host, String videoId, String message) {
        TvOs os = new TvOs(host, Actor.SYSTEM);
        TvState s = os.s;
        if (s.video == null || !s.video.id().equals(videoId)) return new Result(false, false);
        // Ignore reports during the first moments (the player can flash errors while loading).
        if (os.now < s.anchorServerMs - TvOs.START_DELAY_MS + 1500) return new Result(false, false);
        String title = s.video.title();
        s.replaceToast(Set.of("error"), "error", "Can't play this video on the TV", title, os.now);
        os.recordHistoryPosition(0);
        s.history.removeIf(h -> h.video().id().equals(videoId));
        if (s.queueIndex + 1 < s.queue.size()) {
            TvState.YtPage ret = s.returnPage;
            os.play(s.queue.get(s.queueIndex + 1), s.queue, s.queueIndex + 1, 0);
            s.returnPage = ret;
        } else {
            s.video = null;
            s.playing = false;
            s.ytPage = s.returnPage == TvState.YtPage.PLAYER ? TvState.YtPage.BROWSE : s.returnPage;
            s.overlayUntilMs = 0;
        }
        return new Result(true, true);
    }

    /**
     * A report from the browser of the player leading a website app: the page it's on now, where
     * its highlight is, or what its video is doing. The server keeps these as the truth and the
     * other players' browsers follow them. Reports from anyone else are ignored, unless nobody
     * leads (then the first report claims it).
     */
    public static Result webReport(Host host, Actor who, int kind, String text, double num, boolean flag, long sampleMs) {
        TvOs os = new TvOs(host, who);
        TvState s = os.s;
        TvApps.App app = TvApps.byId(s.appId);
        if (!s.powered || s.screen != TvState.Screen.APP || app == null || !app.isWeb() || who.uuid() == null) {
            return new Result(false, false);
        }
        if (s.webLeader == null) {
            s.webLeader = who.uuid();
            s.webLeaderName = who.name();
            os.changed = true;
        } else if (!s.webLeader.equals(who.uuid())) {
            return new Result(false, false);
        }
        s.webLeaderSeenMs = os.now;
        String t = text == null ? "" : text;
        switch (kind) {
            case WEB_URL -> {
                if (t.length() > MAX_WEB_URL || !(t.startsWith("https://") || t.startsWith("http://")) || t.equals(s.webUrl)) break;
                int n = s.webHistory.size();
                if (n >= 2 && s.webHistory.get(n - 2).equals(t)) {
                    s.webHistory.remove(n - 1); // the site itself went back
                } else {
                    s.webHistory.add(t);
                    while (s.webHistory.size() > TvState.MAX_WEB_HISTORY) s.webHistory.remove(0);
                }
                s.webUrl = t;
                if (!t.equals(s.webVideoKey)) s.clearWebVideo();
                os.changed = true;
            }
            case WEB_FOCUS -> {
                int seq = (int) num;
                if (t.length() > 600 || (t.equals(s.webFocus) && seq == s.webFocusSeq)) break;
                s.webFocus = t;
                s.webFocusSeq = seq;
                os.changed = true;
            }
            case WEB_VIDEO -> {
                if (t.length() > MAX_WEB_URL || !Double.isFinite(num) || num < 0 || num > 7 * 24 * 3600) break;
                s.webVideoKey = t;
                s.webPlaying = flag;
                s.webAnchorPos = num;
                s.webAnchorMs = Math.max(os.now - 5000, Math.min(os.now, sampleMs));
                os.changed = true;
            }
            default -> { } // heartbeat
        }
        return new Result(os.changed, false);
    }

    /** True while a website app is open on this TV. */
    public static boolean webOpen(TvState s) {
        TvApps.App app = TvApps.byId(s.appId);
        return s.powered && s.screen == TvState.Screen.APP && app != null && app.isWeb();
    }

    /**
     * Someone used their own mouse/keyboard on the website (fullscreen). They become the leader:
     * their browser is the one everyone else's follows. The input itself is relayed by ServerNet.
     */
    public static Result webInput(Host host, Actor who) {
        TvOs os = new TvOs(host, who);
        TvState s = os.s;
        if (!webOpen(s) || who.uuid() == null) return new Result(false, false);
        s.webLeaderSeenMs = os.now;
        if (who.uuid().equals(s.webLeader)) return new Result(false, false);
        s.webLeader = who.uuid();
        s.webLeaderName = who.name();
        return new Result(true, false);
    }

    /** Called every second: hand leadership on if the leader's browser has gone quiet. */
    public static Result webLeaderCheck(Host host, boolean leaderStillHere) {
        TvOs os = new TvOs(host, Actor.SYSTEM);
        TvState s = os.s;
        TvApps.App app = TvApps.byId(s.appId);
        boolean webOpen = s.powered && s.screen == TvState.Screen.APP && app != null && app.isWeb();
        if (s.webLeader != null && (!webOpen || !leaderStillHere || os.now - s.webLeaderSeenMs > WEB_LEADER_TIMEOUT_MS)) {
            s.webLeader = null;
            s.webLeaderName = "";
            return new Result(true, false);
        }
        return new Result(false, false);
    }

    /** Called every server tick. */
    public static Result tick(Host host) {
        TvOs os = new TvOs(host, Actor.SYSTEM);
        TvState s = os.s;
        if (s.powered && s.video != null && s.playing && !s.video.live() && s.video.durationSec() > 0
                && s.positionAt(os.now) >= s.video.durationSec() - 0.05 && os.now > s.anchorServerMs) {
            os.videoEnded();
            os.changed = true;
        }
        return new Result(os.changed, os.content);
    }

    // ================================================================= buttons

    private void handle(RemoteButton b) {
        if (b == RemoteButton.POWER) {
            if (s.powered) powerOff();
            else powerOn();
            return;
        }
        if (!s.powered) {
            // Any of these wakes the TV, like a real one.
            if (b == RemoteButton.OK || b == RemoteButton.HOME) powerOn();
            else changed = false;
            return;
        }
        if (b == RemoteButton.HIDE_UI && s.toastsShowing(now)) {
            // The hide button closes the notifications straight away (for everyone). If the
            // player bar is up too, that goes as well; it never brings the bar back here.
            s.dismissToasts(now);
            if (inPlayer() && playerBarShowing()) {
                s.overlayHidden = true;
                s.overlayUntilMs = 0;
            }
            return;
        }
        switch (b) {
            case VOL_UP -> { setVolume(s.volume + 5); return; }
            case VOL_DOWN -> { setVolume(s.volume - 5); return; }
            case MUTE -> {
                s.muted = !s.muted;
                s.volumeShownAtMs = now;
                return;
            }
            case HOME -> { goHome(); return; }
            case CAPTIONS -> {
                if (inWebApp()) {
                    changed = false;
                    return;
                }
                if (!(s.screen == TvState.Screen.APP && s.ytPage == TvState.YtPage.PLAYER)) {
                    toggleCaptions();
                    return;
                }
            }
            default -> { }
        }

        if (s.screen == TvState.Screen.LAUNCHER) launcher(b);
        else app(b);
    }

    private void powerOn() {
        s.powered = true;
        s.poweredAtMs = now;
        s.screen = TvState.Screen.LAUNCHER;
        s.railFocused = false;
        s.railIndex = 0;
        s.homeRow = 0;
        s.toast("power", who.name() + " turned the TV on", "", now);
    }

    private void powerOff() {
        if (s.video != null) stopVideo();
        s.powered = false;
        s.screen = TvState.Screen.LAUNCHER;
    }

    private void setVolume(int v) {
        s.volume = Math.max(0, Math.min(100, v));
        s.muted = false;
        s.volumeShownAtMs = now; // the TV slides its volume bar down (see os.js)
    }

    private static final Set<String> LOCK_TOASTS = Set.of("lock", "unlock", "denied");
    private static final Set<String> PLAYBACK_TOASTS = Set.of("pause", "resume");

    private void replaceToast(Set<String> kinds, String kind, String text) {
        s.replaceToast(kinds, kind, text, "", now);
    }

    private void goHome() {
        if (s.video != null) stopVideo();
        if (inWebApp()) {
            s.webEvents = new ArrayList<>();
            s.clearWebVideo();
        }
        s.screen = TvState.Screen.LAUNCHER;
        s.railFocused = false;
        s.railIndex = 0;
        s.homeRow = 0;
    }

    // ================================================================= launcher (home + settings)

    private void launcher(RemoteButton b) {
        if (s.railFocused) {
            s.settingsEditing = false;
            switch (b) {
                case UP -> s.railIndex = Math.max(0, s.railIndex - 1);
                case DOWN -> s.railIndex = Math.min(1, s.railIndex + 1);
                case RIGHT, OK -> s.railFocused = false;
                case BACK -> s.railIndex = 0;
                default -> changed = false;
            }
            return;
        }
        if (s.railIndex == 0) homeTab(b);
        else settingsTab(b);
    }

    /** Whether the home screen shows YouTube's "Continue watching" row (YouTube picked in the dock, with history). */
    public static boolean showsContinueWatching(TvState s) {
        TvApps.App app = TvApps.get(s.appIndex);
        return app.id().equals(TvApps.YOUTUBE) && !s.history.isEmpty();
    }

    /**
     * Home: the app dock along the bottom. With YouTube picked (and something watched), its
     * "Continue watching" videos fill the area above the dock; Up goes into them.
     */
    private void homeTab(RemoteButton b) {
        int apps = TvApps.APPS.size();
        if (s.homeRow == 1 && !showsContinueWatching(s)) s.homeRow = 0;
        if (s.homeRow == 0) {
            switch (b) {
                case LEFT -> {
                    if (s.appIndex > 0) s.appIndex--;
                    else s.railFocused = true;
                }
                case RIGHT -> s.appIndex = Math.min(apps - 1, s.appIndex + 1);
                case UP -> {
                    if (showsContinueWatching(s)) {
                        s.homeRow = 1;
                        s.historyIndex = clamp(s.historyIndex, s.history.size());
                    } else {
                        changed = false;
                    }
                }
                case OK -> openApp(s.appIndex);
                case BACK -> s.railFocused = true;
                default -> changed = false;
            }
        } else {
            switch (b) {
                case LEFT -> {
                    if (s.historyIndex > 0) s.historyIndex--;
                    else s.railFocused = true;
                }
                case RIGHT -> s.historyIndex = Math.min(s.history.size() - 1, s.historyIndex + 1);
                case DOWN, BACK -> s.homeRow = 0;
                case OK -> {
                    TvState.HistoryEntry h = s.history.get(clamp(s.historyIndex, s.history.size()));
                    openApp(TvApps.APPS.indexOf(TvApps.byId(TvApps.YOUTUBE)));
                    List<VideoEntry> list = new ArrayList<>();
                    for (TvState.HistoryEntry e : s.history) list.add(e.video());
                    play(h.video(), list, s.history.indexOf(h), h.position());
                    s.returnPage = TvState.YtPage.BROWSE;
                }
                default -> changed = false;
            }
        }
    }

    /**
     * Settings: Up/Down choose a row, OK starts editing it, Left/Right change the value while
     * editing, and OK or Back finishes. Left (when not editing) goes back to the side menu, so
     * wandering into Settings by accident never changes anything.
     */
    private void settingsTab(RemoteButton b) {
        TvSetting setting = TvSetting.get(s.settingsIndex);
        if (s.settingsEditing) {
            switch (b) {
                case LEFT -> adjust(setting, -1);
                case RIGHT -> adjust(setting, 1);
                case OK, BACK -> s.settingsEditing = false;
                case UP -> {
                    s.settingsEditing = false;
                    s.settingsIndex = Math.max(0, s.settingsIndex - 1);
                }
                case DOWN -> {
                    s.settingsEditing = false;
                    s.settingsIndex = Math.min(TvSetting.count() - 1, s.settingsIndex + 1);
                }
                default -> changed = false;
            }
            return;
        }
        switch (b) {
            case UP -> s.settingsIndex = Math.max(0, s.settingsIndex - 1);
            case DOWN -> s.settingsIndex = Math.min(TvSetting.count() - 1, s.settingsIndex + 1);
            case OK -> {
                if (setting.adjustable) s.settingsEditing = true;
                else changed = false;
            }
            case LEFT, BACK -> s.railFocused = true;
            default -> changed = false;
        }
    }

    private void adjust(TvSetting setting, int dir) {
        switch (setting) {
            case THEME -> {
                s.theme = s.nextTheme(dir);
            }
            case TILT -> applyTilt(s.tilt + dir * TILT_STEP);
            case CLEAN -> s.cleanPicture = !s.cleanPicture;
            case LOCK -> {
                if (who.admin()) {
                    s.locked = !s.locked;
                    if (s.locked) replaceToast(LOCK_TOASTS, "lock", "Remote locked to " + s.ownerName);
                    else replaceToast(LOCK_TOASTS, "unlock", "Remote unlocked for everyone");
                } else {
                    replaceToast(LOCK_TOASTS, "denied", "Only " + (s.ownerName.isEmpty() ? "the owner" : s.ownerName) + " can change this");
                }
            }
            default -> changed = false;
        }
    }

    private void applyTilt(float tilt) {
        float t = Math.max(TvState.MIN_TILT, Math.min(TvState.MAX_TILT, tilt));
        s.tilt = Math.round(t * 10f) / 10f;
        host.tiltChanged();
    }

    private void openApp(int index) {
        TvApps.App app = TvApps.get(index);
        s.appIndex = index;
        s.screen = TvState.Screen.APP;
        s.appId = app.id();
        s.appOpenedAtMs = now;
        if (app.id().equals(TvApps.YOUTUBE)) {
            s.ytPage = TvState.YtPage.BROWSE;
            s.ytView = TvState.YtView.HOME;
            s.ytRailFocused = false;
            s.ytRailIndex = 1;
            s.shelfIndex = Math.min(s.shelfIndex, Math.max(0, s.shelves.size() - 1));
            host.requestShelves(false);
        } else if (app.id().equals(TvApps.WEATHER)) {
            host.requestWeather();
        } else if (app.isWeb()) {
            s.webUrl = app.url();
            s.webUrlSeq++;
            s.webHistory = new ArrayList<>(List.of(app.url()));
            s.webEvents = new ArrayList<>();
            s.webFocus = "";
            s.webFocusSeq = 0;
            s.clearWebVideo();
            becomeWebLeader();
        }
    }

    private boolean inWebApp() {
        TvApps.App app = TvApps.byId(s.appId);
        return s.powered && s.screen == TvState.Screen.APP && app != null && app.isWeb();
    }

    private void becomeWebLeader() {
        if (who.uuid() == null) return;
        s.webLeader = who.uuid();
        s.webLeaderName = who.name();
        s.webLeaderSeenMs = now;
    }

    private void addWebEvent(String kind, String data) {
        s.webEvents.add(new TvState.WebEvent(++s.webEventSeq, kind, data));
        while (s.webEvents.size() > TvState.MAX_WEB_EVENTS) s.webEvents.remove(0);
    }

    /**
     * A website app (like AniHost). The server can't see the page, so presses are recorded
     * as events that every player's browser replays the same way; the leader's browser then
     * reports the resulting page / highlight / video time so everyone stays together.
     */
    private void web(RemoteButton b) {
        TvApps.App app = TvApps.byId(s.appId);
        if (app != null && app.mouseOnly()) {
            // Browsed with the mouse and keyboard in fullscreen; the remote only does TV things
            // (Home, power, volume), which are handled before we get here.
            changed = false;
            return;
        }
        becomeWebLeader();
        switch (b) {
            case BACK -> {
                int n = s.webHistory.size();
                if (n > 1) {
                    s.webHistory.remove(n - 1);
                    s.webUrl = s.webHistory.get(n - 2);
                    s.webUrlSeq++;
                    s.webFocus = "";
                    s.clearWebVideo();
                } else {
                    exitApp();
                }
            }
            case UP, DOWN, LEFT, RIGHT, OK, PLAY_PAUSE, REWIND, FAST_FORWARD -> addWebEvent("key", b.name());
            default -> changed = false;
        }
    }

    private void exitApp() {
        if (inWebApp()) {
            s.webEvents = new ArrayList<>();
            s.clearWebVideo();
        }
        s.screen = TvState.Screen.LAUNCHER;
        s.railFocused = false;
        s.railIndex = 0;
        s.homeRow = 0;
    }

    // ================================================================= apps

    private void app(RemoteButton b) {
        TvApps.App app = TvApps.byId(s.appId);
        if (app != null && app.isWeb()) {
            web(b);
            return;
        }
        if (app != null && app.id().equals(TvApps.WEATHER)) {
            if (b == RemoteButton.BACK) exitApp();
            else if (b == RemoteButton.OK) host.requestWeather();
            else changed = false;
            return;
        }
        if (app == null || app.placeholder()) {
            // Placeholder apps only know how to go back.
            if (b == RemoteButton.BACK) exitApp();
            else changed = false;
            return;
        }
        if (s.ytPage == TvState.YtPage.PLAYER) {
            player(b);
            return;
        }
        if (s.ytRailFocused) {
            ytRail(b);
            return;
        }
        if (s.ytPage == TvState.YtPage.SEARCH) search(b);
        else if (s.ytPage == TvState.YtPage.SETTINGS) ytSettings(b);
        else browse(b);
    }

    private void ytRail(RemoteButton b) {
        switch (b) {
            case UP -> s.ytRailIndex = Math.max(0, s.ytRailIndex - 1);
            case DOWN -> s.ytRailIndex = Math.min(YT_RAIL_COUNT - 1, s.ytRailIndex + 1);
            case RIGHT, OK -> {
                s.ytRailFocused = false;
                switch (s.ytRailIndex) {
                    case 0 -> {
                        s.ytPage = TvState.YtPage.SEARCH;
                        s.searchInResults = false;
                    }
                    case 1 -> {
                        if (s.ytView != TvState.YtView.HOME || s.ytPage != TvState.YtPage.BROWSE) resetShelfFocus();
                        s.ytPage = TvState.YtPage.BROWSE;
                        s.ytView = TvState.YtView.HOME;
                        host.requestShelves(false);
                    }
                    case 2 -> {
                        if (s.ytView != TvState.YtView.HISTORY || s.ytPage != TvState.YtPage.BROWSE) resetShelfFocus();
                        s.ytPage = TvState.YtPage.BROWSE;
                        s.ytView = TvState.YtView.HISTORY;
                    }
                    default -> s.ytPage = TvState.YtPage.SETTINGS;
                }
            }
            case BACK -> exitApp();
            default -> changed = false;
        }
    }

    private void resetShelfFocus() {
        s.shelfIndex = 0;
        s.shelfItem = new int[TvState.MAX_SHELVES];
    }

    private void focusRail(int index) {
        s.ytRailFocused = true;
        s.ytRailIndex = index;
    }

    /** YouTube's own settings page: Up/Down to choose, OK (or Right) to toggle. */
    private void ytSettings(RemoteButton b) {
        switch (b) {
            case UP -> s.ytSettingsIndex = Math.max(0, s.ytSettingsIndex - 1);
            case DOWN -> s.ytSettingsIndex = Math.min(YT_SETTINGS_COUNT - 1, s.ytSettingsIndex + 1);
            case OK, RIGHT -> toggleYtSetting();
            case LEFT, BACK -> focusRail(3);
            default -> changed = false;
        }
    }

    private void toggleYtSetting() {
        if (s.ytSettingsIndex == 0) {
            s.autoplay = !s.autoplay;
            replaceToast(Set.of("autoplay"), "autoplay", "Autoplay " + (s.autoplay ? "on" : "off"));
        } else {
            toggleCaptions();
        }
    }

    private void toggleCaptions() {
        s.captions = !s.captions;
        replaceToast(Set.of("cc"), "cc", "Captions " + (s.captions ? "on" : "off"));
    }

    private void browse(RemoteButton b) {
        List<TvState.Shelf> shelves = s.visibleShelves();
        int railIdx = s.ytView == TvState.YtView.HISTORY ? 2 : 1;
        if (shelves.isEmpty()) {
            if (b == RemoteButton.LEFT || b == RemoteButton.BACK) focusRail(railIdx);
            else changed = false;
            return;
        }
        s.shelfIndex = clamp(s.shelfIndex, shelves.size());
        TvState.Shelf shelf = shelves.get(s.shelfIndex);
        int slot = Math.min(s.shelfIndex, TvState.MAX_SHELVES - 1);
        int idx = s.shelfItem[slot];
        switch (b) {
            case UP -> s.shelfIndex = Math.max(0, s.shelfIndex - 1);
            case DOWN -> s.shelfIndex = Math.min(shelves.size() - 1, s.shelfIndex + 1);
            case LEFT -> {
                if (idx > 0) s.shelfItem[slot] = idx - 1;
                else focusRail(railIdx);
            }
            case RIGHT -> {
                if (idx < shelf.items().size() - 1) s.shelfItem[slot] = idx + 1;
            }
            case OK -> {
                if (!shelf.items().isEmpty()) {
                    int i = clamp(idx, shelf.items().size());
                    double start = 0;
                    if (s.ytView == TvState.YtView.HISTORY && i < s.history.size()) start = s.history.get(i).position();
                    play(shelf.items().get(i), shelf.items(), i, start);
                    s.returnPage = TvState.YtPage.BROWSE;
                }
            }
            case BACK -> focusRail(railIdx);
            default -> changed = false;
        }
    }

    private void search(RemoteButton b) {
        if (!s.searchInResults) {
            switch (b) {
                case UP, DOWN, LEFT, RIGHT -> {
                    int r = OnScreenKeyboard.move(s.keyIndex, b);
                    if (r == -1) focusRail(0);
                    else if (r == -2) {
                        if (!s.results.isEmpty()) {
                            s.searchInResults = true;
                            s.resultIndex = clamp(s.resultIndex, s.results.size());
                        }
                    } else s.keyIndex = r;
                }
                case OK -> pressKey();
                case BACK -> focusRail(0);
                default -> changed = false;
            }
            return;
        }
        int n = s.results.size();
        if (n == 0) {
            s.searchInResults = false;
            return;
        }
        int i = clamp(s.resultIndex, n);
        int col = i % RESULT_COLS;
        switch (b) {
            case LEFT -> {
                if (col == 0) s.searchInResults = false;
                else s.resultIndex = i - 1;
            }
            case RIGHT -> {
                if (col < RESULT_COLS - 1 && i + 1 < n) s.resultIndex = i + 1;
            }
            case UP -> {
                if (i - RESULT_COLS >= 0) s.resultIndex = i - RESULT_COLS;
            }
            case DOWN -> {
                int lastRow = (n - 1) / RESULT_COLS;
                if (i / RESULT_COLS < lastRow) s.resultIndex = Math.min(n - 1, i + RESULT_COLS);
            }
            case OK -> {
                play(s.results.get(i), s.results, i, 0);
                s.returnPage = TvState.YtPage.SEARCH;
            }
            case BACK -> s.searchInResults = false;
            default -> changed = false;
        }
        // Infinite scroll: fetch the next page when the cursor nears the last row.
        if (s.searchInResults && (n - 1) / RESULT_COLS - s.resultIndex / RESULT_COLS <= 1
                && !s.searchContinuation.isEmpty() && !"loading".equals(s.searchStatus)) {
            host.requestSearch(s.searchedQuery, true, false);
        }
    }

    private void pressKey() {
        String ch = OnScreenKeyboard.charAt(s.keyIndex);
        if (ch != null) {
            editText(s.searchText + ch);
            return;
        }
        String special = OnScreenKeyboard.specialAt(s.keyIndex);
        if (special == null) return;
        switch (special) {
            case "SPACE" -> editText(s.searchText + " ");
            case "DEL" -> {
                if (!s.searchText.isEmpty()) editText(s.searchText.substring(0, s.searchText.length() - 1));
            }
            case "CLEAR" -> editText("");
            case "SEARCH" -> submitSearch();
            default -> { }
        }
    }

    private void editText(String text) {
        if (text.length() > MAX_SEARCH_LEN) text = text.substring(0, MAX_SEARCH_LEN);
        s.searchText = text;
        changed = true;
        if (text.strip().length() >= 2) host.scheduleSearch();
    }

    private void submitSearch() {
        String q = s.searchText.strip();
        if (q.isEmpty()) return;
        s.toast("search", who.name() + " searched", "\u201c" + q + "\u201d", now);
        host.requestSearch(q, false, true);
    }

    private void handleText(int op, String text) {
        if (inWebApp()) {
            TvApps.App app = TvApps.byId(s.appId);
            if (app != null && app.mouseOnly()) return; // typed straight into the browser instead
            // Typing into the website (search boxes etc.): every browser types the same keys.
            String clean = text == null ? "" : text.replaceAll("\\p{Cntrl}", "");
            becomeWebLeader();
            switch (op) {
                case TEXT_APPEND -> {
                    if (clean.isEmpty()) return;
                    addWebEvent("text", clean.length() > 64 ? clean.substring(0, 64) : clean);
                }
                case TEXT_BACKSPACE -> addWebEvent("key", "BACKSPACE");
                case TEXT_SUBMIT -> addWebEvent("key", "ENTER");
                default -> { return; }
            }
            changed = true;
            return;
        }
        if (!s.powered || s.screen != TvState.Screen.APP || !TvApps.YOUTUBE.equals(s.appId)) return;
        if (s.ytPage == TvState.YtPage.PLAYER) return;
        // Typing anywhere in the YouTube app jumps straight to search.
        if (s.ytPage != TvState.YtPage.SEARCH || s.ytRailFocused) {
            s.ytPage = TvState.YtPage.SEARCH;
            s.ytRailFocused = false;
            s.searchInResults = false;
            changed = true;
        }
        String clean = text == null ? "" : text.replaceAll("\\p{Cntrl}", "");
        switch (op) {
            case TEXT_SET -> editText(clean);
            case TEXT_APPEND -> editText(s.searchText + clean);
            case TEXT_BACKSPACE -> {
                if (!s.searchText.isEmpty()) editText(s.searchText.substring(0, s.searchText.length() - 1));
            }
            case TEXT_SUBMIT -> {
                if (!clean.isEmpty()) s.searchText = clean.length() > MAX_SEARCH_LEN ? clean.substring(0, MAX_SEARCH_LEN) : clean;
                changed = true;
                submitSearch();
            }
            default -> { }
        }
    }

    // ================================================================= player

    private void play(VideoEntry v, List<VideoEntry> list, int index, double start) {
        s.screen = TvState.Screen.APP;
        s.appId = TvApps.YOUTUBE;
        s.video = v;
        s.queue = new ArrayList<>(list.subList(0, Math.min(list.size(), 60)));
        s.queueIndex = Math.min(index, s.queue.size() - 1);
        s.playing = true;
        s.anchorPos = v.durationSec() > 0 && start > v.durationSec() - 10 ? 0 : Math.max(0, start);
        s.anchorServerMs = now + START_DELAY_MS;
        s.ytPage = TvState.YtPage.PLAYER;
        s.ytRailFocused = false;
        s.playerRow = 0;
        s.controlIndex = 2;
        s.overlayUntilMs = now + OVERLAY_MS;
        s.overlayHidden = false;
        addHistory(v, s.anchorPos);
        content = true;
        changed = true;
        if (v.durationSec() == 0 && !v.live()) host.requestDetails(v.id());
        s.replaceToast(Set.of("play"), "play", who.name() + " is playing", v.title(), now);
    }

    private boolean inPlayer() {
        return s.screen == TvState.Screen.APP && TvApps.YOUTUBE.equals(s.appId) && s.ytPage == TvState.YtPage.PLAYER;
    }

    private boolean playerBarShowing() {
        return !s.overlayHidden && (now < s.overlayUntilMs || !s.playing);
    }

    private void player(RemoteButton b) {
        boolean overlay = playerBarShowing();
        if (b == RemoteButton.HIDE_UI) {
            // The remote's "hide" button: hide the player bar, or bring it back.
            if (overlay) {
                s.overlayHidden = true;
                s.overlayUntilMs = 0;
            } else {
                s.overlayHidden = false;
                showOverlay();
            }
            return;
        }
        s.overlayHidden = false;
        switch (b) {
            case PLAY_PAUSE -> { togglePause(); showOverlay(); return; }
            case REWIND -> { seek(-10); showOverlay(); return; }
            case FAST_FORWARD -> { seek(10); showOverlay(); return; }
            case CAPTIONS -> { toggleCaptions(); return; }
            case BACK -> {
                if (s.playing && now < s.overlayUntilMs) s.overlayUntilMs = 0;
                else stopVideo();
                return;
            }
            default -> { }
        }
        if (!overlay) {
            switch (b) {
                case OK -> togglePause();
                case LEFT -> seek(-10);
                case RIGHT -> seek(10);
                default -> { }
            }
            s.playerRow = 0;
            s.controlIndex = 2;
            showOverlay();
            return;
        }
        if (s.playerRow == 0) {
            switch (b) {
                case LEFT -> s.controlIndex = Math.max(0, s.controlIndex - 1);
                case RIGHT -> s.controlIndex = Math.min(CONTROL_COUNT - 1, s.controlIndex + 1);
                case DOWN -> {
                    if (s.queue.size() > 1) {
                        s.playerRow = 1;
                        s.upNextIndex = clamp(s.queueIndex + 1, s.queue.size());
                    }
                }
                case OK -> {
                    switch (s.controlIndex) {
                        case 0 -> seekTo(0);
                        case 1 -> seek(-10);
                        case 2 -> togglePause();
                        case 3 -> seek(10);
                        case 4 -> playQueue(s.queueIndex + 1);
                        default -> toggleCaptions();
                    }
                }
                default -> { }
            }
        } else {
            switch (b) {
                case LEFT -> s.upNextIndex = Math.max(0, s.upNextIndex - 1);
                case RIGHT -> s.upNextIndex = Math.min(s.queue.size() - 1, s.upNextIndex + 1);
                case UP -> s.playerRow = 0;
                case OK -> playQueue(s.upNextIndex);
                default -> { }
            }
        }
        if (s.video != null) showOverlay();
    }

    private void showOverlay() {
        s.overlayUntilMs = now + OVERLAY_MS;
    }

    private void togglePause() {
        if (s.video == null) return;
        if (s.playing) {
            s.anchorPos = s.positionAt(now);
            s.anchorServerMs = now;
            s.playing = false;
            replaceToast(PLAYBACK_TOASTS, "pause", who.name() + " paused");
        } else {
            s.anchorServerMs = now + RESUME_DELAY_MS;
            s.playing = true;
            replaceToast(PLAYBACK_TOASTS, "resume", who.name() + " resumed");
        }
    }

    private void seek(double delta) {
        if (s.video == null || s.video.live()) return;
        seekTo(s.positionAt(now) + delta);
    }

    private void seekTo(double pos) {
        if (s.video == null || s.video.live()) return;
        double max = s.video.durationSec() > 0 ? s.video.durationSec() - 1 : Double.MAX_VALUE;
        s.anchorPos = Math.max(0, Math.min(max, pos));
        s.anchorServerMs = s.playing ? now + SEEK_DELAY_MS : now;
    }

    private void playQueue(int index) {
        if (index < 0 || index >= s.queue.size()) return;
        TvState.YtPage ret = s.returnPage;
        recordHistoryPosition();
        play(s.queue.get(index), s.queue, index, 0);
        s.returnPage = ret;
    }

    private void videoEnded() {
        recordHistoryPosition(0);
        if (s.autoplay && s.queueIndex + 1 < s.queue.size()) {
            TvState.YtPage ret = s.returnPage;
            play(s.queue.get(s.queueIndex + 1), s.queue, s.queueIndex + 1, 0);
            s.returnPage = ret;
        } else {
            s.video = null;
            s.playing = false;
            s.ytPage = s.returnPage;
            s.overlayUntilMs = 0;
            content = true;
        }
    }

    private void stopVideo() {
        recordHistoryPosition();
        s.video = null;
        s.playing = false;
        s.ytPage = s.returnPage == TvState.YtPage.PLAYER ? TvState.YtPage.BROWSE : s.returnPage;
        s.overlayUntilMs = 0;
        content = true;
    }

    private void recordHistoryPosition() {
        if (s.video == null) return;
        double pos = s.positionAt(now);
        if (s.video.durationSec() > 0 && pos > s.video.durationSec() - 15) pos = 0;
        recordHistoryPosition(pos);
    }

    private void recordHistoryPosition(double pos) {
        if (s.video == null) return;
        for (int i = 0; i < s.history.size(); i++) {
            if (s.history.get(i).video().id().equals(s.video.id())) {
                s.history.set(i, new TvState.HistoryEntry(s.history.get(i).video(), pos));
                content = true;
                return;
            }
        }
    }

    private void addHistory(VideoEntry v, double pos) {
        s.history.removeIf(h -> h.video().id().equals(v.id()));
        s.history.add(0, new TvState.HistoryEntry(v, pos));
        while (s.history.size() > TvState.MAX_HISTORY) s.history.remove(s.history.size() - 1);
        s.historyIndex = 0;
        content = true;
    }

    private static int clamp(int i, int size) {
        return Math.max(0, Math.min(size - 1, i));
    }
}
