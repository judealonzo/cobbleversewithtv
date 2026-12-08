package com.pixeltv.client;

import com.pixeltv.block.TvBlock;
import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.block.TvGeometry;
import com.pixeltv.client.mcef.McefGate;
import com.pixeltv.net.Payloads;
import com.pixeltv.tv.TvApps;
import com.pixeltv.tv.TvState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundCategory;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Client side of every TV in range: owns the browser tabs, forwards each server state update
 * into the TV page immediately, and keeps the YouTube player on the shared clock.
 * Clients never decide anything about the TV themselves; they only display the server's state.
 */
public final class TvClientManager {

    static final class View {
        final BlockPos pos;
        @Nullable TvScreen screen;
        boolean wasPowered;
        long offAnimUntil;
        long lastResync;
        String reportedDurationFor = "";
        String reportedErrorFor = "";
        /** When the TV's block entity went away (0 = it's there). See untrack(). */
        long unloadedAt = 0;
        /** Last time the TV was drawn on this player's screen (see onDrawn). */
        long drawnAt = 0;
        // Restarting a broken picture (see TvScreen.brokenReason), with a back-off.
        int restarts = 0;
        long restartWindowStart = 0, nextCreateAt = 0;

        View(BlockPos pos) {
            this.pos = pos;
        }

        void closeScreen() {
            if (screen != null) {
                screen.close();
                screen = null;
            }
        }
    }

    private static final Map<BlockPos, View> VIEWS = new HashMap<>();
    private static int ticks = 0;
    private static boolean warnedNoMcef = false;
    /** The TV currently being watched through the remote / zoom / fullscreen screen. */
    @Nullable private static BlockPos focused = null;
    private static boolean focusedFullscreen = false;

    // ================================================================== lifecycle

    public static void track(TvBlockEntity be) {
        View v = VIEWS.computeIfAbsent(be.getPos().toImmutable(), View::new);
        v.unloadedAt = 0;
        v.wasPowered = be.getState().powered;
    }

    /**
     * The TV's block entity was unloaded. When the server re-sends the chunk (which happens when a
     * player lags or moves fast) it comes straight back, and closing the browser here used to
     * restart the TV: a black flash and a burst of full volume from the fresh YouTube player.
     * So the picture is kept for a few seconds, and only dropped if the TV doesn't come back
     * (tick() closes it right away if the TV was actually broken).
     */
    public static void untrack(TvBlockEntity be) {
        View v = VIEWS.get(be.getPos());
        if (v != null && v.unloadedAt == 0) v.unloadedAt = System.currentTimeMillis();
    }

    private static long lastFrameNanos = 0;

    /** The TV at pos was just drawn in the world (it's in view). */
    public static void onDrawn(BlockPos pos) {
        View v = VIEWS.get(pos);
        if (v != null) v.drawnAt = System.currentTimeMillis();
    }

    /** Called at the start of every rendered world frame. */
    public static void onFrame() {
        lastFrameNanos = System.nanoTime();
    }

    public static void clear() {
        VIEWS.values().forEach(View::closeScreen);
        VIEWS.clear();
        focused = null;
    }

    /** The player asked to reload this TV's picture (right-click menu). Logs what it looked like. */
    public static void reloadScreen(BlockPos pos) {
        View v = VIEWS.get(pos);
        if (v == null) return;
        com.pixeltv.PixelTv.LOGGER.info("JudeTV: picture of the TV at {} reloaded by hand ({})", pos.toShortString(),
                v.screen == null ? "no picture yet" : v.screen.describe());
        v.closeScreen();
        v.nextCreateAt = 0;
    }

    /** Close every TV picture; they're made again (with the current settings) on the next tick. */
    public static void restartScreens() {
        VIEWS.values().forEach(View::closeScreen);
    }

    public static void setFocused(@Nullable BlockPos pos, boolean fullscreen) {
        focused = pos;
        focusedFullscreen = fullscreen;
    }

    @Nullable
    public static TvBlockEntity get(BlockPos pos) {
        World world = MinecraftClient.getInstance().world;
        if (world == null) return null;
        return world.getBlockEntity(pos) instanceof TvBlockEntity tv ? tv : null;
    }

