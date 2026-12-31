package com.myhd2.hd2mission.core;

import com.myhd2.hd2mission.core.EvacCountdownState.Mode;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class EvacCountdownStateTest {
    private static final UUID RUN_ID = new UUID(0, 42);
    private static final UUID DIVER_A = new UUID(0, 1);
    private static final UUID DIVER_B = new UUID(0, 2);
    private static final Set<UUID> SQUAD = Set.of(DIVER_A, DIVER_B);

    @Test
    void formatClockRoundsUpPartialSecondsLikeHelldiversHud() {
        assertEquals("02:00", EvacCountdownState.formatClock(2400));
        assertEquals("02:00", EvacCountdownState.formatClock(2381));
        assertEquals("01:59", EvacCountdownState.formatClock(2380));
        assertEquals("00:20", EvacCountdownState.formatClock(400));
        assertEquals("00:01", EvacCountdownState.formatClock(20));
        assertEquals("00:01", EvacCountdownState.formatClock(1));
        assertEquals("00:00", EvacCountdownState.formatClock(0));
        assertEquals("00:00", EvacCountdownState.formatClock(-15));
    }

    @Test
    void tracksContinuousArrivalAbsencePauseBoardingAndAbortAcrossPhases() {
        int totalArrival = 2400;
        int diveTicks = 200;
        int hoverTicks = PelicanFlight.HOVER_TICKS;
        int landingTicks = PelicanFlight.LANDING_TICKS;
        int departureTicks = PelicanFlight.TAKEOFF_TICKS + PelicanFlight.EXIT_TICKS;
        var timing = new ExtractionRun.Timing(
                totalArrival - diveTicks, 400, landingTicks, 1200, 400, departureTicks, diveTicks, hoverTicks);
        var run = new ExtractionRun(RUN_ID, 1000L, timing, true);

        // Immediately after terminal sequence finishes (CALL_ACCEPTED at tick 1000)
        var initial = EvacCountdownState.fromRun(run, 1000L, totalArrival, diveTicks);
        assertEquals(Mode.ARRIVAL, initial.mode());
        assertEquals(2400, initial.remainingTicks());
        assertEquals("02:00", EvacCountdownState.formatClock(initial.remainingTicks()));
        assertEquals("鹈鹕-1 抵达", initial.screenTitle());
        assertEquals("", initial.screenSecondaryLabel());
        assertEquals(1.0F, initial.progress(initial.remainingTicks()), 1e-6F);

        // Advance 20 ticks while inside extraction radius
        for (long t = 1001L; t <= 1020L; t++) {
            run.tick(t, true, true, false, SQUAD, Set.of(), false);
        }
        var afterOneSecond = EvacCountdownState.fromRun(run, 1020L, totalArrival, diveTicks);
        assertEquals(Mode.ARRIVAL, afterOneSecond.mode());
        assertEquals(2380, afterOneSecond.remainingTicks());
        assertEquals("01:59", EvacCountdownState.formatClock(afterOneSecond.remainingTicks()));

        // Squad steps outside the 32m hold zone -> urgent absence warning + paused ETA label
        run.tick(1021L, false, true, false, SQUAD, Set.of(), false);
        var absent = EvacCountdownState.fromRun(run, 1021L, totalArrival, diveTicks);
        assertEquals(Mode.ABSENCE_WARNING, absent.mode());
        assertEquals(399, absent.remainingTicks());
        assertEquals(2380, absent.secondaryTicks());
        assertEquals("抵达暂停 01:59", absent.secondaryLabel());
        assertEquals("返回撤离区", absent.screenTitle());
        assertEquals("抵达暂停 01:59", absent.screenSecondaryLabel());

        // Squad re-enters hold zone and finishes WAITING -> seamless handoff into APPROACH
        long now = 1021L;
        while (run.phase() == ExtractionRun.Phase.WAITING) {
            now++;
            run.tick(now, true, true, false, SQUAD, Set.of(), false);
        }
        assertEquals(ExtractionRun.Phase.APPROACH, run.phase());
        var approachStart = EvacCountdownState.fromRun(run, now, totalArrival, diveTicks);
        assertEquals(Mode.ARRIVAL, approachStart.mode());
        assertEquals(diveTicks, approachStart.remainingTicks());

        // Advance through APPROACH -> HOVERING -> LANDING -> BOARDING
        while (run.phase() != ExtractionRun.Phase.BOARDING) {
            now++;
            run.tick(now, true, true, false, SQUAD, Set.of(), false);
        }
        var openRamp = EvacCountdownState.fromRun(run, now, totalArrival, diveTicks);
        assertEquals(Mode.BOARDING_READY, openRamp.mode());
        assertFalse(openRamp.hasPrimaryClock());

        // First diver boards -> 20s takeoff countdown appears
        now++;
        run.tick(now, true, true, false, SQUAD, Set.of(DIVER_A), false);
        var boardingCountdown = EvacCountdownState.fromRun(run, now, totalArrival, diveTicks);
        assertEquals(Mode.BOARDING_COUNTDOWN, boardingCountdown.mode());
        assertTrue(boardingCountdown.hasPrimaryClock());
        assertEquals(400, boardingCountdown.remainingTicks());
        assertEquals("00:20", EvacCountdownState.formatClock(boardingCountdown.remainingTicks()));

        // Abort clears active countdown into transient ABORTED state
        assertTrue(run.abort());
        var aborted = EvacCountdownState.fromRun(run, now + 1, totalArrival, diveTicks);
        assertEquals(Mode.ABORTED, aborted.mode());
        assertEquals("撤离已取消", aborted.screenTitle());
        assertEquals(EvacCountdownState.ABORT_BANNER_TICKS, aborted.remainingTicks());
    }
}
