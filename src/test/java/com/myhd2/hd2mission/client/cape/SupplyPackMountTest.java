package com.myhd2.hd2mission.client.cape;

import org.junit.jupiter.api.Test;

import static com.myhd2.hd2mission.client.cape.CapeCloth.*;
import static org.junit.jupiter.api.Assertions.*;

class SupplyPackMountTest {
    @Test void keepCapeBehindPlatesWithoutChangingTheClothOrDoubleApplyingCrouch() {
        var cloth = new CapeCloth();
        var mount = new CapeMount();
        float[] quarterTurn = {0,0,-1,0, 0,1,0,0, 1,0,0,0, .1f,-.22f,.06f,1};
        for (int i = 0; i < 80; i++) {
            cloth.tick(0, 0, .25 * i, .1 * i, 1, i >= 40);
            mount.update(cloth, .5f, quarterTurn, true);
            for (int j = 0; j < 8 * COLS; j++) assertTrue(mount.x(j) <= .316f);
            assertEquals(1.18f, mount.y(0), 1e-5);
            assertEquals(cloth.z(N-1, .5f), mount.x(N-1), 1e-5);
            mount.update(cloth, .5f, null, true);
            assertTrue(mount.z(0) < cloth.z(0, .5f));
            mount.update(cloth, .5f, null);
            for (int j = 0; j < N; j++) assertEquals(cloth.z(j,.5f), mount.z(j));
        }
    }
}
