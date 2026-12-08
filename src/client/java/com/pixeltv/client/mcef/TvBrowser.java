package com.pixeltv.client.mcef;

import com.cinemamod.mcef.MCEFBrowser;
import com.pixeltv.PixelTv;
import com.pixeltv.client.TvScreen;
import com.pixeltv.client.render.BrowserTexture;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.cef.browser.CefFrame;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/** One Chromium tab showing one TV's OS page (and its YouTube player). */
final class TvBrowser implements TvScreen {
    static final String PAGE = LocalWebScheme.ORIGIN + "/index.html";
    private final int width, height;
    private static final AtomicInteger COUNTER = new AtomicInteger();

    /**
     * Runs inside the YouTube player frame ~4 times a second. It hides YouTube's own on-screen
     * chrome (our OS draws its own controls) and nudges the video onto the shared timeline:
     * big gaps are fixed with a seek, small ones by playing a little faster or slower so
     * nobody sees a jump. Ads are left alone and the video catches up once they finish.
     */

    private final PaintedBrowser browser;
    private final Identifier textureId;
    private final BlockPos pos;
    @org.jetbrains.annotations.Nullable private TvWebApp web;
    private Boolean webReadySent = null;
    volatile boolean ready = false;
    private boolean closed = false;
    /** Set (from Chromium's thread) when this tab's page process died. */
    private volatile String crash = null;
    private volatile long lastPong = 0;
    private long lastPing = 0, unansweredSince = 0, unpaintedSince = 0;
    /** How long the page may go without answering, or without drawing, before it's restarted. */
    static final long STALL_MS = 5_000;

    TvBrowser(BlockPos pos) {
        com.pixeltv.client.ClientConfig cfg = com.pixeltv.client.ClientConfig.get();
        width = Math.max(640, Math.min(3840, cfg.screenWidth));
        height = Math.max(360, Math.min(2160, cfg.screenHeight));
        browser = PaintedBrowser.create(PAGE, width, height);
        browser.watchCorner = true;
        browser.useBrowserControls(false);
        // Nobody points a mouse at the TV page. MCEF's default listener would change the game's
        // own cursor (and can release the mouse grab when a browser closes), so ignore cursor changes.
        browser.setCursorChangeListener(cursor -> { });
        this.pos = pos.toImmutable();
        textureId = PixelTv.id("tv_screen/" + COUNTER.incrementAndGet());
        MinecraftClient.getInstance().getTextureManager()
                .registerTexture(textureId, new BrowserTexture(() -> browser.getRenderer().getTextureID()));
        McefGate.register(browser, this);
    }

    MCEFBrowser handle() {
        return browser;
    }

    @Override
    public boolean isReady() {
        return ready && !closed;
    }

