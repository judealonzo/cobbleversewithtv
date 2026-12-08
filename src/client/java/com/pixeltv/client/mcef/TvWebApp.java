package com.pixeltv.client.mcef;

import com.cinemamod.mcef.MCEFBrowser;
import com.google.gson.JsonPrimitive;
import com.pixeltv.PixelTv;
import com.pixeltv.client.ClientClock;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.WebAppView;
import com.pixeltv.client.render.BrowserTexture;
import com.pixeltv.net.Payloads;
import com.pixeltv.net.WebInput;
import com.pixeltv.tv.TvOs;
import com.pixeltv.tv.TvState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.cef.browser.CefFrame;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A website app on one TV (see {@link WebAppView}). The page is always laid out 1280 CSS pixels
 * wide (the browser zooms to fit its real resolution), so every player's copy of the site has
 * the same layout and the same presses land on the same things.
 */
final class TvWebApp implements WebAppView {
    static final int CSS_WIDTH = 1280;
    private static final AtomicInteger COUNTER = new AtomicInteger();
    /** Notes for the log about what a click landed on (see logClick), to identify ads that get through. */
    private static final String CLICK_JS = "(function(x,y){try{var e=document.elementFromPoint(x,y),d=0;"
            + "while(e&&e.shadowRoot&&d<5){var i=e.shadowRoot.elementFromPoint(x,y);if(!i||i===e)break;e=i;d++;}"
            + "var out=[],n=e;for(var k=0;n&&k<6;k++){var cs=getComputedStyle(n),c=typeof n.className==='string'?n.className.trim().split(/\\s+/).slice(0,2).join('.'):'';"
            + "out.push(n.tagName.toLowerCase()+(n.id?'#'+n.id:'')+(c?'.'+c:'')+'['+cs.position+' z'+cs.zIndex+']'+(n.tagName==='IFRAME'?'{'+String(n.src).slice(0,120)+'}':''));"
            + "n=n.parentElement||(n.parentNode&&n.parentNode.host);}"
            + "var t=e&&e.tagName!=='INPUT'&&e.tagName!=='TEXTAREA'?(e.textContent||'').replace(/\\s+/g,' ').trim().slice(0,80):'';"
            + "console.log('PIXELTV:'+JSON.stringify({k:'webdiag',what:'click',frame:location.host,text:out.join(' < ')+' | '+t}));}catch(err){}})";
    private long lastClickNote = 0;
    private int clickNotes = 0;

    final BlockPos pos;
    /** The app's home page (identifies which app this is). */
    final String appUrl;
    /** Can be browsed with mouse and keyboard (in fullscreen); that input is mirrored to everyone. */
    final boolean mouseMode;
    /** The remote's arrows move a highlight around the site (both can be on: AniHost). */
    final boolean remoteMode;
    private final PaintedBrowser browser;
    private final Identifier textureId;
    private final int width, height;
    private final double zoomLevel;
    private boolean closed = false;
    volatile boolean loaded = false;
    /** Set (from Chromium's thread) when the site's page process died; the TV restarts the tab. */
    volatile String crash = null;
    private volatile long lastPong = 0;
    /** Armed only once this page has answered at least once (a site that silences console.log never does). */
    private volatile boolean answeredThisPage = false;
    private long lastPing = 0, unansweredSince = 0;

    // Where we are in the server's story.
    private int appliedUrlSeq = Integer.MIN_VALUE;
    private int appliedEventSeq = Integer.MIN_VALUE;
    private int appliedFocusSeq = -1;
    private long mismatchSince = 0;
    private String seenWebUrl = "";
    private long seenWebUrlAt = 0;
    private String lastForcedUrl = "";
    private long inSyncSince = 0;
    private String lastReportedUrl = "";
    private long lastHeartbeat = 0;
    private boolean leader = false;
    private double lastVolume = 1;
    private long lastVolumeAt = Long.MIN_VALUE;
    private boolean hinted = false;

