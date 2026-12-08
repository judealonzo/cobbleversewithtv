package com.pixeltv.client.screen;

import com.pixeltv.PixelTv;
import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.PixelTvClient;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.client.TvScreen;
import com.pixeltv.client.camera.TvZoom;
import com.pixeltv.client.input.Gamepad;
import com.pixeltv.net.Payloads;
import com.pixeltv.net.WebInput;
import com.pixeltv.tv.RemoteButton;
import com.pixeltv.tv.TvApps;
import com.pixeltv.tv.TvOs;
import com.pixeltv.tv.TvState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.pixeltv.client.render.WorldCapture;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.resource.Resource;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * "Watching" the TV: an on-screen remote you can click, plus keyboard and controller input.
 * Three views: normal (you see the world), zoomed toward the TV, or fullscreen.
 * <p>
 * Every button press goes to the server; nothing on the TV changes until the server says so,
 * which is what keeps all players' screens identical.
 */
public class TvControlScreen extends Screen {
    public enum Mode { REMOTE, ZOOM, FULLSCREEN }

    private static final Identifier REMOTE_TEX = PixelTv.id("textures/gui/remote.png");
    /** Where each button sits on remote.png; edit this alongside the picture if you redraw the remote. */
    private static final Identifier REMOTE_LAYOUT = PixelTv.id("textures/gui/remote_layout.json");
    private static final Identifier LOADING_TEX = PixelTv.id("textures/block/screen_loading.png");
    private static final Identifier NO_MCEF_TEX = PixelTv.id("textures/block/screen_nomcef.png");

    /** Clickable areas on the remote texture (texture pixels). */
    private record Key(String id, int x0, int y0, int x1, int y1) {
        boolean hit(double x, double y) {
            return x >= x0 && x < x1 && y >= y0 && y < y1;
        }
    }

    /** Built-in layout, used if remote_layout.json is missing or broken. */
    private static final List<Key> DEFAULT_KEYS = List.of(
            new Key("OK", 94, 106, 162, 174),
            new Key("UP", 100, 64, 156, 108),
            new Key("DOWN", 100, 172, 156, 216),
            new Key("LEFT", 52, 112, 96, 168),
            new Key("RIGHT", 160, 112, 204, 168),
            new Key("POWER", 30, 26, 74, 70),
            new Key("HOME", 182, 26, 226, 70),
            new Key("BACK", 28, 256, 116, 300),
            new Key("TYPE", 140, 256, 228, 300),
            new Key("REWIND", 32, 320, 88, 376),
            new Key("PLAY_PAUSE", 100, 320, 156, 376),
            new Key("FAST_FORWARD", 168, 320, 224, 376),
            new Key("VOL_UP", 36, 400, 96, 466),
            new Key("VOL_DOWN", 36, 466, 96, 532),
            new Key("MUTE", 160, 400, 220, 460),
            new Key("FULLSCREEN", 160, 472, 220, 532),
            new Key("CAPTIONS", 36, 556, 116, 600),
            new Key("HIDE_UI", 140, 556, 228, 600)
    );
    private static final List<String> SPECIAL_KEYS = List.of("TYPE", "FULLSCREEN");

    private List<Key> keys = DEFAULT_KEYS;
    private int texW = 256, texH = 704;
    /** 0..1, how dark the world around the TV currently is (fades in/out with zoom). */
    private float dimFade = 0;
    private long lastFrameNanos = 0;

    private final BlockPos pos;
    private Mode mode;
    private boolean showRemote;
    private final Gamepad gamepad = new Gamepad();
    private String flashKey = "";
    private long flashUntil = 0;
    private int remoteX, remoteY, remoteW, remoteH;
    /** Where the picture is drawn in fullscreen (for turning mouse positions into page positions). */
    private int fsX, fsY, fsW, fsH;
    private boolean wasWebMouse = false;

    public TvControlScreen(BlockPos pos, Mode mode) {
        super(Text.literal("JudeTV"));
        this.pos = pos.toImmutable();
        this.mode = mode;
        this.showRemote = mode != Mode.FULLSCREEN && ClientConfig.get().showRemote;
    }

