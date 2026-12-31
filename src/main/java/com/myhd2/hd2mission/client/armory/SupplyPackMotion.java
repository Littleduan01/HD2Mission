package com.myhd2.hd2mission.client.armory;

/** Twenty-tick gesture, expressed in the suit's Y-up bind space, radians.
 * The forearm angles are absolute so the hand clears the pack before swinging forward. */
record SupplyPackMotion(float armX, float armZ, float foreX, float foreZ,
                        float look, float turn, float size, boolean extracted) {
    private record Key(float tick, float armX, float armZ, float foreX, float foreZ) {}
    private static final Key[] KEYS = {
            new Key(0, 0, -.06f, 0, -.06f),
            new Key(3, -.61f, -.85f, -.62f, -.36f),
            new Key(6, -1.17f, -.72f, -.96f, .82f), // latch at the left edge of the pack
            new Key(8, -.94f, -.92f, -1.18f, -.44f),
            new Key(11, .1f, -1.01f, .58f, -.73f),
            new Key(15, .82f, -.5f, 1.86f, -.88f),
            new Key(17, 1.05f, -.4f, 2.05f, -.9f),
            new Key(20, 0, -.06f, 0, -.06f)
    };

    static SupplyPackMotion sample(float progress, float walk) {
        float tick = Math.clamp(progress, 0f, 1f) * 20f;
        int i = 1;
        while (i < KEYS.length - 1 && tick > KEYS[i].tick) i++;
        Key a = KEYS[i - 1], b = KEYS[i];
        float t = ramp(a.tick, b.tick, tick);
        float lift = ramp(0, 5, tick) - ramp(17, 20, tick);
        float swing = walk * (1 - lift);
        boolean taken = tick >= 6;
        float size = taken ? ramp(6, 7, tick) - ramp(16, 17, tick) : 0;
        return new SupplyPackMotion(a.armX + (b.armX - a.armX) * t + swing, a.armZ + (b.armZ - a.armZ) * t,
                a.foreX + (b.foreX - a.foreX) * t + swing, a.foreZ + (b.foreZ - a.foreZ) * t,
                lift, ramp(8, 15, tick), size, taken);
    }

    private static float ramp(float start, float end, float tick) {
        float t = Math.clamp((tick - start) / (end - start), 0f, 1f);
        return t * t * (3 - 2 * t);
    }
}
