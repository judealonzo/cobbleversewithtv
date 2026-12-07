package com.pixeltv.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.pixeltv.client.ClientConfig;
import com.pixeltv.client.TvScreen;
import com.pixeltv.client.WebAppView;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.HashMap;
import java.util.Map;

/**
 * Picture quality for the TV texture: mipmaps + anisotropic filtering so the screen doesn't
 * shimmer or look grainy from a distance or at an angle (rebuilt once per frame, only for TVs
 * being drawn).
 */
public final class ScreenFx {
    private static long frame = 0;
    private static final Map<Integer, Long> PREPARED = new HashMap<>();
    /** The picture version each texture's mipmaps were built from. */
    private static final Map<Integer, Long> BUILT_FROM = new HashMap<>();
    private static float maxAnisotropy = -1;

    /** Called at the start of every rendered frame. */
    public static void newFrame() {
        frame++;
        if (PREPARED.size() > 64) PREPARED.clear();
        if (BUILT_FROM.size() > 64) BUILT_FROM.clear();
    }

    /** The texture this TV is showing right now: its website app if one is up, else the OS page. */
    private static int texId(TvScreen screen) {
        WebAppView w = screen.webApp();
        return w != null && w.hasPicture() ? w.glTextureId() : screen.glTextureId();
    }

    private static long version(TvScreen screen) {
        WebAppView w = screen.webApp();
        return w != null && w.hasPicture() ? w.pictureVersion() : screen.pictureVersion();
    }

    /**
     * Build mipmaps for this TV's texture: at most once per frame, and only when Chromium has
     * drawn something new since last time (a still menu costs nothing; it used to be rebuilt
     * every frame, which slowed weaker graphics cards down a lot).
     */
    public static void prepare(TvScreen screen) {
        if (!ClientConfig.get().smoothFiltering || !screen.hasPicture()) return;
        int id = texId(screen);
        if (id == 0) return;
        Long last = PREPARED.get(id);
        if (last != null && last == frame) return;
        PREPARED.put(id, frame);
        long v = version(screen);
        Long built = BUILT_FROM.get(id);
        if (v >= 0 && built != null && built == v) return;
        BUILT_FROM.put(id, v);
        RenderSystem.bindTexture(id);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        if (maxAnisotropy < 0) {
            maxAnisotropy = GL.getCapabilities().GL_EXT_texture_filter_anisotropic
                    ? GL11.glGetFloat(EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT) : 0;
        }
        if (maxAnisotropy > 1) {
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    Math.min(8f, maxAnisotropy));
        }
    }

    private ScreenFx() { }
}
