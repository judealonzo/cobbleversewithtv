package com.pixeltv.tv;

import java.util.List;

/**
 * The apps shown in the home screen's scrolling app row, in order.
 * <p>
 * To add a real app later: add an entry here, give it a screen in {@link TvOs} (see how
 * {@code youtube} is handled), and add its view to {@code assets/pixeltv/web/os.js}.
 * Apps with {@code placeholder = true} open an empty "coming soon" screen.
 */
public final class TvApps {
    /**
     * @param url    for website apps: the page the app opens. Null for apps built into JudeTV OS.
     * @param mouse  website apps only: can be browsed with your own mouse and keyboard in
     *               fullscreen, mirrored to everyone else's TV.
     * @param remote website apps only: the remote's arrows move a highlight around the site and
     *               OK clicks it (like YouTube); Back goes back a page, then out of the app.
     */
    public record App(String id, String name, boolean placeholder, String description, String url, boolean mouse, boolean remote) {
        public App(String id, String name, boolean placeholder, String description) {
            this(id, name, placeholder, description, null, false, false);
        }

        /** Mouse and keyboard only: the remote's arrows do nothing on this site. */
        public boolean mouseOnly() {
            return mouse && !remote;
        }

        /** A website shown in the TV's browser and driven with the remote (see TvOs.web). */
        public boolean isWeb() {
            return url != null;
        }
    }

    public static final String YOUTUBE = "youtube";
    public static final String WEATHER = "weather";
    public static final String ANIHOST = "anihost";
    /** Apps that were removed; TVs left on them go back to the home screen. */
    public static final java.util.Set<String> RETIRED = java.util.Set.of("animenexus");

    public static final List<App> APPS = List.of(
            new App(YOUTUBE, "YouTube", false,
                    "Search and watch videos together. Everyone near the TV sees the same video at the same moment."),
            new App(ANIHOST, "AniHost", false,
                    "Watch anime together, no ads. Use the remote like YouTube, or press F for mouse and keyboard. Everyone near the TV sees the same page and the same moment of the episode.",
                    "https://anihosts.xyz/", true, true),
            new App(WEATHER, "Weather", false,
                    "Live weather for this world: current conditions, the in-game time, the moon, and when the rain will start or stop."),
            new App("arcade", "Arcade", true, "Little party games you play with the remote. Coming soon."),
            new App("web", "Web", true, "A simple web browser. Coming soon.")
    );

    public static App get(int index) {
        return APPS.get(Math.max(0, Math.min(APPS.size() - 1, index)));
    }

    public static App byId(String id) {
        for (App a : APPS) if (a.id().equals(id)) return a;
        return null;
    }

    private TvApps() { }
}
