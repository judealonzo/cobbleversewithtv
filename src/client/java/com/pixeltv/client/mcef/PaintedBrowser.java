package com.pixeltv.client.mcef;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFBrowser;
import org.cef.browser.CefBrowser;

import java.awt.Rectangle;
import java.nio.ByteBuffer;

/**
 * An MCEF browser that remembers when Chromium last drew a new picture, so a TV whose picture
 * froze or went black can be noticed and restarted (see TvBrowser.brokenReason). Made the same
 * way MCEF.createBrowser makes its browsers.
 */
final class PaintedBrowser extends MCEFBrowser {
    /** When Chromium last delivered a picture (0 = never). */
    volatile long lastPaint = 0;
    /** Counts new pictures (the TV only rebuilds its mipmaps when this changes). */
    volatile long paints = 0;
    /**
     * False while nobody can see this TV (it's behind you or out of view): Chromium keeps playing,
     * but its pictures aren't copied into the game, which is the most expensive part for the game.
     */
    private volatile boolean live = true;
    private volatile boolean skipped = false;
    /** Read the corner dot (the TV OS page has one, see os.css #beat). */
    boolean watchCorner = false;
    /** Since when the corner dot has come back black in every picture (0 = it's fine). */
    volatile long cornerBlackSince = 0;

    private PaintedBrowser(String url) {
        super(MCEF.getClient(), url, false);
    }

    static PaintedBrowser create(String url, int width, int height) {
        PaintedBrowser b = new PaintedBrowser(url);
        b.setCloseAllowed();
        b.createImmediately();
        b.resize(width, height);
        return b;
    }

    /** The buffer is the whole picture (BGRA): look at its bottom-right pixel. */
    private void checkCorner(ByteBuffer buffer, int width, int height) {
        try {
            int i = ((height - 1) * width + (width - 1)) * 4;
            if (width <= 0 || height <= 0 || i < 0 || i + 3 >= buffer.capacity()) return;
            int b = buffer.get(i) & 0xFF, g = buffer.get(i + 1) & 0xFF, r = buffer.get(i + 2) & 0xFF;
            boolean black = r + g + b <= 3;
            if (!black) cornerBlackSince = 0;
            else if (cornerBlackSince == 0) cornerBlackSince = lastPaint;
        } catch (RuntimeException e) {
            // never let this get in the way of drawing
        }
    }

    /** Back in view: ask Chromium for a whole fresh picture if we skipped any while hidden. */
    void setLive(boolean on) {
        if (on == live) return;
        live = on;
        if (on && skipped) {
            skipped = false;
            try {
                invalidate();
            } catch (Throwable t) {
                // Older Chromium builds: the next change on the page repaints it anyway.
            }
        }
    }

    @Override
    public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirtyRects, ByteBuffer buffer, int width, int height) {
        if (!popup && dirtyRects != null && dirtyRects.length > 0) {
            lastPaint = System.currentTimeMillis();
            paints++;
            if (watchCorner) checkCorner(buffer, width, height);
            if (!live) {
                skipped = true;
                return;
            }
        }
        super.onPaint(browser, popup, dirtyRects, buffer, width, height);
    }
}
