package com.myhd2.hd2mission.core;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Server-authoritative, mission-local extraction lifecycle driven by one snapshot per tick. */
public final class ExtractionRun {
    public enum Route {
        SHORT(120), LONG(180);

        private final int arrivalTicks;
        Route(int seconds) { arrivalTicks = seconds * 20; }
        public int arrivalTicks() { return arrivalTicks; }
    }

    public enum Phase { WAITING, APPROACH, HOVERING, SUPPORTING, LANDING, BOARDING, DEPARTING, COMPLETE, ABORTED }

    public enum AbortReason { NONE, ADAPTER_ABORTED, OBJECTIVE_UNAVAILABLE, AREA_EMPTY, NO_PASSENGERS, SQUAD_WIPED }

    public record Timing(int callTicks, int absenceTicks, int landingTicks, int emptyBoardTicks,
                         int boardTicks, int departureTicks, int approachTicks, int hoverTicks) {
        public Timing(int callTicks, int absenceTicks, int landingTicks, int emptyBoardTicks,
                      int boardTicks, int departureTicks) {
            this(callTicks, absenceTicks, landingTicks, emptyBoardTicks, boardTicks, departureTicks, 0, 0);
        }

        /** Arrival includes the approach flight, not an extra delay before launch. */
        public static Timing inbound(int arrival, int approach, int emptyBoard) {
            return new Timing(Math.max(1, arrival - approach), EvacCountdownState.ABSENCE_LIMIT_TICKS,
                    PelicanFlight.LANDING_TICKS, emptyBoard, EvacCountdownState.BOARDED_LIMIT_TICKS,
                    PelicanFlight.TAKEOFF_TICKS + PelicanFlight.EXIT_TICKS, approach, PelicanFlight.HOVER_TICKS);
        }

        public Timing {
            if (callTicks <= 0 || absenceTicks <= 0 || landingTicks <= 0 || emptyBoardTicks <= 0
                    || boardTicks <= 0 || departureTicks <= 0 || approachTicks < 0 || hoverTicks < 0) {
                throw new IllegalArgumentException("Extraction phase timings must be positive");
            }
        }
    }

    private final UUID id;
    private final Timing timing;
    private Phase phase = Phase.WAITING;
    private AbortReason abortReason = AbortReason.NONE;
    private long phaseSince;
    private long lastTick;
    private long firstBoardedAt = -1;
    private int callRemaining;
    private int consecutiveAbsenceTicks;
    private int approachElapsed;
    private boolean multiplayer;
    private Set<UUID> departed = Set.of();

    public ExtractionRun(UUID id, long now, Timing timing) {
        this(id, now, timing, false);
    }

    public ExtractionRun(UUID id, long now, Timing timing, boolean multiplayer) {
        if (now < 0) throw new IllegalArgumentException("Extraction start tick must be nonnegative");
        this.id = Objects.requireNonNull(id);
        this.timing = Objects.requireNonNull(timing);
        this.multiplayer = multiplayer;
        this.phaseSince = now;
        this.lastTick = now;
        this.callRemaining = timing.callTicks();
    }

    public UUID id() { return id; }

    public Phase phase() { return phase; }

    public long phaseSince() { return phaseSince; }

    public int approachElapsed() { return approachElapsed; }

    public int absenceRemaining() {
        return consecutiveAbsenceTicks == 0 ? 0 : timing.absenceTicks() - consecutiveAbsenceTicks;
    }

    public boolean hasBoarded() { return firstBoardedAt >= 0; }

    /** Upgrades to multiplayer boarding rules if a friend joins mid-mission after extraction was called. */
    public void markMultiplayer() { this.multiplayer = true; }

    public AbortReason abortReason() { return abortReason; }

    public boolean isTerminal() {
        return phase == Phase.COMPLETE || phase == Phase.ABORTED;
    }

    /** Frozen at takeoff, and available to result consumers once the run reaches COMPLETE. */
    public Set<UUID> departed() { return departed; }

    /** Remaining ticks in the current phase. Boarding switches clocks when the first player boards. */
    public int remaining(long now) {
        return switch (phase) {
            case WAITING -> callRemaining;
            case APPROACH -> timing.approachTicks() - approachElapsed;
            case HOVERING -> remainingSince(now, phaseSince, timing.hoverTicks());
            case SUPPORTING -> 0;
            case LANDING -> remainingSince(now, phaseSince, timing.landingTicks());
            case BOARDING -> firstBoardedAt < 0
                    ? remainingSince(now, phaseSince, timing.emptyBoardTicks())
                    : remainingSince(now, firstBoardedAt, timing.boardTicks());
            case DEPARTING -> remainingSince(now, phaseSince, timing.departureTicks());
            case COMPLETE, ABORTED -> 0;
        };
    }

