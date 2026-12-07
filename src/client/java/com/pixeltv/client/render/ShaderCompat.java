package com.pixeltv.client.render;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;

/**
 * Talks to Iris (shader packs) through its public API, by reflection so the mod doesn't need
 * Iris to build or run.
 */
public final class ShaderCompat {
    private static boolean tried = false;
    private static Object api;
    private static Method inUse, shadowPass;

    private static void init() {
        if (tried) return;
        tried = true;
        if (!FabricLoader.getInstance().isModLoaded("iris")) return;
        try {
            Class<?> c = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            api = c.getMethod("getInstance").invoke(null);
            inUse = c.getMethod("isShaderPackInUse");
            shadowPass = c.getMethod("isRenderingShadowPass");
        } catch (Throwable t) {
            api = null;
        }
    }

    /** True while a shader pack is switched on. */
    public static boolean shadersOn() {
        init();
        if (api == null) return false;
        try {
            return (Boolean) inUse.invoke(api);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True while Iris is drawing the shadow map (nothing there needs the TV's picture). */
    public static boolean shadowPass() {
        init();
        if (api == null) return false;
        try {
            return (Boolean) shadowPass.invoke(api);
        } catch (Throwable t) {
            return false;
        }
    }

    private ShaderCompat() { }
}
