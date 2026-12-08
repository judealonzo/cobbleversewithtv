package com.pixeltv.client.screen;

import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.tv.TvState;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/** What you get when you right-click a TV. Everything here is just for you; the remote does the rest. */
public class TvMenuScreen extends Screen {
    private static final int PANEL_W = 220;
    private final BlockPos pos;
    private int panelH = 160;
    private ButtonWidget qualityButton;
    private ButtonWidget ownToggle;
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
        ClientConfig cfg = ClientConfig.get();
        boolean own = cfg.ownVolume;
        panelH = own ? 214 : 190;
        int x = width / 2 - 100, y0 = height / 2 - panelH / 2, y = y0 + 24;
        addDrawableChild(ButtonWidget.builder(Text.literal("Open remote"),
                b -> open(TvControlScreen.Mode.REMOTE)).dimensions(x, y, 200, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Zoom to TV"),
                b -> open(TvControlScreen.Mode.ZOOM)).dimensions(x, y + 24, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Fullscreen"),
                b -> open(TvControlScreen.Mode.FULLSCREEN)).dimensions(x + 102, y + 24, 98, 20).build());

        // Your own volume (only you hear it). The TV's volume for everyone is on the remote.
        ownToggle = addDrawableChild(ButtonWidget.builder(Text.literal("My own volume: " + (own ? "on" : "off")),
                b -> toggleOwnVolume()).dimensions(x, y + 52, 200, 20).build());
        ownToggle.setTooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(own
                ? "Only you hear this volume. Turn off to go back to the TV's volume."
                : "Set your own volume for this TV. Only you hear it.")));
        int next = y + 80;
        if (own) {
            ownVolume = addDrawableChild(new OwnVolumeSlider(x, y + 76, cfg.ownVolumeLevel));
            next = y + 104;
        } else {
            ownVolume = null;
        }
        // How dark the room gets around the TV in "Zoom to TV" (your view only).
        DimSlider dim = addDrawableChild(new DimSlider(x, next + 4, cfg.zoomDim));
        dim.setTooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(
                "(just for you) How dark everything around the TV gets in Zoom to TV.")));
        next += 32;

        // Just for you: 720p is much lighter if the TV makes your game lag.
        qualityButton = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> toggleQuality())
                .dimensions(x, next, 98, 20).build());
        refreshQuality();
        // If the picture ever goes black or freezes: make a fresh one right away (just for you).
        addDrawableChild(ButtonWidget.builder(Text.literal("Reload picture"), b -> TvClientManager.reloadScreen(pos))
                .tooltip(net.minecraft.client.gui.tooltip.Tooltip.of(Text.literal(
                        "(just for you) Reload if picture is black or stuck. Syncs back to everyone else.")))
                .dimensions(x + 102, next, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                .dimensions(x, next + 24, 200, 20).build());
    }

    private void open(TvControlScreen.Mode mode) {
        if (client != null) client.setScreen(new TvControlScreen(pos, mode));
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

    /**
     * Your own volume on/off. It starts at the TV's volume, so nothing jumps when you turn it on;
     * the slider only shows while it's on.
     */
    private void toggleOwnVolume() {
        ClientConfig cfg = ClientConfig.get();
        cfg.ownVolume = !cfg.ownVolume;
        TvState s = state();
        if (cfg.ownVolume && s != null) cfg.ownVolumeLevel = s.volume;
        ClientConfig.save();
        clearAndInit();
    }

    @Override
    public void tick() {
        if (state() == null) close();
    }

    @Override
    public void removed() {
        ClientConfig.save(); // your own volume level
        super.removed();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // A light panel instead of the usual blur so you can still see the TV behind the menu.
        int x0 = width / 2 - PANEL_W / 2, y0 = height / 2 - panelH / 2;
        context.fill(x0, y0, x0 + PANEL_W, y0 + panelH, 0xC0111214);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, "JudeTV", width / 2, height / 2 - panelH / 2 + 9, 0xFFFFFF);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    // ================================================================== sliders

    /** Zoom dimming, 0-90% in steps of 10 (saved in config/pixeltv-client.json). */
    private static final class DimSlider extends SliderWidget {
        DimSlider(int x, int y, int dim) {
            super(x, y, 200, 20, Text.empty(), Math.max(0, Math.min(90, dim)) / 90.0);
            updateMessage();
        }

        int level() {
            return (int) Math.round(value * 9) * 10;
        }

        @Override
        protected void updateMessage() {
            int d = level();
            setMessage(Text.literal("Zoom dimming: " + (d == 0 ? "off" : d + "%")));
        }

        @Override
        protected void applyValue() {
            ClientConfig.get().zoomDim = level(); // saved when the menu closes
        }
    }

    /** Your own volume: only changes what you hear (saved in config/pixeltv-client.json). */
    private final class OwnVolumeSlider extends SliderWidget {
        OwnVolumeSlider(int x, int y, int volume) {
            super(x, y, 200, 20, Text.empty(), Math.max(0, Math.min(100, volume)) / 100.0);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal("My volume: " + (int) Math.round(value * 100) + "%"));
        }

        @Override
        protected void applyValue() {
            ClientConfig.get().ownVolumeLevel = (int) Math.round(value * 100); // saved when the menu closes
        }
    }
}