    public boolean abort() {
        return abort(AbortReason.ADAPTER_ABORTED);
    }

    /** The adapter reconciles entity and world state after observing each phase transition. */
    public void tick(long now, boolean present, boolean objectiveAllowed, boolean wiped,
                     Set<UUID> living, Set<UUID> seated, boolean inboundPod) {
        tick(now, present, objectiveAllowed, wiped, living, seated, inboundPod, true, false);
    }

    public void tick(long now, boolean present, boolean objectiveAllowed, boolean wiped,
                     Set<UUID> living, Set<UUID> seated, boolean inboundPod, boolean backAtApproach,
                     boolean boardingInProgress) {
        if (isTerminal() || now <= lastTick) return;
        lastTick = now;
        if (wiped) {
            abort(AbortReason.SQUAD_WIPED);
            return;
        }

        switch (phase) {
            case WAITING -> tickWaiting(present, objectiveAllowed);
            case APPROACH -> {
                // The ship is already in the world. Never pause its flight or renew the hold timer.
                if (!objectiveAllowed) abort(AbortReason.OBJECTIVE_UNAVAILABLE);
                else if (++approachElapsed == timing.approachTicks()) {
                    if (timing.hoverTicks() == 0) enter(Phase.LANDING);
                    else enter(present ? Phase.HOVERING : Phase.SUPPORTING);
                }
            }
            case HOVERING -> {
                if (!present) enter(Phase.SUPPORTING);
                else if (remaining(now) == 0) enter(Phase.LANDING);
            }
            case SUPPORTING -> {
                if (present && backAtApproach) enter(Phase.HOVERING);
            }
            case LANDING -> {
                if (!present && timing.hoverTicks() > 0) enter(Phase.SUPPORTING);
                else if (remaining(now) == 0) enter(Phase.BOARDING);
            }
            case BOARDING -> tickBoarding(living, seated, inboundPod, boardingInProgress);
            case DEPARTING -> {
                if (remaining(now) == 0) enter(Phase.COMPLETE);
            }
            case COMPLETE, ABORTED -> { }
        }
    }

    private void tickWaiting(boolean present, boolean objectiveAllowed) {
        if (!objectiveAllowed) {
            abort(AbortReason.OBJECTIVE_UNAVAILABLE);
        } else if (present) {
            consecutiveAbsenceTicks = 0;
            if (--callRemaining == 0) {
                enter(timing.approachTicks() > 0 ? Phase.APPROACH : Phase.LANDING);
            }
        } else if (++consecutiveAbsenceTicks == timing.absenceTicks()) {
            abort(AbortReason.AREA_EMPTY);
        }
    }

    private void tickBoarding(Set<UUID> living, Set<UUID> seated, boolean inboundPod,
                              boolean boardingInProgress) {
        Set<UUID> validSeats = new HashSet<>(seated);
        validSeats.retainAll(living);
        // Start the 20s takeoff countdown immediately when ANY living player enters Pelican 1
        // (including the initial walk-in animation so the HUD clock starts without delay).
        if ((!validSeats.isEmpty() || boardingInProgress) && firstBoardedAt < 0) firstBoardedAt = lastTick;

        boolean timerExpired = remaining(lastTick) == 0;
        if (validSeats.isEmpty()) {
            if (timerExpired && !boardingInProgress) abort(AbortReason.NO_PASSENGERS);
            return;
        }

        // Never cut off a teammate who already entered the ramp right before 00:00 (wait <=18t for walk-in).
        if ((timerExpired && !boardingInProgress)
                || (!multiplayer && !inboundPod && !boardingInProgress && validSeats.size() == living.size())) {
            departed = Set.copyOf(validSeats);
            enter(Phase.DEPARTING);
        }
    }

    private boolean abort(AbortReason reason) {
        if (isTerminal()) return false;
        abortReason = reason;
        departed = Set.of();
        enter(Phase.ABORTED);
        return true;
    }

    private void enter(Phase next) {
        phase = next;
        phaseSince = lastTick;
    }

    private static int remainingSince(long now, long since, int duration) {
        long elapsed = Math.max(now, since) - since;
        return (int) Math.max(0, duration - elapsed);
    }
}
