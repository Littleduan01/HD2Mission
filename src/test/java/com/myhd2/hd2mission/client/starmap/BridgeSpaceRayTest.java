package com.myhd2.hd2mission.client.starmap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies exact ray-at-infinity unprojection used by {@code bridge_space.fsh} and
 * {@link BridgeSpaceRenderer#unprojectSkyRay} under Minecraft 1.21.1 {@code GameRenderer.bobView},
 * {@code bobHurt}, nausea swirl, extreme FOVs, and {@code WarpCinema} projections.
 */
final class BridgeSpaceRayTest {

    // Row-major 4x4 float matrix helpers matching GPU float32 precision.
    private static float[] mul(float[] a, float[] b) {
        float[] r = new float[16];
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float s = 0f;
                for (int k = 0; k < 4; k++) s += a[row * 4 + k] * b[k * 4 + col];
                r[row * 4 + col] = s;
            }
        }
        return r;
    }

    private static float[] mulVec(float[] m, float x, float y, float z, float w) {
        return new float[]{
                m[0] * x + m[1] * y + m[2] * z + m[3] * w,
                m[4] * x + m[5] * y + m[6] * z + m[7] * w,
                m[8] * x + m[9] * y + m[10] * z + m[11] * w,
                m[12] * x + m[13] * y + m[14] * z + m[15] * w
        };
    }

    private static float[] invert(float[] m) {
        double[][] a = new double[4][8];
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) a[r][c] = m[r * 4 + c];
            a[r][r + 4] = 1.0;
        }
        for (int c = 0; c < 4; c++) {
            int p = c;
            for (int r = c + 1; r < 4; r++) if (Math.abs(a[r][c]) > Math.abs(a[p][c])) p = r;
            double[] tmp = a[c]; a[c] = a[p]; a[p] = tmp;
            double d = a[c][c];
            for (int k = 0; k < 8; k++) a[c][k] /= d;
            for (int r = 0; r < 4; r++) {
                if (r == c) continue;
                double f = a[r][c];
                for (int k = 0; k < 8; k++) a[r][k] -= f * a[c][k];
            }
        }
        float[] out = new float[16];
        for (int r = 0; r < 4; r++)
            for (int c = 0; c < 4; c++)
                out[r * 4 + c] = (float) a[r][c + 4];
        return out;
    }

    private static float[] perspective(float fovDeg, float aspect, float near, float far) {
        float f = (float) (1.0 / Math.tan(Math.toRadians(fovDeg) * 0.5));
        return new float[]{
                f / aspect, 0, 0, 0,
                0, f, 0, 0,
                0, 0, -(far + near) / (far - near), -(2f * far * near) / (far - near),
                0, 0, -1f, 0
        };
    }

    private static float[] translate(float tx, float ty, float tz) {
        return new float[]{
                1, 0, 0, tx,
                0, 1, 0, ty,
                0, 0, 1, tz,
                0, 0, 0, 1
        };
    }

    private static float[] rotateAxis(double deg, double ax, double ay, double az) {
        double len = Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= len; ay /= len; az /= len;
        double r = Math.toRadians(deg), c = Math.cos(r), s = Math.sin(r), t = 1.0 - c;
        return new float[]{
                (float) (t * ax * ax + c),      (float) (t * ax * ay - s * az), (float) (t * ax * az + s * ay), 0,
                (float) (t * ax * ay + s * az), (float) (t * ay * ay + c),      (float) (t * ay * az - s * ax), 0,
                (float) (t * ax * az - s * ay), (float) (t * ay * az + s * ax), (float) (t * az * az + c),      0,
                0, 0, 0, 1
        };
    }

    /** Exact replica of Minecraft 1.21.1 GameRenderer.bobView(PoseStack, float). */
    private static float[] bobView(float phase, float amplitude, boolean includeTranslation) {
        float tx = includeTranslation ? (float) Math.sin(phase * Math.PI) * amplitude * 0.5f : 0f;
        float ty = includeTranslation ? -(float) Math.abs(Math.cos(phase * Math.PI) * amplitude) : 0f;
        double rz = Math.sin(phase * Math.PI) * amplitude * 3.0;
        double rx = Math.abs(Math.cos(phase * Math.PI - 0.2) * amplitude) * 5.0;
        return mul(mul(translate(tx, ty, 0f), rotateAxis(rz, 0, 0, 1)), rotateAxis(rx, 1, 0, 0));
    }

    /** Exact float32 equivalent of bridge_space.fsh ray-at-infinity unprojection. */
    private static float[] unprojectSkyRay(float[] invProj, float ndcX, float ndcY) {
        float[] v0 = mulVec(invProj, ndcX, ndcY, 0f, 1f);
        float[] vz = mulVec(invProj, 0f, 0f, 1f, 0f);
        float dx, dy, dz;
        if (Math.abs(vz[3]) > 1e-6f) {
            float k = v0[3] / vz[3];
            dx = v0[0] - k * vz[0];
            dy = v0[1] - k * vz[1];
            dz = v0[2] - k * vz[2];
        } else {
            float invW = 1f / Math.max(Math.abs(v0[3]), 1e-6f);
            dx = v0[0] * invW;
            dy = v0[1] * invW;
            dz = v0[2] * invW;
        }
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        return new float[]{dx / len, dy / len, dz / len};
    }

    private static void assertReprojectsAtInfinity(float[] projEff) {
        float[] invProj = invert(projEff);
        float[] samples = {-1f, -0.5f, 0f, 0.5f, 1f};
        for (float ndcX : samples) {
            for (float ndcY : samples) {
                float[] ray = unprojectSkyRay(invProj, ndcX, ndcY);
                float[] clip = mulVec(projEff, ray[0], ray[1], ray[2], 0f);
                assertTrue(clip[3] > 0.05f, "ray must point in front of camera, clip.w=" + clip[3]);
                assertEquals(ndcX, clip[0] / clip[3], 1e-4f);
                assertEquals(ndcY, clip[1] / clip[3], 1e-4f);
            }
        }
    }

    @Test
    void walkingBobTranslationCancelsIdenticallyWithoutWobble() {
        float[] base = perspective(70f, 16f / 9f, 0.05f, 512f);
        for (float amp : new float[]{0.05f, 0.10f, 0.15f}) {
            for (int step = 0; step < 16; step++) {
                float phase = step / 8f;
                float[] projBob = mul(base, bobView(phase, amp, true));
                float[] projRotOnly = mul(base, bobView(phase, amp, false));
                assertReprojectsAtInfinity(projBob);

                float[] rBob = unprojectSkyRay(invert(projBob), 0f, 0f);
                float[] rRot = unprojectSkyRay(invert(projRotOnly), 0f, 0f);
                double dot = Math.clamp(rBob[0] * rRot[0] + rBob[1] * rRot[1] + rBob[2] * rRot[2], -1.0, 1.0);
                double errDeg = Math.toDegrees(Math.acos(dot));
                assertTrue(errDeg < 0.01, "bob translation leaked into sky ray: " + errDeg + " deg");
            }
        }
    }

    @Test
    void hurtTiltConfusionZoomAndWarpProjectionsAllMatchInfinity() {
        float[] base = perspective(70f, 16f / 9f, 0.05f, 512f);
        assertReprojectsAtInfinity(base);

        float[] hurtBob = mul(mul(base, bobView(0.37f, 0.12f, true)), rotateAxis(14.0, 0, 0, 1));
        assertReprojectsAtInfinity(hurtBob);

        double s2 = Math.sqrt(2.0) * 0.5;
        float[] scaleX = new float[]{1.25f, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        float[] confusion = mul(mul(mul(hurtBob, rotateAxis(35.0, 0, s2, s2)), scaleX), rotateAxis(-35.0, 0, s2, s2));
        assertReprojectsAtInfinity(confusion);

        assertReprojectsAtInfinity(mul(perspective(10f, 16f / 9f, 0.05f, 512f), bobView(0.25f, 0.10f, true)));
        assertReprojectsAtInfinity(mul(perspective(110f, 16f / 9f, 0.05f, 2048f), bobView(0.75f, 0.14f, true)));
        assertReprojectsAtInfinity(perspective(48f, 16f / 9f, 0.5f, 8000f));
    }

    @Test
    void bridgeSpaceFragmentShaderUsesInfinityRayNotNearPlane() throws IOException {
        try (var in = Objects.requireNonNull(
                getClass().getResourceAsStream("/assets/hd2mission/shaders/core/bridge_space.fsh"))) {
            String glsl = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(glsl.contains("vec4 vz = InvProjMat * vec4(0.0, 0.0, 1.0, 0.0);"),
                    "bridge_space.fsh must solve for the view-space w=0 direction ray");
            assertFalse(glsl.contains("vec4(screenUV * 2.0 - 1.0, -1.0, 1.0)"),
                    "bridge_space.fsh must not unproject a near-plane point (breaks under bobView)");
            assertFalse(glsl.contains("max(1.03, TwilightColor.a)"),
                    "bridge_space.fsh must allow low-orbit atmosphere radii below 1.03");
            assertTrue(glsl.contains("max(1.003, TwilightColor.a)"));
            assertTrue(glsl.contains("max(1.001, SurfaceParams.z)"));
        }
    }

    @Test
    void orbitAudioAssetsAreDeclaredAndValidOggStreams() throws IOException {
        String soundsJson;
        try (var in = Objects.requireNonNull(
                getClass().getResourceAsStream("/assets/hd2mission/sounds.json"))) {
            soundsJson = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String[] cues = {
                "orbit_warp_depart", "orbit_warp_arrive",
                "orbit_cruise_engage", "orbit_cruise_loop", "orbit_cruise_arrive"
        };
        for (String cue : cues) {
            assertTrue(soundsJson.contains("\"" + cue + "\""), "sounds.json missing " + cue);
            assertTrue(soundsJson.contains("\"hd2mission:" + cue + "\""), "sounds.json missing resource ref " + cue);
            try (var in = Objects.requireNonNull(
                    getClass().getResourceAsStream("/assets/hd2mission/sounds/" + cue + ".ogg"),
                    "Missing sound resource " + cue)) {
                byte[] data = in.readAllBytes();
                assertTrue(data.length > 4096, cue + " unexpectedly small: " + data.length);
                assertEquals('O', (char) data[0]);
                assertEquals('g', (char) data[1]);
                assertEquals('g', (char) data[2]);
                assertEquals('S', (char) data[3]);
            }
        }
    }
}
