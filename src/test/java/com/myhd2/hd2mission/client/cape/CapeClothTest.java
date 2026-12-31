package com.myhd2.hd2mission.client.cape;

import org.junit.jupiter.api.Test;

import static com.myhd2.hd2mission.client.cape.CapeCloth.*;
import static org.junit.jupiter.api.Assertions.*;

class CapeClothTest {
    private static final int HEM = N - 1 - COLS / 2;
    private static CapeCloth settled() {
        var f = new CapeCloth();
        for (int t = 0; t < 60; t++) f.tick(0, 0, 0, 0, 1, false);
        return f;
    }

    @Test void locomotionAndAirflowMoveTheHemWithoutMovingThePins() {
        var f = settled();
        assertEquals(.16, f.y(HEM, 1), .06);
        assertTrue(f.z(HEM, 1) < .40);
        for (int t = 1; t <= 25; t++) f.tick(0, 0, .24 * t, 0, 1, false);
        assertTrue(f.z(HEM, 1) > .9);
        assertEquals(1.4, f.y(0, 1), 1e-5);
        assertEquals(BACK, f.z(0, 1), 1e-5);
        double before = f.y(HEM, 1);
        f.tick(0, 0, 6, 0, 1, false);
        assertEquals(before, f.y(HEM, 0), 1e-6);
        assertEquals((before + f.y(HEM, 1)) / 2, f.y(HEM, .5f), 1e-6);
        for (int t = 0; t < 60; t++) f.tick(0, 0, 6, 0, 1, false);
        assertTrue(f.z(HEM, 1) < .42);
        for (int t = 1; t <= 10; t++) f.tick(0, -.38 * t, 6, 0, 1, false);
        assertTrue(f.y(HEM, 1) > .8);
    }

    @Test void yawCarriesMomentumButWrappedAnglesAreEquivalent() {
        var f = settled();
        var g = settled();
        for (int t = 1; t <= 5; t++) {
            f.tick(0, 0, 0, t * Math.PI / 8, 1, false);
            g.tick(0, 0, 0, t * Math.PI / 8 - 2 * Math.PI, 1, false);
        }
        assertTrue(f.x(HEM, 1) > .2);
        for (int i = 0; i < N; i++) {
            assertEquals(f.x(i, 1), g.x(i, 1), 1e-5);
            assertEquals(f.z(i, 1), g.z(i, 1), 1e-5);
        }
    }

    @Test void noBodyOrFloorPenetrationUnderStressAndNoTrailAcrossTeleports() {
        var f = settled();
        for (int t = 0; t < 600; t++) {
            f.tick(2 * Math.sin(t * .21), Math.sin(t * .52), Math.cos(t * .27), t * .37,
                    t < 300 ? 1 : 1.5, t % 40 < 16);
            for (int i = 0; i < N; i++) {
                assertTrue(f.z(i, 1) >= BACK - 1e-6 && f.z(i, 1) < 2.3);
                assertTrue(f.y(i, 1) >= .034 && f.y(i, 1) < 1.47);
                assertTrue(Math.abs(f.x(i, 1)) < 2);
            }
        }
        f.tick(-7000, 72, 1000, 4, 1.5, true);
        assertEquals(1.18, f.y(0, 1), 1e-5);
        assertEquals(0, f.x(HEM, 0), 1e-5);
        assertEquals(f.z(HEM, 0), f.z(HEM, 1));
    }
}