    @Override
    protected void init() {
        loadLayout();
        // A mouse-and-keyboard site (AniHost) is open: the remote can't drive it, so go straight
        // to fullscreen. (Esc gets you to the remote for Home / volume.)
        if (mode == Mode.REMOTE && webMouseOpen() && !webRemoteOpen()) {
            mode = Mode.FULLSCREEN;
            showRemote = false;
        }
        applyMode();
        wasWebMouse = webMouseOpen();
    }

    // ================================================================== mouse & keyboard websites

    /** True while a website app that can be browsed with the mouse and keyboard (AniHost) is open on this TV. */
    private boolean webMouseOpen() {
        TvApps.App app = openWebApp();
        return app != null && app.mouse();
    }

    /** True while the open website app is driven with the remote too (arrows move a highlight). */
    private boolean webRemoteOpen() {
        TvApps.App app = openWebApp();
        return app != null && app.remote();
    }

    @org.jetbrains.annotations.Nullable
    private TvApps.App openWebApp() {
        TvState s = state();
        TvApps.App app = s == null ? null : TvApps.byId(s.appId);
        return s != null && s.powered && s.screen == TvState.Screen.APP && app != null && app.isWeb() ? app : null;
    }

    /** The website, while you're browsing it yourself (fullscreen and loaded). */
    @org.jetbrains.annotations.Nullable
    private com.pixeltv.client.WebAppView mouseWeb() {
        if (mode != Mode.FULLSCREEN || !webMouseOpen()) return null;
        com.pixeltv.client.WebAppView w = TvClientManager.webAppFor(pos);
        return w != null && w.hasPicture() ? w : null;
    }

    /** Mouse position on screen → position on the page (CSS pixels, 1280 x 720). */
    private int[] toPage(double mx, double my, boolean clamp) {
        if (fsW <= 0 || fsH <= 0) return null;
        double rx = (mx - fsX) / fsW, ry = (my - fsY) / fsH;
        if (clamp) {
            rx = Math.max(0, Math.min(1, rx));
            ry = Math.max(0, Math.min(1, ry));
        } else if (rx < 0 || ry < 0 || rx > 1 || ry > 1) {
            return null;
        }
        return new int[]{(int) Math.round(rx * 1280), (int) Math.round(ry * 720)};
    }

