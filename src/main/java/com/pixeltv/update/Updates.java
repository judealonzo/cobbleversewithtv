package com.pixeltv.update;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pixeltv.PixelTv;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * JudeTV updates from GitHub releases, shared by the client and the dedicated server.
 *
 * <p>Publishing a release on GitHub (tag {@code v1.9.0}) makes the GitHub Action build
 * {@code judetv-1.9.0.jar} and attach it to the release. Games then find it here: the jar is
 * downloaded over HTTPS from that repository only, checked (it must be a JudeTV jar of exactly
 * that version), kept in {@code config/pixeltv/updates/}, and swapped in for the old jar the
 * moment the game / server closes. The next start runs the new version.
 */
public final class Updates {
    public static final String DEFAULT_REPO = "judealonzo/cobbleversewithtv";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private static final Set<Path> SWAPS = new HashSet<>();
    /** How often games and servers look for a new release. */
    public static final long CHECK_EVERY_MS = 30L * 60 * 1000;

    /** A release that's been downloaded and checked. */
    public record Release(String version, String fileName, Path jar) { }

    private Updates() { }

    // ================================================================== this install

    public static String installedVersion() {
        return FabricLoader.getInstance().getModContainer(PixelTv.MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("0");
    }

    /** The JudeTV jar this game loaded (empty in a dev environment, where there's no jar). */
    public static Optional<Path> installedJar() {
        Optional<ModContainer> c = FabricLoader.getInstance().getModContainer(PixelTv.MOD_ID);
        if (c.isEmpty()) return Optional.empty();
        ModOrigin origin = c.get().getOrigin();
        if (origin.getKind() != ModOrigin.Kind.PATH) return Optional.empty();
        List<Path> paths = origin.getPaths();
        if (paths.size() != 1) return Optional.empty();
        Path p = paths.get(0);
        return Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") ? Optional.of(p) : Optional.empty();
    }

    public static Path cacheDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("pixeltv").resolve("updates");
    }

