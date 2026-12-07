package com.pixeltv.client.update;

import com.mojang.brigadier.Command;
import com.pixeltv.PixelTv;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.client.mcef.WebFiles;
import com.pixeltv.update.Updates;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Finds new JudeTV releases on GitHub (see {@link Updates}) while the game runs.
 * <ul>
 * <li>The new release is downloaded in the background.</li>
 * <li>Its TV OS (look, apps, website fixes) goes live on every TV straight away, no restart.</li>
 * <li>A popup on the main menu (or a chat message with an [Install] link in game) offers to
 *     install the rest: the old jar is replaced when Minecraft closes, and the next start runs
 *     the new version. Nobody has to touch the mods folder.</li>
 * </ul>
 */
public final class ClientUpdater {
    private static final SystemToast.Type TOAST = SystemToast.Type.PERIODIC_NOTIFICATION;
    private static ScheduledExecutorService worker;

    /** Downloaded and checked, not installed yet. */
    @Nullable
    private static volatile Updates.Release ready;
    /** The version the main-menu popup / chat link was already shown for this session. */
    private static String askedFor = "";
    private static String toldInGameFor = "";
    private static boolean installing = false;
    private static boolean justUpdated = false;
    private static int titleTicks = 0;

    private ClientUpdater() { }

    public static void init() {
        ClientConfig cfg = ClientConfig.get();
        String installed = Updates.installedVersion();
        if (!cfg.lastRunVersion.isEmpty() && Updates.compare(installed, cfg.lastRunVersion) > 0) justUpdated = true;
        if (!installed.equals(cfg.lastRunVersion)) {
            cfg.lastRunVersion = installed;
            ClientConfig.save();
        }

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("judetv")
                        .then(ClientCommandManager.literal("update").executes(ctx -> {
                            installFromChat();
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(ClientCommandManager.literal("check").executes(ctx -> {
                            ctx.getSource().sendFeedback(Text.literal("[JudeTV] Looking for updates…").formatted(Formatting.GRAY));
                            checkSoon(true);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(ClientCommandManager.literal("version").executes(ctx -> {
                            String live = WebFiles.version();
                            ctx.getSource().sendFeedback(Text.literal("[JudeTV] Running " + Updates.installedVersion()
                                    + (live.isEmpty() ? "" : " (TV screens on " + live + ")")
                                    + (Updates.pendingVersion().isEmpty() ? "" : ", " + Updates.pendingVersion() + " installs when Minecraft closes"))
                                    .formatted(Formatting.GRAY));
                            return Command.SINGLE_SUCCESS;
                        }))));

        ClientTickEvents.END_CLIENT_TICK.register(ClientUpdater::tick);

        if (FabricLoader.getInstance().isDevelopmentEnvironment()) return;
        Updates.resumePendingSwap();
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "JudeTV updates");
            t.setDaemon(true);
            return t;
        });
        if (cfg.autoUpdate) {
            worker.scheduleWithFixedDelay(() -> check(false), 4, Updates.CHECK_EVERY_MS / 1000, TimeUnit.SECONDS);
        }
    }

    private static void checkSoon(boolean manual) {
        if (worker == null) {
            say(Text.literal("[JudeTV] Updates are off in a development build.").formatted(Formatting.GRAY));
            return;
        }
        worker.execute(() -> check(manual));
    }

    /** Runs on the updater thread. */
    private static void check(boolean manual) {
        try {
            String installed = Updates.installedVersion();
            Updates.Release r = Updates.fetchLatest(ClientConfig.get().updateRepo, installed);
            if (r == null) {
                if (manual) say(Text.literal("[JudeTV] You're on the newest version (" + installed + ").").formatted(Formatting.GREEN));
                return;
            }
            Updates.Release had = ready;
            if (had != null && had.version().equals(r.version())) {
                if (manual) MinecraftClient.getInstance().execute(() -> tellInGame(r, true));
                return;
            }
            ready = r;
            // The new TV OS goes live right away (if this version's Java can run it).
            boolean live = false;
            if (!r.version().equals(WebFiles.version()) && WebFiles.compatible(r.jar())) {
                WebFiles.activate(r.jar(), r.version());
                live = true;
            }
            boolean restart = live;
            MinecraftClient.getInstance().execute(() -> {
                if (restart) TvClientManager.restartScreens();
                if (Updates.compare(Updates.pendingVersion().isEmpty() ? "0" : Updates.pendingVersion(), r.version()) >= 0) return;
                tellInGame(r, manual);
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            PixelTv.LOGGER.info("JudeTV: couldn't check for updates ({})", e.toString());
            if (manual) say(Text.literal("[JudeTV] Couldn't reach GitHub: " + e.getMessage()).formatted(Formatting.RED));
        }
    }

    private static void tick(MinecraftClient client) {
        Screen screen = client.currentScreen;
        if (screen instanceof TitleScreen) {
            titleTicks++;
            if (titleTicks == 20 && justUpdated) {
                justUpdated = false;
                SystemToast.show(client.getToastManager(), TOAST, Text.literal("JudeTV updated"),
                        Text.literal("Now running " + Updates.installedVersion()));
            }
            Updates.Release r = ready;
            // A moment after the menu appears, so it doesn't flash in during loading.
            if (r != null && titleTicks > 30 && !askedFor.equals(r.version()) && !installing && !isInstalled(r)) {
                askedFor = r.version();
                client.setScreen(new ConfirmScreen(yes -> {
                    if (yes) install(r, screen);
                    else client.setScreen(screen);
                }, Text.literal("JudeTV update"),
                        Text.literal("JudeTV " + r.version() + " is out (you have " + Updates.installedVersion() + ").\n\n"
                                + "Install it now? The old version is removed automatically and the new one "
                                + "loads the next time you start Minecraft."),
                        Text.literal("Install"), Text.literal("Later")));
            }
        } else {
            titleTicks = 0;
        }
        if (client.player != null && justUpdated) {
            justUpdated = false;
            SystemToast.show(client.getToastManager(), TOAST, Text.literal("JudeTV updated"),
                    Text.literal("Now running " + Updates.installedVersion()));
        }
        Updates.Release r = ready;
        if (r != null && client.player != null && !toldInGameFor.equals(r.version()) && !isInstalled(r) && !installing) {
            tellInGame(r, false);
        }
    }

    private static boolean isInstalled(Updates.Release r) {
        String p = Updates.pendingVersion();
        return !p.isEmpty() && Updates.compare(p, r.version()) >= 0;
    }

    /** In a world: a toast plus a chat line with an [Install] link (runs /judetv update). */
    private static void tellInGame(Updates.Release r, boolean force) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || installing || isInstalled(r)) return;
        if (!force && toldInGameFor.equals(r.version())) return;
        toldInGameFor = r.version();
        SystemToast.show(client.getToastManager(), TOAST, Text.literal("JudeTV " + r.version() + " is ready"),
                Text.literal("Click [Install] in chat"));
        MutableText link = Text.literal("[Install]").setStyle(Style.EMPTY.withColor(Formatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/judetv update"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Text.literal("Replaces the old JudeTV jar when Minecraft closes"))));
        client.player.sendMessage(Text.literal("[JudeTV] Update " + r.version() + " is ready"
                        + (r.version().equals(WebFiles.version()) ? " (the TVs already show its new screens). " : ". "))
                .formatted(Formatting.GOLD).append(link), false);
    }

    private static void installFromChat() {
        Updates.Release r = ready;
        if (r == null) {
            say(Text.literal("[JudeTV] No update waiting. Checking GitHub…").formatted(Formatting.GRAY));
            checkSoon(true);
            return;
        }
        if (isInstalled(r)) {
            say(Text.literal("[JudeTV] " + r.version() + " is already installed; it loads next time you start Minecraft.").formatted(Formatting.GREEN));
            return;
        }
        install(r, null);
    }

    private static void install(Updates.Release r, @Nullable Screen back) {
        if (installing || worker == null) return;
        installing = true;
        MinecraftClient client = MinecraftClient.getInstance();
        worker.execute(() -> {
            String error = null;
            try {
                Updates.install(r);
            } catch (Exception e) {
                PixelTv.LOGGER.warn("JudeTV: couldn't install {}", r.version(), e);
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            String err = error;
            client.execute(() -> {
                installing = false;
                if (err != null) {
                    say(Text.literal("[JudeTV] Couldn't install " + r.version() + ": " + err).formatted(Formatting.RED));
                    if (back != null) client.setScreen(back);
                    return;
                }
                if (back != null) {
                    client.setScreen(new ConfirmScreen(quit -> {
                        if (quit) client.scheduleStop();
                        else client.setScreen(back);
                    }, Text.literal("JudeTV " + r.version() + " installed"),
                            Text.literal("It loads the next time you start Minecraft"
                                    + (r.version().equals(WebFiles.version()) ? " (the TV screens already use it)." : ".")
                                    + "\nYou can keep playing until then."),
                            Text.literal("Quit Minecraft"), ScreenTexts.BACK));
                } else {
                    say(Text.literal("[JudeTV] " + r.version() + " installed. It loads the next time you start Minecraft"
                            + (r.version().equals(WebFiles.version()) ? " (the TVs already use its new screens)." : ".")).formatted(Formatting.GREEN));
                }
            });
        });
    }

    private static void say(Text text) {
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            if (client.player != null) client.player.sendMessage(text, false);
        });
    }
}
