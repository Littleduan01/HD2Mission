package com.myhd2.hd2mission.starmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class OrbitNavTest {
    private static final double CINDER_R = 4820.0;

    @Test void identicalPointAndNearbyThreshold() {
        var same = OrbitNav.distance(9.0, 0.0, 9.0, 0.0, CINDER_R);
        assertTrue(same.valid());
        assertEquals(0.0, same.km(), 1e-6);
        assertEquals(0.0, same.angleRad(), 1e-9);

        // ~40 km south on R=4820 km -> 40 / 4820 rad ~= 0.475 deg
        var near = OrbitNav.distance(9.0, 0.0, 9.0 - 0.475, 0.0, CINDER_R);
        assertTrue(near.valid());
        assertTrue(near.km() > 35.0 && near.km() < 50.0);

        // ~60 km north -> outside 50 km threshold
        var far = OrbitNav.distance(9.0, 0.0, 9.0 + 0.72, 0.0, CINDER_R);
        assertTrue(far.valid());
        assertTrue(far.km() > 50.0);
    }

    @Test void datelineCrossingUsesShortestArcNeverLongWay() {
        // +175 deg to -175 deg on equator = 10 deg shortest arc, NEVER 350 deg!
        var d = OrbitNav.distance(0.0, 175.0, 0.0, -175.0, CINDER_R);
        assertTrue(d.valid());
        assertEquals(Math.toRadians(10.0), d.angleRad(), 1e-6);
        double expectedKm = CINDER_R * Math.toRadians(10.0);
        assertEquals(expectedKm, d.km(), 1e-3);

        var mid = OrbitNav.sampleCruise(0.0, 175.0, 90.0, 0.0, -175.0, CINDER_R, 0.5);
        assertEquals(0.0, mid.lat(), 1e-3);
        assertTrue(Math.abs(Math.abs(mid.lon()) - 180.0) < 0.5, "mid lon should cross +/-180, got " + mid.lon());
        assertTrue(mid.remainingKm() < expectedKm && mid.remainingKm() > 0.0);
    }

    @Test void nearPoleAndAntipodalRoutesStayFiniteAndDeterministic() {
        // Near north pole
        var pole = OrbitNav.distance(89.5, -120.0, 89.6, 60.0, CINDER_R);
        assertTrue(pole.valid());
        assertEquals(Math.toRadians(0.9), pole.angleRad(), 1e-5);
        for (int i = 0; i <= 20; i++) {
            var s = OrbitNav.sampleCruise(89.5, -120.0, 0.0, 89.6, 60.0, CINDER_R, i / 20.0);
            assertTrue(Double.isFinite(s.lat()) && Double.isFinite(s.lon()) && Double.isFinite(s.headingDeg()));
            assertEquals(1.0, s.subsat().len(), 1e-6);
        }

        // Near-antipodal (179.9 deg)
        var nearAnti = OrbitNav.distance(0.0, 0.0, 0.0, 179.9, CINDER_R);
        assertTrue(nearAnti.valid());
        assertEquals(Math.toRadians(179.9), nearAnti.angleRad(), 1e-5);

        // Exact antipodal (180.0 deg) -> deterministic great circle of length pi * R, zero NaN
        var anti = OrbitNav.distance(10.0, 20.0, -10.0, -160.0, CINDER_R);
        assertTrue(anti.valid());
        assertEquals(Math.PI, anti.angleRad(), 1e-6);
        assertEquals(Math.PI * CINDER_R, anti.km(), 1e-3);

        var midA = OrbitNav.sampleCruise(10.0, 20.0, 45.0, -10.0, -160.0, CINDER_R, 0.5);
        var midB = OrbitNav.sampleCruise(10.0, 20.0, 45.0, -10.0, -160.0, CINDER_R, 0.5);
        assertEquals(midA.lat(), midB.lat(), 1e-9);
        assertEquals(midA.lon(), midB.lon(), 1e-9);
        assertTrue(Double.isFinite(midA.headingDeg()) && Double.isFinite(midA.remainingKm()));
    }

    @Test void invalidInputsFailExplicitlyWithReason() {
        assertFalse(OrbitNav.distance(Double.NaN, 0, 10, 10, CINDER_R).valid());
        assertFalse(OrbitNav.distance(0, Double.POSITIVE_INFINITY, 10, 10, CINDER_R).valid());
        assertFalse(OrbitNav.distance(0, 0, 10, 10, 0.0).valid());
        assertFalse(OrbitNav.distance(0, 0, 10, 10, -500.0).valid());
        assertFalse(OrbitNav.distance(0, 0, 10, 10, Double.NaN).valid());
        assertFalse(OrbitNav.distance(0, 0, 10, 10, -1).fallbackReason().isEmpty());
    }

    @Test void cinderRiftToShelfSampleIsMonotonicAndNeverShowsZeroBeforeArrival() {
        var dist = OrbitNav.distance(9.0, 0.0, -19.0, 60.0, CINDER_R);
        assertTrue(dist.valid());
        assertTrue(dist.km() > 5000.0 && dist.km() < 5600.0, "got " + dist.km());

        int durationMs = OrbitNav.cruiseDurationMs(dist.angleRad(), new OrbitNav.Config(50.0, 4000, 12000, 9000));
        assertTrue(durationMs >= 4000 && durationMs <= 12000, "durationMs=" + durationMs);

        double prevRemaining = Double.POSITIVE_INFINITY;
        double prevArc = -1.0;
        for (int i = 0; i < 200; i++) {
            double u = i / 200.0;
            var s = OrbitNav.sampleCruise(9.0, 0.0, 0.0, -19.0, 60.0, CINDER_R, u);
            assertFalse(s.arrived());
            assertTrue(s.arcProgress() >= prevArc - 1e-12);
            assertTrue(s.remainingKm() <= prevRemaining + 1e-9);
            assertTrue(s.remainingKm() >= 0.0);
            assertTrue(s.displayRemainingKm() >= 1, "Must never display 0 km before arrival at u=" + u);
            prevArc = s.arcProgress();
            prevRemaining = s.remainingKm();
        }
        var end = OrbitNav.sampleCruise(9.0, 0.0, 0.0, -19.0, 60.0, CINDER_R, 1.0);
        assertTrue(end.arrived());
        assertEquals(0.0, end.remainingKm(), 1e-9);
        assertEquals(0, end.displayRemainingKm());
        assertEquals(-19.0, end.lat(), 1e-4);
        assertEquals(60.0, end.lon(), 1e-4);
    }

    @Test void turnLeftSweepsExteriorRightAndForwardMovesSubsatelliteForward() {
        var p0 = OrbitNav.unitFromLatLon(0.0, 0.0);
        var north = OrbitNav.tangentFromHeading(p0, 0.0);
        var east = OrbitNav.tangentFromHeading(p0, 90.0);
        var west = OrbitNav.tangentFromHeading(p0, -90.0);
        assertEquals(1.0, north.y(), 1e-6);
        assertEquals(1.0, east.x(), 1e-6);
        assertEquals(-1.0, west.x(), 1e-6);

        // Turning ship left (heading 0 -> -15 deg) rotates bow toward west (-X),
        // so fixed north (+Y) landmark now has POSITIVE dot with ship starboard right (+R)!
        var fLeft = OrbitNav.tangentFromHeading(p0, -15.0);
        var rLeft = fLeft.cross(p0).normalize();
        assertTrue(north.dot(rLeft) > 0.2, "Left turn must place former straight-ahead landmark to viewer's right");
    }

    @Test void bridgeDeckHasGentleBowDownPitchForStarmapPlanetVisibility() {
        assertEquals(16.0, OrbitNav.BRIDGE_REST_BOW_PITCH_DEG, 1e-9);
        assertEquals(Math.toRadians(16.0), OrbitNav.BRIDGE_REST_BOW_PITCH_RAD, 1e-9,
                "Ship deck should pitch gently downward (16 deg) so the planet is visible from the starmap");
        double pitchDeg = Math.toDegrees(OrbitNav.BRIDGE_REST_BOW_PITCH_RAD);
        assertTrue(pitchDeg >= 10.0 && pitchDeg <= 25.0,
                "Bow pitch must stay gentle and never approach vertical nose-down, got " + pitchDeg);

        double horizonDepDeg = Math.toDegrees(Math.acos(1.0 / OrbitNav.BRIDGE_ORBIT_RADIUS));
        assertTrue(horizonDepDeg > 8.0 && horizonDepDeg < 14.0,
                "Low-orbit horizon depression should frame cleanly in bridge windows, got " + horizonDepDeg);
        double bowLimbElevDeg = pitchDeg - horizonDepDeg;
        assertTrue(bowLimbElevDeg > 2.5 && bowLimbElevDeg < 12.0,
                "Front viewport limb must sit above starmap front consoles (+2.5..+12 deg), got " + bowLimbElevDeg);

        double sinP = Math.sin(OrbitNav.BRIDGE_REST_BOW_PITCH_RAD);
        double cosP = Math.cos(OrbitNav.BRIDGE_REST_BOW_PITCH_RAD);
        for (double[] ll : new double[][]{{22.0, 12.0}, {9.0, 0.0}, {-19.0, 60.0}, {26.0, 170.0}}) {
            var u = OrbitNav.unitFromLatLon(ll[0], ll[1]);
            for (double heading : new double[]{0.0, 45.0, -90.0, 180.0}) {
                var f = OrbitNav.bridgeFrame(u, heading, 0.0, 0.0);
                // Deck up tilts gently forward; bow dips gently toward planet; starboard stays strictly tangent (0 roll).
                assertEquals(cosP, f.up().dot(u), 1e-9);
                assertEquals(-sinP, f.forward().dot(u), 1e-9);
                assertEquals(0.0, f.right().dot(u), 1e-9);
                // Right-handed orthonormal basis: forward x up = right.
                assertEquals(1.0, f.forward().cross(f.up()).dot(f.right()), 1e-9);
                // Horizontal ray forward from the starmap table must intersect the planet sphere (R = 1.0).
                OrbitNav.Vec3d ro = u.scale(OrbitNav.BRIDGE_ORBIT_RADIUS);
                double b = ro.dot(f.forward());
                double c = ro.dot(ro) - 1.0;
                double disc = b * b - c;
                assertTrue(disc > 0.0 && (-b - Math.sqrt(disc)) > 0.0,
                        "Level gaze from starmap toward bow window must intersect planet surface");
            }
        }

        // Atmosphere and cloud shells must stay strictly inside BRIDGE_ORBIT_RADIUS for every planet skin.
        for (float[] shell : new float[][]{
                {1.068f, 1.015f}, {1.070f, 1.016f}, {1.074f, 1.018f},
                {1.064f, 1.014f}, {1.080f, 1.018f}
        }) {
            float atmo = OrbitNav.bridgeAtmoRadius(shell[0]);
            float cloud = OrbitNav.bridgeCloudRadius(shell[1], atmo);
            float boost = OrbitNav.bridgeAtmoDensityScale(shell[0], atmo);
            assertTrue(cloud > 1.001f && cloud < atmo, "cloud=" + cloud + " atmo=" + atmo);
            assertTrue(atmo < OrbitNav.BRIDGE_ORBIT_RADIUS - 0.001f,
                    "Camera must remain strictly outside bridge atmosphere shell, atmo=" + atmo);
            assertTrue(boost > 1.5f && boost < 3.0f, "Unexpected density boost: " + boost);
        }
    }

    @Test void bridgePitchOverrideClampsStrictlyAwayFromVerticalDive() {
        try {
            System.clearProperty("hd2mission.bridge.pitchDeg");
            System.clearProperty("hd2mission.bridge.orbitRadius");
            assertEquals(16.0, Math.toDegrees(OrbitNav.restBowPitchRad()), 1e-6);
            assertEquals(OrbitNav.BRIDGE_ORBIT_RADIUS, OrbitNav.bridgeOrbitRadius(), 1e-6f);

            System.setProperty("hd2mission.bridge.pitchDeg", "90.0");
            assertEquals(30.0, Math.toDegrees(OrbitNav.restBowPitchRad()), 1e-6);

            System.setProperty("hd2mission.bridge.pitchDeg", "-15.0");
            assertEquals(0.0, Math.toDegrees(OrbitNav.restBowPitchRad()), 1e-6);

            System.setProperty("hd2mission.bridge.pitchDeg", "18.5");
            assertEquals(18.5, Math.toDegrees(OrbitNav.restBowPitchRad()), 1e-6);

            System.setProperty("hd2mission.bridge.orbitRadius", "1.05");
            assertEquals(1.05f, OrbitNav.bridgeOrbitRadius(), 1e-6f);

            System.setProperty("hd2mission.bridge.orbitRadius", "0.50");
            assertEquals(1.01f, OrbitNav.bridgeOrbitRadius(), 1e-6f);
        } finally {
            System.clearProperty("hd2mission.bridge.pitchDeg");
            System.clearProperty("hd2mission.bridge.orbitRadius");
        }
    }
}
