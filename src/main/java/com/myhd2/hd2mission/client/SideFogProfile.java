package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.network.SideFogPayload;

/** Client-local falloff. A packet refreshes the timer but never stacks another fog layer. */
final class SideFogProfile {
    static final int LEASE_TICKS = 24;
    private int ttl;
    private float density;

    void renew() { ttl = LEASE_TICKS; }
    void release() { ttl = 0; }
    void clear() { ttl = 0; density = 0; }
    float density() { return density; }

    boolean step(double distance) {
        if (!Double.isFinite(distance)) {
            clear();
            return false;
        }
        float desired = ttl == 0 ? 0 : Math.clamp((float) ((22 - distance) / 9), 0, 1);
        density += Math.clamp(desired - density, -.09f, .09f);
        if (ttl > 0) ttl--;
        return ttl > 0 || density > 0;
    }

    float visibility(int kind, float original) {
        float cap = switch (kind) {
            case SideFogPayload.SPORES -> 19;
            case SideFogPayload.STEAM -> 14;
            case SideFogPayload.ASH -> 25;
            default -> original;
        };
        if (density <= 0 || original <= cap) return original;
        return 1f / ((1 - density) / original + density / cap);
    }

    float start(float original, float far) {
        return Math.min(original, far * (.72f - .51f * density));
    }
}
