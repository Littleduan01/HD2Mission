package com.myhd2.hd2mission.starmap;

import com.myhd2.hd2mission.client.launch.CinemaModel;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

final class WarpChoreographyTest {
    private static final float ASPECT = 16f / 9f;

    @Test void closedHullMeshHasExact1913FacesAndExcludesHellpodAndFlames() throws IOException {
        try (var in = getClass().getResourceAsStream("/assets/hd2mission/launch/liberty.bin")) {
            assertNotNull(in, "liberty.bin must be bundled");
            CinemaModel model = new CinemaModel(in);
            assertEquals(CinemaModel.CLOSED_HULL_FACES, model.closedHullFaceCount());
            assertEquals(1913, model.closedHullFaceCount());
        }
    }

    @Test void allSixBeatsHaveValidTimingEnginesRefractionAndPerspective() {
        // Beat 1 [0.0, 1.5): origin planet, idle engines, no refraction
        var b1 = WarpChoreography.sample(0.75f, 1f);
        assertEquals(1, b1.beat());
        assertFalse(b1.destinationShot());
        assertTrue(b1.showShip());
        assertEquals(0f, b1.waveRefract(), 1e-6f);
        assertTrue(WarpChoreography.minHullViewDepth(b1) > 100f);

        // Beat 2 [1.5, 3.4): sequential outer -> mid -> inner engine ramp + bow inward compression refraction
        var b2Early = WarpChoreography.sample(2.00f, 1f);
        assertEquals(2, b2Early.beat());
        assertTrue(b2Early.outerEngine() > b2Early.midEngine(), "outer must ramp ahead of mid");
        assertTrue(b2Early.midEngine() > b2Early.innerEngine(), "mid must ramp ahead of inner");

        var b2Peak = WarpChoreography.sample(3.25f, 1f);
        assertEquals(2, b2Peak.beat());
        assertTrue(b2Peak.outerEngine() > 0.9f && b2Peak.midEngine() > 0.9f && b2Peak.innerEngine() > 0.9f);
        assertTrue(b2Peak.waveRefract() < -0.04f, "Beat 2 bow space compression must pull inward (<0)");
        assertTrue(b2Peak.heatStrength() > 0.8f);

        // Beat 3 [3.4, 4.1): explosive +X departure, expanding wavefront, starlight streak, then empty hold
        var b3Depart = WarpChoreography.sample(3.62f, 1f);
        assertEquals(3, b3Depart.beat());
        assertTrue(b3Depart.shipPos().x > 500f);
        assertTrue(b3Depart.waveRefract() > 0.03f, "Beat 3 wavefront must expand outward (>0)");
        assertTrue(b3Depart.streakStrength() > 0.5f);
        assertTrue(b3Depart.wakeAlpha() > 0.4f);

        var b3Empty = WarpChoreography.sample(4.02f, 1f);
        assertEquals(3, b3Empty.beat());
        assertFalse(b3Empty.showShip(), "Beat 3 ends in brief empty space hold");
        assertEquals(0f, b3Empty.wakeAlpha(), 1e-4f);

        // Beat 4 [4.1, 5.3): destination planet empty shot, then inward precursor at arrival lane
        var b4Open = WarpChoreography.sample(4.35f, 1f);
        assertEquals(4, b4Open.beat());
        assertTrue(b4Open.destinationShot());
        assertFalse(b4Open.showShip(), "Beat 4 must NOT render the ship");

        var b4Precursor = WarpChoreography.sample(5.05f, 1f);
        assertEquals(4, b4Precursor.beat());
        assertFalse(b4Precursor.showShip());
        assertTrue(b4Precursor.waveRefract() < -0.02f, "Beat 4 precursor must contract inward");
        Matrix4f vp4 = b4Precursor.projectionMatrix(ASPECT).mul(b4Precursor.viewMatrix());
        float[] uv4 = WarpChoreography.projectUv(vp4, b4Precursor.waveWorldAnchor());
        assertNotNull(uv4);
        assertTrue(uv4[0] > 0.08f && uv4[0] < 0.92f && uv4[1] > 0.15f && uv4[1] < 0.92f,
                "Arrival precursor must appear inside open frame, got uv=" + uv4[0] + "," + uv4[1]);

        // Beat 5 [5.3, 6.6): pure 3D perspective growth (constant FOV!), hard brake, armor light sweep
        var b5Far = WarpChoreography.sample(5.32f, 1f);
        var b5Mid = WarpChoreography.sample(5.68f, 1f);
        var b5Brake = WarpChoreography.sample(6.22f, 1f);
        assertEquals(5, b5Far.beat());
        assertEquals(5, b5Brake.beat());
        assertEquals(WarpChoreography.FOV_DEG, b5Far.fovDeg(), 1e-6f);
        assertEquals(WarpChoreography.FOV_DEG, b5Mid.fovDeg(), 1e-6f);
        assertEquals(WarpChoreography.FOV_DEG, b5Brake.fovDeg(), 1e-6f);

        float spanFar = WarpChoreography.projectedHullSpanNdc(b5Far, ASPECT);
        float spanMid = WarpChoreography.projectedHullSpanNdc(b5Mid, ASPECT);
        float spanBrake = WarpChoreography.projectedHullSpanNdc(b5Brake, ASPECT);
        assertTrue(spanFar > 0.02f && spanFar < 0.25f, "far dart span=" + spanFar);
        assertTrue(spanMid > spanFar * 2.0f, "mid rush span=" + spanMid + " vs far=" + spanFar);
        assertTrue(spanBrake > spanMid * 1.4f && spanBrake < 1.85f, "brake hero span=" + spanBrake);

        var b5Sweep = WarpChoreography.sample(6.02f, 1f);
        assertTrue(b5Sweep.hullSweepStrength() > 0.6f, "Arrival glancing light sweep must illuminate hull");
        assertTrue(b5Brake.innerEngine() < b5Far.innerEngine(), "Engines must collapse on hard brake");

        // Beat 6 [6.6, 9.0]: slow monumental push-in toward stationary camera, zero near-clip intersection
        var b6Start = WarpChoreography.sample(6.65f, 1f);
        var b6End = WarpChoreography.sample(9.00f, 1f);
        assertEquals(6, b6Start.beat());
        assertEquals(6, b6End.beat());
        assertTrue(b6End.shipPos().x > b6Start.shipPos().x + 80f);
        assertEquals(0f, b6End.waveRefract(), 1e-6f);
        assertEquals(0f, b6End.streakStrength(), 1e-6f);
        assertTrue(WarpChoreography.minHullViewDepth(b6End) > 40f,
                "Ship must never touch near clip on Beat 6 end, depth=" + WarpChoreography.minHullViewDepth(b6End));
    }

