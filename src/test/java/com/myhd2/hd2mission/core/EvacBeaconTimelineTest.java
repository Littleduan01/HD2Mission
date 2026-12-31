package com.myhd2.hd2mission.core;

import com.myhd2.hd2mission.core.EvacBeaconTimeline.Stage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class EvacBeaconTimelineTest {
    @Test
    void unloadedChunkDropCompletesInBackgroundWithoutRetroactiveImpactOrRedrop() {
        EvacBeaconTimeline timeline = new EvacBeaconTimeline();
        assertEquals(Stage.PENDING, timeline.stageAt(100));
        assertTrue(timeline.launch(100, 180.0D, 32.0D));
        assertEquals(30, timeline.transitTicks());

        // Transit while destination chunk is unloaded
        assertEquals(Stage.IN_TRANSIT, timeline.stageAt(100));
        assertEquals(Stage.IN_TRANSIT, timeline.stageAt(129));
        assertFalse(timeline.consumeTouchdownImpact(129, false));

        // Descent through unloaded chunk: touchdown tick passes with padLoaded=false
        assertEquals(Stage.DROPPING, timeline.stageAt(130));
        assertEquals(Stage.DROPPING, timeline.stageAt(162));
        assertFalse(timeline.consumeTouchdownImpact(162, false));

        // Deployment finishes while still unloaded
        assertEquals(Stage.DEPLOYING, timeline.stageAt(163));
        assertEquals(Stage.DEPLOYING, timeline.stageAt(209));
        assertEquals(Stage.DEPLOYED, timeline.stageAt(210));

        // Player arrives minutes later (tick 4000) and loads the extraction pad chunk
        long playerArrivalTick = 4_000L;
        assertEquals(Stage.DEPLOYED, timeline.stageAt(playerArrivalTick));
        assertEquals(EvacBeaconTimeline.DEPLOYED_MODEL, timeline.modelAt(playerArrivalTick));
        assertEquals(64.0D - EvacBeaconTimeline.EMBED_DEPTH, timeline.bodyYAt(64.0D, playerArrivalTick), 1e-9);
        assertFalse(timeline.consumeTouchdownImpact(playerArrivalTick, true),
                "Late chunk load must never deal retroactive landing impact damage");
        assertFalse(timeline.deployedJustNow(playerArrivalTick),
                "Late chunk load must not replay live door-opening SFX");
        assertTrue(timeline.consumeReadyAnnouncement(playerArrivalTick, true));
        // Subsequent chunk unload + reload keeps DEPLOYED without re-announcing or re-dropping
        assertFalse(timeline.consumeReadyAnnouncement(playerArrivalTick + 500, true));
        assertEquals(Stage.DEPLOYED, timeline.stageAt(playerArrivalTick + 500));
    }

    @Test
    void loadedChunkTouchdownAppliesImpactExactlyOnceAndMidFallMaterializationMatchesFrame() {
        EvacBeaconTimeline timeline = new EvacBeaconTimeline();
        assertTrue(timeline.launch(50, 60.0D, 24.0D));
        assertEquals(EvacBeaconTimeline.MIN_TRANSIT_TICKS, timeline.transitTicks());

        // Chunk loads mid-fall at fallAge = 16 (halfway down)
        long midFallTick = 50 + 20 + 16;
        assertEquals(Stage.DROPPING, timeline.stageAt(midFallTick));
        double expectedY = 70.0D + 24.0D - (24.0D + EvacBeaconTimeline.EMBED_DEPTH) * 0.25D;
        assertEquals(expectedY, timeline.bodyYAt(70.0D, midFallTick), 1e-9);
        assertEquals(EvacBeaconTimeline.FALL_FRAME_MODEL_BASE + 8, timeline.modelAt(midFallTick));
        assertFalse(timeline.consumeTouchdownImpact(midFallTick, true));

        // Exact touchdown while loaded triggers impact once
        long touchdownTick = 50 + 20 + EvacBeaconTimeline.FALL_TICKS;
        assertEquals(Stage.DROPPING, timeline.stageAt(touchdownTick));
        assertEquals(EvacBeaconTimeline.LANDED_MODEL, timeline.modelAt(touchdownTick));
        assertTrue(timeline.consumeTouchdownImpact(touchdownTick, true));
        assertFalse(timeline.consumeTouchdownImpact(touchdownTick, true));

        // Live deployment completion plays door-open SFX window
        long deployedTick = touchdownTick + EvacBeaconTimeline.DEPLOY_TICKS;
        assertEquals(Stage.DEPLOYED, timeline.stageAt(deployedTick));
        assertTrue(timeline.deployedJustNow(deployedTick));
    }

    @Test
    void retractionAnimatesWhenMaterializedAndCompletesImmediatelyWhenUnloaded() {
        EvacBeaconTimeline loaded = new EvacBeaconTimeline();
        assertTrue(loaded.launch(0, 120.0D, 32.0D));
        assertTrue(loaded.beginRetract(200, true));
        assertEquals(Stage.RETRACTING, loaded.stageAt(210));
        assertFalse(loaded.shouldFinishRetract(210, true));
        assertTrue(loaded.shouldFinishRetract(200 + EvacBeaconTimeline.TOTAL_RETRACT_TICKS, true));
        loaded.finishRetract();
        assertEquals(Stage.RETRACTED, loaded.stageAt(300));

        EvacBeaconTimeline unloaded = new EvacBeaconTimeline();
        assertTrue(unloaded.launch(0, 120.0D, 32.0D));
        assertFalse(unloaded.beginRetract(200, false));
        assertTrue(unloaded.retracted());
        assertEquals(Stage.RETRACTED, unloaded.stageAt(200));
    }
}
