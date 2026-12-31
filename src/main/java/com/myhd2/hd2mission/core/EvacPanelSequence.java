package com.myhd2.hd2mission.core;

/** Five independent four-way slots, encoded in the low ten bits. */
public final class EvacPanelSequence {
    public static final int LENGTH = 5;
    public static final int DIRECTIONS = 4;
    public static final int POSSIBILITIES = 1 << (2 * LENGTH);

    private final int encoded;
    private int progress;

    public EvacPanelSequence(int encoded) {
        if (encoded < 0 || encoded >= POSSIBILITIES) throw new IllegalArgumentException("Evacuation code");
        this.encoded = encoded;
    }

    public int encoded() { return encoded; }
    public int progress() { return progress; }
    public boolean complete() { return progress == LENGTH; }

    /** Wrong input resets the cursor and retains the current challenge. */
    public boolean press(int direction) {
        if (direction < 0 || direction >= DIRECTIONS || complete()) return false;
        if (direction == directionAt(encoded, progress)) {
            progress++;
            return true;
        }
        progress = 0;
        return false;
    }

    public static int directionAt(int encoded, int index) {
        return (encoded >>> (2 * index)) & 3;
    }
}
