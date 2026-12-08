package com.pixeltv.client.screen;

import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.tv.TvState;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/** What you get when you right-click a TV. Your own settings are one level down, in TV Settings. */
public class TvMenuScreen extends Screen {
    static final int PANEL_W = 220;
    private static final int PANEL_H = 134;
    private final BlockPos pos;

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
        addDrawableChild(ButtonWidget.builder(Text.literal("Open remote"),
                b -> open(TvControlScreen.Mode.REMOTE)).dimensions(x, y, 200, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Zoom to TV"),
                b -> open(TvControlScreen.Mode.ZOOM)).dimensions(x, y + 24, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Fullscreen"),
                b -> open(TvControlScreen.Mode.FULLSCREEN)).dimensions(x + 102, y + 24, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("TV Settings"), b -> {
                    if (client != null) client.setScreen(new TvSettingsScreen(this, pos));
                }).tooltip(Tooltip.of(Text.literal("(just for you) Your own volume, zoom dimming, picture quality, shader fix.")))
                .dimensions(x, y + 48, 200, 20).build());
        // If the picture ever goes black or freezes: make a fresh one right away (just for you).
        addDrawableChild(ButtonWidget.builder(Text.literal("Reload picture"), b -> TvClientManager.reloadScreen(pos))
                .tooltip(Tooltip.of(Text.literal(
                        "(just for you) Reload if picture is black or stuck. Syncs back to everyone else.")))
                .dimensions(x, y + 76, 98, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                .dimensions(x + 102, y + 76, 98, 20).build());
    }

    private void open(TvControlScreen.Mode mode) {
        if (client != null) client.setScreen(new TvControlScreen(pos, mode));
    }

    @Override
    public void tick() {
        if (state() == null) close();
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
        context.drawCenteredTextWithShadow(textRenderer, "JudeTV", width / 2, height / 2 - PANEL_H / 2 + 9, 0xFFFFFF);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
