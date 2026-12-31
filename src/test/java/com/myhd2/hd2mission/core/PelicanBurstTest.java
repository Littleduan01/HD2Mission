package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PelicanBurstTest {
    @Test
    void singlePassFiresThreeSeparateShots() {
        PelicanBurst burst = new PelicanBurst();
        List<Long> shots = new ArrayList<>();
        for (long tick = 100; tick < 200; tick++) {
            if (burst.pollSearch(false, tick)) burst.begin(tick);
            if (burst.pollShot(tick)) shots.add(tick);
            assertFalse(burst.pollShot(tick), "a second tick callback must not fire another round");
        }
        assertEquals(List.of(100L, 103L, 106L), shots);
    }

    @Test
    void supportStartsAnotherBurstAfterFortyTicksOnlyOnAcquisition() {
        PelicanBurst burst = new PelicanBurst();
        List<Long> shots = new ArrayList<>();
        for (long tick = 0; tick <= 92; tick++) {
            boolean hasEnemy = tick < 20 || tick >= 85;
            if (burst.pollSearch(true, tick) && hasEnemy) burst.begin(tick);
            if (burst.pollShot(tick)) shots.add(tick);
        }
        assertEquals(List.of(0L, 3L, 6L, 85L, 88L, 91L), shots);
    }

    @Test
    void longTickGapCannotCombineRoundsInOneTick() {
        PelicanBurst burst = new PelicanBurst();
        burst.begin(0);
        assertTrue(burst.pollShot(0));
        assertTrue(burst.pollShot(10));
        assertFalse(burst.pollShot(10));
        assertFalse(burst.pollShot(12));
        assertTrue(burst.pollShot(13));
        assertFalse(burst.inProgress());
    }

    @Test
    void cleanupCancelsRemainingRoundsAndResetsActivation() {
        PelicanBurst burst = new PelicanBurst();
        burst.begin(0);
        assertTrue(burst.pollShot(0));
        burst.reset();
        assertFalse(burst.pollShot(3));
        assertFalse(burst.inProgress());
        assertTrue(burst.pollSearch(false, 4));
        burst.begin(4);
        assertTrue(burst.pollShot(4));
    }
}
