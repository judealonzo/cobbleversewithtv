package com.pixeltv.client.render;

import com.pixeltv.block.TvBlock;
import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.block.TvGeometry;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Remembers the camera matrices from the last rendered world frame so 2D screens can work out
 * where the TV appears on screen (used to dim everything around it in "Zoom to TV").
 */
public final class WorldCapture {
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static Vec3d camera = Vec3d.ZERO;
    private static boolean valid = false;

    public static void capture(Matrix4f view, Matrix4f projection, Vec3d cameraPos) {
        VIEW.set(view);
        PROJECTION.set(projection);
        camera = cameraPos;
        valid = true;
    }

    /** Same transforms as TvRenderer: TV "pixel" space → world space relative to the camera. */
    @Nullable
    private static Matrix4f screenModel(TvBlockEntity be) {
        if (!valid || be.getWorld() == null) return null;
        BlockState st = be.getCachedState();
        if (!st.contains(TvBlock.FACING)) return null;
        Direction facing = st.get(TvBlock.FACING);
        boolean wall = TvGeometry.isWallMounted(be.getWorld(), be.getPos(), facing);
        float back = wall ? TvGeometry.WALL_BACK_Z : TvGeometry.STAND_BACK_Z;
        float tilt = be.getState().tilt;
        float pivotY = tilt >= 0 ? TvGeometry.BODY_BOTTOM : TvGeometry.BODY_TOP;
        return new Matrix4f()
                .translation((float) (be.getPos().getX() - camera.x), (float) (be.getPos().getY() - camera.y),
                        (float) (be.getPos().getZ() - camera.z))
                .translate(0.5f, 0, 0.5f)
                .rotateY((float) Math.toRadians(-facing.asRotation()))
                .translate(-1.5f, 0, -0.5f)
                .scale(1 / 16f)
                .translate(0, pivotY, back)
                .rotateX((float) Math.toRadians(tilt))
                .translate(0, -pivotY, -back);
    }

    private static float screenZ(TvBlockEntity be) {
        boolean wall = be.getWorld() != null && be.getCachedState().contains(TvBlock.FACING)
                && TvGeometry.isWallMounted(be.getWorld(), be.getPos(), be.getCachedState().get(TvBlock.FACING));
        return (wall ? TvGeometry.WALL_BACK_Z : TvGeometry.STAND_BACK_Z) + TvGeometry.BODY_DEPTH + 0.02f;
    }

    /**
     * The picture area as a grid of GUI positions ([row][col] = {x, y}, row 0 at the top), fine
     * enough that drawing it as flat 2D cells still looks perspective-correct. Null if any part
     * is behind the camera.
     */
    @Nullable
    public static float[][][] screenGrid(TvBlockEntity be, int guiWidth, int guiHeight, int cols, int rows) {
        Matrix4f m = screenModel(be);
        if (m == null) return null;
        float x0 = TvGeometry.BEZEL, x1 = TvGeometry.WIDTH - TvGeometry.BEZEL;
        float y0 = TvGeometry.BODY_BOTTOM + TvGeometry.BEZEL, y1 = TvGeometry.BODY_TOP - TvGeometry.BEZEL;
        float z = screenZ(be);
        float[][][] out = new float[rows + 1][cols + 1][];
        for (int j = 0; j <= rows; j++) {
            for (int i = 0; i <= cols; i++) {
                float lx = x0 + (x1 - x0) * i / cols, ly = y1 - (y1 - y0) * j / rows;
                Vector4f v = new Vector4f(m.transformPosition(new Vector3f(lx, ly, z)), 1f);
                VIEW.transform(v);
                PROJECTION.transform(v);
                if (v.w <= 0.05f) return null;
                out[j][i] = new float[]{(v.x / v.w * 0.5f + 0.5f) * guiWidth, (1f - (v.y / v.w * 0.5f + 0.5f)) * guiHeight};
            }
        }
        return out;
    }

