package com.myhd2.hd2mission.client.cape;

import static com.myhd2.hd2mission.client.cape.CapeCloth.*;

/** Cloth and yoke in the same body-local coordinates used by YSM. */
final class CapeMount {
    private final float[] x = new float[N + COLS], y = new float[N + COLS], z = new float[N + COLS];
    private double turn;

    /** Minecraft's body yaw has the opposite sign to the local Y axis rotation. */
    double heading(float bodyDegrees) { return Math.toRadians(bodyDegrees) - turn; }

    float x(int i) { return x[i]; }
    float y(int i) { return y[i]; }
    float z(int i) { return z[i]; }

    void update(CapeCloth cloth, float t, float[] m) {
        update(cloth, t, m, false);
    }

    void update(CapeCloth cloth, float t, float[] m, boolean pack) {
        // The top edge follows both shoulder locators' common ancestor. The
        // lower rows inherit its yaw but fall along gravity instead of rotating
        // like a rigid board when the torso bends forward.
        turn = m == null ? 0 : Math.atan2(-m[2], m[0]);
        double sin = Math.sin(turn), cos = Math.cos(turn);
        float crouchY = 1.4f - cloth.y(0, t);
        float crouchZ = (float)BACK - cloth.z(0, t);
        for (int i = 0; i < N + COLS; i++) {
            boolean collar = i >= N;
            int node = collar ? i - N : i;
            float u = cloth.x(node, t);
            float v = cloth.y(node, t) + (collar ? .025f : 0);
            float w = collar ? .07f : cloth.z(node, t);
            // Keep the cloth underneath the pack, not billowing through its yellow plates.
            // The hem below the pouch still follows the original simulation.
            if (pack && !collar && node / COLS <= 7) w = Math.min(w, .215f - crouchZ);
            if (m == null) {
                x[i] = u; y[i] = v; z[i] = w;
                continue;
            }
            float freeX = (float) (cos * u + sin * w);
            float freeZ = (float) (cos * w - sin * u);
            // Undo the fallback crouch offsets before skinning. The evaluated
            // torso already contains its own crouch animation.
            float h = v + crouchY, d = collar ? w : w + crouchZ;
            float sx = m[0] * u + m[4] * h + m[8]  * d + m[12];
            float sy = m[1] * u + m[5] * h + m[9]  * d + m[13];
            float sz = m[2] * u + m[6] * h + m[10] * d + m[14];
            float a = Math.clamp(pack ? (10 - node / COLS) / 3f : (8 - node / COLS) / 7f, 0f, 1f);
            float weight = a * a * (3 - 2 * a);
            x[i] = freeX + (sx - freeX) * weight;
            y[i] = v + (sy - v) * weight;
            z[i] = freeZ + (sz - freeZ) * weight;
        }
    }
}