    /** Compares versions like 1.10.0 and 1.9.2 by their numbers (1.10 is newer). */
    public static int compare(String a, String b) {
        String[] x = a.split("[.+-]"), y = b.split("[.+-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D", "").isEmpty() ? "0" : s.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ================================================================== GitHub

    /**
     * Looks at the repository's latest release. Returns it once its jar is downloaded and checked,
     * or null if it isn't newer than what's installed (or its jar isn't attached yet: the GitHub
     * Action takes a few minutes after a release is published).
     */
    @Nullable
    public static Release fetchLatest(String repo, String installed) throws IOException, InterruptedException {
        if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) throw new IOException("bad repository name: " + repo);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + repo + "/releases/latest"))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "JudeTV-updater")
                .timeout(Duration.ofSeconds(20))
                .GET().build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 404) return null; // no releases yet
        if (res.statusCode() != 200) throw new IOException("GitHub answered " + res.statusCode());
        JsonObject rel = JsonParser.parseString(res.body()).getAsJsonObject();
        String tag = str(rel, "tag_name");
        String version = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
        if (version.isEmpty() || compare(version, installed) <= 0) return null;

        String want = "judetv-" + version + ".jar";
        if (!rel.has("assets")) return null;
        for (JsonElement e : rel.getAsJsonArray("assets")) {
            JsonObject a = e.getAsJsonObject();
            if (!want.equalsIgnoreCase(str(a, "name"))) continue;
            String url = str(a, "browser_download_url");
            long size = a.has("size") ? a.get("size").getAsLong() : -1;
            String digest = str(a, "digest"); // "sha256:...", when GitHub provides it
            if (!url.startsWith("https://github.com/" + repo + "/releases/download/")) throw new IOException("unexpected download address");
            Path jar = download(url, want, size, digest);
            check(jar, version);
            return new Release(version, want, jar);
        }
        return null;
    }

    private static Path download(String url, String name, long size, String digest) throws IOException, InterruptedException {
        Path dir = cacheDir();
        Files.createDirectories(dir);
        Path out = dir.resolve(name);
        String sha = digest.startsWith("sha256:") ? digest.substring(7).toLowerCase(Locale.ROOT) : "";
        if (Files.isRegularFile(out) && (size < 0 || Files.size(out) == size) && (sha.isEmpty() || sha.equals(sha256(out)))) return out;
        Path tmp = dir.resolve(name + ".part");
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "JudeTV-updater")
                .timeout(Duration.ofMinutes(5))
                .GET().build();
        HttpResponse<Path> res = HTTP.send(req, HttpResponse.BodyHandlers.ofFile(tmp));
        if (res.statusCode() != 200) {
            Files.deleteIfExists(tmp);
            throw new IOException("download answered " + res.statusCode());
        }
        if (size >= 0 && Files.size(tmp) != size) {
            Files.deleteIfExists(tmp);
            throw new IOException("download was incomplete");
        }
        if (!sha.isEmpty() && !sha.equals(sha256(tmp))) {
            Files.deleteIfExists(tmp);
            throw new IOException("download didn't match GitHub's checksum");
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        return out;
    }

    /** It has to be a JudeTV jar of exactly the version the release says. */
    private static void check(Path jar, String version) throws IOException {
        try (ZipFile z = new ZipFile(jar.toFile())) {
            ZipEntry e = z.getEntry("fabric.mod.json");
            if (e == null) throw new IOException("not a Fabric mod");
            String json;
            try (InputStream in = z.getInputStream(e)) {
                json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            if (!PixelTv.MOD_ID.equals(str(o, "id"))) throw new IOException("not JudeTV");
            if (!version.equals(str(o, "version"))) throw new IOException("version inside is " + str(o, "version"));
        } catch (IOException e) {
            Files.deleteIfExists(jar);
            throw e;
        } catch (RuntimeException e) {
            Files.deleteIfExists(jar);
            throw new IOException("unreadable jar", e);
        }
    }

    // ================================================================== installing

    /**
     * Gets the new jar ready next to the old one ({@code judetv-X.jar.pending}, which Fabric
     * ignores). It replaces the old jar the moment this game / server closes, so nothing is
     * swapped while the running game is still reading its jar.
     */
    public static void install(Release r) throws IOException {
        Path old = installedJar().orElseThrow(() -> new IOException("can't find the installed JudeTV jar"));
        Path dir = old.getParent();
        Path finalJar = dir.resolve(r.fileName());
        Path pending = dir.resolve(r.fileName() + ".pending");
        Path tmp = dir.resolve(r.fileName() + ".pending.part");
        Files.copy(r.jar(), tmp, StandardCopyOption.REPLACE_EXISTING);
        Files.move(tmp, pending, StandardCopyOption.REPLACE_EXISTING);
        swapOnExit(old, pending, finalJar);
        PixelTv.LOGGER.info("JudeTV {} is ready and replaces {} when the game closes", r.version(), old.getFileName());
    }

    /** The version waiting to replace this one when the game closes, or "" if none. */
    public static String pendingVersion() {
        synchronized (SWAPS) {
            String best = "";
            for (Path p : SWAPS) {
                String v = versionOfPending(p.getFileName().toString());
                if (best.isEmpty() || compare(v, best) > 0) best = v;
            }
            return best;
        }
    }

    private static String versionOfPending(String name) {
        String fileName = name.substring(0, name.length() - ".pending".length());
        return fileName.substring("judetv-".length(), fileName.length() - ".jar".length());
    }

    /** An update downloaded last time that didn't get swapped in (game was killed): try again at exit. */
    public static void resumePendingSwap() {
        Optional<Path> old = installedJar();
        if (old.isEmpty()) return;
        String installed = installedVersion();
        try (var files = Files.list(old.get().getParent())) {
            for (Path p : files.toList()) {
                String n = p.getFileName().toString();
                String lower = n.toLowerCase(Locale.ROOT);
                if (!lower.startsWith("judetv-") || !(lower.endsWith(".jar.pending") || lower.endsWith(".jar.pending.part"))) continue;
                if (lower.endsWith(".part") || compare(versionOfPending(n), installed) <= 0) {
                    Files.deleteIfExists(p);
                } else {
                    swapOnExit(old.get(), p, p.resolveSibling(n.substring(0, n.length() - ".pending".length())));
                }
            }
        } catch (IOException | RuntimeException e) {
            PixelTv.LOGGER.debug("Couldn't look for a pending JudeTV update", e);
        }
    }

    private static void swapOnExit(Path old, Path pending, Path finalJar) {
        synchronized (SWAPS) {
            // Only the newest pending update is swapped in; older ones are cleared away.
            for (Path other : new java.util.ArrayList<>(SWAPS)) {
                if (other.equals(pending)) return;
                if (compare(versionOfPending(other.getFileName().toString()), versionOfPending(pending.getFileName().toString())) >= 0) {
                    try {
                        Files.deleteIfExists(pending);
                    } catch (IOException ignored) {
                        // harmless
                    }
                    return;
                }
            }
            SWAPS.add(pending);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            synchronized (SWAPS) {
                // A newer update replaced this one while the game was running.
                boolean newest = SWAPS.stream().noneMatch(o -> compare(versionOfPending(o.getFileName().toString()),
                        versionOfPending(pending.getFileName().toString())) > 0);
                if (!newest) {
                    try {
                        Files.deleteIfExists(pending);
                    } catch (IOException ignored) {
                        // harmless
                    }
                    return;
                }
            }
            if (isWindows()) swapWithHelper(old, pending, finalJar);
            else swapNow(old, pending, finalJar);
        }, "JudeTV update swap"));
    }

    /** Linux / macOS: files can be replaced even while open, so just do it on the way out. */
    private static void swapNow(Path old, Path pending, Path finalJar) {
        try {
            if (!Files.exists(pending)) return;
            Files.move(pending, finalJar, StandardCopyOption.REPLACE_EXISTING);
            if (!old.equals(finalJar)) {
                try {
                    Files.deleteIfExists(old);
                } catch (IOException e) {
                    // Never leave two copies of JudeTV in the mods folder (Fabric refuses to start).
                    Files.move(finalJar, pending, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (Throwable ignored) {
            // the next start tries again (resumePendingSwap)
        }
    }

    /**
     * Windows keeps the running jar locked, so a tiny hidden helper waits for this game to exit,
     * deletes the old jar and renames the new one into place.
     */
    private static void swapWithHelper(Path old, Path pending, Path finalJar) {
        try {
            long pid = ProcessHandle.current().pid();
            String o = ps(old), p = ps(pending), f = ps(finalJar);
            String script = "$ErrorActionPreference='SilentlyContinue';"
                    + "Wait-Process -Id " + pid + " -Timeout 180;"
                    + "if(-not (Test-Path -LiteralPath " + p + ")){exit};"
                    + "for($i=0;$i -lt 120;$i++){ if(-not (Test-Path -LiteralPath " + o + ")){break}; "
                    + "try{ Remove-Item -LiteralPath " + o + " -Force -ErrorAction Stop; break }catch{ Start-Sleep -Milliseconds 500 } };"
                    + "if(-not (Test-Path -LiteralPath " + o + ")){ Move-Item -LiteralPath " + p + " -Destination " + f + " -Force }";
            new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-WindowStyle", "Hidden", "-Command", script)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (Throwable t) {
            // the next start tries again (resumePendingSwap)
        }
    }

    private static String ps(Path p) {
        return "'" + p.toAbsolutePath().toString().replace("'", "''") + "'";
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    // ================================================================== helpers

    private static String str(JsonObject o, String key) {
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    static String sha256(Path p) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(p)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
