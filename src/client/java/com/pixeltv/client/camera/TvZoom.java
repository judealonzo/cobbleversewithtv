package com.pixeltv.client.camera;

import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.TvClientManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;

/**
 * "Zoom to TV": smoothly turns your view toward the screen and narrows the field of view so the
 * TV fills most of the screen while you can still see the room around it.
 * This is purely local to your camera; nothing here is sent to the server.
 */
public final class TvZoom {
    @Nullable private static BlockPos target;
    private static float progress, prevProgress;
    private static double targetMultiplier = 1;
    private static boolean hudWasHidden;

    public static void start(BlockPos pos) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (target == null) hudWasHidden = mc.options.hudHidden;
        target = pos;
        mc.options.hudHidden = true;
    }

    public static void stop() {
        if (target != null) MinecraftClient.getInstance().options.hudHidden = hudWasHidden;
        target = null;
    }

    public static boolean isActive() {
        return target != null || progress > 0.001f;
    }

    /** 20 times a second: ease the zoom in/out and turn the player toward the screen. */
    public static void tick(MinecraftClient mc) {
        prevProgress = progress;
        ClientPlayerEntity player = mc.player;
        TvBlockEntity be = target == null ? null : TvClientManager.get(target);
        if (target != null && (be == null || player == null)) stop();
        float goal = target != null ? 1f : 0f;
        progress += (goal - progress) * 0.25f;
        if (Math.abs(goal - progress) < 0.002f) progress = goal;
        if (target == null || be == null || player == null) return;

        Vec3d eye = player.getEyePos();
        Vec3d center = TvClientManager.screenCenter(be);
        Vec3d d = center.subtract(eye);
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        float wantYaw = (float) (MathHelper.atan2(d.z, d.x) * (180 / Math.PI)) - 90f;
        float wantPitch = (float) -(MathHelper.atan2(d.y, horiz) * (180 / Math.PI));
        float yaw = player.getYaw(), pitch = player.getPitch();
        float newYaw = yaw + MathHelper.wrapDegrees(wantYaw - yaw) * 0.35f;
        float newPitch = pitch + (wantPitch - pitch) * 0.35f;
        player.prevYaw = yaw;
        player.prevPitch = pitch;
        player.setYaw(newYaw);
        player.setPitch(MathHelper.clamp(newPitch, -90, 90));
        player.setHeadYaw(newYaw);

        // Field of view that makes the screen fill roughly `zoomScreenFill` of the view height.
        double dist = Math.max(0.5, d.length());
        double screenHeight = 26 / 16.0;
        double fill = MathHelper.clamp(ClientConfig.get().zoomScreenFill, 0.3, 0.95);
        double wantFov = Math.toDegrees(2 * Math.atan((screenHeight / 2) / fill / dist));
        double baseFov = mc.options.getFov().getValue();
        targetMultiplier = MathHelper.clamp(wantFov / baseFov, 0.25, 1.0);
    }

    /** How far into the zoom we are, 0..1 and eased (used to fade the dimming in and out). */
    public static float easedProgress(float tickDelta) {
        float p = MathHelper.lerp(tickDelta, prevProgress, progress);
        return p * p * (3 - 2 * p);
    }

    @Nullable
    public static BlockPos target() {
        return target;
    }

    /** Applied to the world camera's field of view (see GameRendererMixin). */
    public static double fovMultiplier(float tickDelta) {
        float p = MathHelper.lerp(tickDelta, prevProgress, progress);
        if (p <= 0.0001f) return 1;
        double eased = p * p * (3 - 2 * p);
        return MathHelper.lerp(eased, 1.0, targetMultiplier);
    }

    private TvZoom() { }
}
