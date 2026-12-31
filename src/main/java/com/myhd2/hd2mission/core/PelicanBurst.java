package com.myhd2.hd2mission.core;

/** Rates both the search and the individual cannon shots on the server clock. */
public final class PelicanBurst {
    private static final int SHOTS = 3;
    private static final int SHOT_INTERVAL = 3;
    private static final int BURST_INTERVAL = 40;
    private static final int SEARCH_INTERVAL = 5;

    private int remaining;
    private boolean started;
    private long scanAt = Long.MIN_VALUE;
    private long fireAt;

    public boolean pollSearch(boolean repeating, long now) {
        if (remaining != 0 || (started && !repeating) || now < scanAt) return false;
        scanAt = now + SEARCH_INTERVAL;
        return true;
    }

    public void begin(long now) {
        started = true;
        scanAt = now + BURST_INTERVAL;
        remaining = SHOTS;
        fireAt = now;
    }

    public boolean pollShot(long now) {
        if (remaining == 0 || now < fireAt) return false;
        remaining--;
        fireAt = now + SHOT_INTERVAL;
        return true;
    }

    public boolean inProgress() { return remaining > 0; }

    public void reset() {
        remaining = 0;
        started = false;
        scanAt = Long.MIN_VALUE;
    }
}
