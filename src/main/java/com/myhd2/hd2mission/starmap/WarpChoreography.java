package com.myhd2.hd2mission.starmap;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Pure mathematical 6-beat choreography for interplanetary FTL warp cutscenes (~9.0s).
 * Zero Minecraft/OpenGL dependencies so every camera pose, frustum bound, near-clip safety
 * margin, and beat transition is unit-testable offline and identical at runtime.
 *
 * Beat schedule (canonical 9.0s timeline; scaled linearly if server duration differs):
 *   Beat 1 [0.00, 1.50) : Origin rear-quarter 3/4 establish over origin planet, idle engines.
 *   Beat 2 [1.50, 3.40) : Subtle yaw trim + hold, sequential outer -> mid -> inner engine ramp,
 *                         volumetric plumes + stern heat shimmer + bow compression refraction.
 *   Beat 3 [3.40, 4.10) : Explosive +X departure, expanding refraction wavefront, directional
 *                         starlight streak, short slipstream wake, brief empty-space hold.
 *   Beat 4 [4.10, 5.30) : Cut to destination planet empty shot (no ship), inward-contracting
 *                         spacetime refraction precursor at distant arrival point.
 *   Beat 5 [5.30, 6.60) : Sudden distant arrival & hard inertial brake in pure 3D perspective
 *                         (constant FOV, zero white flash), shock wavefront, glancing hull
 *                         armor light sweep, rapid engine collapse, damped inertial tremor.
 *   Beat 6 [6.60, 9.00] : Slow monumental push-in toward stationary camera with destination
 *                         planet beside/below matching post-cut bridge window lighting.
 */
public final class WarpChoreography {
    public static final float CANONICAL_SECONDS = 9.0f;
    public static final float FOV_DEG = 46.0f;
    public static final float NEAR_CLIP = 2.0f;
    public static final float FAR_CLIP = 20000.0f;

    // Verified closed-hull SS Liberty extents (liberty.bin groups 0..9).
    public static final float HULL_MIN_X = -126.0f;
    public static final float HULL_MAX_X = 126.0f;
    public static final float HULL_MIN_Y = -22.5f;
    public static final float HULL_MAX_Y = 24.8f;
    public static final float HULL_MIN_Z = -49.4f;
    public static final float HULL_MAX_Z = 49.4f;

    public static final float ORIGIN_ORBIT_RADIUS = 1.28f;
    public static final float DEST_ORBIT_RADIUS = 1.24f;

    public record Nozzle(float x, float y, float z, float radius, int tier) {}

    /** Exact stern engine nozzle centers derived from liberty.bin hull geometry (-X facing). */
    public static final Nozzle[] NOZZLES = {
            // Tier 0: 4 outer wingtip thrusters (ignite first)
            new Nozzle(-121.00f,  4.05f,  41.75f, 3.4f, 0),
            new Nozzle(-121.00f,  4.05f, -41.75f, 3.4f, 0),
            new Nozzle(-121.00f, -4.05f,  41.75f, 3.4f, 0),
            new Nozzle(-121.00f, -4.05f, -41.75f, 3.4f, 0),
            // Tier 1: 2 mid-flank thrusters (ignite second)
            new Nozzle(-126.00f,  4.00f,  14.60f, 4.3f, 1),
            new Nozzle(-126.00f,  4.00f, -14.60f, 4.3f, 1),
            // Tier 2: 4 inner core main thrusters (ignite third, highest peak output)
            new Nozzle(-125.55f,  9.05f,   5.15f, 4.5f, 2),
            new Nozzle(-125.55f,  9.05f,  -5.15f, 4.5f, 2),
            new Nozzle(-125.55f, -1.15f,   5.15f, 4.5f, 2),
            new Nozzle(-125.55f, -1.15f,  -5.15f, 4.5f, 2)
    };

