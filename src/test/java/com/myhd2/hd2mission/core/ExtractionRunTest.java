package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static com.myhd2.hd2mission.core.ExtractionRun.AbortReason.ADAPTER_ABORTED;
import static com.myhd2.hd2mission.core.ExtractionRun.AbortReason.AREA_EMPTY;
import static com.myhd2.hd2mission.core.ExtractionRun.AbortReason.NO_PASSENGERS;
import static com.myhd2.hd2mission.core.ExtractionRun.AbortReason.OBJECTIVE_UNAVAILABLE;
import static com.myhd2.hd2mission.core.ExtractionRun.AbortReason.SQUAD_WIPED;
import static com.myhd2.hd2mission.core.ExtractionRun.Phase.ABORTED;
import static com.myhd2.hd2mission.core.ExtractionRun.Phase.BOARDING;
import static com.myhd2.hd2mission.core.ExtractionRun.Phase.COMPLETE;
import static com.myhd2.hd2mission.core.ExtractionRun.Phase.DEPARTING;
import static com.myhd2.hd2mission.core.ExtractionRun.Phase.LANDING;
import static com.myhd2.hd2mission.core.ExtractionRun.Phase.WAITING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ExtractionRunTest {
    private static final UUID RUN = new UUID(0, 1);
    private static final UUID ONE = new UUID(0, 2);
    private static final UUID TWO = new UUID(0, 3);
    private static final UUID NOT_LIVING = new UUID(0, 4);
    private static final Set<UUID> LIVING = Set.of(ONE, TWO);
    private static final ExtractionRun.Timing TIMING = new ExtractionRun.Timing(3, 3, 2, 5, 4, 3);

    @Test void waitingPausesAndResumesWithoutCountingRepeatedOrOutOfOrderTicks() {
        ExtractionRun run = newRun();
        assertEquals(RUN, run.id());
        assertEquals(WAITING, run.phase());
        assertEquals(100, run.phaseSince());
        assertEquals(3, run.remaining(100));

        waitingTick(run, 101, true);
        waitingTick(run, 101, false);
        waitingTick(run, 100, true);
        waitingTick(run, 102, false);
        waitingTick(run, 103, false);
        assertEquals(2, run.remaining(103));

        waitingTick(run, 104, true);
        waitingTick(run, 105, false);
        waitingTick(run, 106, false);
        assertEquals(WAITING, run.phase());
        assertEquals(1, run.remaining(106));

        waitingTick(run, 107, true);
        assertEquals(LANDING, run.phase());
        assertEquals(107, run.phaseSince());
        assertEquals(2, run.remaining(107));
        waitingTick(run, 108, true);
        assertEquals(LANDING, run.phase());
        waitingTick(run, 109, true);
        assertEquals(BOARDING, run.phase());
        assertEquals(5, run.remaining(109));
    }

    @Test void unobservedWaitingTicksDoNotAdvanceTheCall() {
        ExtractionRun run = newRun();
        waitingTick(run, 1_000, true);
        assertEquals(WAITING, run.phase());
        assertEquals(2, run.remaining(1_000));
    }

    @Test void sustainedAbsenceAndClosedObjectiveGateHaveDistinctAbortReasons() {
        ExtractionRun absent = newRun();
        waitingTick(absent, 101, false);
        waitingTick(absent, 101, false);
        waitingTick(absent, 102, false);
        assertFalse(absent.isTerminal());
        waitingTick(absent, 103, false);
        assertEquals(ABORTED, absent.phase());
        assertEquals(AREA_EMPTY, absent.abortReason());
        assertEquals(103, absent.phaseSince());

        ExtractionRun blocked = newRun();
        blocked.tick(101, true, false, false, LIVING, Set.of(), false);
        assertEquals(ABORTED, blocked.phase());
        assertEquals(OBJECTIVE_UNAVAILABLE, blocked.abortReason());
    }

    @Test void unoccupiedBoardingWindowAndInvalidSeatsCannotProduceAnExtraction() {
        ExtractionRun run = boardingRun();
        run.tick(106, true, true, false, LIVING, Set.of(NOT_LIVING), false);
        assertEquals(4, run.remaining(106));
        run.tick(110, true, true, false, LIVING, Set.of(NOT_LIVING), false);
        assertEquals(ABORTED, run.phase());
        assertEquals(NO_PASSENGERS, run.abortReason());
        assertEquals(Set.of(), run.departed());
    }

    @Test void allEligiblePassengersPermitImmediateDepartureOnlyWithoutAnInboundPod() {
        ExtractionRun run = boardingRun();
        run.tick(106, true, true, false, LIVING, LIVING, true);
        assertEquals(BOARDING, run.phase());
        assertEquals(4, run.remaining(106));
        run.tick(106, true, true, false, LIVING, LIVING, false);
        assertEquals(BOARDING, run.phase());
        run.tick(107, true, true, false, LIVING, LIVING, false);
        assertEquals(DEPARTING, run.phase());
        assertEquals(LIVING, run.departed());
        assertEquals(3, run.remaining(107));
    }

    @Test void boardingDeadlineUsesFirstSeatAndCanLeaveWithOnlyPartOfTheSquad() {
        ExtractionRun run = boardingRun();
        run.tick(107, true, true, false, LIVING, Set.of(ONE), false);
        assertEquals(4, run.remaining(107));
        run.tick(108, true, true, false, LIVING, Set.of(), false);
        run.tick(109, true, true, false, LIVING, Set.of(TWO), true);
        assertEquals(2, run.remaining(109));
        assertEquals(BOARDING, run.phase());

        Set<UUID> seats = new HashSet<>(Set.of(TWO, NOT_LIVING));
        run.tick(111, true, true, false, LIVING, seats, true);
        assertEquals(DEPARTING, run.phase());
        assertEquals(Set.of(TWO), run.departed());
        assertThrows(UnsupportedOperationException.class, () -> run.departed().add(ONE));
        seats.clear();
        run.tick(113, true, true, false, Set.of(ONE), Set.of(), false);
        assertEquals(DEPARTING, run.phase());
        run.tick(114, true, true, false, Set.of(ONE), Set.of(), false);
        assertEquals(COMPLETE, run.phase());
        assertEquals(Set.of(TWO), run.departed());
        assertTrue(run.isTerminal());
    }

    @Test void emptyAtTheBoardedTimerDeadlineAbortsEvenAfterSomeoneSatDown() {
        ExtractionRun run = boardingRun();
        run.tick(106, true, true, false, LIVING, Set.of(ONE), false);
        run.tick(110, true, true, false, LIVING, Set.of(), false);
        assertEquals(ABORTED, run.phase());
        assertEquals(NO_PASSENGERS, run.abortReason());
    }

    @Test void wipeCanAbortEveryActivePhaseButCannotChangeACompletedRun() {
        ExtractionRun waiting = newRun();
        ExtractionRun landing = landingRun();
        ExtractionRun boarding = boardingRun();
        ExtractionRun departing = departingRun();
        for (ExtractionRun run : new ExtractionRun[]{waiting, landing, boarding, departing}) {
            run.tick(109, false, true, true, Set.of(), Set.of(), false);
            assertEquals(ABORTED, run.phase());
            assertEquals(SQUAD_WIPED, run.abortReason());
            assertEquals(Set.of(), run.departed());
            assertFalse(run.abort());
        }

        ExtractionRun completed = departingRun();
        completed.tick(109, true, true, false, LIVING, LIVING, false);
        completed.tick(110, false, true, true, Set.of(), Set.of(), false);
        assertEquals(COMPLETE, completed.phase());
        assertEquals(LIVING, completed.departed());
        assertFalse(completed.abort());
    }

    @Test void adapterAbortIsIdempotentAndClearsTheFrozenCandidateList() {
        ExtractionRun run = departingRun();
        assertTrue(run.abort());
        assertFalse(run.abort());
        waitingTick(run, 200, true);
        assertEquals(ABORTED, run.phase());
        assertEquals(106, run.phaseSince());
        assertEquals(ADAPTER_ABORTED, run.abortReason());
        assertEquals(Set.of(), run.departed());
        assertEquals(0, run.remaining(200));
    }

    @Test void rejectsEveryNonpositiveTimingAndNegativeStartTicks() {
        for (int index = 0; index < 6; index++) {
            int[] values = {1, 1, 1, 1, 1, 1};
            values[index] = index % 2 == 0 ? 0 : -1;
            assertThrows(IllegalArgumentException.class, () ->
                    new ExtractionRun.Timing(values[0], values[1], values[2], values[3], values[4], values[5]));
        }
        assertThrows(IllegalArgumentException.class, () -> new ExtractionRun(RUN, -1, TIMING));
    }

    @Test void multiplayerWaitsForDeadlineEvenWithAllSeatsOccupied() {
        var run = new ExtractionRun(RUN, 100, TIMING, true);
        for (long tick = 101; tick <= 105; tick++)
            run.tick(tick, true, true, false, LIVING, Set.of(), false);
        assertEquals(BOARDING, run.phase());
        run.tick(106, true, true, false, LIVING, LIVING, false);
        run.tick(109, true, true, false, LIVING, LIVING, false);
        assertEquals(BOARDING, run.phase());
        assertEquals(1, run.remaining(109));
        run.tick(110, true, true, false, LIVING, Set.of(ONE), false);
        assertEquals(DEPARTING, run.phase());
        assertEquals(Set.of(ONE), run.departed());
    }

    @Test void firstPlayerEnteringStartsCountdownImmediatelyAndWaitsForLastSecondWalkIn() {
        var run = new ExtractionRun(RUN, 100, TIMING, false);
        run.markMultiplayer();
        for (long tick = 101; tick <= 105; tick++)
            run.tick(tick, true, true, false, LIVING, Set.of(), false);
        assertEquals(BOARDING, run.phase());
        assertFalse(run.hasBoarded());

        // Player ONE enters ramp (boardingInProgress=true, not yet finished walking to seat) -> countdown starts immediately!
        run.tick(106, true, true, false, LIVING, Set.of(), false, true, true);
        assertTrue(run.hasBoarded());
        assertEquals(4, run.remaining(106));

        // Player ONE finishes sitting; at deadline tick 110 Player TWO is mid-walk on the ramp (boardingInProgress=true)
        run.tick(107, true, true, false, LIVING, Set.of(ONE), false, true, false);
        run.tick(110, true, true, false, LIVING, Set.of(ONE), false, true, true);
        assertEquals(BOARDING, run.phase()); // does not kick Player TWO mid-walk

        // Next tick Player TWO sits down -> departs immediately with BOTH players aboard
        run.tick(111, true, true, false, LIVING, LIVING, false, true, false);
        assertEquals(DEPARTING, run.phase());
        assertEquals(LIVING, run.departed());
    }

    @Test void bothArrivalClocksIncludeFlightAndOnlyPreLaunchAbsenceCanCancel() {
        assertEquals(2400, ExtractionRun.Route.SHORT.arrivalTicks());
        assertEquals(3600, ExtractionRun.Route.LONG.arrivalTicks());
        for (var route : ExtractionRun.Route.values()) {
            int eta = route.arrivalTicks();
            int dive = 406; // longest approach exceeds the old 400 tick absence deadline
            var timing = ExtractionRun.Timing.inbound(eta, dive, 1200);
            var cancelled = new ExtractionRun(RUN, 0, timing);
            for (int t = 1; t <= 399; t++) waitingTick(cancelled, t, false);
            assertEquals(1, cancelled.absenceRemaining());
            waitingTick(cancelled, 400, false);
            assertEquals(AREA_EMPTY, cancelled.abortReason());

            var run = new ExtractionRun(RUN, 0, timing);
            for (int t = 0; t < eta; t++) {
                var hud = EvacCountdownState.fromRun(run, t, eta, dive);
                assertEquals(EvacCountdownState.Mode.ARRIVAL, hud.mode());
                assertEquals(eta - t, hud.remainingTicks());
                assertEquals(eta, hud.totalTicks());
                waitingTick(run, t + 1, t < eta - dive);
                assertEquals(0, run.absenceRemaining());
            }
            assertEquals(dive, run.approachElapsed());
            assertEquals(ExtractionRun.Phase.SUPPORTING, run.phase());
            for (int t = eta + 1; t <= eta + 500; t++) waitingTick(run, t, false);
            assertEquals(ExtractionRun.Phase.SUPPORTING, run.phase());
        }
    }

    @Test void approachKeepsFlyingAndSupportWaitsForReturnToSite() {
        var timing = new ExtractionRun.Timing(1, 20, 2, 5, 4, 3, 2, 60);
        var run = new ExtractionRun(RUN, 100, timing);
        run.tick(101, true, true, false, LIVING, Set.of(), false);
        assertEquals(ExtractionRun.Phase.APPROACH, run.phase());
        run.tick(102, false, true, false, LIVING, Set.of(), false);
        assertEquals(0, run.absenceRemaining());
        assertEquals(1, run.approachElapsed());
        run.tick(103, true, true, false, LIVING, Set.of(), false);
        assertEquals(ExtractionRun.Phase.HOVERING, run.phase());
        run.tick(104, false, true, false, LIVING, Set.of(), false);
        run.tick(105, false, true, false, LIVING, Set.of(), false);
        assertEquals(ExtractionRun.Phase.SUPPORTING, run.phase());
        run.tick(106, true, true, false, LIVING, Set.of(), false, false, false);
        assertEquals(ExtractionRun.Phase.SUPPORTING, run.phase());
        run.tick(107, true, true, false, LIVING, Set.of(), false, true, false);
        assertEquals(60, run.remaining(107));
        run.tick(166, true, true, false, LIVING, Set.of(), false);
        assertEquals(ExtractionRun.Phase.HOVERING, run.phase());
        run.tick(167, true, true, false, LIVING, Set.of(), false);
        assertEquals(LANDING, run.phase());
    }

    private static ExtractionRun newRun() {
        return new ExtractionRun(RUN, 100, TIMING);
    }

    private static ExtractionRun landingRun() {
        ExtractionRun run = newRun();
        for (long now = 101; now <= 103; now++) waitingTick(run, now, true);
        return run;
    }

    private static ExtractionRun boardingRun() {
        ExtractionRun run = landingRun();
        waitingTick(run, 105, true);
        return run;
    }

    private static ExtractionRun departingRun() {
        ExtractionRun run = boardingRun();
        run.tick(106, true, true, false, LIVING, LIVING, false);
        return run;
    }

    private static void waitingTick(ExtractionRun run, long now, boolean present) {
        run.tick(now, present, true, false, LIVING, Set.of(), false);
    }
}
