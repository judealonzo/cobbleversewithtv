package com.pixeltv.client.render;

import com.pixeltv.PixelTv;
import com.pixeltv.block.TvBlock;
import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.block.TvGeometry;
import com.pixeltv.client.PixelTvClient;
import com.pixeltv.client.TvClientManager;
import com.pixeltv.client.TvScreen;
import com.pixeltv.tv.TvState;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.world.World;

/**
 * Draws the whole TV (body, stand or wall bracket, and the screen) so the panel can tilt to any
 * angle. Works in "pixels": the 3x2 structure is 48 x 32 x 16 units, with z = 0 at the wall.
 */
public class TvRenderer implements BlockEntityRenderer<TvBlockEntity> {
    private static final Identifier BODY = PixelTv.id("textures/block/tv_body.png");
    private static final Identifier SCREEN_OFF = PixelTv.id("textures/block/screen_off.png");
    private static final Identifier SCREEN_LOADING = PixelTv.id("textures/block/screen_loading.png");
    private static final Identifier SCREEN_NO_MCEF = PixelTv.id("textures/block/screen_nomcef.png");
    private static final int FULL_BRIGHT = LightmapTextureManager.MAX_LIGHT_COORDINATE;

    /** UV rectangles (in a 64x64 atlas) for each material. */
    private static final float[] MATTE = uv(0, 0, 16, 16);
    private static final float[] BEZEL = uv(16, 0, 32, 16);
    private static final float[] METAL = uv(32, 0, 48, 16);
    private static final float[] WHITE = uv(49, 1, 63, 15);
    private static final float[] BACK = uv(0, 16, 64, 32);
    private static final float[] BRACKET = uv(0, 32, 32, 48);

    public TvRenderer(BlockEntityRendererFactory.Context ctx) {
    }

    private static float[] uv(float u0, float v0, float u1, float v1) {
        return new float[]{u0 / 64f, v0 / 64f, u1 / 64f, v1 / 64f};
    }

