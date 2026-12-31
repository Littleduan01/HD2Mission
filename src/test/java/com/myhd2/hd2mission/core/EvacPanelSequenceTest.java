package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvacPanelSequenceTest {
    @Test void includesEveryOrderedCombinationOfFiveIndependentDirections() {
        for (int encoded = 0; encoded < EvacPanelSequence.POSSIBILITIES; encoded++) {
            var challenge = new EvacPanelSequence(encoded);
            int digits = encoded;
            for (int index = 0; index < 5; index++) {
                assertTrue(challenge.press(digits % 4));
                assertEquals(index + 1, challenge.progress());
                digits /= 4;
            }
            assertTrue(challenge.complete());
            assertFalse(challenge.press(0));
        }
    }

    @Test void wrongDirectionResetsProgressButKeepsAllFiveOriginalSlots() {
        // A five-up code is valid. A wrong press after two correct inputs replays the same code.
        var challenge = new EvacPanelSequence(0);
        assertTrue(challenge.press(0));
        assertTrue(challenge.press(0));
        assertFalse(challenge.press(3));
        assertEquals(0, challenge.progress());
        assertEquals(0, challenge.encoded());
        for (int i = 0; i < 5; i++) assertTrue(challenge.press(0));
        assertTrue(challenge.complete());
    }
}