    public static Set<BlockPos> trackedPositions() {
        return new HashSet<>(VIEWS.keySet());
    }

    @Nullable
    public static TvScreen screenFor(BlockPos pos) {
        View v = VIEWS.get(pos);
        return v == null ? null : v.screen;
    }

    /** True while the TV should still show its picture (on, or playing the CRT switch-off). */
    public static boolean isLit(TvBlockEntity be) {
        View v = VIEWS.get(be.getPos());
        return be.getState().powered || (v != null && System.currentTimeMillis() < v.offAnimUntil);
    }

    // ================================================================== state updates

    /** Called (on the client thread) whenever the server sends a new state for a TV. */
    public static void onStateChanged(TvBlockEntity be) {
        View v = VIEWS.computeIfAbsent(be.getPos().toImmutable(), View::new);
        TvState s = be.getState();
        if (v.wasPowered && !s.powered) v.offAnimUntil = System.currentTimeMillis() + 1700;
        v.wasPowered = s.powered;
        push(v, be);
    }

    public static void onPageReady(TvScreen screen) {
        for (View v : VIEWS.values()) {
            if (v.screen == screen) {
                TvBlockEntity be = get(v.pos);
                if (be != null) push(v, be);
            }
        }
    }

    private static void push(View v, TvBlockEntity be) {
        if (v.screen != null) updateWeb(v, be, -1);
        if (v.screen == null || !v.screen.isReady()) return;
        String json = be.getState().toJson(ClientClock.serverNow()).toString();
        v.screen.runPage("window.pixeltv&&pixeltv.setState(" + json + ")");
    }

    /** The website app open on this TV for this player, if any. */
    @Nullable
    public static WebAppView webAppFor(BlockPos pos) {
        View v = VIEWS.get(pos);
        return v == null || v.screen == null ? null : v.screen.webApp();
    }

    /** Someone else's mouse/keyboard on a website app, relayed by the server. */
    public static void onWebInput(Payloads.WebInputS2C p) {
        WebAppView w = webAppFor(p.pos());
        if (w != null) w.mirror(p.kind(), p.a(), p.b(), p.c(), p.key());
    }

    /** Open/close the website app to match the state, then let it follow the server. */
    private static void updateWeb(View v, TvBlockEntity be, int tickCount) {
        if (v.screen == null) return;
        TvState s = be.getState();
        TvApps.App app = TvApps.byId(s.appId);
        boolean web = s.powered && s.screen == TvState.Screen.APP && app != null && app.isWeb();
        v.screen.setWebApp(web ? app.url() : null, s.webUrl, web && app.mouse(), web && app.remote());
        WebAppView w = v.screen.webApp();
        if (w == null) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        boolean leader = client.player.getUuid().equals(s.webLeader);
        Vec3d eye = client.gameRenderer.getCamera().getPos();
        w.update(s, ClientClock.serverNow(), volumeFor(v, be, eye, ClientConfig.get(), client), leader, tickCount);
        v.screen.setWebReady(w.hasPicture());
    }

    public static void onVideoDuration(TvScreen screen, String videoId, double seconds, boolean live) {
        View v = viewOf(screen);
        TvBlockEntity be = v == null ? null : get(v.pos);
        if (be == null) return;
        TvState s = be.getState();
        if (s.video == null || !s.video.id().equals(videoId) || s.video.durationSec() > 0) return;
        if (v.reportedDurationFor.equals(videoId)) return;
        v.reportedDurationFor = videoId;
        if (ClientPlayNetworking.canSend(Payloads.DurationC2S.ID)) {
            ClientPlayNetworking.send(new Payloads.DurationC2S(v.pos, videoId, (int) Math.round(seconds), live));
        }
    }

