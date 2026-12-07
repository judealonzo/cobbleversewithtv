package com.pixeltv.client.mcef;

import com.pixeltv.PixelTv;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The TV OS web files (pages, styles, the scripts injected into websites) from a newer JudeTV
 * release, used in place of the running jar's copies until the game restarts. This is what lets
 * look-and-feel and website fixes reach a running game the moment a release is downloaded.
 */
public final class WebFiles {
    private static final String PREFIX = "assets/pixeltv/web/";
    private static volatile Map<String, byte[]> override = Map.of();
    private static volatile String version = "";
    private static volatile int generation = 0;

    private WebFiles() { }

    /**
     * Whether a release's web files can run on this version's Java code. {@code web/api.txt} is
     * bumped whenever the TV OS page starts needing something new from the mod; then the new
     * look waits for the restart instead.
     */
    public static boolean compatible(Path jar) {
        try (ZipFile z = new ZipFile(jar.toFile())) {
            ZipEntry e = z.getEntry(PREFIX + "api.txt");
            if (e == null) return false;
            String theirs;
            try (InputStream in = z.getInputStream(e)) {
                theirs = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
            }
            String ours;
            try (InputStream in = WebFiles.class.getResourceAsStream("/" + PREFIX + "api.txt")) {
                if (in == null) return false;
                ours = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
            }
            return !ours.isEmpty() && ours.equals(theirs);
        } catch (IOException e) {
            return false;
        }
    }

    /** Loads the web files out of a downloaded release jar. */
    public static void activate(Path jar, String releaseVersion) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        long total = 0;
        try (ZipFile z = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.startsWith(PREFIX)) continue;
                String path = name.substring(PREFIX.length()).toLowerCase(Locale.ROOT);
                if (path.contains("..") || !path.matches("[a-z0-9_./-]+")) continue;
                try (InputStream in = z.getInputStream(e)) {
                    byte[] b = in.readAllBytes();
                    total += b.length;
                    if (total > 64L * 1024 * 1024) throw new IOException("web files too large");
                    files.put(path, b);
                }
            }
        }
        if (!files.containsKey("index.html")) throw new IOException("release has no TV OS page");
        override = Map.copyOf(files);
        version = releaseVersion;
        generation++;
        PixelTv.LOGGER.info("JudeTV: using the TV OS from {} ({} files) until the game restarts", releaseVersion, files.size());
    }

    /** A file from the newer release, or null to use the normal one. */
    static byte[] get(String path) {
        return override.get(path);
    }

    /** Which release's web files are live ("" = the installed jar's own). */
    public static String version() {
        return version;
    }

    /** Changes every time different web files become live. */
    public static int generation() {
        return generation;
    }
}
