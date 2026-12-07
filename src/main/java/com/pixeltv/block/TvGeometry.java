package com.pixeltv.block;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;

/**
 * Shared measurements of the TV model, in pixels (1/16 block), in the TV's own frame:
 * x runs left→right as seen by someone facing the screen (0..48), y runs up (0..32),
 * z runs from the wall (0) toward the viewer (16).
 * Used by both the hitboxes (server and client) and the renderer, so they always agree.
 */
public final class TvGeometry {
    public static final float WIDTH = 48, HEIGHT = 32;
    public static final float BODY_BOTTOM = 4, BODY_TOP = 32;
    public static final float BODY_DEPTH = 2;
    public static final float BEZEL = 1;
    /** Back of the TV body when hung on a wall vs. standing on its foot. */
    public static final float WALL_BACK_Z = 1, STAND_BACK_Z = 7;

    /** The block the screen is facing away from — solid means "hang it on the wall". */
    public static boolean isWallMounted(BlockView world, BlockPos master, Direction facing) {
        BlockPos behind = master.up().offset(facing.getOpposite());
        BlockState st = world.getBlockState(behind);
        return st.isSideSolidFullSquare(world, behind, facing);
    }

    /**
     * How far (pixels) the tilted panel sticks out toward the viewer at height {@code y}.
     * Positive tilt tips the top toward the viewer (pivot at the bottom-back edge);
     * negative tilt tips the bottom out (pivot at the top-back edge).
     */
    public static float forwardAt(float y, float tiltDeg) {
        double s = Math.sin(Math.toRadians(Math.abs(tiltDeg)));
        float yy = Math.max(BODY_BOTTOM, Math.min(BODY_TOP, y));
        return (float) (tiltDeg >= 0 ? (yy - BODY_BOTTOM) * s : (BODY_TOP - yy) * s);
    }

    private TvGeometry() { }
}