    @Override
    public void render(TvBlockEntity be, float tickDelta, MatrixStack matrices, VertexConsumerProvider buffers, int light, int overlay) {
        World world = be.getWorld();
        BlockState st = be.getCachedState();
        if (world == null || !st.contains(TvBlock.FACING)) return;
        Direction facing = st.get(TvBlock.FACING);
        TvState s = be.getState();
        boolean wall = TvGeometry.isWallMounted(world, be.getPos(), facing);
        float back = wall ? TvGeometry.WALL_BACK_Z : TvGeometry.STAND_BACK_Z;
        int frameLight = WorldRenderer.getLightmapCoordinates(world, be.getPos().offset(facing).up());

        matrices.push();
        matrices.translate(0.5, 0, 0.5);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-facing.asRotation()));
        matrices.translate(-1.5, 0, -0.5);
        matrices.scale(1 / 16f, 1 / 16f, 1 / 16f);

        VertexConsumer body = buffers.getBuffer(RenderLayer.getEntityCutoutNoCull(BODY));
        MatrixStack.Entry e = matrices.peek();

        boolean lit = TvClientManager.isLit(be);
        if (lit && !ShaderCompat.shadowPass()) TvClientManager.onDrawn(be.getPos());
        TvScreen screen = lit ? TvClientManager.screenFor(be.getPos()) : null;
        boolean picture = screen != null && screen.hasPicture();
        // Iris's shadow map doesn't need a sharp picture; skip the work there.
        if (picture && !ShaderCompat.shadowPass()) ScreenFx.prepare(screen);

        // ---- mount (doesn't tilt)
        if (wall) {
            box(body, e, 17, 11, 0, 31, 25, back, BRACKET, 0xFFFFFFFF, frameLight);
        } else {
            box(body, e, 13, 0, back - 4, 35, 0.8f, back + 6, METAL, 0xFFFFFFFF, frameLight);   // foot
            box(body, e, 22.5f, 0.8f, back + 0.4f, 25.5f, 6, back + 1.6f, METAL, 0xFFFFFFFF, frameLight); // neck
        }

        // ---- panel (tilts around its bottom-back edge, or top-back edge for negative tilt)
        float tilt = s.tilt;
        float pivotY = tilt >= 0 ? TvGeometry.BODY_BOTTOM : TvGeometry.BODY_TOP;
        matrices.push();
        matrices.translate(0, pivotY, back);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(tilt));
        matrices.translate(0, -pivotY, -back);
        e = matrices.peek();

        float front = back + TvGeometry.BODY_DEPTH;
        // Body: matte sides/back, glossy front bezel.
        box(body, e, 0, TvGeometry.BODY_BOTTOM, back, TvGeometry.WIDTH, TvGeometry.BODY_TOP, front, MATTE, 0xFFFFFFFF, frameLight);
        quadFacingViewer(body, e, 0, TvGeometry.BODY_BOTTOM, TvGeometry.WIDTH, TvGeometry.BODY_TOP, front + 0.005f, BEZEL, 0xFFFFFFFF, frameLight);
        box(body, e, 10, 8, back - 0.6f, 38, 28, back, BACK, 0xFFFFFFFF, frameLight);

        // Power LED: white when on, red in standby.
        int led = s.powered ? 0xFFD8F2FF : 0xFFE0352B;
        quadFacingViewer(body, e, 23.3f, TvGeometry.BODY_BOTTOM + 0.25f, 24.7f, TvGeometry.BODY_BOTTOM + 0.7f, front + 0.01f, WHITE, led,
                FULL_BRIGHT);

        // Screen
        float x0 = TvGeometry.BEZEL, x1 = TvGeometry.WIDTH - TvGeometry.BEZEL;
        float y0 = TvGeometry.BODY_BOTTOM + TvGeometry.BEZEL, y1 = TvGeometry.BODY_TOP - TvGeometry.BEZEL;
        Identifier tex;
        int screenLight;
        if (lit) {
            com.pixeltv.client.WebAppView web = picture ? screen.webApp() : null;
            if (picture) tex = web != null && web.hasPicture() ? web.texture() : screen.texture();
            else tex = PixelTvClient.hasMcef() ? SCREEN_LOADING : SCREEN_NO_MCEF;
            screenLight = FULL_BRIGHT;
        } else {
            tex = SCREEN_OFF;
            screenLight = frameLight;
        }
        VertexConsumer screenBuf = buffers.getBuffer(RenderLayer.getText(tex));
        float z = front + 0.02f;
        // Drawn with both windings so it shows no matter how the render layer culls.
        vertex(screenBuf, e, x0, y0, z, 0, 1, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x1, y0, z, 1, 1, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x1, y1, z, 1, 0, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x0, y1, z, 0, 0, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x0, y1, z, 0, 0, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x1, y1, z, 1, 0, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x1, y0, z, 1, 1, 0xFFFFFFFF, screenLight, 0, 0, 1);
        vertex(screenBuf, e, x0, y0, z, 0, 1, 0xFFFFFFFF, screenLight, 0, 0, 1);

        // Something only this player can sort out on a website app: it wants them to prove they're
        // human (Cloudflare), or it didn't load at all. Say so (and how), right on their TV.
        if (lit && picture && !ShaderCompat.shadowPass()) {
            com.pixeltv.client.WebAppView web = screen.webApp();
            if (web != null) {
                com.pixeltv.tv.TvApps.App app = com.pixeltv.tv.TvApps.byId(s.appId);
                String name = app == null ? "The site" : app.name();
                String err = web.loadError();
                if (err != null) {
                    drawHint(matrices, buffers, x0, x1, y0, y1, z, Text.literal(name + " didn't load on your TV"),
                            Text.literal(err + " (your internet may block it)"));
                } else if (web.hasPicture() && web.needsVerification()) {
                    drawHint(matrices, buffers, x0, x1, y0, y1, z, Text.literal(name + " wants to check you're human"),
                            Text.literal("Right-click the TV \u2192 Fullscreen, then tick the box"));
                }
            }
        }

        matrices.pop();
        matrices.pop();
    }

    private static void drawHint(MatrixStack matrices, VertexConsumerProvider buffers, float x0, float x1, float y0, float y1, float z,
                                 Text... lines) {
        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        Text[] VERIFY = lines;
        int widest = 1;
        for (Text t : VERIFY) widest = Math.max(widest, tr.getWidth(t));
        float s = Math.min(0.16f, (x1 - x0) * 0.86f / widest);
        matrices.push();
        matrices.translate((x0 + x1) / 2f, y0 + (y1 - y0) * 0.36f, z + 0.03f);
        matrices.scale(s, -s, s);
        Matrix4f m = matrices.peek().getPositionMatrix();
        for (int i = 0; i < VERIFY.length; i++) {
            tr.draw(VERIFY[i], -tr.getWidth(VERIFY[i]) / 2f, (i - 1) * 12f, i == 0 ? 0xFFFFFFFF : 0xFFFFD76A, false, m, buffers,
                    TextRenderer.TextLayerType.POLYGON_OFFSET, 0xD0000000, FULL_BRIGHT);
        }
        matrices.pop();
    }

    // ------------------------------------------------------------------ geometry helpers

    private static void vertex(VertexConsumer vc, MatrixStack.Entry e, float x, float y, float z,
                               float u, float v, int argb, int light, float nx, float ny, float nz) {
        vc.vertex(e, x, y, z).color(argb).texture(u, v).overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, nx, ny, nz);
    }

    private static float u(float[] m, float t) {
        return m[0] + (m[2] - m[0]) * t;
    }

    private static float v(float[] m, float t) {
        return m[1] + (m[3] - m[1]) * t;
    }

    /** A quad on the plane z, facing the viewer (+z). */
    private static void quadFacingViewer(VertexConsumer vc, MatrixStack.Entry e, float x0, float y0, float x1, float y1, float z,
                                         float[] m, int argb, int light) {
        vertex(vc, e, x0, y0, z, u(m, 0), v(m, 1), argb, light, 0, 0, 1);
        vertex(vc, e, x1, y0, z, u(m, 1), v(m, 1), argb, light, 0, 0, 1);
        vertex(vc, e, x1, y1, z, u(m, 1), v(m, 0), argb, light, 0, 0, 1);
        vertex(vc, e, x0, y1, z, u(m, 0), v(m, 0), argb, light, 0, 0, 1);
    }

    /** An axis-aligned box with all six faces wound counter-clockwise from outside. */
    private static void box(VertexConsumer vc, MatrixStack.Entry e, float x0, float y0, float z0, float x1, float y1, float z1,
                            float[] m, int argb, int light) {
        float u0 = m[0], v0 = m[1], u1 = m[2], v1 = m[3];
        // south (+z)
        vertex(vc, e, x0, y0, z1, u0, v1, argb, light, 0, 0, 1);
        vertex(vc, e, x1, y0, z1, u1, v1, argb, light, 0, 0, 1);
        vertex(vc, e, x1, y1, z1, u1, v0, argb, light, 0, 0, 1);
        vertex(vc, e, x0, y1, z1, u0, v0, argb, light, 0, 0, 1);
        // north (-z)
        vertex(vc, e, x1, y0, z0, u0, v1, argb, light, 0, 0, -1);
        vertex(vc, e, x0, y0, z0, u1, v1, argb, light, 0, 0, -1);
        vertex(vc, e, x0, y1, z0, u1, v0, argb, light, 0, 0, -1);
        vertex(vc, e, x1, y1, z0, u0, v0, argb, light, 0, 0, -1);
        // west (-x)
        vertex(vc, e, x0, y0, z0, u0, v1, argb, light, -1, 0, 0);
        vertex(vc, e, x0, y0, z1, u1, v1, argb, light, -1, 0, 0);
        vertex(vc, e, x0, y1, z1, u1, v0, argb, light, -1, 0, 0);
        vertex(vc, e, x0, y1, z0, u0, v0, argb, light, -1, 0, 0);
        // east (+x)
        vertex(vc, e, x1, y0, z1, u0, v1, argb, light, 1, 0, 0);
        vertex(vc, e, x1, y0, z0, u1, v1, argb, light, 1, 0, 0);
        vertex(vc, e, x1, y1, z0, u1, v0, argb, light, 1, 0, 0);
        vertex(vc, e, x1, y1, z1, u0, v0, argb, light, 1, 0, 0);
        // up (+y)
        vertex(vc, e, x0, y1, z1, u0, v1, argb, light, 0, 1, 0);
        vertex(vc, e, x1, y1, z1, u1, v1, argb, light, 0, 1, 0);
        vertex(vc, e, x1, y1, z0, u1, v0, argb, light, 0, 1, 0);
        vertex(vc, e, x0, y1, z0, u0, v0, argb, light, 0, 1, 0);
        // down (-y)
        vertex(vc, e, x0, y0, z0, u0, v1, argb, light, 0, -1, 0);
        vertex(vc, e, x1, y0, z0, u1, v1, argb, light, 0, -1, 0);
        vertex(vc, e, x1, y0, z1, u1, v0, argb, light, 0, -1, 0);
        vertex(vc, e, x0, y0, z1, u0, v0, argb, light, 0, -1, 0);
    }

    @Override
    public boolean rendersOutsideBoundingBox(TvBlockEntity be) {
        return true; // the TV is 3x2 blocks but lives in one block entity
    }

    @Override
    public int getRenderDistance() {
        return 128;
    }
}
