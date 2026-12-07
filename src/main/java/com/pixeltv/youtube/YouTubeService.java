package com.pixeltv.youtube;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pixeltv.PixelTv;
import com.pixeltv.config.ServerConfig;
import com.pixeltv.tv.VideoEntry;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Server-side YouTube lookups. Searches run on the server (not on each client) so that all
 * players see exactly the same results in exactly the same order.
 * <p>
 * By default this talks to YouTube's public web endpoint (no key needed). If the server owner
 * sets {@code youtubeApiKey} in config/pixeltv-server.json, the official Data API is used instead.
 */
public final class YouTubeService {
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    /** Don't hammer YouTube: at most 3 requests in flight for the whole server. */
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "JudeTV-YouTube");
        t.setDaemon(true);
        return t;
    });

    private record Cached(YouTubeParser.Page page, long at) { }

    private static final Map<String, Cached> CACHE = new ConcurrentHashMap<>();

    public static CompletableFuture<YouTubeParser.Page> search(String query, String continuation) {
        ServerConfig cfg = ServerConfig.get();
        String key = query + "\u0000" + (continuation == null ? "" : continuation);
        Cached c = CACHE.get(key);
        long ttl = Math.max(1, cfg.cacheMinutes) * 60_000L;
        if (c != null && System.currentTimeMillis() - c.at() < ttl) return CompletableFuture.completedFuture(c.page());

        // A pasted link plays that exact video.
        if (continuation == null || continuation.isEmpty()) {
            String id = YouTubeParser.extractVideoId(query);
            if (id != null) {
                return details(id).thenApply(v -> new YouTubeParser.Page(v == null ? List.of() : List.of(v), ""));
            }
        }

        CompletableFuture<YouTubeParser.Page> f = cfg.youtubeApiKey != null && !cfg.youtubeApiKey.isBlank()
                ? dataApiSearch(query, continuation, cfg)
                : innertubeSearch(query, continuation, cfg);
        return f.thenApply(page -> {
            if (!page.videos().isEmpty()) CACHE.put(key, new Cached(page, System.currentTimeMillis()));
            if (CACHE.size() > 300) CACHE.clear();
            return page;
        });
    }

    /** Title, channel and length for one video. Completes with null if nothing could be found. */
    public static CompletableFuture<VideoEntry> details(String id) {
        ServerConfig cfg = ServerConfig.get();
        JsonObject body = context(cfg);
        body.addProperty("videoId", id);
        return post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", body, cfg)
                .thenApply(json -> YouTubeParser.parsePlayerDetails(json.getAsJsonObject(), id))
                .exceptionally(t -> null)
                .thenCompose(v -> v != null && !v.title().isEmpty()
                        ? CompletableFuture.completedFuture(v)
                        : oembed(id));
    }

    // ------------------------------------------------------------------ innertube (no key)

    private static JsonObject context(ServerConfig cfg) {
        JsonObject client = new JsonObject();
        client.addProperty("clientName", "WEB");
        client.addProperty("clientVersion", cfg.innertubeClientVersion);
        client.addProperty("hl", cfg.language);
        client.addProperty("gl", cfg.region);
        JsonObject ctx = new JsonObject();
        ctx.add("client", client);
        JsonObject body = new JsonObject();
        body.add("context", ctx);
        return body;
    }

    private static CompletableFuture<YouTubeParser.Page> innertubeSearch(String query, String continuation, ServerConfig cfg) {
        JsonObject body = context(cfg);
        if (continuation != null && !continuation.isEmpty()) {
            body.addProperty("continuation", continuation);
        } else {
            body.addProperty("query", query);
            body.addProperty("params", "EgIQAQ%3D%3D"); // "videos only" filter
        }
        return post("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", body, cfg)
                .thenApply(YouTubeParser::parseSearch);
    }

    private static CompletableFuture<JsonElement> post(String url, JsonObject body, ServerConfig cfg) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json")
                .header("User-Agent", UA)
                .header("Accept-Language", cfg.language)
                .header("Origin", "https://www.youtube.com")
                .header("X-YouTube-Client-Name", "1")
                .header("X-YouTube-Client-Version", cfg.innertubeClientVersion)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return send(req);
    }

    private static CompletableFuture<JsonElement> send(HttpRequest req) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (res.statusCode() / 100 != 2) {
                    throw new IllegalStateException("HTTP " + res.statusCode() + " from " + req.uri().getHost());
                }
                return JsonParser.parseString(res.body());
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, POOL);
    }

    private static CompletableFuture<VideoEntry> oembed(String id) {
        String url = "https://www.youtube.com/oembed?format=json&url="
                + URLEncoder.encode("https://www.youtube.com/watch?v=" + id, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("User-Agent", UA).GET().build();
        return send(req).thenApply(json -> {
            JsonObject o = json.getAsJsonObject();
            return new VideoEntry(id, YouTubeParser.str(o, "title"), YouTubeParser.str(o, "author_name"), 0, "", "", false);
        }).exceptionally(t -> {
            PixelTv.LOGGER.warn("Could not look up video {}: {}", id, t.getMessage());
            return null;
        });
    }

    // ------------------------------------------------------------------ YouTube Data API v3 (optional)

    private static CompletableFuture<YouTubeParser.Page> dataApiSearch(String query, String pageToken, ServerConfig cfg) {
        StringBuilder url = new StringBuilder("https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&maxResults=24")
                .append("&q=").append(enc(query))
                .append("&regionCode=").append(enc(cfg.region))
                .append("&relevanceLanguage=").append(enc(cfg.language))
                .append("&key=").append(enc(cfg.youtubeApiKey));
        if (pageToken != null && !pageToken.isEmpty()) url.append("&pageToken=").append(enc(pageToken));
        return send(HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(12)).GET().build())
                .thenCompose(json -> {
                    JsonObject root = json.getAsJsonObject();
                    List<VideoEntry> base = new ArrayList<>();
                    for (JsonElement item : YouTubeParser.arr(root, "items")) {
                        JsonObject it = item.getAsJsonObject();
                        String id = YouTubeParser.str(YouTubeParser.obj(it, "id"), "videoId");
                        JsonObject sn = YouTubeParser.obj(it, "snippet");
                        boolean live = "live".equals(YouTubeParser.str(sn, "liveBroadcastContent"));
                        base.add(new VideoEntry(id, YouTubeParser.unescapeHtml(YouTubeParser.str(sn, "title")),
                                YouTubeParser.unescapeHtml(YouTubeParser.str(sn, "channelTitle")), 0, "", "", live));
                    }
                    String next = YouTubeParser.str(root, "nextPageToken");
                    if (base.isEmpty()) return CompletableFuture.completedFuture(new YouTubeParser.Page(base, next));
                    StringBuilder ids = new StringBuilder();
                    for (VideoEntry v : base) ids.append(ids.isEmpty() ? "" : ",").append(v.id());
                    String vurl = "https://www.googleapis.com/youtube/v3/videos?part=contentDetails,statistics&id="
                            + enc(ids.toString()) + "&key=" + enc(cfg.youtubeApiKey);
                    return send(HttpRequest.newBuilder(URI.create(vurl)).timeout(Duration.ofSeconds(12)).GET().build())
                            .thenApply(vjson -> {
                                Map<String, JsonObject> byId = new HashMap<>();
                                JsonArray items = YouTubeParser.arr(vjson.getAsJsonObject(), "items");
                                for (JsonElement e : items) {
                                    JsonObject o = e.getAsJsonObject();
                                    byId.put(YouTubeParser.str(o, "id"), o);
                                }
                                List<VideoEntry> out = new ArrayList<>();
                                for (VideoEntry v : base) {
                                    JsonObject d = byId.get(v.id());
                                    if (d == null) { out.add(v); continue; }
                                    int dur = VideoEntry.parseIsoDuration(YouTubeParser.str(YouTubeParser.obj(d, "contentDetails"), "duration"));
                                    String views = YouTubeParser.str(YouTubeParser.obj(d, "statistics"), "viewCount");
                                    out.add(new VideoEntry(v.id(), v.title(), v.channel(), v.live() ? 0 : dur,
                                            views.isEmpty() ? "" : YouTubeParser.compactCount(views) + " views", "", v.live()));
                                }
                                return new YouTubeParser.Page(out, next);
                            });
                });
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private YouTubeService() { }
}
