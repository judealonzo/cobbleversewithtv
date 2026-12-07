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
     * @param url   for website apps: the page the app opens. Null for apps built into JudeTV OS.
     * @param mouse website apps only: browsed with your own mouse and keyboard in fullscreen
     *              (the remote's arrows/OK do nothing there), and mirrored to everyone else's TV.
     */
    public record App(String id, String name, boolean placeholder, String description, String url, boolean mouse) {
        public App(String id, String name, boolean placeholder, String description) {
            this(id, name, placeholder, description, null, false);
        }

        /** A website shown in the TV's browser and driven with the remote (see TvOs.web). */
        public boolean isWeb() {
            return url != null;
        }
    }

    public static final String YOUTUBE = "youtube";
    public static final String WEATHER = "weather";
    public static final String ANIME_NEXUS = "animenexus";

    public static final List<App> APPS = List.of(
            new App(YOUTUBE, "YouTube", false,
                    "Search and watch videos together. Everyone near the TV sees the same video at the same moment."),
            new App(ANIME_NEXUS, "Anime Nexus", false,
                    "Watch anime from anime.nexus together. Browse it with your mouse and keyboard in fullscreen; everyone near the TV sees the same page and the same moment of the episode.",
                    "https://anime.nexus/", true),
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