    @Override
    public boolean hasPicture() {
        return ready && browser.getRenderer().getTextureID() != 0;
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

    void crashed(String why) {
        crash = why;
    }

    void pong() {
        lastPong = System.currentTimeMillis();
    }

    /**
     * Once a second. The page answers ("pong") and flips a 1-pixel dot in a corner (os.js), which
     * makes Chromium draw a new picture. A page that stops answering, or a picture that stops
     * updating (black or frozen), for STALL_MS gets the TV's picture restarted.
     */
    @Override
    public void heartbeat(long serverNow) {
        long now = System.currentTimeMillis();
        // Not loaded yet, or the game itself was frozen (no pings went out): start counting afresh.
        boolean steady = ready && now - lastPing <= 3000;
        if (!steady || lastPong >= lastPing) unansweredSince = 0;
        else if (unansweredSince == 0) unansweredSince = lastPing;
        // Only once Chromium has drawn at least once (so a missing paint hook can't cause restarts).
        if (!steady || browser.lastPaint == 0 || browser.lastPaint >= lastPing) unpaintedSince = 0;
        else if (unpaintedSince == 0) unpaintedSince = lastPing;
        lastPing = now;
        runPage("window.pixeltv&&pixeltv.clock(" + serverNow + ")");
        if (web != null) web.heartbeat(now);
    }

    @Override
    public long pictureVersion() {
        return browser.paints;
    }

    @Override
    public String describe() {
        long now = System.currentTimeMillis();
        return "page ready=" + ready + " texture=" + glTextureId() + " pictures=" + browser.paints
                + " lastPicture=" + (browser.lastPaint == 0 ? "never" : (now - browser.lastPaint) + "ms ago")
                + " lastAnswer=" + (lastPong == 0 ? "never" : (now - lastPong) + "ms ago")
                + " cornerBlack=" + (browser.cornerBlackSince == 0 ? "no" : (now - browser.cornerBlackSince) + "ms")
                + (web == null ? "" : " | website " + web.describe());
    }

    @Override
    public void setLive(boolean live) {
        browser.setLive(live);
        if (web != null) web.setLive(live);
    }

    @Override
    public String brokenReason() {
        if (closed) return null;
        if (crash != null) return crash;
        long now = System.currentTimeMillis();
        if (unansweredSince != 0 && now - unansweredSince > STALL_MS) return "page stopped answering";
        if (unpaintedSince != 0 && now - unpaintedSince > STALL_MS) return "picture stopped updating";
        // Chromium keeps sending pictures, but they're black (the page itself is fine).
        long black = browser.cornerBlackSince;
        if (ready && black != 0 && now - black > 3000 && now - browser.lastPaint < 2000) return "picture went black";
        if (web != null) {
            String w = web.brokenReason();
            if (w != null) return "website " + w;
        }
        return null;
    }

    @Override
    public void runPage(String js) {
        if (closed) return;
        browser.executeJavaScript(js, PAGE, 0);
    }

    @Override
    public void syncVideo(double target, boolean playing, double volume, boolean captions, String videoId) {
        if (closed || !ready) return;
        String safeId = videoId.replaceAll("[^A-Za-z0-9_-]", "");
        CefFrame frame = null;
        try {
            frame = browser.getFrame("ptv-yt");
            String url = frame == null ? null : frame.getURL();
            if (frame != null && frame.isValid() && url != null && url.contains("youtube")) {
                frame.executeJavaScript(Kit.ytsync() + String.format(Locale.ROOT, "(%s,%s,%s,%s,'%s');",
                        num(target), playing, num(volume), captions, safeId), url, 0);
                return;
            }
        } catch (RuntimeException e) {
            // fall back to the page-level sync below
        } finally {
            if (frame != null) frame.dispose();
        }
        // Couldn't reach into the player frame: ask the page to steer it through YouTube's
        // postMessage API instead (coarser, but works everywhere).
        runPage(String.format(Locale.ROOT, "window.pixeltv&&pixeltv.videoSync(%s,%s,%s,%s)", num(target), playing, num(volume), captions));
    }

    @Override
    public void setWebApp(@org.jetbrains.annotations.Nullable String appUrl, String currentUrl, boolean mouse, boolean remote) {
        if (closed) return;
        if (appUrl == null) {
            if (web != null) {
                web.close();
                web = null;
            }
            setWebReady(false);
            return;
        }
        if (web != null && web.appUrl.equals(appUrl)) return;
        if (web != null) web.close();
        // Someone may already be deep in the site (you walked up mid-episode): start there.
        web = new TvWebApp(pos, appUrl, currentUrl == null || currentUrl.isEmpty() ? appUrl : currentUrl, mouse, remote);
        setWebReady(false);
    }

    @Override
    public com.pixeltv.client.WebAppView webApp() {
        return web;
    }

    @Override
    public void setWebReady(boolean ready) {
        if (closed || !this.ready) return;
        if (webReadySent != null && webReadySent == ready) return;
        webReadySent = ready;
        runPage("window.pixeltv&&pixeltv.webReady&&pixeltv.webReady(" + ready + ")");
    }

    private static String num(double d) {
        return String.format(Locale.ROOT, "%.3f", d);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (web != null) {
            web.close();
            web = null;
        }
        McefGate.unregister(browser);
        MinecraftClient.getInstance().getTextureManager().destroyTexture(textureId);
        try {
            browser.close();
        } catch (RuntimeException e) {
            PixelTv.LOGGER.debug("Browser close failed", e);
        }
    }
}
