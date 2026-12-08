package com.pixeltv.net;

import com.pixeltv.PixelTv;
import com.pixeltv.config.ServerConfig;
import com.pixeltv.update.Updates;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.network.packet.Packet;
import net.minecraft.server.network.ServerPlayerConfigurationTask;
import net.minecraft.text.Text;

import java.util.function.Consumer;

/**
 * Players with an out-of-date JudeTV can't join: while a player connects, the server asks their
 * game which JudeTV it has, and turns them away (with how to update) if it's older than
 * {@code minClientVersion} in config/pixeltv-server.json. Versions before 1.10 can't answer, so
 * they count as too old.
 */
public final class VersionCheck {
    /** Server → client: "which JudeTV do you have?" */
    public record QueryS2C() implements CustomPayload {
        public static final Id<QueryS2C> ID = new Id<>(PixelTv.id("version_query"));
        public static final PacketCodec<PacketByteBuf, QueryS2C> CODEC = PacketCodec.unit(new QueryS2C());

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Client → server: the JudeTV version it's running. */
    public record ReplyC2S(String version) implements CustomPayload {
        public static final Id<ReplyC2S> ID = new Id<>(PixelTv.id("version_reply"));
        public static final PacketCodec<PacketByteBuf, ReplyC2S> CODEC = PacketCodec.tuple(
                PacketCodecs.string(64), ReplyC2S::version, ReplyC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Holds the player in the connecting stage until their game has answered. */
    private record Task() implements ServerPlayerConfigurationTask {
        static final Key KEY = new Key(PixelTv.id("version_check").toString());

        @Override
        public void sendPacket(Consumer<Packet<?>> sender) {
            sender.accept(ServerConfigurationNetworking.createS2CPacket(new QueryS2C()));
        }

        @Override
        public Key getKey() {
            return KEY;
        }
    }

    private VersionCheck() { }

    public static void register() {
        PayloadTypeRegistry.configurationS2C().register(QueryS2C.ID, QueryS2C.CODEC);
        PayloadTypeRegistry.configurationC2S().register(ReplyC2S.ID, ReplyC2S.CODEC);

        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            String min = minimum();
            if (min.isEmpty()) return;
            if (!ServerConfigurationNetworking.canSend(handler, QueryS2C.ID)) {
                // JudeTV from before 1.10 (it can't say its version), or no JudeTV at all.
                PixelTv.LOGGER.info("JudeTV: turned away a player with JudeTV older than 1.10 (need {})", min);
                handler.disconnect(tooOld(min, null));
                return;
            }
            handler.addTask(new Task());
        });

        ServerConfigurationNetworking.registerGlobalReceiver(ReplyC2S.ID, (payload, context) -> {
            String min = minimum();
            String theirs = payload.version();
            if (!min.isEmpty() && Updates.compare(theirs, min) < 0) {
                PixelTv.LOGGER.info("JudeTV: turned away a player with JudeTV {} (need {})", theirs, min);
                context.networkHandler().disconnect(tooOld(min, theirs));
                return;
            }
            context.networkHandler().completeTask(Task.KEY);
        });
    }

    private static String minimum() {
        String m = ServerConfig.get().minClientVersion;
        return m == null ? "" : m.trim();
    }

    private static Text tooOld(String min, String theirs) {
        String repo = ServerConfig.get().updateRepo;
        if (repo == null || repo.isBlank()) repo = Updates.DEFAULT_REPO;
        return Text.literal("Your JudeTV is out of date\n\n").styled(s -> s.withBold(true))
                .append(Text.literal("This server needs JudeTV " + min + " or newer"
                        + (theirs == null ? "" : " (you have " + theirs + ")") + ".\n\n"
                        + "Have JudeTV 1.8 or newer? Restart Minecraft and click Install when it offers the update.\n\n"
                        + "Otherwise download the newest JudeTV jar from\n"
                        + "github.com/" + repo + "/releases/latest\n"
                        + "and put it in your mods folder in place of the old one.").styled(s -> s.withBold(false)));
    }
}
