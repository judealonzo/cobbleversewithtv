package com.pixeltv.client.mcef;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFBrowser;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pixeltv.PixelTv;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.client.TvScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefLoadHandler;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefRequestHandler;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.network.CefRequest;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Everything that touches MCEF lives in this package. Nothing here is loaded unless the MCEF
 * mod is installed (see {@link com.pixeltv.client.PixelTvClient}).
 */
public final class McefGate {
    private static final Map<CefBrowser, TvBrowser> BROWSERS = new ConcurrentHashMap<>();
    /** Website apps (anime.nexus etc.), keyed by their own Chromium tab. */
    private static final Map<CefBrowser, TvWebApp> WEB = new ConcurrentHashMap<>();
    private static volatile boolean available = false;
    private static boolean hooked = false;

    /** Call once at client start. Hooks in as soon as MCEF has finished starting Chromium. */
    public static void init() {
        if (MCEF.isInitialized()) setup();
        else MCEF.scheduleForInit(ok -> {
            if (ok) setup();
            else PixelTv.LOGGER.error("MCEF failed to start Chromium; TVs will show a placeholder");
        });
    }

    private static synchronized void setup() {
        if (hooked) return;
        hooked = true;
        MCEF.getApp().getHandle().registerSchemeHandlerFactory("https", LocalWebScheme.HOST, new LocalWebScheme());

        // The page and the YouTube frame talk back to us through console messages tagged "PIXELTV:".
        MCEF.getClient().addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override
            public boolean onConsoleMessage(CefBrowser browser, CefSettings.LogSeverity level, String message, String source, int line) {
                TvWebApp web = WEB.get(browser);
                if (web != null) {
                    if (message != null && message.startsWith("PIXELTV:")) {
                        handleWebMessage(web, message.substring(8));
                        return true;
                    }
                    return false;
                }
                TvBrowser tv = BROWSERS.get(browser);
                if (tv == null) return false;
                if (message != null && message.startsWith("PIXELTV:")) {
                    handleMessage(tv, message.substring(8));
                    return true;
                }
                return false;
            }
        });
        MCEF.getClient().addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType transitionType) {
                // Website apps: get our clean-up into every frame before the site's own scripts run
                // (as far as Chromium lets us). Never into a captcha.
                if (frame == null || !WEB.containsKey(browser)) return;
                try {
                    String url = frame.getURL();
                    if (!TvWebApp.isCaptchaFrame(url)) frame.executeJavaScript(Kit.early(), url == null ? "" : url, 0);
                } catch (RuntimeException e) {
                    PixelTv.LOGGER.debug("Early script failed", e);
                }
            }

            @Override
            public void onLoadError(CefBrowser browser, CefFrame frame, CefLoadHandler.ErrorCode errorCode, String errorText, String failedUrl) {
                TvWebApp web = WEB.get(browser);
                if (web == null || frame == null || !frame.isMain() || errorCode == CefLoadHandler.ErrorCode.ERR_ABORTED) return;
                String why = errorText == null || errorText.isEmpty() ? String.valueOf(errorCode) : errorText;
                PixelTv.LOGGER.warn("JudeTV web: {} didn't load: {}", failedUrl, why);
                MinecraftClient.getInstance().execute(() -> web.onLoadError(why));
            }

            @Override
            public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
                TvWebApp web = WEB.get(browser);
                if (web != null && frame != null && frame.isMain()) {
                    String url = frame.getURL();
                    MinecraftClient.getInstance().execute(() -> web.onLoadEnd(httpStatusCode, url));
                    return;
                }
                TvBrowser tv = BROWSERS.get(browser);
                if (tv != null && frame != null && frame.isMain()) {
                    // The page also says "ready" itself; this is a backup.
                    MinecraftClient.getInstance().execute(() -> {
                        tv.ready = true;
                        TvClientManager.onPageReady(tv);
                    });
                }
            }
        });
        // A tab whose page process died (out of memory, a GPU hiccup when alt-tabbing...) shows a
        // frozen or black picture forever. Mark it so the TV makes a fresh one (TvClientManager).
        MCEF.getClient().getHandle().addRequestHandler(new CefRequestHandlerAdapter() {
            @Override
            public void onRenderProcessTerminated(CefBrowser browser, CefRequestHandler.TerminationStatus status) {
                String why = "page process ended: " + status;
                TvBrowser tv = BROWSERS.get(browser);
                if (tv != null) tv.crashed(why);
                TvWebApp web = WEB.get(browser);
                if (web != null) web.crash = why;
                PixelTv.LOGGER.warn("JudeTV: a TV browser tab stopped ({}); it will restart", status);
            }
        });
        // Websites on the TV can't open new windows (ads love popups). A link meant for a new tab
        // on the same site opens in place instead.
        MCEF.getClient().getHandle().addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override
            public boolean onBeforePopup(CefBrowser browser, CefFrame frame, String targetUrl, String targetFrameName) {
                TvWebApp web = WEB.get(browser);
                if (web == null) return BROWSERS.containsKey(browser);
                if (targetUrl != null && sameSite(targetUrl, browser.getURL())) {
                    MinecraftClient.getInstance().execute(() -> browser.loadURL(targetUrl));
                }
                return true;
            }
        });
        available = true;
        PixelTv.LOGGER.info("JudeTV connected to MCEF");
    }

    private static void handleMessage(TvBrowser tv, String json) {
        JsonObject o;
        try {
            o = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            return;
        }
        String kind = o.has("k") ? o.get("k").getAsString() : "";
        if ("pong".equals(kind)) {
            tv.pong();
            return;
        }
        MinecraftClient.getInstance().execute(() -> {
            switch (kind) {
                case "ready" -> {
                    tv.ready = true;
                    TvClientManager.onPageReady(tv);
                }
                case "dur" -> {
                    String id = o.has("id") ? o.get("id").getAsString() : "";
                    double dur = o.has("dur") ? o.get("dur").getAsDouble() : 0;
                    boolean live = o.has("live") && o.get("live").getAsBoolean();
                    TvClientManager.onVideoDuration(tv, id, dur, live);
                }
                case "err" -> {
                    String id = o.has("id") ? o.get("id").getAsString() : "";
                    String msg = o.has("msg") ? o.get("msg").getAsString() : "This video can't be played on the TV.";
                    TvClientManager.onVideoError(tv, id, msg);
                }
                case "jsError" -> PixelTv.LOGGER.warn("TV page error: {}", o.has("msg") ? o.get("msg").getAsString() : json);
                default -> { }
            }
        });
    }

    private static void handleWebMessage(TvWebApp web, String json) {
        JsonObject o;
        try {
            o = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            return;
        }
        String kind = o.has("k") ? o.get("k").getAsString() : "";
        if ("webpong".equals(kind)) {
            web.pong();
            return;
        }
        MinecraftClient.getInstance().execute(() -> {
            try {
                switch (kind) {
                    case "webclick" -> web.onClick(o.get("x").getAsInt(), o.get("y").getAsInt());
                    case "webfocus" -> web.onFocus(o.has("path") ? o.get("path").getAsString() : "",
                            o.has("seq") ? o.get("seq").getAsInt() : 0,
                            o.has("input") && o.get("input").getAsBoolean(), o.has("pw") && o.get("pw").getAsBoolean());
                    case "webvideo" -> web.onVideo(o.get("pos").getAsDouble(), o.has("playing") && o.get("playing").getAsBoolean());
                    case "webscroll" -> web.onScroll(o.get("x").getAsInt(), o.get("y").getAsInt());
                    case "webadframe" -> web.dropAdFrame(o.has("url") ? o.get("url").getAsString() : "");
                    case "webdiag" -> {
                        if (diagNotes++ < 300) {
                            PixelTv.LOGGER.info("JudeTV web: {} [{}] {}", str(o, "what"), str(o, "frame"), str(o, "text"));
                        }
                    }
                    case "webcaptcha" -> {
                        var list = o.has("rects") ? o.getAsJsonArray("rects") : new com.google.gson.JsonArray();
                        int[][] rects = new int[Math.min(8, list.size())][];
                        for (int i = 0; i < rects.length; i++) {
                            var r = list.get(i).getAsJsonArray();
                            rects[i] = new int[]{r.get(0).getAsInt(), r.get(1).getAsInt(), r.get(2).getAsInt(), r.get(3).getAsInt()};
                        }
                        web.onCaptcha(o.has("page") && o.get("page").getAsBoolean(), o.has("wait") && o.get("wait").getAsBoolean(),
                                o.has("focus") && o.get("focus").getAsBoolean(), rects);
                    }
                    default -> { }
                }
            } catch (RuntimeException e) {
                PixelTv.LOGGER.debug("Bad message from a website app: {}", json);
            }
        });
    }

    private static int diagNotes = 0;

    private static String str(JsonObject o, String key) {
        try {
            String v = o.has(key) ? o.get(key).getAsString() : "";
            return v.length() > 400 ? v.substring(0, 400) : v;
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Same registrable-ish host (www.a.com and a.com match, and so do sub.a.com and a.com). */
    static boolean sameSite(String a, String b) {
        String ha = host(a), hb = host(b);
        if (ha.isEmpty() || hb.isEmpty()) return false;
        return ha.equals(hb) || ha.endsWith("." + hb) || hb.endsWith("." + ha);
    }

    private static String host(String url) {
        try {
            String h = java.net.URI.create(url).getHost();
            if (h == null) return "";
            h = h.toLowerCase(java.util.Locale.ROOT);
            return h.startsWith("www.") ? h.substring(4) : h;
        } catch (RuntimeException e) {
            return "";
        }
    }

    /**
     * Let Chromium do its work now. MCEF does this once per rendered frame, so when the game
     * renders slowly (minimized / alt-tabbed, or lagging) the TVs' browsers starve; the TV
     * manager calls this from the game tick when frames are far apart.
     */
    public static void pump() {
        if (!isAvailable()) return;
        try {
            MCEF.getApp().getHandle().N_DoMessageLoopWork();
        } catch (Throwable t) {
            PixelTv.LOGGER.debug("Extra Chromium pump failed", t);
        }
    }

    public static boolean isAvailable() {
        return available && MCEF.isInitialized();
    }

    public static TvScreen create(BlockPos pos) {
        return new TvBrowser(pos);
    }

    static void registerWeb(MCEFBrowser browser, TvWebApp web) {
        WEB.put(browser, web);
    }

    static void unregisterWeb(MCEFBrowser browser) {
        WEB.remove(browser);
    }

    static void register(MCEFBrowser browser, TvBrowser tv) {
        BROWSERS.put(browser, tv);
    }

    static void unregister(MCEFBrowser browser) {
        BROWSERS.remove(browser);
    }

    private McefGate() { }
}
