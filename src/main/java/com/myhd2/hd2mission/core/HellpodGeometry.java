package com.myhd2.hd2mission.core;

/** Collision/landing envelope shared by registration, landing and movement. POC dimensions. */
public final class HellpodGeometry {
    public static final float WIDTH = 1.4F;
    public static final float HEIGHT = 3.5F;
    /**
     * Phase3 R1 geometry is 55.65 model pixels tall (3.478 blocks), anchored at its nose.
     * A planted pod should leave only the hatch rim above the original ground surface.
     * These are a first-pass POC; final depth must be verified in game.
     */
    public static final double PHASE3_MODEL_HEIGHT = 55.65D / 16.0D;
    public static final double EMBED_DEPTH = 3.25D;

    public static double plantedBaseY(double surfaceY) {
        return surfaceY - EMBED_DEPTH;
    }
    public static double visibleRimY(double surfaceY) {
        return plantedBaseY(surfaceY) + PHASE3_MODEL_HEIGHT;
    }
    private HellpodGeometry() {}
}
