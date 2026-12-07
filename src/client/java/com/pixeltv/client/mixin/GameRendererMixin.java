package com.pixeltv.client.mixin;

import com.pixeltv.client.camera.TvZoom;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Narrows the world field of view while "Zoom to TV" is on (the held item is left alone). */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void pixeltv$zoomToTv(Camera camera, float tickDelta, boolean changingFov, CallbackInfoReturnable<Double> cir) {
        if (!changingFov) return;
        double mul = TvZoom.fovMultiplier(tickDelta);
        if (mul != 1.0) cir.setReturnValue(cir.getReturnValue() * mul);
    }
}
