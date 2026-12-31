package com.myhd2.hd2mission.client.armory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SupplyPackMotionTest {
    private record Point(double x, double y, double z) {
        double distance(Point other) { return Math.hypot(Math.hypot(x-other.x, y-other.y), z-other.z); }
        boolean isFinite() { return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z); }
    }

    private static Point segment(double x, double y, double rx, double rz) {
        double vertical = y * Math.cos(rx);
        return new Point(x * Math.cos(rz) - vertical * Math.sin(rz),
                x * Math.sin(rz) + vertical * Math.cos(rz), y * Math.sin(rx));
    }

    /** Left shoulder -> elbow -> grip, before entity scale and yaw. */
    private static Point grip(SupplyPackMotion m) {
        Point arm = segment(-1, -4.5, m.armX(), m.armZ());
        Point fore = segment(0, -6.96, m.foreX(), m.foreZ());
        double scale = .9375 / 16;
        return new Point((-5 + arm.x + fore.x) * scale, (22 + arm.y + fore.y) * scale, (arm.z + fore.z) * scale);
    }

    @Test void onlyHideTheReservedSlotFromLatchUntilServerCommit() {
        for (int count = 1; count <= 6; count++) {
            for (int sample = 0; sample <= 400; sample++) {
                var motion = SupplyPackMotion.sample(sample / 400f, .45f);
                int visible = motion.extracted() ? count - 1 : count;
                assertEquals(sample < 120 ? count : count - 1, visible);
                assertTrue(motion.size() >= 0 && motion.size() <= 1);
                if (sample <= 120 || sample >= 340) assertEquals(0, motion.size());
                if (sample >= 140 && sample <= 320) assertEquals(1, motion.size());
                assertTrue(visible >= 0 && visible + (motion.size() > 0 ? 1 : 0) <= count);
            }
        }
    }

    @Test void withdrawPastLeftEdgeBeforeRotatingForwardThenReturnToWalk() {
        for (float walk : new float[] {-.7f, 0, .7f}) {
            Point start = grip(SupplyPackMotion.sample(0, walk));
            Point previous = start;
            for (int i = 1; i <= 400; i++) {
                var next = grip(SupplyPackMotion.sample(i / 400f, walk));
                assertTrue(next.isFinite() && previous.distance(next) < .04f);
                if (i == 120) assertTrue(next.z > .5f && next.x > -.33f && next.x < -.15f);
                if (i >= 160 && i <= 220) assertTrue(next.x < -.47f);
                if (i == 300) assertTrue(next.z < -.5f && next.y > 1.05f);
                previous = next;
            }
            assertTrue(start.distance(previous) < 1e-5f);
        }
    }
}
