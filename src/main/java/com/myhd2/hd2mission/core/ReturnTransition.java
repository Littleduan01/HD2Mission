package com.myhd2.hd2mission.core;

import java.util.UUID;

/** Cover the two backend transitions until the matching private deck is ready to render. */
public final class ReturnTransition {
    private static final long TIMEOUT = 20_000, FADE = 520;
    private UUID mission;
    private long begin, reveal = -1;

    public boolean pending() { return mission != null; }
    public void clear() { mission = null; reveal = -1; }
    public void begin(UUID flight, long now) {
        if (flight.equals(mission)) return;
        mission = flight;
        begin = now;
        reveal = -1;
    }

    public float opacity(long now, boolean safeToCover, UUID current, boolean deckVisible) {
        if (!pending()) return 0;
        if (!safeToCover || now - begin >= TIMEOUT || (current != null && !mission.equals(current))) {
            clear();
            return 0;
        }
        if (current == null || !deckVisible) {
            reveal = -1;
            return 1;
        }
        if (reveal < 0) reveal = now;
        double t = Math.clamp((double)(now - reveal) / FADE, 0, 1);
        if (t == 1) clear();
        return (float)(1 - t * t * (3 - 2 * t));
    }

    public long elapsed(long now) { return Math.max(0, now - begin); }
}
