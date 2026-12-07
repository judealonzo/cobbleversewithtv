package com.pixeltv.client.render;

import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.resource.ResourceManager;

import java.util.function.IntSupplier;

/**
 * Wraps an OpenGL texture owned by someone else (the Chromium browser) so Minecraft can use
 * it through a normal {@code Identifier}: render layers, DrawContext, shader packs and all.
 * It never deletes the texture — the browser does that when it closes.
 */
public class BrowserTexture extends AbstractTexture {
    private final IntSupplier glIdSupplier;

    public BrowserTexture(IntSupplier glIdSupplier) {
        this.glIdSupplier = glIdSupplier;
    }

    @Override
    public int getGlId() {
        return glIdSupplier.getAsInt();
    }

    @Override
    public void load(ResourceManager manager) {
        // Nothing to load: the browser paints into the texture directly.
    }

    @Override
    public void setFilter(boolean bilinear, boolean mipmap) {
        // Keep the browser's own (linear) filtering; text layers would otherwise force nearest.
    }

    @Override
    public void clearGlId() {
        // Not ours to delete.
    }

    @Override
    public void close() {
        // Not ours to delete.
    }
}
