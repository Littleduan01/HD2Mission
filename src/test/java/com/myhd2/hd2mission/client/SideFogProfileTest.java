package com.myhd2.hd2mission.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SideFogProfileTest {
    // Fixed wire ids keep this fixture independent of NeoForge class loading.
    private static final int CLEAR = 0, SPORES = 1, ASH = 2, STEAM = 3;
    @Test void sporesOnBasaltFadeBackToTheOriginalTerrainAfterVentilation() {
        var fog = new SideFogProfile();
        float horizon = 420, last = horizon;
        for (int t = 0; t < 60; t++) {
            if (t % 10 == 0) fog.renew();
            assertTrue(fog.step(3));
            float far = fog.visibility(SPORES, horizon);
            assertTrue(far > 0 && far <= last);
            assertTrue(fog.start(302.4f, far) < far);
            last = far;
        }
        assertEquals(19f, last, 1e-4);
        fog.release();
        for (int t = 0; t < 12; t++) {
            fog.step(3);
            float far = fog.visibility(SPORES, horizon);
            assertTrue(far >= last && far <= horizon);
            last = far;
        }
        assertEquals(420f, last);
        assertFalse(fog.step(3));
    }

    @Test void timedWeatherAndSteamNeverExtendAnAlreadyShortView() {
        var fog = new SideFogProfile();
        for (int n = 0; n < 200; n++) {
            fog.renew();
            assertTrue(fog.step(0));
        }
        assertEquals(1f, fog.density());
        assertEquals(14f, fog.visibility(STEAM, 420), 1e-4);
        assertEquals(25f, fog.visibility(ASH, 420), 1e-4);
        for (int kind = 0; kind <= 3; kind++) assertEquals(8, fog.visibility(kind, 8));
        assertEquals(420, fog.visibility(CLEAR, 420));
        fog.clear();
        assertEquals(0, fog.density());
        assertFalse(fog.step(0));
    }

    @Test void movingAwayAndLostReleaseExpireEvenWithoutANewPacket() {
        var fog = new SideFogProfile();
        fog.renew();
        for (int i = 0; i < 9; i++) fog.step(17.5);
        assertEquals(.5f, fog.density(), 1e-5);
        for (int i = 0; i < 10; i++) fog.step(22);
        assertEquals(0f, fog.density());
        fog.renew();
        for (int i = 0; i < SideFogProfile.LEASE_TICKS; i++) assertTrue(fog.step(1));
        for (int i = 0; i < 11; i++) assertTrue(fog.step(1));
        assertFalse(fog.step(1));
        assertEquals(0f, fog.density());
        fog.renew();
        assertFalse(fog.step(Double.NaN));
    }
}
