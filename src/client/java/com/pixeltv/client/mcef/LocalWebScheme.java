package com.pixeltv.client.mcef;

import com.pixeltv.PixelTv;
import net.minecraft.client.MinecraftClient;
import net.minecraft.resource.Resource;
import net.minecraft.util.Identifier;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefCallback;
import org.cef.callback.CefSchemeHandlerFactory;
import org.cef.handler.CefResourceHandler;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;

import java.io.InputStream;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/**
 * Serves the TV OS page (assets/pixeltv/web/...) at {@code https://pixeltv.local/...}.
 * <p>
 * Why a fake https address instead of a file? YouTube refuses to play embedded videos for pages
 * that don't send a normal web referrer ("Error 153"). Serving our page from an https origin
 * makes the embedded player see {@code Referer: https://pixeltv.local/} and play normally.
 * <p>
 * Files are looked up through Minecraft's resource manager first, so a resource pack can
 * restyle the TV by overriding {@code assets/pixeltv/web/themes/*.css} (or anything else).
 */
public final class LocalWebScheme implements CefSchemeHandlerFactory {
    public static final String HOST = "pixeltv.local";
    public static final String ORIGIN = "https://" + HOST;

    @Override
    public CefResourceHandler create(CefBrowser browser, CefFrame frame, String schemeName, CefRequest request) {
        return new Handler(request.getURL());
    }

    private static final class Handler implements CefResourceHandler {
        private final String url;
        private byte[] data;
        private int offset;
        private String mime = "text/plain";
        private int status = 200;

        Handler(String url) {
            this.url = url;
        }

        @Override
        public boolean processRequest(CefRequest request, CefCallback callback) {
            String path;
            try {
                path = URI.create(url).getPath();
            } catch (IllegalArgumentException e) {
                path = "/";
            }
            if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
            path = path.substring(1).toLowerCase(Locale.ROOT);
            if (path.contains("..") || !path.matches("[a-z0-9_./-]+")) {
                fail(400);
            } else {
                data = read(path);
                if (data == null) fail(404);
                else mime = mimeOf(path);
            }
            callback.Continue();
            return true;
        }

        private void fail(int code) {
            status = code;
            data = ("Not found: " + url).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            mime = "text/plain";
        }

        @Override
        public void getResponseHeaders(CefResponse response, IntRef responseLength, StringRef redirectUrl) {
            response.setStatus(status);
            response.setStatusText(status == 200 ? "OK" : "Error");
            response.setMimeType(mime);
            response.setHeaderByName("Access-Control-Allow-Origin", "*", true);
            response.setHeaderByName("Cache-Control", "no-cache", true);
            responseLength.set(data.length);
        }

        @Override
        public boolean readResponse(byte[] dataOut, int bytesToRead, IntRef bytesRead, CefCallback callback) {
            int left = data.length - offset;
            if (left <= 0) {
                bytesRead.set(0);
                return false;
            }
            int n = Math.min(bytesToRead, left);
            System.arraycopy(data, offset, dataOut, 0, n);
            offset += n;
            bytesRead.set(n);
            return true;
        }

        @Override
        public void cancel() {
            data = new byte[0];
        }
    }

    static byte[] read(String path) {
        // 0) a newer JudeTV release that's been downloaded but not loaded yet (see WebFiles)
        byte[] newer = WebFiles.get(path);
        if (newer != null) return newer;
        // 1) resource packs / the mod's own assets through Minecraft's resource manager
        try {
            Optional<Resource> res = MinecraftClient.getInstance().getResourceManager()
                    .getResource(Identifier.of(PixelTv.MOD_ID, "web/" + path));
            if (res.isPresent()) {
                try (InputStream in = res.get().getInputStream()) {
                    return in.readAllBytes();
                }
            }
        } catch (Exception ignored) {
            // fall through to the jar
        }
        // 2) straight from the mod jar
        try (InputStream in = LocalWebScheme.class.getResourceAsStream("/assets/pixeltv/web/" + path)) {
            return in == null ? null : in.readAllBytes();
        } catch (Exception e) {
            PixelTv.LOGGER.warn("Could not read web/{}", path, e);
            return null;
        }
    }

    static String mimeOf(String path) {
        int dot = path.lastIndexOf('.');
        String ext = dot < 0 ? "" : path.substring(dot + 1);
        return switch (ext) {
            case "html", "htm" -> "text/html";
            case "css" -> "text/css";
            case "js" -> "text/javascript";
            case "json" -> "application/json";
            case "svg" -> "image/svg+xml";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "ttf" -> "font/ttf";
            case "woff2" -> "font/woff2";
            case "ogg" -> "audio/ogg";
            default -> "application/octet-stream";
        };
    }
}