    @Test void everyVisibleFrameStaysFiniteAndClearOfNearClipAndShakeZeroWorks() {
        for (int i = 0; i <= 180; i++) {
            float t = i * 0.05f;
            var f = WarpChoreography.sample(t, 1.0f);
            assertTrue(f.camPos().isFinite() && f.camTarget().isFinite() && f.shipPos().isFinite());
            assertEquals(WarpChoreography.FOV_DEG, f.fovDeg(), 1e-6f);
            if (f.showShip() && f.beat() != 3) {
                float minDepth = WarpChoreography.minHullViewDepth(f);
                assertTrue(minDepth > WarpChoreography.NEAR_CLIP * 10f,
                        "Near-clip margin violated at t=" + t + " depth=" + minDepth);
            }
        }
        // Shake scale 0 must disable all brake & charge tremor cleanly
        var shakeOn = WarpChoreography.sample(6.16f, 1.0f);
        var shakeOff = WarpChoreography.sample(6.16f, 0.0f);
        assertNotEquals(shakeOn.camPos(), shakeOff.camPos(), "Shake should visibly move camera when enabled");
        var shakeOffNext = WarpChoreography.sample(6.20f, 0.0f);
        assertEquals(shakeOff.camPos().y, shakeOffNext.camPos().y, 1e-4f,
                "Zero shake must keep stationary Beat 5 camera rock steady");
    }

    @Test void warpToPlanetMatrixMapsPlanetUpToSubsatelliteOrthonormally() {
        var subsat = OrbitNav.unitFromLatLon(-8.0, 0.0);
        var planetUpWarp = new Vector3f(0.522f, 0.765f, 0.376f).normalize();
        Matrix4f m = WarpChoreography.warpToPlanetMatrix(subsat, 25.0, planetUpWarp);
        Vector3f mapped = m.transformDirection(new Vector3f(planetUpWarp));
        assertEquals(subsat.x(), mapped.x, 1e-5);
        assertEquals(subsat.y(), mapped.y, 1e-5);
        assertEquals(subsat.z(), mapped.z, 1e-5);
        assertEquals(1.0f, m.determinant(), 1e-4f);
    }
}
