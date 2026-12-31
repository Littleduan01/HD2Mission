package com.myhd2.hd2mission.core;

import java.util.Objects;
import java.util.UUID;

/** Server-tick grace period and the ensuing one-shell-at-a-time penalty. */
public final class MissionBoundaryCountdown {
    private static final int GRACE_SECONDS = 15;
    private static final int TICKS_PER_SECOND = 20;
    private static final int RETRY_INTERVAL = 5;

    private final long deadline;
    private long nextAttempt;
    private int shownSeconds = -1;
    private UUID pendingShot;

    public MissionBoundaryCountdown(long startedAt) {
        deadline = startedAt + GRACE_SECONDS * TICKS_PER_SECOND;
        nextAttempt = deadline;
    }

    /** Returns a new number to display, 0 for the one traitor announcement, or -1 for no change. */
    public int displayUpdate(long now) {
        if (isTraitor()) return -1;
        int seconds = (int) Math.max(0, (deadline - now + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND);
        if (seconds == shownSeconds) return -1;
        shownSeconds = seconds;
        return seconds;
    }

    public boolean displayingWarning() {
        return shownSeconds > 0;
    }

    public boolean isTraitor() {
        return shownSeconds == 0;
    }

    public UUID pendingShot() {
        return pendingShot;
    }

    /** While the ship is unavailable, retry at a bounded rate until the penalty can resume. */
    public boolean takeFireAttempt(long now) {
        if (!isTraitor() || pendingShot != null || now < nextAttempt) return false;
        nextAttempt = now + RETRY_INTERVAL;
        return true;
    }

    public void shotLaunched(UUID shot) {
        pendingShot = Objects.requireNonNull(shot);
    }

    public void shotSettled() {
        pendingShot = null;
    }
}
