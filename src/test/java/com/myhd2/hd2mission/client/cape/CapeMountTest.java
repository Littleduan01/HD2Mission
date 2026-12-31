package com.myhd2.hd2mission.client.cape;

import org.junit.jupiter.api.Test;

import static com.myhd2.hd2mission.client.cape.CapeCloth.*;
import static org.junit.jupiter.api.Assertions.*;

class CapeMountTest {
    @Test void turningTorsoMovesBothPinsAndTheYokeAndRebasesGravity() {
        var cloth = new CapeCloth();
        cloth.tick(0, 0, 0, 0, 1, false);
        var mount = new CapeMount();
        // Quarter turn plus translation, column-major just like Matrix4f.get().
        float[] m = {0,0,-1,0, 0,1,0,0, 1,0,0,0, .1f,.06f,-.02f,1};
        mount.update(cloth, 1, m);
        for (int i = 0; i < COLS; i++) {
            assertEquals(.1 + cloth.z(i, 1), mount.x(i), 1e-6);
            assertEquals(-.02 - cloth.x(i, 1), mount.z(i), 1e-6);
            assertEquals(1.46, mount.y(i), 1e-6);
            assertEquals(.17, mount.x(i + N), 1e-6);
        }
        assertEquals(-Math.PI / 2, mount.heading(0), 1e-6);
        assertEquals(cloth.y(N-1, 1), mount.y(N-1));
        assertEquals(cloth.z(N-1, 1), mount.x(N-1), 1e-6);
        // Star-map actor has its own body heading with no previous YSM rotation.
        mount.update(cloth, 1, null);
        assertEquals(Math.PI / 4, mount.heading(45), 1e-6);
        for (int i = 0; i < N; i++) {
            assertEquals(cloth.x(i, 1), mount.x(i));
            assertEquals(cloth.y(i, 1), mount.y(i));
            assertEquals(cloth.z(i, 1), mount.z(i));
        }
    }

    @Test void rigCrouchIsAppliedExactlyOnceAndRollTiltsTheCollar() {
        var f = new CapeCloth();
        f.tick(0, 0, 0, 0, 1, true);
        var mount = new CapeMount();
        float c = (float) Math.cos(.1), s = (float) Math.sin(.1);
        float[] m = {c,s,0,0, -s,c,0,0, 0,0,1,0, 0,-.22f,.06f,1};
        mount.update(f, .5f, m);
        assertEquals(1.4 * c - .22, mount.y(COLS / 2), 1e-5);
        assertEquals(.30, mount.z(0), 1e-5);
        assertTrue(mount.y(COLS - 1) > mount.y(0));
        assertEquals(mount.y(COLS-1) - mount.y(0), mount.y(N+COLS-1) - mount.y(N), 1e-5);
    }
}
