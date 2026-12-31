package com.myhd2.hd2mission.client.audio;

/** Pure-JDK music duck counter shared by MissionScore and HD2AudioManager (no MC class init needed). */
public final class MusicDuck {

    private static int ticks;

    private MusicDuck() {
    }

    public static int get() {
        return ticks;
    }

    public static void set(int value) {
        ticks = Math.max(0, Math.min(100, value));
    }

    public static void tickDown() {
        if (ticks > 0) ticks--;
    }
}