    // Our own mouse/keyboard input waiting to be relayed (held briefly so a password box can be
    // noticed before any keys typed into it would leave this computer).
    private record Out(int kind, int a, int b, double c, String key, long at) { }
    private static final long RELAY_DELAY_MS = 250;
    private final ArrayDeque<Out> outbox = new ArrayDeque<>();
    private int[] pendingMove = null;
    private long lastMoveQueued = 0;
    private long lastLocalInput = 0;

    // What the page told us about its highlight.
    private volatile boolean inputFocused = false, passwordFocused = false;
    /*
     * Captchas on our copy of the page (from the kit). Captchas are personal: clicks and keys on
     * our captcha aren't relayed to the other players, and theirs never land on ours. A whole-page
     * check (Cloudflare's "verify you are human") makes the entire page personal until it's done.
     */
    private volatile boolean captchaPage = false, captchaFocus = false;
    private volatile int[][] captchaRects = new int[0][];
    private volatile long captchaPageSince = 0;
    /** A captcha box on the page is waiting for this player to tick it (since when; 0 = no). */
    private volatile long captchaWaitSince = 0;
    /** Why the page couldn't load (network error), shown on this player's TV; null = fine. */
    private volatile String loadError = null;

    TvWebApp(BlockPos pos, String appUrl, String url, boolean mouseMode, boolean remoteMode) {
        this.pos = pos.toImmutable();
        this.appUrl = appUrl;
        this.mouseMode = mouseMode;
        this.remoteMode = remoteMode || !mouseMode;
        ClientConfig cfg = ClientConfig.get();
        width = Math.max(640, Math.min(3840, cfg.screenWidth));
        height = width * 9 / 16;
        zoomLevel = Math.log(width / (double) CSS_WIDTH) / Math.log(1.2);
        browser = PaintedBrowser.create(url, width, height);
        browser.useBrowserControls(false);
        browser.setCursorChangeListener(cursor -> { });
        textureId = PixelTv.id("tv_web/" + COUNTER.incrementAndGet());
        MinecraftClient.getInstance().getTextureManager()
                .registerTexture(textureId, new BrowserTexture(() -> browser.getRenderer().getTextureID()));
        McefGate.registerWeb(browser, this);
    }

    MCEFBrowser handle() {
        return browser;
    }

    // ================================================================== WebAppView

    @Override
    public boolean hasPicture() {
        return !closed && loaded && browser.getRenderer().getTextureID() != 0;
    }

    @Override
    public Identifier texture() {
        return textureId;
    }