    public static void onVideoError(TvScreen screen, String videoId, String message) {
        View v = viewOf(screen);
        TvBlockEntity be = v == null ? null : get(v.pos);
        if (be == null || v.screen == null) return;
        TvState s = be.getState();
        if (s.video == null || !s.video.id().equals(videoId)) return;
        String friendly = message.toLowerCase().contains("unavailable") || message.contains("150") || message.contains("101")
                ? "This video's owner doesn't allow it to play outside YouTube. Skipping…"
                : "This video can't play on the TV. Skipping…";
        v.screen.runPage("window.pixeltv&&pixeltv.videoError(" + quote(friendly) + ")");
        if (!v.reportedErrorFor.equals(videoId) && ClientPlayNetworking.canSend(Payloads.VideoErrorC2S.ID)) {
            v.reportedErrorFor = videoId;
            ClientPlayNetworking.send(new Payloads.VideoErrorC2S(v.pos, videoId, message.length() > 190 ? message.substring(0, 190) : message));
        }
    }

    private static String quote(String s) {
        return new com.google.gson.JsonPrimitive(s).toString();
    }

    @Nullable
    private static View viewOf(TvScreen screen) {
        for (View v : VIEWS.values()) if (v.screen == screen) return v;
        return null;
    }

    // ================================================================== per tick

    public static void tick(MinecraftClient client) {
        if (client.world == null || client.player == null) {
            if (!VIEWS.isEmpty()) clear();
            return;
        }
        ticks++;
        if (VIEWS.isEmpty()) return;
        ClientClock.tick();
        ClientConfig cfg = ClientConfig.get();
        boolean mcef = PixelTvClient.hasMcef() && McefGate.isAvailable();
        if (!PixelTvClient.hasMcef() && !warnedNoMcef) {
            warnedNoMcef = true;
            client.player.sendMessage(Text.literal("[JudeTV] Install the MCEF mod to see pictures on TVs.").formatted(Formatting.GOLD), false);
        }

        Vec3d eye = client.gameRenderer.getCamera().getPos();
        long now = System.currentTimeMillis();

        // Minimized / alt-tabbed (the game then draws very few frames): give Chromium its turn
        // anyway. Not while the game itself is lagging: that would only add to the load.
        if (mcef && !client.isWindowFocused() && System.nanoTime() - lastFrameNanos > 90_000_000L) McefGate.pump();

        // Drop TVs whose block entity is gone for good (broken, or out of range for a while).
        Set<View> keepAlive = new HashSet<>();
        VIEWS.values().removeIf(v -> {
            if (get(v.pos) != null) {
                v.unloadedAt = 0;
                return false;
            }
            boolean chunkLoaded = client.world.getChunkManager().isChunkLoaded(v.pos.getX() >> 4, v.pos.getZ() >> 4);
            boolean broken = chunkLoaded && !(client.world.getBlockState(v.pos).getBlock() instanceof TvBlock);
            if (v.unloadedAt == 0) v.unloadedAt = now;
            if (broken || now - v.unloadedAt > 4000) {
                v.closeScreen();
                return true;
            }
            keepAlive.add(v); // probably a chunk being re-sent: keep the picture running
            return false;
        });

        // Which TVs get a live picture: the one you're watching, then the closest lit ones.
        List<View> candidates = new ArrayList<>();
        for (View v : VIEWS.values()) {
            TvBlockEntity be = get(v.pos);
            if (be == null) continue;
            if (be.needsResync && now - v.lastResync > 1500 && ClientPlayNetworking.canSend(Payloads.ResyncC2S.ID)) {
                v.lastResync = now;
                ClientPlayNetworking.send(new Payloads.ResyncC2S(v.pos));
            }
            boolean lit = be.getState().powered || now < v.offAnimUntil;
            double d = Vec3d.ofCenter(v.pos).distanceTo(eye);
            if (lit && (d <= cfg.activeRange || v.pos.equals(focused))) candidates.add(v);
        }
        candidates.sort(Comparator.comparingDouble(v -> v.pos.equals(focused) ? -1 : Vec3d.ofCenter(v.pos).squaredDistanceTo(eye)));
        Set<View> wanted = new HashSet<>(candidates.subList(0, Math.min(candidates.size(), Math.max(1, cfg.maxActiveTvs))));

        for (View v : VIEWS.values()) {
            if (keepAlive.contains(v)) continue;
            if (wanted.contains(v) && mcef) {
                String broken = v.screen == null ? null : v.screen.brokenReason();
                if (broken != null) {
                    // Chromium's tab crashed or froze (low memory, alt-tabbing on some systems...):
                    // throw it away and make a fresh one, which picks up the TV's state again.
                    com.pixeltv.PixelTv.LOGGER.warn("JudeTV: restarting the picture of the TV at {} ({})", v.pos.toShortString(), broken);
                    v.closeScreen();
                    if (now - v.restartWindowStart > 60_000) {
                        v.restartWindowStart = now;
                        v.restarts = 0;
                    }
                    v.restarts++;
                    // Straight back, unless it keeps breaking (then give it a short rest).
                    v.nextCreateAt = now + (v.restarts > 5 ? 10_000 : 500);
                }
                if (v.screen == null && now >= v.nextCreateAt) v.screen = McefGate.create(v.pos);
            } else {
                v.closeScreen();
            }
        }

        // Keep each live TV's page and video on the server's clock.
        for (View v : wanted) {
            // Only copy pictures into the game for TVs you can actually see (or are watching).
            if (v.screen != null) v.screen.setLive(now - v.drawnAt < 1000 || v.pos.equals(focused));
            if (v.screen == null || !v.screen.isReady()) continue;
            TvBlockEntity be = get(v.pos);
            if (be == null) continue;
            TvState s = be.getState();
            long serverNow = ClientClock.serverNow();
            if (ticks % 20 == 0) v.screen.heartbeat(serverNow);
            updateWeb(v, be, ticks);
            if (ticks % 5 == 0 && s.powered && s.video != null && s.screen == TvState.Screen.APP
                    && TvApps.YOUTUBE.equals(s.appId) && s.ytPage == TvState.YtPage.PLAYER) {
                boolean started = s.playing && serverNow >= s.anchorServerMs;
                double target = s.video.live() ? -1 : (started ? s.positionAt(serverNow) : s.anchorPos);
                v.screen.syncVideo(target, started, volumeFor(v, be, eye, cfg, client), s.captions, s.video.id());
            }
        }
    }