    public record Frame(
            int beat,
            float t,
            boolean destinationShot,
            boolean showShip,
            Vector3f camPos,
            Vector3f camTarget,
            Vector3f camUp,
            float fovDeg,
            Vector3f shipPos,
            float shipYawRad,
            float shipRollRad,
            float outerEngine,
            float midEngine,
            float innerEngine,
            float plumeCompression,
            float wakeAlpha,
            float wakeTailX,
            Vector3f waveWorldAnchor,
            float waveRadius,
            float waveWidth,
            float waveRefract,
            float waveChroma,
            float waveGlow,
            float streakStrength,
            float heatStrength,
            float hullSweepPos,
            float hullSweepStrength,
            float engineBackGlow,
            Vector3f planetUpWarp,
            float orbitRadius
    ) {
        public Matrix4f viewMatrix() {
            return new Matrix4f().setLookAt(
                    camPos.x, camPos.y, camPos.z,
                    camTarget.x, camTarget.y, camTarget.z,
                    camUp.x, camUp.y, camUp.z);
        }

        public Matrix4f projectionMatrix(float aspect) {
            return new Matrix4f().setPerspective((float) Math.toRadians(fovDeg),
                    Math.max(0.25f, aspect), NEAR_CLIP, FAR_CLIP);
        }

        public Matrix4f shipModelMatrix() {
            return new Matrix4f()
                    .translation(shipPos.x, shipPos.y, shipPos.z)
                    .rotateY(shipYawRad)
                    .rotateX(shipRollRad);
        }

        public float engineForTier(int tier) {
            return switch (tier) {
                case 0 -> outerEngine;
                case 1 -> midEngine;
                default -> innerEngine;
            };
        }
    }

    private WarpChoreography() {}

