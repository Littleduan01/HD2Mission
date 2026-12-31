package com.myhd2.hd2mission.core;

/** Mission-local authoritative reinforcement resource. */
public final class ReinforcementPool {
    private int remaining;
    private int initial;

    public ReinforcementPool(int initial) {
        if (initial < 0) throw new IllegalArgumentException("initial < 0");
        this.remaining = initial;
        this.initial = initial;
    }

    public synchronized boolean tryClaim() {
        if (remaining <= 0) return false;
        remaining--;
        return true;
    }

    /** Only used while building the initial squad before mission life has started consuming claims. */
    public synchronized void addInitial(int amount) {
        if (amount < 0) throw new IllegalArgumentException("amount < 0");
        remaining = Math.addExact(remaining, amount);
        initial = Math.addExact(initial, amount);
    }

    /** Debug/acceptance only. Does not change the recorded initial pool. */
    public synchronized void setRemainingDebug(int value) {
        if (value < 0) throw new IllegalArgumentException("value < 0");
        remaining = value;
    }

    /**  #7: periodic supply. Adds one, capped at the recorded initial pool. */
    public synchronized boolean replenish() {
        if (remaining >= initial) return false;
        remaining++;
        return true;
    }

    public synchronized int remaining() { return remaining; }
    public synchronized int initial() { return initial; }
}
