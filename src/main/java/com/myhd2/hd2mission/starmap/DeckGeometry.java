package com.myhd2.hd2mission.starmap;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.stream.IntStream;

/** Template r31, metres/blocks. The editor's map origin is below the actual table. */
public final class DeckGeometry {
    public static final Vec3 ROOT = new Vec3(42.5, 72.2, 26.5);
    public static final Vec3 CENTER = new Vec3(42.5, 75.55, 26.5);
    public static final double CHART_RADIUS = 3.05, GLOBE_RADIUS = 1.48;
    public static final AABB BOUNDS = new AABB(CENTER, CENTER).inflate(3.2, 1.8, 3.2);
    private static final AABB FACE = new AABB(-.61, -.115, -.32, .61, .115, .32);
    private static final Vec3 UP = new Vec3(0, 1, 0);
    public static final List<Panel> PANELS = IntStream.rangeClosed(-2, 2)
            .mapToObj(n -> panel(Math.toRadians(n * 40))).toList();

    private static Panel panel(double azimuth) {
        Vec3 outward = new Vec3(Math.sin(azimuth), 0, Math.cos(azimuth));
        double tilt = Math.toRadians(24);
        return new Panel(ROOT.add(outward.scale(57.5/16)).add(0, 24.7/16, 0),
                outward, UP.cross(outward), UP.scale(Math.cos(tilt)).add(outward.scale(Math.sin(tilt))),
                outward.scale(Math.cos(tilt)).subtract(UP.scale(Math.sin(tilt))));
    }

    public record Panel(Vec3 center, Vec3 outward, Vec3 tangent, Vec3 normal, Vec3 slope) {
        private Vec3 local(Vec3 delta) { return new Vec3(delta.dot(tangent), delta.dot(normal), delta.dot(slope)); }

        public Vec3 hit(Vec3 eye, Vec3 look, boolean aim) {
            Vec3 offset = eye.subtract(center);
            double distance = offset.lengthSqr();
            if (distance > 3.1 * 3.1 || offset.dot(outward) < .3 || Math.abs(offset.dot(tangent)) > 1.65) return null;
            Vec3 direction = aim ? look : offset.normalize().reverse();
            Vec3 localEye = local(offset);
            Vec3 impact = FACE.clip(localEye, localEye.add(local(direction).scale(3.1))).orElse(null);
            if (impact == null) return null;
            return eye.add(direction.scale(localEye.distanceTo(impact)));
        }
    }

    public static boolean standing(Vec3 feet) {
        double r2 = feet.subtract(ROOT).horizontalDistanceSqr();
        return r2 >= 3.95 * 3.95 && r2 <= 6.4 * 6.4 && Math.abs(feet.y - 72) < 1.1;
    }

    private DeckGeometry() {}
}