    @Override
    public int glTextureId() {
        return browser.getRenderer().getTextureID();
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public long pictureVersion() {
        return browser.paints;
    }

    String describe() {
        long now = System.currentTimeMillis();
        return "loaded=" + loaded + " picture=" + hasPicture() + " pictures=" + browser.paints
                + " lastPicture=" + (browser.lastPaint == 0 ? "never" : (now - browser.lastPaint) + "ms ago")
                + " url=" + currentUrl() + (captchaPage ? " verifyPage" : "") + (loadError != null ? " error=" + loadError : "")
                + (crash != null ? " crash=" + crash : "");
    }

    void setLive(boolean live) {
        if (!closed) browser.setLive(live);
    }

    @Override
    public boolean needsVerification() {
        if (!loaded || closed) return false;
        long now = System.currentTimeMillis();
        // The whole-page check, or a box on the page that hasn't passed by itself after a few seconds.
        return (captchaPage && captchaPageSince != 0 && now - captchaPageSince > 1500)
                || (captchaWaitSince != 0 && now - captchaWaitSince > 4000);
    }

    @Override
    @org.jetbrains.annotations.Nullable
    public String loadError() {
        return closed ? null : loadError;
    }

    @Override
    public boolean inputFocused() {
        return inputFocused;
    }

    @Override
    public boolean passwordFocused() {
        return passwordFocused;
    }

    @Override
    public void update(TvState s, long serverNow, double volume, boolean leader, int ticks) {
        if (closed) return;
        this.leader = leader;
        this.lastVolume = volume;
        long now = System.currentTimeMillis();

        // 1. The OS sent everyone to a page (opening the app, or Back).
        if (s.webUrlSeq != appliedUrlSeq) {
            boolean first = appliedUrlSeq == Integer.MIN_VALUE;
            appliedUrlSeq = s.webUrlSeq;
            if (!first && !sameUrl(currentUrl(), s.webUrl)) {
                browser.loadURL(s.webUrl);
                loaded = false;
            }
            appliedEventSeq = s.webEventSeq; // presses from before this page don't apply to it
            lastReportedUrl = s.webUrl;
            mismatchSince = 0;
        }
        if (appliedEventSeq == Integer.MIN_VALUE) appliedEventSeq = s.webEventSeq;

        // 2. Replay everyone's presses, in order.
        for (TvState.WebEvent e : s.webEvents) {
            if (e.seq() <= appliedEventSeq) continue;
            appliedEventSeq = e.seq();
            apply(e);
        }

        // 3. Followers put their highlight where the leader's is, once they've caught up.
        if (!leader && s.webFocusSeq != appliedFocusSeq && s.webFocusSeq == appliedEventSeq && !s.webFocus.isEmpty() && loaded) {
            appliedFocusSeq = s.webFocusSeq;
            runMain(Kit.remote() + "\n;window.__jtv&&__jtv.focusPath(" + quote(s.webFocus) + ");");
        }

        flushOutbox(now);

        // 4. Same page as everyone else?
        String cur = currentUrl();
        if (leader) {
            if (loaded && isHttp(cur) && !cur.equals(lastReportedUrl) && !browser.isLoading()) {
                lastReportedUrl = cur;
                report(TvOs.WEB_URL, cur, 0, false, 0);
            }
            if (now - lastHeartbeat > 5000) {
                lastHeartbeat = now;
                report(TvOs.WEB_HEARTBEAT, "", 0, false, 0);
            }
        } else {
            if (s.webLeader == null && now - lastHeartbeat > 2000) {
                // Nobody is leading (they left): offer to. The server takes the first offer.
                lastHeartbeat = now;
                report(TvOs.WEB_HEARTBEAT, "", 0, false, 0);
            }
            if (!s.webUrl.equals(seenWebUrl)) {
                seenWebUrl = s.webUrl;
                seenWebUrlAt = now;
            }
            boolean inSync = sameUrl(cur, s.webUrl);
            if (inSync && loaded && !browser.isLoading()) {
                // Back in step for a while: if the leader comes back to a page we were once sent
                // to (e.g. they pressed back), we may be sent there again.
                if (inSyncSince == 0) inSyncSince = now;
                if (now - inSyncSince > 3000) lastForcedUrl = "";
            } else {
                inSyncSince = 0;
            }
            if (loaded && !browser.isLoading() && !s.webUrl.isEmpty() && !inSync) {
                if (mismatchSince == 0) mismatchSince = now;
                // Our copy wandered off (a click landed differently, or we joined late): catch up.
                // Only once per page, and only if the leader's page has settled (some sites keep
                // rewriting their address while a video plays).
                long settle = mouseMode ? 1500 : 3000;
                if (now - mismatchSince > settle && now - seenWebUrlAt > settle && !s.webUrl.equals(lastForcedUrl)) {
                    lastForcedUrl = s.webUrl;
                    browser.loadURL(s.webUrl);
                    loaded = false;
                    mismatchSince = 0;
                }
            } else {
                mismatchSince = 0;
            }
        }

        // The TV's volume bar, drawn inside the site (the OS page isn't visible while it's open).
        if (s.volumeShownAtMs != lastVolumeAt) {
            boolean first = lastVolumeAt == Long.MIN_VALUE;
            lastVolumeAt = s.volumeShownAtMs;
            if (!first && loaded && serverNow - s.volumeShownAtMs < 1500) {
                runMain(Kit.remote() + "\n;window.__jtv&&__jtv.osd(" + s.volume + "," + s.muted + ");");
            }
        }

        // 5. Video clock + volume, 4 times a second.
        if (ticks >= 0 && ticks % 5 == 0 && loaded && !captchaPage) {
            // The clean-up sets itself up once per page (and watches blank frames by itself); this
            // just reaches frames from other sites now and then.
            if (ticks % 40 == 0) runAllFrames(Kit.clean());
            boolean follow = !leader && !s.webVideoKey.isEmpty() && sameUrl(s.webVideoKey, cur);
            double target = s.webPositionAt(serverNow);
            runAllFrames(Kit.video() + String.format(Locale.ROOT, "(%.3f,%s,%s,%s,%.3f,'')",
                    volume, leader, follow, s.webPlaying, target));
        }
        if (ticks >= 0 && ticks % 40 == 0 && loaded && Math.abs(browser.getZoomLevel() - zoomLevel) > 0.01) {
            browser.setZoomLevel(zoomLevel);
        }
    }

    private void apply(TvState.WebEvent e) {
        switch (e.kind()) {
            case "key" -> {
                String k = e.data();
                switch (k) {
                    case "UP", "DOWN", "LEFT", "RIGHT" ->
                            runMain(Kit.remote() + "\n;window.__jtv&&__jtv.move('" + k + "'," + e.seq() + ");");
                    case "OK" -> runMain(Kit.remote() + "\n;window.__jtv&&__jtv.ok(" + e.seq() + ");");
                    case "PLAY_PAUSE", "REWIND", "FAST_FORWARD" -> {
                        // Only the leader's player acts; everyone else follows its clock.
                        if (leader) runAllFrames(Kit.video() + String.format(Locale.ROOT, "(%.3f,true,false,false,0,'%s')", lastVolume, k));
                    }
                    case "BACKSPACE" -> key(GLFW.GLFW_KEY_BACKSPACE, (char) 0);
                    case "ENTER" -> key(GLFW.GLFW_KEY_ENTER, '\r');
                    default -> { }
                }
            }
            case "text" -> typeChars(e.data());
            default -> { }
        }
    }

    // ================================================================== from the page

    void onLoadEnd(int status, String url) {
        if (closed) return;
        loadError = null;
        if (status >= 400) PixelTv.LOGGER.info("JudeTV web: {} answered HTTP {}", url, status);
        loaded = true;
        answeredThisPage = false;
        unansweredSince = 0;
        browser.setZoomLevel(zoomLevel);
        browser.setFocus(true);
        runMain(Kit.remote());
        runAllFrames(Kit.clean());
        // A note for the log: what this page is (helps tell an error page from a blank one).
        runMain("setTimeout(function(){try{var b=document.body,t=(b&&(b.innerText||'')||'').replace(/\\s+/g,' ').trim();"
                + "console.log('PIXELTV:'+JSON.stringify({k:'webdiag',what:'page',frame:location.host,text:(document.title||'(no title)')+' | '"
                + "+(t.length?t.slice(0,90):'(empty page)')+(document.documentElement.classList.contains('dark')?' | dark':' | light')}));}catch(e){}},2500);");
        if (mouseMode) runMain("window.__jtv&&(__jtv.mouseMode=true);");
        if (mouseMode && remoteMode) runMain("window.__jtv&&(__jtv.remote=true);");
        if (mouseMode && !remoteMode) hinted = true;
        if (!hinted) {
            hinted = true;
            runMain("window.__jtv&&__jtv.hint('Arrows: move   \u2022   OK: select   \u2022   Back: go back"
                    + (mouseMode ? "   \u2022   F: mouse & keyboard" : "") + "')");
        }
    }

    void onClick(int x, int y) {
        if (closed || x < 0 || y < 0 || x > width || y > height) return;
        browser.sendMouseMove(x, y);
        browser.sendMousePress(x, y, 0);
        browser.sendMouseRelease(x, y, 0);
    }

    void onFocus(String path, int seq, boolean input, boolean password) {
        inputFocused = input;
        passwordFocused = password;
        if (leader && seq >= 0) report(TvOs.WEB_FOCUS, path.length() > 600 ? "" : path, seq, false, 0);
    }

    void onLoadError(String why) {
        if (closed) return;
        loadError = why;
    }

    void onCaptcha(boolean page, boolean wait, boolean focus, int[][] rects) {
        if (wait && captchaWaitSince == 0) {
            captchaWaitSince = System.currentTimeMillis();
            PixelTv.LOGGER.info("JudeTV web: a captcha box on the page is waiting to be ticked");
        }
        if (!wait && captchaWaitSince != 0) {
            captchaWaitSince = 0;
            PixelTv.LOGGER.info("JudeTV web: captcha box passed");
        }
        if (page != captchaPage) {
            captchaPageSince = page ? System.currentTimeMillis() : 0;
            PixelTv.LOGGER.info("JudeTV web: {}", page ? "the site is showing its \"verify you are human\" page" : "verification page gone");
        }
        captchaPage = page;
        captchaFocus = focus;
        captchaRects = rects;
        if (page) pendingMove = null;
    }

    /** Is this input on (or meant for) one of our captchas? Positions are CSS pixels. */
    private boolean isCaptchaInput(int kind, int a, int b) {
        if (captchaPage) return true;
        switch (kind) {
            case WebInput.MOVE, WebInput.DOWN, WebInput.UP, WebInput.WHEEL -> {
                for (int[] r : captchaRects) {
                    if (r.length == 4 && a >= r[0] - 8 && a <= r[0] + r[2] + 8 && b >= r[1] - 8 && b <= r[1] + r[3] + 8) return true;
                }
                return false;
            }
            case WebInput.KEY_DOWN, WebInput.KEY_UP, WebInput.CHAR -> {
                return captchaFocus;
            }
            default -> {
                return false;
            }
        }
    }

    /** Once a second (from TvBrowser.heartbeat): check the site's page still answers. */
    void heartbeat(long now) {
        if (closed) return;
        boolean steady = loaded && answeredThisPage && !browser.isLoading() && now - lastPing <= 3000;
        if (!steady || lastPong >= lastPing) unansweredSince = 0;
        else if (unansweredSince == 0) unansweredSince = lastPing;
        lastPing = now;
        if (loaded) runMain("console.log('PIXELTV:{\"k\":\"webpong\"}');");
    }

    void pong() {
        lastPong = System.currentTimeMillis();
        answeredThisPage = true;
    }

    String brokenReason() {
        if (crash != null) return crash;
        if (unansweredSince != 0 && System.currentTimeMillis() - unansweredSince > TvBrowser.STALL_MS) return "stopped answering";
        return null;
    }

    /** Writes a short note to the log about what a click is about to land on (at most once a second). */
    private void logClick(int x, int y, long now) {
        if (!loaded || clickNotes >= 40 || now - lastClickNote < 1000) return;
        lastClickNote = now;
        clickNotes++;
        runMain(CLICK_JS + "(" + x + "," + y + ");");
    }

    /** An ad frame that was nothing but a fake dialog (see kit/clean.js): take the frame out too. */
    void dropAdFrame(String url) {
        if (closed || url == null || url.isEmpty() || isCaptchaFrame(url)) return;
        runAllFrames("(function(u){var f=document.querySelectorAll('iframe');for(var i=0;i<f.length;i++){var s=f[i].src||'';"
                + "if(s&&(s===u||s.split('?')[0]===u.split('?')[0]))f[i].remove();}})(" + quote(url) + ");");
    }

    void onVideo(double pos, boolean playing) {
        if (!leader || !Double.isFinite(pos)) return;
        report(TvOs.WEB_VIDEO, currentUrl(), pos, playing, ClientClock.serverNow());
    }

    // ================================================================== mouse & keyboard

    @Override
    public void localInput(int kind, int a, int b, double c) {
        if (closed) return;
        long now = System.currentTimeMillis();
        lastLocalInput = now;
        if (kind == WebInput.DOWN) logClick(a, b, now);
        applyInput(kind, a, b, c);
        if (isCaptchaInput(kind, a, b)) {
            // Solving a captcha is just for this player (see captchaPage).
            if (kind == WebInput.MOVE) pendingMove = null;
            return;
        }
        if (kind == WebInput.MOVE) {
            pendingMove = new int[]{a, b};
            return;
        }
        queuePendingMove(now);
        outbox.add(new Out(kind, a, b, c, pageKey(currentUrl()), now));
        flushOutbox(now);
    }

    @Override
    public void mirror(int kind, int a, int b, double c, String key) {
        if (closed || !mouseMode || !loaded) return;
        if (!key.equals(pageKey(currentUrl()))) return; // they're on a page we haven't reached
        if (isCaptchaInput(kind, a, b)) return; // our captcha is ours to solve
        applyInput(kind, a, b, c);
    }

    void onScroll(int x, int y) {
        // Only the person actually using the site reports where it's scrolled to.
        long now = System.currentTimeMillis();
        if (!mouseMode || captchaPage || now - lastLocalInput > 10_000) return;
        queuePendingMove(now);
        outbox.add(new Out(WebInput.SCROLL, x, y, 0, pageKey(currentUrl()), now));
    }

    private void queuePendingMove(long now) {
        if (pendingMove == null) return;
        outbox.add(new Out(WebInput.MOVE, pendingMove[0], pendingMove[1], 0, pageKey(currentUrl()), now));
        pendingMove = null;
        lastMoveQueued = now;
    }

    private void flushOutbox(long now) {
        if (pendingMove != null && now - lastMoveQueued >= 50) queuePendingMove(now);
        while (!outbox.isEmpty() && now - outbox.peekFirst().at() >= RELAY_DELAY_MS) {
            Out o = outbox.pollFirst();
            boolean key = o.kind() == WebInput.KEY_DOWN || o.kind() == WebInput.KEY_UP || o.kind() == WebInput.CHAR;
            if (key && passwordFocused) continue; // passwords never leave this computer
            if (ClientPlayNetworking.canSend(Payloads.WebInputC2S.ID)) {
                ClientPlayNetworking.send(new Payloads.WebInputC2S(pos, o.kind(), o.a(), o.b(), o.c(), o.key()));
            }
        }
    }

    /** Do one input on this TV's browser. Mouse positions come in CSS pixels. */
    private void applyInput(int kind, int a, int b, double c) {
        double k = width / (double) CSS_WIDTH;
        int x = (int) Math.round(a * k), y = (int) Math.round(b * k);
        switch (kind) {
            case WebInput.MOVE -> browser.sendMouseMove(x, y);
            case WebInput.DOWN -> {
                browser.sendMouseMove(x, y);
                browser.sendMousePress(x, y, (int) c);
                browser.setFocus(true);
            }
            case WebInput.UP -> browser.sendMouseRelease(x, y, (int) c);
            case WebInput.WHEEL -> browser.sendMouseWheel(x, y, c, 0);
            case WebInput.KEY_DOWN -> {
                browser.sendKeyPress(a, (long) c, b);
                browser.setFocus(true);
            }
            case WebInput.KEY_UP -> browser.sendKeyRelease(a, (long) c, b);
            case WebInput.CHAR -> {
                if (a > 0 && a < 0xFFFF) browser.sendKeyTyped((char) a, b);
            }
            case WebInput.SCROLL -> runMain("window.scrollTo(" + a + "," + b + ");");
            case WebInput.NAV -> {
                // The browser's back / forward buttons.
                if (a < 0 && browser.canGoBack()) browser.goBack();
                else if (a > 0 && browser.canGoForward()) browser.goForward();
            }
            default -> { }
        }
    }

    /** A short id for "which page": a hash of the address without '#' or a trailing slash. */
    static String pageKey(String url) {
        return Integer.toHexString(norm(url).hashCode());
    }

    // ================================================================== typing

    @Override
    public void typeLocally(String text) {
        typeChars(text);
    }

    @Override
    public void keyLocally(boolean enter) {
        if (enter) key(GLFW.GLFW_KEY_ENTER, '\r');
        else key(GLFW.GLFW_KEY_BACKSPACE, (char) 0);
    }

    private void typeChars(String text) {
        if (closed) return;
        for (int i = 0; i < text.length(); i++) browser.sendKeyTyped(text.charAt(i), 0);
    }

    private void key(int glfwKey, char typed) {
        if (closed) return;
        browser.sendKeyPress(glfwKey, 0, 0);
        if (typed != 0) browser.sendKeyTyped(typed, 0);
        browser.sendKeyRelease(glfwKey, 0, 0);
    }

    // ================================================================== helpers

    private void report(int kind, String text, double num, boolean flag, long sampleMs) {
        if (ClientPlayNetworking.canSend(Payloads.WebReportC2S.ID)) {
            ClientPlayNetworking.send(new Payloads.WebReportC2S(pos, kind,
                    text.length() > 2048 ? text.substring(0, 2048) : text, num, flag, sampleMs));
        }
    }

    private String currentUrl() {
        String u = browser.getURL();
        return u == null ? "" : u;
    }

    private void runMain(String js) {
        if (closed || js.isEmpty()) return;
        browser.executeJavaScript(js, currentUrl(), 0);
    }

    /** Run in the page and in every frame inside it (episode players often live in an iframe). */
    private void runAllFrames(String js) {
        if (closed) return;
        try {
            var ids = browser.getFrameIdentifiers();
            for (var id : ids) {
                CefFrame f = browser.getFrame(id);
                if (f == null) continue;
                try {
                    // Never run anything inside a captcha: they check that nobody has touched them.
                    if (f.isValid() && !isCaptchaFrame(f.getURL())) f.executeJavaScript(js, f.getURL(), 0);
                } finally {
                    f.dispose();
                }
            }
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            runMain(js);
        }
    }

    /** Frames that belong to a captcha service (Cloudflare Turnstile, hCaptcha, reCAPTCHA, ...). */
    static boolean isCaptchaFrame(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.contains("challenges.cloudflare.com") || u.contains("hcaptcha.com") || u.contains("/recaptcha/")
                || u.contains("recaptcha.net") || u.contains("arkoselabs.com") || u.contains("funcaptcha.com")
                || u.contains("captcha-delivery.com") || u.contains("geetest.com") || u.contains("/cdn-cgi/challenge-platform/");
    }

    private static boolean isHttp(String u) {
        return u.startsWith("https://") || u.startsWith("http://");
    }

    /** Same page, ignoring a trailing slash and anything after '#'. */
    static boolean sameUrl(String a, String b) {
        return norm(a).equals(norm(b));
    }

    private static String norm(String u) {
        if (u == null) return "";
        int h = u.indexOf('#');
        if (h >= 0) u = u.substring(0, h);
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static String quote(String s) {
        return new JsonPrimitive(s).toString();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        McefGate.unregisterWeb(browser);
        MinecraftClient.getInstance().getTextureManager().destroyTexture(textureId);
        try {
            browser.close();
        } catch (RuntimeException e) {
            PixelTv.LOGGER.debug("Web app browser close failed", e);
        }
    }
}
