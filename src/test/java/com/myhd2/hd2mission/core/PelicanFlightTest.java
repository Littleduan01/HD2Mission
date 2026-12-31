package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PelicanFlightTest {
    @Test
    void arrivalAndDepartureAlignAtTheLandedAndCruisePoses() {
        var arrival = PelicanFlight.arrival(PelicanFlight.APPROACH_TICKS);
        assertEquals(PelicanFlight.HOVER_HEIGHT, arrival.y());
        assertEquals(-60 / 16.0, arrival.z());
        assertEquals(0, arrival.pitch());
        assertEquals(0, arrival.visualPhase());
        assertEquals(0, arrival.visualAge());

        var landed = PelicanFlight.arrival(PelicanFlight.APPROACH_TICKS + PelicanFlight.LANDING_TICKS);
        var takeoff = PelicanFlight.departure(0);
        assertEquals(0, landed.y());
        assertEquals(0, landed.z());
        assertEquals(landed.y(), takeoff.y());
        assertEquals(landed.z(), takeoff.z());
        assertEquals(landed.pitch(), takeoff.pitch());

        var cruise = PelicanFlight.departure(PelicanFlight.TAKEOFF_TICKS);
        assertEquals(54 / 16.0, cruise.y());
        assertEquals(arrival.z(), cruise.z());
        assertEquals(arrival.pitch(), cruise.pitch());
        assertEquals(3, cruise.visualPhase());
        assertEquals(0, cruise.visualAge());
    }

    @Test
    void touchdownPrecedesRampOpeningAndDepartureStartsWithTimeToCloseRamp() {
        var touchdown = PelicanFlight.arrival(PelicanFlight.APPROACH_TICKS + 64);
        assertEquals(0, touchdown.y());
        assertEquals(0, touchdown.z());
        assertEquals(64, touchdown.visualAge());
        assertEquals(0, PelicanFlight.departure(16).y());
        assertTrue(PelicanFlight.departure(17).y() > 0);
    }

    @Test
    void approachStartsHighAndNoseDownAndDepartureClimbs() {
        var initial = PelicanFlight.approach(0);
        assertTrue(initial.y() > 32);
        assertTrue(initial.pitch() < -45);
        var stable = PelicanFlight.approach(PelicanFlight.APPROACH_TICKS);
        assertEquals(PelicanFlight.VISUAL_HOVER, stable.visualPhase());
        assertEquals(8, stable.y(), 0.001);
        assertEquals(0, stable.pitch(), 0.001);
        assertEquals(stable.y(), PelicanFlight.landing(0).y(), 0.001);
        var away = PelicanFlight.departure(PelicanFlight.TAKEOFF_TICKS + PelicanFlight.EXIT_TICKS);
        assertTrue(away.y() > 28);
    }

    @Test
    void supportDriftsSidewaysWhileRespectingTheEightToTwelveBlockStandoff() {
        double west = Double.POSITIVE_INFINITY;
        double east = Double.NEGATIVE_INFINITY;
        for (int tick = 0; tick < 180; tick++) {
            var offset = PelicanFlight.supportOffset(tick, 1);
            west = Math.min(west, offset.x());
            east = Math.max(east, offset.x());
            double range = Math.hypot(offset.x(), offset.z());
            assertTrue(range >= 8 && range <= 12);
        }
        assertTrue(west < 4.01);
        assertTrue(east > 7.99);
    }

    @Test
    void routeCoordinatesStayWithinOneBlockOfTheirPrecedingTick() {
        for (int age = 1; age <= 120; age++) {
            for (boolean departure : new boolean[] { false, true }) {
                var previous = departure ? PelicanFlight.departure(age - 1) : PelicanFlight.arrival(age - 1);
                var next = departure ? PelicanFlight.departure(age) : PelicanFlight.arrival(age);
                assertTrue(Math.hypot(next.y() - previous.y(), next.z() - previous.z()) <= 1);
                assertTrue(next.y() >= 0);
            }
        }
    }

    @Test
    void fourOrderedJumpseatsAreDistinctAndFaceInwardAcrossTheAisle() {
        var seen = new java.util.HashSet<String>();
        for (int i = 0; i < PelicanFlight.SEAT_COUNT; i++) {
            var s = PelicanFlight.seat(i);
            assertEquals(i, s.index());
            assertTrue(seen.add(s.x() + "," + s.z()), "Duplicate seat coordinates for seat " + i);
            // Left seats (-x) face inward (+X -> yaw -90); right seats (+x) face inward (-X -> yaw +90)
            if (s.x() < 0) assertEquals(-90.0F, s.facingYaw());
            else assertEquals(90.0F, s.facingYaw());
        }
        assertEquals(4, seen.size());
    }
}