    /** TV volume (or your own, if you turned that on) × distance fade × your Minecraft volume sliders. */
    private static double volumeFor(View v, TvBlockEntity be, Vec3d eye, ClientConfig cfg, MinecraftClient client) {
        TvState s = be.getState();
        if (s.muted) return 0;
        double fade;
        if (v.pos.equals(focused) && focusedFullscreen) {
            fade = 1;
        } else {
            double d = screenCenter(be).distanceTo(eye);
            if (d <= cfg.fullVolumeDistance) fade = 1;
            else if (d >= cfg.silentDistance) fade = 0;
            else {
                double t = 1 - (d - cfg.fullVolumeDistance) / (cfg.silentDistance - cfg.fullVolumeDistance);
                fade = t * t;
            }
        }
        double game = client.options.getSoundVolume(SoundCategory.MASTER) * client.options.getSoundVolume(SoundCategory.RECORDS);
        int level = cfg.ownVolume ? Math.max(0, Math.min(100, cfg.ownVolumeLevel)) : s.volume;
        return Math.max(0, Math.min(1, level / 100.0 * fade * game * cfg.volumeMultiplier));
    }

    /** World position of the middle of the screen (ignoring tilt). */
    public static Vec3d screenCenter(TvBlockEntity be) {
        BlockState st = be.getCachedState();
        Direction facing = st.contains(TvBlock.FACING) ? st.get(TvBlock.FACING) : Direction.NORTH;
        boolean wall = be.getWorld() == null || TvGeometry.isWallMounted(be.getWorld(), be.getPos(), facing);
        double back = wall ? TvGeometry.WALL_BACK_Z : TvGeometry.STAND_BACK_Z;
        double forward = (back + TvGeometry.BODY_DEPTH) / 16.0 - 0.5; // from the block centre toward the viewer
        double up = (TvGeometry.BODY_BOTTOM + TvGeometry.BODY_TOP) / 2.0 / 16.0;
        return Vec3d.ofBottomCenter(be.getPos()).add(facing.getOffsetX() * forward, up, facing.getOffsetZ() * forward);
    }

    private TvClientManager() { }
}
