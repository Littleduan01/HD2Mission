package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.myhd2.hd2core.client.vfx.HD2SelectiveBloom;

/**
 * Compatibility facade delegating starmap / bridge / warp selective bloom to the unified
 * {@link HD2SelectiveBloom} engine in HD2Core so all modules share one 5-target FBO pool.
 */
public final class SelectiveBloom {

    private SelectiveBloom() {
    }

    public static int allocations() {
        return HD2SelectiveBloom.allocations();
    }

    public static int targets() {
        return HD2SelectiveBloom.targets();
    }

    public static void release() {
        HD2SelectiveBloom.releaseIfIdle();
    }

    /** Called on the render thread, after opaque geometry and before labels/black type. */
    public static void apply(Runnable emissive, float amount) {
        HD2SelectiveBloom.apply(emissive, amount);
    }

    /**
     * Applies selective bloom onto an arbitrary destination RenderTarget (main framebuffer or
     * off-screen warp FBO).
     */
    public static void applyTo(RenderTarget destination, Runnable emissive, float amount, boolean useDepth) {
        HD2SelectiveBloom.applyTo(destination, emissive, amount, useDepth);
    }
}
