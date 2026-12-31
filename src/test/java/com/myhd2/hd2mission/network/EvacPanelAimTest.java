package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.core.EvacPanelGeometry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class EvacPanelAimTest {
    @Test void theTwoBlockGateMeasuresTheCrosshairHitNotThePlayerFeet() {
        assertEquals(2, front(0, 0, 2));
        assertTrue(Double.isNaN(front(0, 0, 2.0001)));
        double distant = Math.hypot(.85, 1.85);
        assertTrue(Double.isNaN(EvacPanelGeometry.hitDistance(0, .85, 1.85, 0, -.85 / distant, -1.85 / distant)));
        double close = Math.hypot(.5, 1.7);
        assertEquals(close, EvacPanelGeometry.hitDistance(0, .5, 1.7, 0, -.5 / close, -1.7 / close), .00001);
    }

    @Test void qualifyingAimMustHitTheScreenOnItsFront() {
        assertTrue(Double.isNaN(front(.321, 0, .75)));
        assertTrue(Double.isNaN(front(0, .181, .75)));
        assertTrue(Double.isNaN(EvacPanelGeometry.hitDistance(0, 0, -.75, 0, 0, 1)));
        assertEquals(.9, front(.3, .17, .9));
    }

    @Test void proximityMeasuresTheFiniteScreenAndSeparatesPromptFromOperation() {
        assertEquals(25, EvacPanelGeometry.distanceToScreenSqr(0, 0, 5));
        assertTrue(EvacPanelGeometry.distanceToScreenSqr(0, 0, 5.001) > 25);
        assertEquals(4, EvacPanelGeometry.distanceToScreenSqr(.31, .17, 2));
        assertTrue(EvacPanelGeometry.distanceToScreenSqr(.34, .17, 2) > 4);
    }

    @Test void aimingAtTheVisibleKeyWorksWithoutIncreasingOperatingReach() {
        assertEquals(1.8, EvacPanelGeometry.interactionDistance(.48, .12, 1.9, 0, 0, -1), .0001);
        assertEquals(2, EvacPanelGeometry.interactionDistance(0, 0, 2, 0, 0, -1), .0001);
        assertTrue(Double.isNaN(EvacPanelGeometry.interactionDistance(.48, .12, 2.05, 0, 0, -1)));
        assertTrue(Double.isNaN(EvacPanelGeometry.interactionDistance(.62, .12, .8, 0, 0, -1)));
        assertTrue(Double.isNaN(EvacPanelGeometry.interactionDistance(.48, .12, -.8, 0, 0, 1)));
    }

    @Test void theSameBillboardIsHittableFromDifferentViewerDirections() {
        assertEquals(.9, EvacPanelGeometry.interactionDistance(1.38, .12, .1, -1, 0, 0), .0001);
        assertEquals(.98, EvacPanelGeometry.interactionDistance(-.5, .12, .1, 1, 0, 0), .0001);
        double distance = Math.hypot(.7, Math.hypot(.4, .8));
        assertEquals(distance, EvacPanelGeometry.interactionDistance(1.18, .52, .90,
                -.7 / distance, -.4 / distance, -.8 / distance), .0001);
    }

    @Test void billboardBoundsAreMeasuredInTheViewersRotatedRightAndUpAxes() {
        // From a diagonal front view, right is (0.8, 0, -0.6) and up remains world +Y.
        assertEquals(1.2, EvacPanelGeometry.interactionDistance(1.28, .22, 1.0, -.6, 0, -.8), .0001);
        assertTrue(Double.isNaN(
                EvacPanelGeometry.interactionDistance(1.288, .22, .994, -.6, 0, -.8)));
        assertTrue(Double.isNaN(
                EvacPanelGeometry.interactionDistance(1.28, .23, 1.0, -.6, 0, -.8)));
    }

    private static double front(double x, double y, double z) {
        return EvacPanelGeometry.hitDistance(x, y, z, 0, 0, -1);
    }
}