    /**
     * True if a block sits between the camera and the picture (then the clean picture isn't drawn
     * on top, since it would cover that block).
     */
    public static boolean screenBlocked(TvBlockEntity be, net.minecraft.client.MinecraftClient client) {
        Matrix4f m = screenModel(be);
        if (m == null || client.world == null || client.player == null) return true;
        float x0 = TvGeometry.BEZEL + 1, x1 = TvGeometry.WIDTH - TvGeometry.BEZEL - 1;
        float y0 = TvGeometry.BODY_BOTTOM + TvGeometry.BEZEL + 1, y1 = TvGeometry.BODY_TOP - TvGeometry.BEZEL - 1;
        float z = screenZ(be) + 1.5f; // a little in front of the glass
        float[][] pts = {{(x0 + x1) / 2, (y0 + y1) / 2}, {x0, y0}, {x1, y0}, {x0, y1}, {x1, y1}};
        for (float[] p : pts) {
            Vector3f rel = m.transformPosition(new Vector3f(p[0], p[1], z));
            Vec3d target = camera.add(rel.x, rel.y, rel.z);
            net.minecraft.util.hit.BlockHitResult hit = client.world.raycast(new net.minecraft.world.RaycastContext(camera, target,
                    net.minecraft.world.RaycastContext.ShapeType.OUTLINE, net.minecraft.world.RaycastContext.FluidHandling.NONE, client.player));
            if (hit.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK
                    && !(client.world.getBlockState(hit.getBlockPos()).getBlock() instanceof TvBlock)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The TV's four corners (top-left, top-right, bottom-right, bottom-left) in GUI coordinates,
     * or null if the TV isn't fully in front of the camera.
     */
    @Nullable
    public static float[][] tvCornersOnScreen(TvBlockEntity be, int guiWidth, int guiHeight) {
        if (!valid || be.getWorld() == null) return null;
        BlockState st = be.getCachedState();
        if (!st.contains(TvBlock.FACING)) return null;
        Direction facing = st.get(TvBlock.FACING);
        boolean wall = TvGeometry.isWallMounted(be.getWorld(), be.getPos(), facing);
        float back = wall ? TvGeometry.WALL_BACK_Z : TvGeometry.STAND_BACK_Z;
        float tilt = be.getState().tilt;
        float pivotY = tilt >= 0 ? TvGeometry.BODY_BOTTOM : TvGeometry.BODY_TOP;
        float front = back + TvGeometry.BODY_DEPTH;

        // Same transforms as TvRenderer, relative to the camera.
        Matrix4f m = new Matrix4f()
                .translation((float) (be.getPos().getX() - camera.x), (float) (be.getPos().getY() - camera.y),
                        (float) (be.getPos().getZ() - camera.z))
                .translate(0.5f, 0, 0.5f)
                .rotateY((float) Math.toRadians(-facing.asRotation()))
                .translate(-1.5f, 0, -0.5f)
                .scale(1 / 16f)
                .translate(0, pivotY, back)
                .rotateX((float) Math.toRadians(tilt))
                .translate(0, -pivotY, -back);

        float[][] local = {
                {0, TvGeometry.BODY_TOP}, {TvGeometry.WIDTH, TvGeometry.BODY_TOP},
                {TvGeometry.WIDTH, TvGeometry.BODY_BOTTOM}, {0, TvGeometry.BODY_BOTTOM}
        };
        float[][] out = new float[4][2];
        for (int i = 0; i < 4; i++) {
            Vector3f p = m.transformPosition(new Vector3f(local[i][0], local[i][1], front));
            Vector4f v = new Vector4f(p, 1f);
            VIEW.transform(v);
            PROJECTION.transform(v);
            if (v.w <= 0.01f) return null;
            float nx = v.x / v.w, ny = v.y / v.w;
            out[i][0] = (nx * 0.5f + 0.5f) * guiWidth;
            out[i][1] = (1f - (ny * 0.5f + 0.5f)) * guiHeight;
        }
        return out;
    }

    private WorldCapture() { }
}
