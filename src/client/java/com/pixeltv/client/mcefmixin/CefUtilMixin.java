package com.pixeltv.client.mcefmixin;

import com.pixeltv.client.mcef.BrowserTweaks;
import org.cef.CefSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Adjusts how the bundled MCEF starts Chromium, so websites (and their captchas) see an ordinary
 * Chrome browser. See {@link BrowserTweaks} for what changes and why. Optional: if a future MCEF
 * changes this code, the mixin just doesn't apply (see pixeltv.mcef.mixins.json).
 */
@Mixin(targets = "com.cinemamod.mcef.CefUtil", remap = false)
public abstract class CefUtilMixin {
    @ModifyArg(method = "init", remap = false, index = 0,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lorg/cef/CefApp;getInstance([Ljava/lang/String;Lorg/cef/CefSettings;)Lorg/cef/CefApp;"))
    private static String[] pixeltv$switches(String[] switches) {
        return BrowserTweaks.switches(switches);
    }

    @ModifyArg(method = "init", remap = false, index = 1,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lorg/cef/CefApp;getInstance([Ljava/lang/String;Lorg/cef/CefSettings;)Lorg/cef/CefApp;"))
    private static CefSettings pixeltv$settings(CefSettings settings) {
        return BrowserTweaks.settings(settings);
    }
}
