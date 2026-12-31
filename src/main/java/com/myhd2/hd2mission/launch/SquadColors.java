package com.myhd2.hd2mission.launch;

/**
 * Single authoritative P1-P4 squad color palette and display ordering shared across
 * Drop Zone selection, Loadout cards, Tactical Map, Field HUD, and Debrief.
 */
public final class SquadColors {
    public static final int P1 = 0xffff942f; // 橙
    public static final int P2 = 0xff5eccf7; // 蓝
    public static final int P3 = 0xffd5a4ff; // 紫
    public static final int P4 = 0xff9bde80; // 绿
    public static final int[] ARGB = {P1, P2, P3, P4};

    private SquadColors() {}

    /** 1-indexed slot (1..4) -> ARGB color. */
    public static int forSlot(int slot) {
        return ARGB[Math.clamp(slot - 1, 0, ARGB.length - 1)];
    }

    /**
     * Returns roster indices ordered so {@code selfIndex} is ALWAYS column 0 (leftmost),
     * while preserving relative roster order for the remaining teammates in columns 1..count-1.
     */
    public static int[] displayOrder(int count, int selfIndex) {
        int n = Math.clamp(count, 0, 4);
        int[] order = new int[n];
        if (n == 0) return order;
        if (selfIndex < 0 || selfIndex >= n) {
            for (int i = 0; i < n; i++) order[i] = i;
            return order;
        }
        order[0] = selfIndex;
        int pos = 1;
        for (int i = 0; i < n; i++) {
            if (i != selfIndex) order[pos++] = i;
        }
        return order;
    }
}