    /**
     * The browser's back / forward buttons on a website app: the mouse's side buttons, Alt + Left
     * / Right (and the remote's Back button on mouse-only sites). Goes through the same path as
     * clicks, so everyone watching goes back too.
     */
    private boolean webNavigate(int dir) {
        if (!webMouseOpen()) return false;
        com.pixeltv.client.WebAppView w = TvClientManager.webAppFor(pos);
        if (w == null || !w.hasPicture()) return false;
        w.localInput(WebInput.NAV, dir, 0, 0);
        flash("BACK");
        return true;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        com.pixeltv.client.WebAppView w = mouseWeb();
        int[] p = w == null ? null : toPage(mouseX, mouseY, false);
        if (p != null) w.localInput(WebInput.MOVE, p[0], p[1], 0);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        com.pixeltv.client.WebAppView w = mouseWeb();
        if (w != null) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_4 || button == GLFW.GLFW_MOUSE_BUTTON_5) return true; // back / forward
            int[] p = toPage(mouseX, mouseY, true);
            if (p != null) w.localInput(WebInput.UP, p[0], p[1], button);
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        com.pixeltv.client.WebAppView w = mouseWeb();
        if (w != null && key != GLFW.GLFW_KEY_ESCAPE) {
            w.localInput(WebInput.KEY_UP, key, modifiers, scanCode);
            return true;
        }
        return super.keyReleased(key, scanCode, modifiers);
    }

    /** Reads remote_layout.json (so a resource pack can swap the remote art and its buttons). */
    private void loadLayout() {
        if (client == null) return;
        try {
            Optional<Resource> res = client.getResourceManager().getResource(REMOTE_LAYOUT);
            if (res.isEmpty()) return;
            try (Reader r = res.get().getReader()) {
                JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
                int w = o.get("width").getAsInt(), h = o.get("height").getAsInt();
                JsonArray arr = o.getAsJsonArray("buttons");
                List<Key> list = new ArrayList<>();
                for (JsonElement el : arr) {
                    JsonObject b = el.getAsJsonObject();
                    String id = b.get("id").getAsString().toUpperCase(java.util.Locale.ROOT);
                    if (!SPECIAL_KEYS.contains(id)) RemoteButton.valueOf(id); // throws if unknown
                    list.add(new Key(id, b.get("x0").getAsInt(), b.get("y0").getAsInt(), b.get("x1").getAsInt(), b.get("y1").getAsInt()));
                }
                if (w > 0 && h > 0 && !list.isEmpty()) {
                    texW = w;
                    texH = h;
                    keys = List.copyOf(list);
                }
            }
        } catch (Exception ex) {
            PixelTv.LOGGER.warn("Couldn't read {}: {} (using the built-in remote layout)", REMOTE_LAYOUT, ex.toString());
            keys = DEFAULT_KEYS;
            texW = 256;
            texH = 704;
        }
    }

    private void applyMode() {
        TvClientManager.setFocused(pos, mode == Mode.FULLSCREEN);
        if (mode == Mode.ZOOM) TvZoom.start(pos);
        else TvZoom.stop();
    }

    @Override
    public void removed() {
        TvClientManager.setFocused(null, false);
        TvZoom.stop();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    // ================================================================== input → server

    private TvState state() {
        TvBlockEntity be = TvClientManager.get(pos);
        return be == null ? null : be.getState();
    }

    private void press(RemoteButton b) {
        // On a mouse-only site the remote can't move around, but Back works like a browser's.
        // (Sites driven with the remote let the TV handle Back: a page back, then out of the app.)
        if (b == RemoteButton.BACK && !webRemoteOpen() && webNavigate(-1)) return;
        flash(b.name());
        if (ClientPlayNetworking.canSend(Payloads.InputC2S.ID)) {
            ClientPlayNetworking.send(new Payloads.InputC2S(pos, b.ordinal()));
        }
        if (client != null) client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.8f, 0.12f));
    }

    private void text(int op, String text) {
        if (ClientPlayNetworking.canSend(Payloads.TextC2S.ID)) {
            ClientPlayNetworking.send(new Payloads.TextC2S(pos, op, text));
        }
    }

    private void flash(String key) {
        flashKey = key;
        flashUntil = System.currentTimeMillis() + 160;
    }

    /** True when the TV's search box has focus, so letter keys should type. */
    private boolean typing() {
        TvState s = state();
        if (webTyping() != null) return true;
        return s != null && s.powered && s.screen == TvState.Screen.APP && TvApps.YOUTUBE.equals(s.appId)
                && s.ytPage == TvState.YtPage.SEARCH && !s.ytRailFocused && !s.searchInResults;
    }

    /** The website app, when a text box on it is highlighted (so the keyboard types into it). */
    @org.jetbrains.annotations.Nullable
    private com.pixeltv.client.WebAppView webTyping() {
        TvState s = state();
        TvApps.App app = s == null ? null : TvApps.byId(s.appId);
        if (s == null || !s.powered || s.screen != TvState.Screen.APP || app == null || !app.isWeb() || app.mouseOnly()) return null;
        com.pixeltv.client.WebAppView web = TvClientManager.webAppFor(pos);
        return web != null && web.inputFocused() ? web : null;
    }

    /** Password boxes never go through the server: only your own TV gets what you type. */
    private boolean typePrivately() {
        com.pixeltv.client.WebAppView web = webTyping();
        return web != null && web.passwordFocused();
    }

    private boolean inPlayer() {
        TvState s = state();
        return s != null && s.powered && s.screen == TvState.Screen.APP && s.ytPage == TvState.YtPage.PLAYER && s.video != null;
    }

    /** Jump to the YouTube search box (opens YouTube's search if you're already in YouTube). */
    private void startTyping() {
        TvState s = state();
        flash("TYPE");
        TvApps.App app = s == null ? null : TvApps.byId(s.appId);
        if (s != null && s.screen == TvState.Screen.APP && TvApps.YOUTUBE.equals(s.appId) && s.ytPage != TvState.YtPage.PLAYER) {
            text(TvOs.TEXT_APPEND, "");
        } else if (app != null && app.isWeb() && client != null && client.player != null) {
            client.player.sendMessage(Text.literal(app.mouseOnly() ? "Press F to browse " + app.name() + " with your mouse and keyboard."
                    : "Highlight the site's search box with the arrows, then just type (or press F for mouse and keyboard)."), true);
        } else if (client != null && client.player != null) {
            client.player.sendMessage(Text.literal("Open YouTube on the TV to search."), true);
        }
    }

    private void setMode(Mode m) {
        mode = mode == m ? Mode.REMOTE : m;
        if (mode == Mode.FULLSCREEN) showRemote = false;
        else showRemote = ClientConfig.get().showRemote;
        applyMode();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (mode == Mode.FULLSCREEN && webMouseOpen()) {
            // Browsing a website with the mouse and keyboard: Esc leaves fullscreen, every other key goes to the site.
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                setMode(Mode.FULLSCREEN);
                return true;
            }
            if ((modifiers & GLFW.GLFW_MOD_ALT) != 0 && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
                webNavigate(key == GLFW.GLFW_KEY_LEFT ? -1 : 1);
                return true;
            }
            com.pixeltv.client.WebAppView w = mouseWeb();
            if (w != null) {
                w.localInput(WebInput.KEY_DOWN, key, modifiers, scanCode);
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            close();
            return true;
        }
        boolean typing = typing();
        switch (key) {
            case GLFW.GLFW_KEY_UP -> { press(RemoteButton.UP); return true; }
            case GLFW.GLFW_KEY_DOWN -> { press(RemoteButton.DOWN); return true; }
            case GLFW.GLFW_KEY_LEFT -> { press(RemoteButton.LEFT); return true; }
            case GLFW.GLFW_KEY_RIGHT -> { press(RemoteButton.RIGHT); return true; }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (typePrivately()) { flash("OK"); webTyping().keyLocally(true); }
                else if (typing) { flash("OK"); text(TvOs.TEXT_SUBMIT, ""); }
                else press(RemoteButton.OK);
                return true;
            }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                TvState s = state();
                if (typePrivately()) webTyping().keyLocally(false);
                else if (webTyping() != null) text(TvOs.TEXT_BACKSPACE, "");
                else if (typing && s != null && !s.searchText.isEmpty()) text(TvOs.TEXT_BACKSPACE, "");
                else press(RemoteButton.BACK);
                return true;
            }
            case GLFW.GLFW_KEY_HOME -> { press(RemoteButton.HOME); return true; }
            case GLFW.GLFW_KEY_PAGE_UP -> { press(RemoteButton.VOL_UP); return true; }
            case GLFW.GLFW_KEY_PAGE_DOWN -> { press(RemoteButton.VOL_DOWN); return true; }
            case GLFW.GLFW_KEY_TAB -> { showRemote = !showRemote; return true; }
            case GLFW.GLFW_KEY_F11 -> { setMode(Mode.FULLSCREEN); return true; }
            default -> { }
        }
        if (typing) return false; // let charTyped() type the letter
        switch (key) {
            case GLFW.GLFW_KEY_W -> press(RemoteButton.UP);
            case GLFW.GLFW_KEY_S -> press(RemoteButton.DOWN);
            case GLFW.GLFW_KEY_A -> press(RemoteButton.LEFT);
            case GLFW.GLFW_KEY_D -> press(RemoteButton.RIGHT);
            case GLFW.GLFW_KEY_SPACE -> press(inPlayer() ? RemoteButton.PLAY_PAUSE : RemoteButton.OK);
            case GLFW.GLFW_KEY_H -> press(RemoteButton.HOME);
            case GLFW.GLFW_KEY_P, GLFW.GLFW_KEY_K -> press(RemoteButton.PLAY_PAUSE);
            case GLFW.GLFW_KEY_J, GLFW.GLFW_KEY_COMMA -> press(RemoteButton.REWIND);
            case GLFW.GLFW_KEY_L, GLFW.GLFW_KEY_PERIOD -> press(RemoteButton.FAST_FORWARD);
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> press(RemoteButton.VOL_UP);
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> press(RemoteButton.VOL_DOWN);
            case GLFW.GLFW_KEY_M -> press(RemoteButton.MUTE);
            case GLFW.GLFW_KEY_C -> press(RemoteButton.CAPTIONS);
            case GLFW.GLFW_KEY_X -> press(RemoteButton.HIDE_UI);
            case GLFW.GLFW_KEY_F -> setMode(Mode.FULLSCREEN);
            case GLFW.GLFW_KEY_Z -> setMode(Mode.ZOOM);
            case GLFW.GLFW_KEY_SLASH, GLFW.GLFW_KEY_T -> startTyping();
            default -> {
                return super.keyPressed(key, scanCode, modifiers);
            }
        }
        return true;
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        com.pixeltv.client.WebAppView mw = mouseWeb();
        if (mw != null) {
            if (chr != 0) mw.localInput(WebInput.CHAR, chr, modifiers, 0);
            return true;
        }
        if (!typing() || chr < 32 || chr == 127) return false;
        flash("TYPE");
        if (typePrivately()) webTyping().typeLocally(String.valueOf(chr));
        else text(TvOs.TEXT_APPEND, String.valueOf(chr));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        com.pixeltv.client.WebAppView w = mouseWeb();
        if (w != null) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_4 || button == GLFW.GLFW_MOUSE_BUTTON_5) {
                webNavigate(button == GLFW.GLFW_MOUSE_BUTTON_4 ? -1 : 1); // the mouse's back / forward buttons
                return true;
            }
            int[] p = toPage(mouseX, mouseY, false);
            if (p != null) w.localInput(WebInput.DOWN, p[0], p[1], button);
            return true;
        }
        if (button == 0 && showRemote && remoteW > 0) {
            double tx = (mouseX - remoteX) * texW / (double) remoteW;
            double ty = (mouseY - remoteY) * texH / (double) remoteH;
            for (Key k : keys) {
                if (k.hit(tx, ty)) {
                    clickKey(k.id());
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void clickKey(String id) {
        switch (id) {
            case "TYPE" -> startTyping();
            case "FULLSCREEN" -> { flash(id); setMode(Mode.FULLSCREEN); }
            default -> press(RemoteButton.valueOf(id));
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        com.pixeltv.client.WebAppView w = mouseWeb();
        if (w != null) {
            int[] p = toPage(mouseX, mouseY, true);
            if (p != null && verticalAmount != 0) w.localInput(WebInput.WHEEL, p[0], p[1], verticalAmount);
            return true;
        }
        if (verticalAmount > 0) press(RemoteButton.VOL_UP);
        else if (verticalAmount < 0) press(RemoteButton.VOL_DOWN);
        return true;
    }

    @Override
    public void tick() {
        TvBlockEntity be = TvClientManager.get(pos);
        if (be == null || client == null || client.player == null
                || client.player.squaredDistanceTo(Vec3d.ofCenter(pos)) > 64 * 64) {
            close();
            return;
        }
        // Opening a mouse-only website (AniHost) puts everyone holding the remote into fullscreen,
        // where it's browsed with the mouse and keyboard. (Esc leaves fullscreen, F goes back in.)
        boolean webMouse = webMouseOpen() && !webRemoteOpen();
        if (webMouse && !wasWebMouse && mode != Mode.FULLSCREEN) setMode(Mode.FULLSCREEN);
        wasWebMouse = webMouse;
        if (ClientConfig.get().gamepad) {
            gamepad.poll(new Gamepad.Listener() {
                @Override
                public void press(RemoteButton button) {
                    TvControlScreen.this.press(button);
                }

                @Override
                public void type() {
                    startTyping();
                }

                @Override
                public void toggleRemote() {
                    showRemote = !showRemote;
                }
            });
        }
    }

    // ================================================================== drawing

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // No blur/dim: you're watching the TV in the world (or fullscreen, drawn below).
        if (mode == Mode.FULLSCREEN) context.fill(0, 0, width, height, 0xFF000000);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context, mouseX, mouseY, delta);
        TvBlockEntity be = TvClientManager.get(pos);
        TvState s = be == null ? null : be.getState();

        // Fade the dimming in/out with the zoom, independent of frame rate.
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 0 : Math.min(0.1f, (now - lastFrameNanos) / 1e9f);
        lastFrameNanos = now;
        float goal = mode == Mode.ZOOM ? 1f : 0f;
        dimFade += (goal - dimFade) * (1f - (float) Math.exp(-dt * 7f));
        if (Math.abs(goal - dimFade) < 0.003f) dimFade = goal;
        int dim = Math.max(0, Math.min(90, ClientConfig.get().zoomDim));
        if (mode != Mode.FULLSCREEN && be != null && s != null && dim > 0 && dimFade > 0.003f) {
            drawDim(context, be, dimFade * dim / 100f);
        }

        if (mode == Mode.FULLSCREEN) {
            int w = width, h = width * 9 / 16;
            if (h > height) {
                h = height;
                w = height * 16 / 9;
            }
            int x = (width - w) / 2, y = (height - h) / 2;
            fsX = x;
            fsY = y;
            fsW = w;
            fsH = h;
            Identifier tex = null;
            TvScreen screen = TvClientManager.screenFor(pos);
            com.pixeltv.client.WebAppView web = screen != null && screen.hasPicture() ? screen.webApp() : null;
            boolean webPic = web != null && web.hasPicture();
            if (be != null && TvClientManager.isLit(be)) {
                if (webPic) tex = web.texture();
                else if (screen != null && screen.hasPicture()) tex = screen.texture();
                else tex = PixelTvClient.hasMcef() ? LOADING_TEX : NO_MCEF_TEX;
            }
            if (tex != null) {
                boolean placeholder = tex == LOADING_TEX || tex == NO_MCEF_TEX;
                int tw = placeholder || screen == null ? 512 : webPic ? web.width() : screen.width();
                int th = placeholder || screen == null ? 288 : webPic ? web.height() : screen.height();
                context.drawTexture(tex, x, y, w, h, 0, 0, tw, th, tw, th);
            } else {
                context.drawCenteredTextWithShadow(textRenderer, "The TV is off — press the power button", width / 2, height / 2, 0xAAAAAA);
            }
        }

        if (mode != Mode.FULLSCREEN && be != null) drawCleanPicture(context, be);

        if (showRemote) drawRemote(context, mouseX, mouseY, s);
        else remoteW = 0;


        if (s != null && s.locked && client != null && client.player != null && s.owner != null
                && !s.owner.equals(client.player.getUuid())) {
            context.drawTextWithShadow(textRenderer, "Remote locked by " + s.ownerName, 10, 10, 0xFF8080);
        }
        // (No widgets on this screen, so Screen.render — which would redraw the background — isn't needed.)
    }

    /**
     * With a shader pack on, the world (and the TV in it) goes through the pack's lighting, colour
     * grading and motion smoothing, which tints the picture and makes it look choppy. While you're
     * watching through this screen, draw the picture again on top of the finished frame, exactly
     * over the TV, so it keeps its real colours and frame rate. Skipped if a block is in the way.
     */
    private void drawCleanPicture(DrawContext context, TvBlockEntity be) {
        if (!ClientConfig.get().shaderPictureFix || !com.pixeltv.client.render.ShaderCompat.shadersOn()) return;
        if (!be.getState().powered || client == null) return;
        TvScreen screen = TvClientManager.screenFor(pos);
        if (screen == null || !screen.hasPicture()) return;
        com.pixeltv.client.WebAppView web = screen.webApp();
        Identifier tex = web != null && web.hasPicture() ? web.texture() : screen.texture();
        final int cols = 16, rows = 9;
        float[][][] g = WorldCapture.screenGrid(be, width, height, cols, rows);
        if (g == null || WorldCapture.screenBlocked(be, client)) return;

        context.draw();
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionTexProgram);
        RenderSystem.setShaderTexture(0, tex);
        BufferBuilder bb = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
        for (int j = 0; j < rows; j++) {
            for (int i = 0; i < cols; i++) {
                float u0 = i / (float) cols, u1 = (i + 1) / (float) cols, v0 = j / (float) rows, v1 = (j + 1) / (float) rows;
                bb.vertex(m, g[j][i][0], g[j][i][1], 0).texture(u0, v0);
                bb.vertex(m, g[j + 1][i][0], g[j + 1][i][1], 0).texture(u0, v1);
                bb.vertex(m, g[j + 1][i + 1][0], g[j + 1][i + 1][1], 0).texture(u1, v1);
                bb.vertex(m, g[j][i + 1][0], g[j][i + 1][1], 0).texture(u1, v0);
            }
        }
        BufferRenderer.drawWithGlobalProgram(bb.end());
        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
    }

    private void drawRemote(DrawContext context, int mouseX, int mouseY, TvState s) {
        remoteH = Math.min(264, height - 40);
        remoteW = remoteH * texW / texH;
        remoteX = width - remoteW - 12;
        remoteY = (height - remoteH) / 2;
        context.drawTexture(REMOTE_TEX, remoteX, remoteY, remoteW, remoteH, 0, 0, texW, texH, texW, texH);

        double tx = (mouseX - remoteX) * texW / (double) remoteW;
        double ty = (mouseY - remoteY) * texH / (double) remoteH;
        boolean flashing = System.currentTimeMillis() < flashUntil;
        for (Key k : keys) {
            boolean hover = k.hit(tx, ty);
            boolean lit = flashing && k.id().equals(flashKey);
            if (!hover && !lit) continue;
            int x0 = remoteX + k.x0() * remoteW / texW, y0 = remoteY + k.y0() * remoteH / texH;
            int x1 = remoteX + k.x1() * remoteW / texW, y1 = remoteY + k.y1() * remoteH / texH;
            context.fill(x0, y0, x1, y1, lit ? 0x66FFFFFF : 0x30FFFFFF);
        }
        if (s != null) {
            ClientConfig cfg = ClientConfig.get();
            String status = !s.powered ? "TV is off" : (s.muted ? "Muted" : "Vol " + s.volume)
                    + (s.powered && cfg.ownVolume ? "  (you: " + cfg.ownVolumeLevel + ")" : "");
            context.drawCenteredTextWithShadow(textRenderer, status, remoteX + remoteW / 2, remoteY - 11, 0xFFFFFF);
        }
    }

    /**
     * Darkens everything except the TV: a dark frame whose inner edge follows the TV's outline on
     * screen (worked out from the last world frame's camera), with a short soft edge.
     */
    private void drawDim(DrawContext context, TvBlockEntity be, float amount) {
        float[][] tv = WorldCapture.tvCornersOnScreen(be, width, height);
        int a = Math.round(Math.max(0f, Math.min(1f, amount)) * 255f);
        if (a <= 0) return;
        int dark = (a << 24);
        if (tv == null) {
            context.fill(0, 0, width, height, dark);
            return;
        }
        float cx = 0, cy = 0;
        for (float[] c : tv) { cx += c[0] / 4f; cy += c[1] / 4f; }
        float span = Math.max(Math.abs(tv[1][0] - tv[0][0]), Math.abs(tv[2][1] - tv[1][1]));
        float feather = Math.max(4f, span * 0.06f);
        float[][] outer = new float[4][2];
        for (int i = 0; i < 4; i++) {
            float dx = tv[i][0] - cx, dy = tv[i][1] - cy;
            float len = (float) Math.max(1e-3, Math.sqrt(dx * dx + dy * dy));
            outer[i][0] = clamp(tv[i][0] + dx / len * feather, 0, width);
            outer[i][1] = clamp(tv[i][1] + dy / len * feather, 0, height);
        }
        float[][] scr = {{0, 0}, {width, 0}, {width, height}, {0, height}};

        context.draw(); // flush anything DrawContext has batched so far
        Matrix4f m = context.getMatrices().peek().getPositionMatrix();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        BufferBuilder bb = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            // soft edge: clear at the TV, full dark a little way out
            bb.vertex(m, tv[i][0], tv[i][1], 0).color(0);
            bb.vertex(m, tv[j][0], tv[j][1], 0).color(0);
            bb.vertex(m, outer[j][0], outer[j][1], 0).color(dark);
            bb.vertex(m, outer[i][0], outer[i][1], 0).color(dark);
            // the rest of the screen
            bb.vertex(m, outer[i][0], outer[i][1], 0).color(dark);
            bb.vertex(m, outer[j][0], outer[j][1], 0).color(dark);
            bb.vertex(m, scr[j][0], scr[j][1], 0).color(dark);
            bb.vertex(m, scr[i][0], scr[i][1], 0).color(dark);
        }
        BufferRenderer.drawWithGlobalProgram(bb.end());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
