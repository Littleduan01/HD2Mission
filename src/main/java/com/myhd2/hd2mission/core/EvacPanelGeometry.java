package com.myhd2.hd2mission.core;

/** Finite +Z-facing screen, with distances relative to its center. */
public final class EvacPanelGeometry {
    private static final double HALF_WIDTH = .32;
    private static final double HALF_HEIGHT = .18;
    public static final double OPERATING_REACH = 2;
    public static final double PROMPT_REACH = 5;
    public static final double PROMPT_X = .48;
    public static final double PROMPT_Y = .12;
    public static final double PROMPT_Z = .10;
    public static final float PROMPT_HALF_SIZE = .105F;

    private EvacPanelGeometry() {}

    /** Returns the distance to a valid aim point, or NaN when the ray misses the operating area. */
    public static double hitDistance(double x, double y, double z, double dx, double dy, double dz) {
        if (z <= 0 || dz >= -.001) return Double.NaN;
        double distance = -z / dz;
        if (distance > OPERATING_REACH) return Double.NaN;
        return Math.abs(x + dx * distance) <= HALF_WIDTH
                && Math.abs(y + dy * distance) <= HALF_HEIGHT ? distance : Double.NaN;
    }

    /** Matches the fixed screen or the viewer's camera-facing E square. */
    public static double interactionDistance(double x, double y, double z, double dx, double dy, double dz) {
        double screen = hitDistance(x, y, z, dx, dy, dz);
        double prompt = promptHitDistance(x, y, z, dx, dy, dz);
        if (Double.isNaN(screen)) return prompt;
        return Double.isNaN(prompt) ? screen : Math.min(screen, prompt);
    }

    private static double promptHitDistance(double x, double y, double z, double dx, double dy, double dz) {
        if (z <= 0 || distanceToScreenSqr(x, y, z) > OPERATING_REACH * OPERATING_REACH)
            return Double.NaN;

        // The billboard plane is perpendicular to the viewer's unit look vector.
        double toX = PROMPT_X - x;
        double toY = PROMPT_Y - y;
        double toZ = PROMPT_Z - z;
        double distance = toX * dx + toY * dy + toZ * dz;
        if (distance <= 0 || distance > OPERATING_REACH) return Double.NaN;

        double horizontal = Math.hypot(dx, dz);
        if (horizontal < 1e-10) {
            // With a vertical ray, yaw cannot be recovered from the ray alone.
            return Math.hypot(toX, toZ) <= PROMPT_HALF_SIZE ? distance : Double.NaN;
        }
        double right = (dx * toZ - dz * toX) / horizontal;
        double up = horizontal * toY - dy * (dx * toX + dz * toZ) / horizontal;
        return Math.abs(right) <= PROMPT_HALF_SIZE && Math.abs(up) <= PROMPT_HALF_SIZE ? distance : Double.NaN;
    }

    public static double distanceToScreenSqr(double x, double y, double z) {
        double edgeX = Math.max(0, Math.abs(x) - HALF_WIDTH);
        double edgeY = Math.max(0, Math.abs(y) - HALF_HEIGHT);
        return edgeX * edgeX + edgeY * edgeY + z * z;
    }
}
