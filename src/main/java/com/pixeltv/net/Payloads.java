package com.pixeltv.net;

import com.pixeltv.PixelTv;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.math.BlockPos;

/** All custom packets. C2S = client to server, S2C = server to client. */
public final class Payloads {

    private static <T extends CustomPayload> CustomPayload.Id<T> id(String path) {
        return new CustomPayload.Id<>(PixelTv.id(path));
    }

    /** A remote button press. */
    public record InputC2S(BlockPos pos, int button) implements CustomPayload {
        public static final Id<InputC2S> ID = Payloads.id("input");
        public static final PacketCodec<RegistryByteBuf, InputC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, InputC2S::pos,
                PacketCodecs.VAR_INT, InputC2S::button,
                InputC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Typing on a real keyboard into the TV's search box. op = TvOs.TEXT_* */
    public record TextC2S(BlockPos pos, int op, String text) implements CustomPayload {
        public static final Id<TextC2S> ID = Payloads.id("text");
        public static final PacketCodec<RegistryByteBuf, TextC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, TextC2S::pos,
                PacketCodecs.VAR_INT, TextC2S::op,
                PacketCodecs.string(256), TextC2S::text,
                TextC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * What a website app's browser sees (kind = TvOs.WEB_*): the page it's on, where its
     * highlight is, or its video's time. Only the leading player's reports are used.
     *
     * @param num      focus: the event number it belongs to; video: position in seconds
     * @param flag     video: playing
     * @param sampleMs video: the server time (as the client estimates it) when it was measured
     */
    public record WebReportC2S(BlockPos pos, int kind, String text, double num, boolean flag, long sampleMs) implements CustomPayload {
        public static final Id<WebReportC2S> ID = Payloads.id("web_report");
        public static final PacketCodec<RegistryByteBuf, WebReportC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, WebReportC2S::pos,
                PacketCodecs.VAR_INT, WebReportC2S::kind,
                PacketCodecs.string(2048), WebReportC2S::text,
                PacketCodecs.DOUBLE, WebReportC2S::num,
                PacketCodecs.BOOL, WebReportC2S::flag,
                PacketCodecs.VAR_LONG, WebReportC2S::sampleMs,
                WebReportC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /**
     * Mouse / keyboard input on a website app (see {@link WebInput}). C2S from the player using it
     * in fullscreen; the server relays the same thing S2C to everyone else near the TV, whose
     * browsers do the same, so their copy of the site stays identical.
     *
     * @param key which page it was meant for (a short hash of the address); others skip it if
     *            they're on a different page
     */
    public record WebInputC2S(BlockPos pos, int kind, int a, int b, double c, String key) implements CustomPayload {
        public static final Id<WebInputC2S> ID = Payloads.id("web_input");
        public static final PacketCodec<RegistryByteBuf, WebInputC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, WebInputC2S::pos,
                PacketCodecs.VAR_INT, WebInputC2S::kind,
                PacketCodecs.VAR_INT, WebInputC2S::a,
                PacketCodecs.VAR_INT, WebInputC2S::b,
                PacketCodecs.DOUBLE, WebInputC2S::c,
                PacketCodecs.string(16), WebInputC2S::key,
                WebInputC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    public record WebInputS2C(BlockPos pos, int kind, int a, int b, double c, String key) implements CustomPayload {
        public static final Id<WebInputS2C> ID = Payloads.id("web_input_relay");
        public static final PacketCodec<RegistryByteBuf, WebInputS2C> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, WebInputS2C::pos,
                PacketCodecs.VAR_INT, WebInputS2C::kind,
                PacketCodecs.VAR_INT, WebInputS2C::a,
                PacketCodecs.VAR_INT, WebInputS2C::b,
                PacketCodecs.DOUBLE, WebInputS2C::c,
                PacketCodecs.string(16), WebInputS2C::key,
                WebInputS2C::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Set the screen tilt directly (from the right-click menu). */
    public record TiltC2S(BlockPos pos, float tilt) implements CustomPayload {
        public static final Id<TiltC2S> ID = Payloads.id("tilt");
        public static final PacketCodec<RegistryByteBuf, TiltC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, TiltC2S::pos,
                PacketCodecs.FLOAT, TiltC2S::tilt,
                TiltC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Set the TV's volume for everyone (the slider in the right-click menu). */
    public record VolumeC2S(BlockPos pos, int volume) implements CustomPayload {
        public static final Id<VolumeC2S> ID = Payloads.id("volume");
        public static final PacketCodec<RegistryByteBuf, VolumeC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, VolumeC2S::pos,
                PacketCodecs.VAR_INT, VolumeC2S::volume,
                VolumeC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** A client's browser found out how long the current video is (used if YouTube's API didn't say). */
    public record DurationC2S(BlockPos pos, String videoId, int seconds, boolean live) implements CustomPayload {
        public static final Id<DurationC2S> ID = Payloads.id("duration");
        public static final PacketCodec<RegistryByteBuf, DurationC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, DurationC2S::pos,
                PacketCodecs.string(32), DurationC2S::videoId,
                PacketCodecs.VAR_INT, DurationC2S::seconds,
                PacketCodecs.BOOL, DurationC2S::live,
                DurationC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** A client's YouTube player refused the video (e.g. the owner disabled embedding). */
    public record VideoErrorC2S(BlockPos pos, String videoId, String message) implements CustomPayload {
        public static final Id<VideoErrorC2S> ID = Payloads.id("video_error");
        public static final PacketCodec<RegistryByteBuf, VideoErrorC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, VideoErrorC2S::pos,
                PacketCodecs.string(32), VideoErrorC2S::videoId,
                PacketCodecs.string(200), VideoErrorC2S::message,
                VideoErrorC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** "I think I missed an update for this TV, send me everything." */
    public record ResyncC2S(BlockPos pos) implements CustomPayload {
        public static final Id<ResyncC2S> ID = Payloads.id("resync");
        public static final PacketCodec<RegistryByteBuf, ResyncC2S> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, ResyncC2S::pos,
                ResyncC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Full TV state, sent in answer to {@link ResyncC2S}. */
    public record FullStateS2C(BlockPos pos, NbtCompound nbt) implements CustomPayload {
        public static final Id<FullStateS2C> ID = Payloads.id("full_state");
        public static final PacketCodec<RegistryByteBuf, FullStateS2C> CODEC = PacketCodec.tuple(
                BlockPos.PACKET_CODEC, FullStateS2C::pos,
                PacketCodecs.NBT_COMPOUND, FullStateS2C::nbt,
                FullStateS2C::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** Clock sync: the client asks the time... */
    public record ClockPingC2S(long clientMs) implements CustomPayload {
        public static final Id<ClockPingC2S> ID = Payloads.id("clock_ping");
        public static final PacketCodec<RegistryByteBuf, ClockPingC2S> CODEC = PacketCodec.tuple(
                PacketCodecs.VAR_LONG, ClockPingC2S::clientMs,
                ClockPingC2S::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    /** ...and the server answers, so every client knows the server's clock to within a few ms. */
    public record ClockPongS2C(long clientMs, long serverMs) implements CustomPayload {
        public static final Id<ClockPongS2C> ID = Payloads.id("clock_pong");
        public static final PacketCodec<RegistryByteBuf, ClockPongS2C> CODEC = PacketCodec.tuple(
                PacketCodecs.VAR_LONG, ClockPongS2C::clientMs,
                PacketCodecs.VAR_LONG, ClockPongS2C::serverMs,
                ClockPongS2C::new);

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    private Payloads() { }
}
