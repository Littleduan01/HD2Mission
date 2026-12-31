package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissionBoundaryCountdownTest {
    @Test
    void expiryIsExactlyFifteenSecondsAndOnlyAnnouncedOnce() {
        var timer = new MissionBoundaryCountdown(10_000);
        for (int elapsed = 0; elapsed < 300; elapsed++) {
            assertEquals(elapsed % 20 == 0 ? 15 - elapsed / 20 : -1,
                    timer.displayUpdate(10_000 + elapsed));
            assertTrue(timer.displayingWarning());
            assertFalse(timer.takeFireAttempt(10_000 + elapsed));
        }
        assertEquals(0, timer.displayUpdate(10_300));
        assertFalse(timer.displayingWarning());
        assertTrue(timer.isTraitor());
        assertEquals(-1, timer.displayUpdate(10_301));
        assertEquals(-1, timer.displayUpdate(11_000));
    }

    @Test
    void waitsForEachShotToSettleBeforeTryingTheNextEvenAfterTheFirstRetryWindow() {
        var timer = new MissionBoundaryCountdown(1000);
        assertEquals(0, timer.displayUpdate(1300));
        assertTrue(timer.takeFireAttempt(1300));
        UUID first = new UUID(0, 1);
        timer.shotLaunched(first);
        assertEquals(first, timer.pendingShot());
        assertFalse(timer.takeFireAttempt(1360));
        assertFalse(timer.takeFireAttempt(1400));

        timer.shotSettled();
        assertNull(timer.pendingShot());
        assertTrue(timer.takeFireAttempt(1400));
        UUID second = new UUID(0, 2);
        timer.shotLaunched(second);
        assertEquals(second, timer.pendingShot());
        assertFalse(timer.takeFireAttempt(1459));
        timer.shotSettled();
        assertTrue(timer.takeFireAttempt(1460));
        assertTrue(timer.isTraitor());
    }

    @Test
    void unavailableCannonKeepsRetryingAtIntervalsAndNewExcursionGetsFreshTime() {
        var timer = new MissionBoundaryCountdown(1000);
        timer.displayUpdate(1300);
        assertTrue(timer.takeFireAttempt(1300));
        assertFalse(timer.takeFireAttempt(1304));
        assertTrue(timer.takeFireAttempt(1305));
        assertTrue(timer.takeFireAttempt(1340));
        assertFalse(timer.takeFireAttempt(1344));
        assertTrue(timer.takeFireAttempt(1345));
        assertTrue(timer.takeFireAttempt(2000));

        var reentered = new MissionBoundaryCountdown(1400);
        assertEquals(15, reentered.displayUpdate(1400));
        assertFalse(reentered.takeFireAttempt(1699));
        reentered.displayUpdate(1700);
        assertTrue(reentered.takeFireAttempt(1700));
    }
}
