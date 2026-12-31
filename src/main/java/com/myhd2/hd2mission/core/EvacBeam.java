package com.myhd2.hd2mission.core;

/** Projection of the long-range extraction column. Distances are camera relative. */
public final class EvacBeam {
    public static final double BASE = 1.92;
    public static final float HEIGHT = 192;

    private EvacBeam() {}

    /** Leave the original 24-block animated display alone at interaction distances. */
    public static double opacity(double distance) {
        return Math.clamp((distance - 16) / 32, 0, 1);
    }

    /** Keep a three-pixel core across the full diagonal of the mission map. */
    public static double halfWidth(double distance, double focalPixels) {
        return Math.max(.14, 1.5 * distance / Math.max(1, focalPixels));
    }

    /** Scale all camera-relative coordinates together if the far plane would cut the beam.
     * Its apparent direction and size remain unchanged, even on short render distances. */
    public static double scale(double distance, double bottomY, double far) {
        double radius = Math.hypot(distance, Math.max(Math.abs(bottomY), Math.abs(bottomY + HEIGHT)));
        return far > 0 ? Math.min(1, .95 * far / radius) : 1;
    }
}
