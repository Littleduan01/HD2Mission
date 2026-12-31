package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EvacBeamTest {
    @Test void closeRangeUsesTheExistingPhysicalBeam() {
        assertEquals(0, EvacBeam.opacity(0));
        assertEquals(0, EvacBeam.opacity(16));
        assertEquals(.5, EvacBeam.opacity(32));
        assertEquals(1, EvacBeam.opacity(48));
        assertEquals(1, EvacBeam.opacity(724));
    }

    @Test void fullMapBeamStaysInsideTheClipPlaneWithoutDriftingOrBecomingSubpixel() {
        for (double d : new double[]{48, 128, 300, Math.hypot(512, 512)}) {
            for (double y : new double[]{-250, -55, 0, 125}) {
                for (double far : new double[]{128, 256, 512, 2048}) {
                    double scale = EvacBeam.scale(d, y, far);
                    assertTrue(scale > 0 && scale <= 1);
                    for (double end : new double[]{y, y + EvacBeam.HEIGHT}) {
                        assertTrue(Math.hypot(d, end) * scale < far);
                        assertEquals(end / d, end * scale / (d * scale), 1e-9);
                    }
                    for (double focal : new double[]{250, 540, 1100}) {
                        double pixels = 2 * EvacBeam.halfWidth(d, focal) * scale * focal / (d * scale);
                        assertTrue(pixels >= 2.999);
                    }
                }
            }
        }
    }
}
