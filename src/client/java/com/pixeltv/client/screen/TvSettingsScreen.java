package com.pixeltv.client.screen;

import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.tv.TvState;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/**
 * TV Settings, from the TV's right-click menu. All of these are just for you (saved in
 * config/pixeltv-client.json) and apply to every TV.
 */
public class TvSettingsScreen extends Screen {
    private static final int PANEL_W = TvMenuScreen.PANEL_W;
    private final Screen parent;
    private final BlockPos pos;
    private int panelH = 160;
    private ButtonWidget qualityButton;

    public TvSettingsScreen(Screen parent, BlockPos pos) {
        super(Text.literal("TV Settings"));
        this.parent = parent;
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
        panelH = own ? 178 : 154;
        int x = width / 2 - 100, y = height / 2 - panelH / 2 + 24;

        // Your own volume (only you hear it). The TV's volume for everyone is on the remote.
        addDrawableChild(ButtonWidget.builder(Text.literal("My own volume: " + (own ? "on" : "off")), b -> toggleOwnVolume())
                .tooltip(Tooltip.of(Text.literal(own
                        ? "(just for you) Only you hear this volume. Turn off to go back to the TV's volume."
                        : "(just for you) Set your own volume for the TV. Only you hear it.")))
                .dimensions(x, y, 200, 20).build());
        int next = y + 24;
        if (own) {
            addDrawableChild(new OwnVolumeSlider(x, next, cfg.ownVolumeLevel));
            next += 24;
        }

        // How dark the room gets around the TV in "Zoom to TV" (your view only).
        DimSlider dim = addDrawableChild(new DimSlider(x, next, cfg.zoomDim));
        dim.setTooltip(Tooltip.of(Text.literal("(just for you) How dark everything around the TV gets in Zoom to TV.")));
        next += 24;

        // 720p is much lighter if the TV makes your game lag.
        qualityButton = addDrawableChild(ButtonWidget.builder(Text.empty(), b -> toggleQuality())
                .dimensions(x, next, 200, 20).build());
        refreshQuality();
        next += 24;

        addDrawableChild(ButtonWidget.builder(Text.literal("Shader picture fix: " + (cfg.shaderPictureFix ? "on" : "off")), b -> {
                    cfg.shaderPictureFix = !cfg.shaderPictureFix;
                    ClientConfig.save();
                    clearAndInit();
                }).tooltip(Tooltip.of(Text.literal("(just for you) With a shader pack on, keeps the TV's real colours and smooth video "
                        + "while you watch with the remote open or zoomed in. Turn off if the picture looks misplaced. "
                        + "Does nothing without shaders.")))
                .dimensions(x, next, 200, 20).build());
        next += 28;

        addDrawableChild(ButtonWidget.builder(Text.literal("Back"), b -> close())
                .dimensions(x, next, 200, 20).build());
    }

    private static boolean lowQuality() {
        return ClientConfig.get().screenWidth <= 1280;
    }

    private void refreshQuality() {
        qualityButton.setMessage(Text.literal(lowQuality() ? "Picture: 720p" : "Picture: 1080p"));
        qualityButton.setTooltip(Tooltip.of(Text.literal(lowQuality()
                ? "(just for you) Lighter picture. Click for 1080p."
                : "(just for you) Sharpest picture. Click for 720p if the TV makes your game lag.")));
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
    public void close() {
        ClientConfig.save();
        if (client != null) client.setScreen(parent);
    }

    @Override
    public void tick() {
        if (state() == null && client != null) client.setScreen(null);
    }

    @Override
    public void removed() {
        ClientConfig.save(); // slider values
        super.removed();
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        int x0 = width / 2 - PANEL_W / 2, y0 = height / 2 - panelH / 2;
        context.fill(x0, y0, x0 + PANEL_W, y0 + panelH, 0xC0111214);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, "TV Settings", width / 2, height / 2 - panelH / 2 + 9, 0xFFFFFF);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    // ================================================================== sliders

    /** Zoom dimming, 0-90% in steps of 10. */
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
            ClientConfig.get().zoomDim = level();
        }
    }

    /** Your own volume: only changes what you hear. */
    private static final class OwnVolumeSlider extends SliderWidget {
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
            ClientConfig.get().ownVolumeLevel = (int) Math.round(value * 100);
        }
    }
}
