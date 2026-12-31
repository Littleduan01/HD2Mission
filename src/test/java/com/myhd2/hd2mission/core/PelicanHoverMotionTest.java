package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PelicanHoverMotionTest {
    @Test void holdStartsAndEndsAtTheUnmovedFlightAnchor() {
        var motion = new PelicanHoverMotion(871);
        assertEquals(PelicanHoverMotion.NEUTRAL, motion.sample(0));
        assertEquals(PelicanHoverMotion.NEUTRAL, motion.sample(PelicanFlight.HOVER_TICKS));
        assertTrue(distance(motion.sample(1), PelicanHoverMotion.NEUTRAL) < .01);
        assertTrue(distance(motion.sample(PelicanFlight.HOVER_TICKS - 1), PelicanHoverMotion.NEUTRAL) < .01);
    }

    @Test void separateApproachesAreReproducibleButDoNotShareAGustPath() {
        var first = new PelicanHoverMotion(17);
        var replay = new PelicanHoverMotion(17);
        var second = new PelicanHoverMotion(19);
        assertEquals(first.sample(25), replay.sample(25));
        assertNotEquals(first.sample(25), second.sample(25));
    }

    @Test void swayAndLiftCommandsAreBoundedDuringTheHold() {
        boolean turnedTheEngines = false;
        for (int seed = 0; seed < 24; seed++) {
            var motion = new PelicanHoverMotion(seed);
            var previous = PelicanHoverMotion.NEUTRAL;
            for (int tick = 1; tick <= PelicanFlight.HOVER_TICKS; tick++) {
                var now = motion.sample(tick);
                assertTrue(Math.abs(now.x()) <= 1.24 && Math.abs(now.z()) <= .73 && Math.abs(now.y()) <= .27);
                assertTrue(distance(previous, now) < .26);
                assertTrue(Math.abs(now.pitch() + now.enginePitch()) <= 7.00001);
                assertTrue(Math.abs(now.roll() + now.engineRoll()) <= 7.00001);
                assertTrue(now.pitch() * now.enginePitch() >= 0 && now.roll() * now.engineRoll() >= 0);
                turnedTheEngines |= Math.abs(now.enginePitch()) > .25 || Math.abs(now.engineRoll()) > .25;
                previous = now;
            }
        }
        assertTrue(turnedTheEngines);
    }

    private static double distance(PelicanHoverMotion.Sample a, PelicanHoverMotion.Sample b) {
        return Math.hypot(Math.hypot(a.x() - b.x(), a.y() - b.y()), a.z() - b.z());
    }
}