    public static float smooth(float t, float start, float end) {
        if (end <= start) return t >= end ? 1f : 0f;
        float x = Math.clamp((t - start) / (end - start), 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    public static float smoother(float t, float start, float end) {
        if (end <= start) return t >= end ? 1f : 0f;
        float x = Math.clamp((t - start) / (end - start), 0f, 1f);
        return x * x * x * (x * (x * 6f - 15f) + 10f);
    }

    public static float lerp(float a, float b, float k) {
        return a + (b - a) * k;
    }

    /** Evaluates the complete deterministic scene state at canonical time t in [0, 9.0]. */
    public static Frame sample(float rawTimeSec, float shakeScale) {
        float t = Math.clamp(rawTimeSec, 0f, CANONICAL_SECONDS);
        float shake = Math.clamp(shakeScale, 0f, 1f);

        if (t < 4.10f) {
            return sampleOrigin(t, shake);
        }
        return sampleDestination(t, shake);
    }

    private static Frame sampleOrigin(float t, float shake) {
        int beat = t < 1.50f ? 1 : (t < 3.40f ? 2 : 3);

        // Origin camera: high rear-quarter 3/4 behind starboard stern, slowly pushing in during Beats 1-2.
        float drift = smooth(t, 0.0f, 3.25f);
        float camX = lerp(-308f, -252f, drift);
        float camY = lerp(94f, 76f, drift);
        float camZ = lerp(194f, 162f, drift);

        float tgtX = lerp(42f, 64f, drift);
        float tgtY = lerp(-18f, -14f, drift);
        float tgtZ = lerp(-12f, -6f, drift);

        // Subtle alignment yaw trim in Beat 2 (1.50 -> 2.75) followed by tense stillness before jump.
        float yawTrim = smooth(t, 1.50f, 2.75f);
        float shipYaw = (float) Math.toRadians(3.4f * yawTrim);
        float shipRoll = (float) Math.toRadians(-1.6f * Math.sin(yawTrim * Math.PI));

        // Sequential thruster ignition: outer 4 -> mid 2 -> inner 4.
        float outer = 0.20f + 0.80f * smooth(t, 1.50f, 2.18f);
        float mid   = 0.16f + 0.84f * smooth(t, 1.85f, 2.62f);
        float inner = 0.18f + 0.92f * smooth(t, 2.25f, 3.28f);

        float compression = smooth(t, 2.55f, 3.38f);
        float heatStrength = 0.15f + 0.85f * smooth(t, 1.55f, 3.35f);

        // Micro-shudder as main core reaches peak charge just prior to FTL release.
        float chargeTremor = smooth(t, 2.45f, 3.40f) * (1f - smooth(t, 3.45f, 3.72f)) * shake;
        if (chargeTremor > 1e-4f) {
            camX += (float) (Math.sin(t * 23.0) * 0.75 * chargeTremor);
            camY += (float) (Math.cos(t * 29.0) * 0.85 * chargeTremor);
            camZ += (float) (Math.sin(t * 19.0 + 1.1) * 0.65 * chargeTremor);
        }

        // Bow space-compression refraction in Beat 2 (tightening cleanly ahead of the bow tip without warping hull steel).
        Vector3f waveAnchor = new Vector3f(198f, 0f, 0f);
        float waveRadius = 0f;
        float waveWidth = 0.036f;
        float waveRefract = 0f;
        float waveChroma = 0f;
        float waveGlow = 0f;
        if (t >= 2.25f && t < 3.40f) {
            float cp = smooth(t, 2.25f, 3.38f);
            waveRadius = lerp(0.24f, 0.035f, cp);
            waveWidth = lerp(0.052f, 0.018f, cp);
            waveRefract = -lerp(0.010f, 0.046f, cp); // inward spatial pull ahead of bow
            waveChroma = lerp(0.0015f, 0.0045f, cp);
            waveGlow = lerp(0.05f, 0.26f, cp);
        }

        // Beat 3: explosive +X departure, camera lag, shockwave expansion, star streak, brief empty hold.
        float shipX = 0f;
        boolean showShip = true;
        float wakeAlpha = 0f;
        float wakeTailX = -130f;
        float streakStrength = 0f;
        if (t >= 3.40f) {
            float dt = t - 3.40f;
            float departP = Math.clamp(dt / 0.50f, 0f, 1f);
            shipX = 11500f * (float) Math.pow(departP, 3.15);
            // Slight camera recoil/tracking pull as the destroyer leaps off the bow vector.
            float lag = smooth(t, 3.40f, 3.72f);
            tgtX += 95f * lag;
            camX -= 14f * lag;
            if (dt > 0.48f) {
                showShip = false;
            }

            outer = mid = inner = dt < 0.48f ? 1.15f : 0f;
            compression = 1.0f;
            heatStrength = (1f - smooth(t, 3.42f, 3.74f)) * 0.85f;

            // Expanding gravitational departure shockwave centered at departure origin.
            float ep = Math.clamp(dt / 0.56f, 0f, 1f);
            float easeOut = 1f - (1f - ep) * (1f - ep);
            waveAnchor = new Vector3f(145f, 0f, 0f);
            waveRadius = lerp(0.040f, 0.92f, easeOut);
            waveWidth = lerp(0.024f, 0.076f, easeOut);
            waveRefract = 0.078f * (1f - ep) * (1f - ep * 0.35f);
            waveChroma = 0.008f * (1f - ep);
            waveGlow = 0.26f * (1f - ep);

            // Relativistic starlight stretch along departure direction (fades before empty hold).
            streakStrength = (float) Math.sin(Math.clamp(dt / 0.46f, 0f, 1f) * Math.PI) * 0.92f;

            // Short-lived FTL slipstream wake dissolving cleanly by 3.92s -> empty space hold 3.92..4.10s.
            wakeAlpha = smooth(t, 3.40f, 3.46f) * (1f - smooth(t, 3.60f, 3.92f));
            wakeTailX = lerp(-135f, 420f, smooth(t, 3.46f, 3.92f));
        }

        // Origin planet sits below and slightly ahead-port so curved horizon sweeps beneath the ship.
        Vector3f planetUp = new Vector3f(-0.14f, 0.95f, 0.28f).normalize();
        float engineBackGlow = 0.20f + 0.80f * Math.max(outer, Math.max(mid, inner));

        return new Frame(
                beat, t, false, showShip,
                new Vector3f(camX, camY, camZ),
                new Vector3f(tgtX, tgtY, tgtZ),
                new Vector3f(0f, 1f, 0f),
                FOV_DEG,
                new Vector3f(shipX, 0f, 0f),
                shipYaw, shipRoll,
                outer, mid, inner, compression,
                wakeAlpha, wakeTailX,
                waveAnchor, waveRadius, waveWidth, waveRefract, waveChroma, waveGlow,
                streakStrength, heatStrength,
                2.0f, 0f, engineBackGlow,
                planetUp, ORIGIN_ORBIT_RADIUS
        );
    }

    private static Frame sampleDestination(float t, float shake) {
        int beat = t < 5.30f ? 4 : (t < 6.60f ? 5 : 6);

        // Stationary (nearly fixed) forward-starboard camera receiving the arriving Destroyer.
        // Constant FOV (46 deg) throughout Beats 4-6: growth is 100% genuine 3D perspective!
        float settle = smoother(t, 6.45f, 9.00f);
        float camX = lerp(295f, 290f, settle);
        float camY = lerp(24f, 22f, settle);
        float camZ = lerp(118f, 122f, settle);

        // Gentle target track from incoming lane toward the imposing bow in Beat 6.
        float track = smoother(t, 5.75f, 8.85f);
        float tgtX = lerp(-60f, 44f, track);
        float tgtY = lerp(-8f, -5f, track);
        float tgtZ = lerp(-8f, 2f, track);

        // Destination planet sits lower-right beside/below the warship while keeping (-2600,0,0) in open starry space.
        Vector3f planetUp = new Vector3f(0.522f, 0.765f, 0.376f).normalize();

        boolean showShip = t >= 5.30f;
        float shipX = -2600f;
        float shipRoll = 0f;
        float outer = 0f, mid = 0f, inner = 0f;
        float compression = 0f;
        float wakeAlpha = 0f;
        float wakeTailX = -2750f;
        float heatStrength = 0f;
        float streakStrength = 0f;
        float hullSweepPos = 2.0f;
        float hullSweepStrength = 0f;
        float engineBackGlow = 0f;

        Vector3f waveAnchor = new Vector3f(-2600f, 0f, 0f);
        float waveRadius = 0f;
        float waveWidth = 0.04f;
        float waveRefract = 0f;
        float waveChroma = 0f;
        float waveGlow = 0f;

        if (t < 5.30f) {
            // Beat 4: Empty destination planet vista, then localized inward refraction precursor (4.62..5.30).
            if (t >= 4.62f) {
                float p = smooth(t, 4.62f, 5.30f);
                waveAnchor = new Vector3f(-2600f, 0f, 0f);
                waveRadius = lerp(0.22f, 0.020f, p);
                waveWidth = lerp(0.042f, 0.014f, p);
                waveRefract = -lerp(0.010f, 0.056f, p);
                waveChroma = lerp(0.0015f, 0.006f, p);
                waveGlow = lerp(0.04f, 0.24f, p);
            }
        } else if (t < 6.60f) {
            // Beat 5: Rapid 3D perspective rush-in (-2600 -> 0 by 6.22s) + hard inertial brake (0 -> +7 by 6.60s).
            if (t < 6.22f) {
                float p = (t - 5.30f) / 0.92f;
                float approach = 1f - (float) Math.pow(1f - p, 4.4);
                shipX = lerp(-2600f, 0f, approach);
            } else {
                float bp = smooth(t, 6.22f, 6.60f);
                shipX = lerp(0f, 7f, bp);
            }
            // Subtle heavy banking recovery during deceleration.
            shipRoll = (float) Math.toRadians(2.4f * (1f - smooth(t, 5.45f, 6.45f)));

            // Arrival shock wavefront expanding cleanly from the emergence point (no white flash!).
            float ep = Math.clamp((t - 5.30f) / 0.85f, 0f, 1f);
            float easeOut = 1f - (1f - ep) * (1f - ep);
            waveAnchor = new Vector3f(-680f, 0f, 0f);
            waveRadius = lerp(0.025f, 0.96f, easeOut);
            waveWidth = lerp(0.024f, 0.082f, easeOut);
            waveRefract = 0.072f * (1f - ep) * (1f - ep * 0.4f);
            waveChroma = 0.011f * (1f - ep);
            waveGlow = 0.44f * (1f - ep);

            // Brief directional deceleration streak on emergence only.
            streakStrength = (1f - smooth(t, 5.30f, 5.72f)) * 0.52f;

            // Glancing arrival light sweep racing bow (+1) -> stern (-1) across hull armor plates!
            if (t >= 5.58f && t <= 6.50f) {
                float sp = (t - 5.58f) / 0.92f;
                hullSweepPos = lerp(1.15f, -1.15f, sp);
                hullSweepStrength = (float) Math.sin(sp * Math.PI) * 1.15f;
            }

            // Engines snap down rapidly from overdrive to steady orbital station-keeping.
            float cool = smooth(t, 5.45f, 6.50f);
            outer = lerp(1.05f, 0.24f, cool);
            mid   = lerp(1.10f, 0.22f, cool);
            inner = lerp(1.15f, 0.26f, cool);
            compression = 1f - cool;
            heatStrength = (1f - cool) * 0.55f;
            engineBackGlow = lerp(0.95f, 0.26f, cool);

            // Short arrival slipstream wake collapsing right behind the braking stern.
            wakeAlpha = (1f - smooth(t, 5.35f, 5.95f)) * 0.72f;
            wakeTailX = shipX - lerp(620f, 150f, smooth(t, 5.30f, 5.95f));

            // Damped low-frequency inertial tremor on hard brake (respects shakeScale).
            float brakePulse = smooth(t, 5.88f, 6.18f) * (1f - smooth(t, 6.18f, 6.60f)) * shake;
            if (brakePulse > 1e-4f) {
                camX += (float) (Math.sin(t * 19.5) * 1.35 * brakePulse);
                camY += (float) (Math.cos(t * 24.2 + 0.7) * 1.65 * brakePulse);
                camZ += (float) (Math.sin(t * 15.8 + 1.9) * 1.10 * brakePulse);
            }
        } else {
            // Beat 6 [6.60, 9.00]: Slow monumental push-in toward stationary camera; planet beside/below.
            float push = smoother(t, 6.60f, 9.00f);
            shipX = lerp(7f, 108f, push);

            // Calm steady orbital engines.
            outer = 0.22f;
            mid   = 0.20f;
            inner = 0.24f;
            compression = 0.08f;
            heatStrength = 0.12f;
            engineBackGlow = 0.24f;
        }

        return new Frame(
                beat, t, true, showShip,
                new Vector3f(camX, camY, camZ),
                new Vector3f(tgtX, tgtY, tgtZ),
                new Vector3f(0f, 1f, 0f),
                FOV_DEG,
                new Vector3f(shipX, 0f, 0f),
                0f, shipRoll,
                outer, mid, inner, compression,
                wakeAlpha, wakeTailX,
                waveAnchor, waveRadius, waveWidth, waveRefract, waveChroma, waveGlow,
                streakStrength, heatStrength,
                hullSweepPos, hullSweepStrength, engineBackGlow,
                planetUp, DEST_ORBIT_RADIUS
        );
    }

    /**
     * Computes minimum positive view-space depth (-z_view) across all 8 corners of the closed-hull
     * SS Liberty bounding box. Used by tests to prove zero near-clip intersection on visible beats.
     */
    public static float minHullViewDepth(Frame frame) {
        Matrix4f mv = frame.viewMatrix().mul(frame.shipModelMatrix());
        float minDepth = Float.POSITIVE_INFINITY;
        float[] xs = {HULL_MIN_X, HULL_MAX_X};
        float[] ys = {HULL_MIN_Y, HULL_MAX_Y};
        float[] zs = {HULL_MIN_Z, HULL_MAX_Z};
        Vector4f p = new Vector4f();
        for (float x : xs) for (float y : ys) for (float z : zs) {
            p.set(x, y, z, 1f).mul(mv);
            minDepth = Math.min(minDepth, -p.z);
        }
        return minDepth;
    }

    /** Projects a WarpSpace point into normalized screen UV [0,1]^2; returns null if behind camera. */
    public static float[] projectUv(Matrix4f viewProj, Vector3f worldPos) {
        Vector4f clip = new Vector4f(worldPos.x, worldPos.y, worldPos.z, 1f).mul(viewProj);
        if (clip.w <= 1e-4f) return null;
        float u = clip.x / clip.w * 0.5f + 0.5f;
        float v = clip.y / clip.w * 0.5f + 0.5f;
        return new float[]{u, v};
    }

    /** Projected screen-width span (in NDC units, where 2.0 = full width) of the closed hull. */
    public static float projectedHullSpanNdc(Frame frame, float aspect) {
        Matrix4f mvp = frame.projectionMatrix(aspect).mul(frame.viewMatrix()).mul(frame.shipModelMatrix());
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float[] xs = {HULL_MIN_X, HULL_MAX_X};
        float[] ys = {HULL_MIN_Y, HULL_MAX_Y};
        float[] zs = {HULL_MIN_Z, HULL_MAX_Z};
        Vector4f p = new Vector4f();
        for (float x : xs) for (float y : ys) for (float z : zs) {
            p.set(x, y, z, 1f).mul(mvp);
            if (p.w <= 1e-4f) return Float.NaN;
            float nx = p.x / p.w;
            minX = Math.min(minX, nx);
            maxX = Math.max(maxX, nx);
        }
        return maxX - minX;
    }

    /**
     * Builds the orthonormal rotation matrix mapping WarpSpace directions into PlanetSpace directions
     * such that planetUpWarp maps to subsat (planet radial out) and bow (+X) aligns with headingDeg.
     */
    public static Matrix4f warpToPlanetMatrix(OrbitNav.Vec3d subsat, double headingDeg, Vector3f planetUpWarp) {
        OrbitNav.Vec3d pU = subsat.normalize();
        OrbitNav.Vec3d pF = OrbitNav.tangentFromHeading(pU, headingDeg);
        OrbitNav.Vec3d pR = pF.cross(pU).normalize();

        Vector3f wU = new Vector3f(planetUpWarp).normalize();
        Vector3f bow = new Vector3f(1f, 0f, 0f);
        float dotBU = bow.dot(wU);
        Vector3f wF = new Vector3f(bow.x - wU.x * dotBU, bow.y - wU.y * dotBU, bow.z - wU.z * dotBU);
        if (wF.lengthSquared() < 1e-5f) wF.set(0f, 0f, -1f);
        else wF.normalize();
        Vector3f wR = new Vector3f(wF).cross(wU).normalize();

        // P_cols * W_cols^T (column-major JOML Matrix4f)
        Matrix4f pCols = new Matrix4f(
                (float) pR.x(), (float) pR.y(), (float) pR.z(), 0f,
                (float) pU.x(), (float) pU.y(), (float) pU.z(), 0f,
                (float) pF.x(), (float) pF.y(), (float) pF.z(), 0f,
                0f,             0f,             0f,             1f);
        Matrix4f wColsT = new Matrix4f(
                wR.x, wU.x, wF.x, 0f,
                wR.y, wU.y, wF.y, 0f,
                wR.z, wU.z, wF.z, 0f,
                0f,   0f,   0f,   1f);
        return pCols.mul(wColsT);
    }
}
