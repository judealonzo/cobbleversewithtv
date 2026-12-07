package com.pixeltv.net;

import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.config.ServerConfig;
import com.pixeltv.tv.RemoteButton;
import com.pixeltv.tv.TvOs;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Registers packets and handles everything players send to the server. */
public final class ServerNet {
    /** Simple per-player flood guard: at most ~25 presses per second. */
    private static final Map<UUID, long[]> BUCKETS = new ConcurrentHashMap<>();
    /** Mouse/keyboard on a website: allowed to be much busier (mouse moves). */
    private static final Map<UUID, long[]> INPUT_BUCKETS = new ConcurrentHashMap<>();

    public static void register() {
        PayloadTypeRegistry.playC2S().register(Payloads.InputC2S.ID, Payloads.InputC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.TextC2S.ID, Payloads.TextC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.TiltC2S.ID, Payloads.TiltC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.VolumeC2S.ID, Payloads.VolumeC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.DurationC2S.ID, Payloads.DurationC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.ResyncC2S.ID, Payloads.ResyncC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.VideoErrorC2S.ID, Payloads.VideoErrorC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.ClockPingC2S.ID, Payloads.ClockPingC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.WebReportC2S.ID, Payloads.WebReportC2S.CODEC);
        PayloadTypeRegistry.playC2S().register(Payloads.WebInputC2S.ID, Payloads.WebInputC2S.CODEC);
        PayloadTypeRegistry.playS2C().register(Payloads.WebInputS2C.ID, Payloads.WebInputS2C.CODEC);
        PayloadTypeRegistry.playS2C().register(Payloads.ClockPongS2C.ID, Payloads.ClockPongS2C.CODEC);
        PayloadTypeRegistry.playS2C().register(Payloads.FullStateS2C.ID, Payloads.FullStateS2C.CODEC);

        // Fabric runs these handlers on the server thread.
        ServerPlayNetworking.registerGlobalReceiver(Payloads.InputC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            RemoteButton button = RemoteButton.byId(p.button());
            TvBlockEntity tv = find(player, p.pos());
            if (tv == null || button == null || !allow(player)) return;
            if (!tv.canControl(player)) {
                player.sendMessage(Text.literal("This TV's remote is locked by " + tv.getState().ownerName)
                        .formatted(Formatting.RED), true);
                return;
            }
            tv.apply(TvOs.press(tv, button, tv.actor(player)));
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.TextC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            TvBlockEntity tv = find(player, p.pos());
            if (tv == null || !allow(player) || !tv.canControl(player)) return;
            tv.apply(TvOs.text(tv, p.op(), p.text(), tv.actor(player)));
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.VolumeC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            TvBlockEntity tv = find(player, p.pos());
            if (tv == null || !allow(player)) return;
            if (!tv.canControl(player)) {
                player.sendMessage(Text.literal("This TV's remote is locked by " + tv.getState().ownerName)
                        .formatted(Formatting.RED), true);
                return;
            }
            tv.apply(TvOs.setVolume(tv, p.volume(), tv.actor(player)));
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.TiltC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            TvBlockEntity tv = find(player, p.pos());
            if (tv == null || !allow(player) || !tv.canControl(player) || !Float.isFinite(p.tilt())) return;
            tv.apply(TvOs.setTilt(tv, p.tilt(), tv.actor(player)));
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.DurationC2S.ID, (p, ctx) -> {
            TvBlockEntity tv = find(ctx.player(), p.pos());
            if (tv != null && p.seconds() >= 0 && p.seconds() < 60 * 60 * 24) {
                tv.setDuration(p.videoId(), p.seconds(), p.live());
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.VideoErrorC2S.ID, (p, ctx) -> {
            TvBlockEntity tv = find(ctx.player(), p.pos());
            if (tv != null && allow(ctx.player())) tv.apply(TvOs.videoFailed(tv, p.videoId(), p.message()));
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.ResyncC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            TvBlockEntity tv = find(player, p.pos(), 128);
            if (tv != null && allow(player)) {
                ServerPlayNetworking.send(player, new Payloads.FullStateS2C(p.pos(), tv.createFullStateNbt()));
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.WebReportC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            TvBlockEntity tv = find(player, p.pos(), 64);
            if (tv == null || !allow(player)) return;
            tv.apply(TvOs.webReport(tv, tv.actor(player), p.kind(), p.text(), p.num(), p.flag(), p.sampleMs()));
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.WebInputC2S.ID, (p, ctx) -> {
            ServerPlayerEntity player = ctx.player();
            if (p.kind() < 0 || p.kind() > WebInput.MAX_KIND || !Double.isFinite(p.c()) || Math.abs(p.c()) > 100_000) return;
            TvBlockEntity tv = find(player, p.pos(), 64);
            if (tv == null || !TvOs.webOpen(tv.getState()) || !tv.canControl(player) || !allow(INPUT_BUCKETS, player, 120)) return;
            tv.apply(TvOs.webInput(tv, tv.actor(player)));
            Payloads.WebInputS2C relay = new Payloads.WebInputS2C(p.pos(), p.kind(), p.a(), p.b(), p.c(), p.key());
            Vec3d center = Vec3d.ofCenter(p.pos());
            for (ServerPlayerEntity other : player.getServerWorld().getPlayers()) {
                if (other != player && other.squaredDistanceTo(center) < 96 * 96) ServerPlayNetworking.send(other, relay);
            }
        });

        ServerPlayNetworking.registerGlobalReceiver(Payloads.ClockPingC2S.ID, (p, ctx) ->
                ServerPlayNetworking.send(ctx.player(), new Payloads.ClockPongS2C(p.clientMs(), System.currentTimeMillis())));
    }

    private static TvBlockEntity find(ServerPlayerEntity player, BlockPos pos) {
        return find(player, pos, ServerConfig.get().maxControlDistance);
    }

    /** The TV at {@code pos}, if it exists, is loaded and the player is close enough. */
    private static TvBlockEntity find(ServerPlayerEntity player, BlockPos pos, double maxDistance) {
        ServerWorld world = player.getServerWorld();
        if (!world.isChunkLoaded(pos)) return null; // never force-load chunks for a packet
        if (player.squaredDistanceTo(Vec3d.ofCenter(pos)) > maxDistance * maxDistance) return null;
        return world.getBlockEntity(pos) instanceof TvBlockEntity tv ? tv : null;
    }

    private static boolean allow(ServerPlayerEntity player) {
        return allow(BUCKETS, player, 25);
    }

    private static boolean allow(Map<UUID, long[]> buckets, ServerPlayerEntity player, int perSecond) {
        long now = System.currentTimeMillis();
        long[] b = buckets.computeIfAbsent(player.getUuid(), k -> new long[]{now, 0});
        if (now - b[0] > 1000) {
            b[0] = now;
            b[1] = 0;
        }
        return ++b[1] <= perSecond;
    }

    public static void forget(UUID player) {
        BUCKETS.remove(player);
        INPUT_BUCKETS.remove(player);
    }

    private ServerNet() { }
}
