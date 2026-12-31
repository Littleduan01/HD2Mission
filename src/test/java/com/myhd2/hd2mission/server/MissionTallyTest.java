package com.myhd2.hd2mission.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MissionTallyTest {
    @Test void walkingExcludesTeleportsPodsSpectatingAndReconnects() {
        var t = new MissionTally("alpha");
        t.move(1, 0, 0, true);
        t.move(2, 0.6, 0.8, true);
        t.move(3, 80, 0, true); // out-of-range return
        t.move(4, 81, 0, true);
        t.move(5, 82, 0, false);
        t.move(6, 83, 0, true);
        t.move(8, 84, 0, true);
        t.detach();
        t.move(9, 85, 0, true);
        assertEquals(2, t.meters());
        t.move(10, 86, 0, true);
        assertEquals(3, t.meters());
    }

    @Test void dryFireRejectedShotsAndUnrelatedProjectilesDoNotCount() {
        var t = new MissionTally("alpha");
        assertEquals(0, t.projectile(10, "a"));
        t.fire(10, "a");
        assertEquals(0, t.projectile(10, "b"));
        assertEquals(0, t.projectile(11, "a"));
        t.fire(12, "a");
        t.detach();
        assertEquals(0, t.projectile(12, "a"));
        t.hit(0);
        t.hit(1);
        assertEquals(0, t.shots());
        assertEquals(0, t.hits());
    }

    @Test void pelletsPenetrationsAndOutOfOrderHitsCountOnlyOncePerShot() {
        var t = new MissionTally("alpha");
        t.fire(3, "a");
        int one = t.projectile(3, "a");
        for (int i = 0; i < 16; i++) assertEquals(one, t.projectile(3, "a"));
        t.fire(3, "a"); // independent shot before the next server tick
        int two = t.projectile(3, "a");
        t.fire(4, "a");
        t.projectile(4, "a"); // miss
        t.hit(two);
        t.hit(two);
        t.hit(one);
        t.hit(two);
        assertEquals(3, t.shots());
        assertEquals(2, t.hits());
    }

    @Test void wraparoundAndOtherPlayersCannotIncreaseAccuracy() {
        var t = new MissionTally("alpha");
        var other = new MissionTally("bravo");
        for (int i = 1; i <= 2048; i++) {
            t.fire(i, "a");
            int id = t.projectile(i, "a");
            if (i % 2 == 0) {
                t.hit(id);
                t.hit(id);
            }
        }
        t.hit(1); // expired
        t.hit(4096); // nonexistent
        assertEquals(2048, t.shots());
        assertEquals(1024, t.hits());
        assertEquals(0, other.shots());
        assertEquals(0, other.hits());
    }
}
