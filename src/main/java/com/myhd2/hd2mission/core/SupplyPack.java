package com.myhd2.hd2mission.core;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/** One equipment pickup. The server owns the stock and the single pending draw. */
public final class SupplyPack {
    public static final int CAPACITY = 6;
    public static final int DRAW_TICKS = 20;
    private int boxes;
    private UUID ticket = UUID.randomUUID();
    private long started = -1;
    private long retryAt;

    public SupplyPack() {
        this(CAPACITY);
    }

    public SupplyPack(int initialBoxes) {
        this.boxes = Math.clamp(initialBoxes, 0, CAPACITY);
    }

    public int boxes() { return boxes; }
    public UUID ticket() { return ticket; }
    public boolean drawing() { return started >= 0; }
    public int elapsed(long now) { return drawing() ? (int) Math.clamp(now - started, 0L, DRAW_TICKS) : -1; }

    public boolean begin(UUID request, long now) {
        if (drawing() || boxes == 0 || now < retryAt || !ticket.equals(request)) return false;
        started = now;
        return true;
    }

    public void cancel(long now) {
        started = -1;
        retryAt = now + 4;
        ticket = UUID.randomUUID();
    }

    public enum Outcome { WAIT, CANCELLED, FULL, SUPPLIED }

    public Outcome tick(long now, boolean allowed, BooleanSupplier grant) {
        if (!drawing() || (allowed && elapsed(now) < DRAW_TICKS)) return Outcome.WAIT;
        cancel(now); // retire this request before touching any external inventory
        if (!allowed) return Outcome.CANCELLED;
        if (!grant.getAsBoolean()) return Outcome.FULL;
        boxes--;
        return Outcome.SUPPLIED;
    }
}
