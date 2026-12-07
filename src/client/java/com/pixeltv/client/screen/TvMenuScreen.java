package com.pixeltv.client.screen;

import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.net.Payloads;
import com.pixeltv.tv.RemoteButton;
import com.pixeltv.tv.TvOs;
import com.pixeltv.tv.TvState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;

/** What you get when you right-click a TV. */
public class TvMenuScreen extends Screen {
    private static final int PANEL_W = 220, PANEL_H = 252;
    private final BlockPos pos;
    private ButtonWidget powerButton;
    private ButtonWidget qualityButton;
    private ButtonWidget ownToggle;
    private TvVolumeSlider tvVolume;
    private OwnVolumeSlider ownVolume;

    public TvMenuScreen(BlockPos pos) {
        super(Text.literal("JudeTV"));
        this.pos = pos.toImmutable();
    }

    private TvState state() {
        TvBlockEntity be = TvClientManager.get(pos);
        return be == null ? null : be.getState();
    }

    @Override
    protected void init() {
        int x = width / 2 - 100, y = height / 2 - PANEL_H / 2 + 24;
        TvState s = state();
        ClientConfig cfg = ClientConfig.get();
        addDrawableChild(ButtonWidget.builder(Text.literal("Open remote"),
                b -> open(TvControlScreen.Mode.REMOTE)).dimensions(x, y, 200, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Zoom to TV"),
                b -> open(TvControlScreen.Mode.ZOOM)).dimensions(x, y + 24, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Fullscreen"),
                b -> open(TvControlScreen.Mode.FULLSCREEN)).dimensions(x + 102, y + 24, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("◀"), b -> tilt(-TvOs.TILT_STEP))
                .dimensions(x, y + 56, 30, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("▶"), b -> tilt(TvOs.TILT_STEP))
                .dimensions(x + 170, y + 56, 30, 20).build());

        // Volume: the TV's (shared with everyone) and, optionally, your own (only you hear it).
        tvVolume = addDrawableChild(new TvVolumeSlider(x, y + 84, s == null ? 50 : s.volume));
        ownToggle = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> toggleOwnVolume())
                .dimensions(x, y + 112, 200, 20).build());
        ownVolume = addDrawableChild(new OwnVolumeSlider(x, y + 136, cfg.ownVolumeLevel));

        powerButton = addDrawableChild(ButtonWidget.builder(Text.literal("Power"), b -> {
            if (ClientPlayNetworking.canSend(Payloads.InputC2S.ID)) {
                ClientPlayNetworking.send(new Payloads.InputC2S(pos, RemoteButton.POWER.ordinal()));
            }
        }).dimensions(x, y + 176, 98, 20).build());
        // Just for you: 720p is much lighter if the TV makes your game lag.
        qualityButton = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> toggleQuality())
                .dimensions(x + 102, y + 176, 98, 20).build());
        refreshQuality();
        // If the picture ever goes black or freezes: make a fresh one right away (just for you).
        addDrawableChild(ButtonWidget.builder(Text.literal("Reload picture"), b -> TvClientManager.reloadScreen(pos))
                .tooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(
                        "Picture black or stuck? This reloads it on your screen only. It catches up with everyone else.")))
                .dimensions(x, y + 200, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                .dimensions(x + 102, y + 200, 98, 20).build());
        refreshOwn();
    }

    private void open(TvControlScreen.Mode mode) {
        if (client != null) client.setScreen(new TvControlScreen(pos, mode));
    }

    private void tilt(float delta) {
        TvState s = state();
        if (s == null || !ClientPlayNetworking.canSend(Payloads.TiltC2S.ID)) return;
        ClientPlayNetworking.send(new Payloads.TiltC2S(pos, s.tilt + delta));
    }

    private static boolean lowQuality() {
        return ClientConfig.get().screenWidth <= 1280;
    }

    private void refreshQuality() {
        qualityButton.setMessage(Text.literal(lowQuality() ? "Picture: 720p" : "Picture: 1080p"));
        qualityButton.setTooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(lowQuality()
                ? "Lighter picture (just for you). Click for 1080p."
                : "Sharpest picture (just for you). Click for 720p if the TV makes your game lag.")));
    }

    /** 1080p ↔ 720p for this player's TVs; the pictures restart at the new size. */
    private void toggleQuality() {
        ClientConfig cfg = ClientConfig.get();
        boolean low = !lowQuality();
        cfg.screenWidth = low ? 1280 : 1920;
        cfg.screenHeight = low ? 720 : 1080;
        ClientConfig.save();
        TvClientManager.restartScreens();
        refreshQuality();
    }

    /** Your own volume on/off. It starts at the TV's volume, so nothing jumps when you turn it on. */
    private void toggleOwnVolume() {
        ClientConfig cfg = ClientConfig.get();
        cfg.ownVolume = !cfg.ownVolume;
        TvState s = state();
        if (cfg.ownVolume && s != null) {
            cfg.ownVolumeLevel = s.volume;
            ownVolume.set(s.volume);
        }
        ClientConfig.save();
        refreshOwn();
    }

    private void refreshOwn() {
        boolean on = ClientConfig.get().ownVolume;
        ownToggle.setMessage(Text.literal("My own volume (just me): " + (on ? "On" : "Off")));
        ownVolume.active = on;
        ownVolume.refresh();
    }

    /** Whether this player may change the TV for everyone (the remote can be locked to its owner). */
    private boolean canControl(TvState s) {
        if (s == null) return false;
        if (!s.locked) return true;
        if (client == null || client.player == null) return false;
        return client.player.getUuid().equals(s.owner) || client.player.hasPermissionLevel(2);
    }

    @Override
    public void tick() {
        TvState s = state();
        if (s == null) {
            close();
            return;
        }
        powerButton.setMessage(Text.literal(s.powered ? "Turn off" : "Turn on"));
        tvVolume.active = canControl(s);
        tvVolume.follow(s);
    }

    @Override
    public void removed() {
        ClientConfig.save(); // your own volume level
        super.removed();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // A light panel instead of the usual blur so you can still see the TV behind the menu.
        int x0 = width / 2 - PANEL_W / 2, y0 = height / 2 - PANEL_H / 2;
        context.fill(x0, y0, x0 + PANEL_W, y0 + PANEL_H, 0xC0111214);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int cx = width / 2, y0 = height / 2 - PANEL_H / 2, y = y0 + 24;
        context.drawCenteredTextWithShadow(textRenderer, "JudeTV", cx, y0 + 9, 0xFFFFFF);
        TvState s = state();
        if (s != null) {
            String tilt = String.format(Locale.ROOT, "Screen tilt: %.1f°", s.tilt);
            context.drawCenteredTextWithShadow(textRenderer, tilt, cx, y + 62, 0xDDDDDD);
        }
        String hint = ClientConfig.get().ownVolume ? "Only you hear your own volume" : "Off: you hear the TV's volume";
        context.drawCenteredTextWithShadow(textRenderer, hint, cx, y + 160, 0x9AA0A6);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    // ================================================================== sliders

    /** The TV's volume for everyone (synced through the server, like the remote's volume buttons). */
    private final class TvVolumeSlider extends SliderWidget {
        private int lastSent;
        private long lastSentAt = 0, lastTouched = 0;

        TvVolumeSlider(int x, int y, int volume) {
            super(x, y, 200, 20, Text.empty(), volume / 100.0);
            lastSent = volume;
            updateMessage();
        }

        int level() {
            return (int) Math.round(value * 100);
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal("TV volume (everyone): " + level() + "%"));
        }

        @Override
        protected void applyValue() {
            lastTouched = System.currentTimeMillis();
            send(false);
        }

        private void send(boolean force) {
            long now = System.currentTimeMillis();
            int v = level();
            if (v == lastSent || (!force && now - lastSentAt < 120)) return;
            if (!ClientPlayNetworking.canSend(Payloads.VolumeC2S.ID)) return;
            lastSent = v;
            lastSentAt = now;
            ClientPlayNetworking.send(new Payloads.VolumeC2S(pos, v));
        }

        void follow(TvState s) {
            // Send the last bit of a drag that the throttle held back, then follow the TV again
            // (someone else may be changing it with their remote).
            send(true);
            if (System.currentTimeMillis() - lastTouched > 1000 && level() != s.volume) {
                value = s.volume / 100.0;
                lastSent = s.volume;
                updateMessage();
            }
        }
    }

    /** Your own volume: only changes what you hear (saved in config/pixeltv-client.json). */
    private final class OwnVolumeSlider extends SliderWidget {
        OwnVolumeSlider(int x, int y, int volume) {
            super(x, y, 200, 20, Text.empty(), Math.max(0, Math.min(100, volume)) / 100.0);
            updateMessage();
        }

        void set(int volume) {
            value = Math.max(0, Math.min(100, volume)) / 100.0;
            updateMessage();
        }

        void refresh() {
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            boolean on = ClientConfig.get().ownVolume;
            setMessage(Text.literal(on ? "My volume (just me): " + (int) Math.round(value * 100) + "%"
                    : "My volume: using the TV's"));
        }

        @Override
        protected void applyValue() {
            ClientConfig.get().ownVolumeLevel = (int) Math.round(value * 100); // saved when the menu closes
        }
    }
}
