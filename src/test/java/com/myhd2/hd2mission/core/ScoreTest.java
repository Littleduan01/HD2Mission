package com.myhd2.hd2mission.core;

import static com.myhd2.hd2mission.core.ExtractionRun.Phase.*;
import static com.myhd2.hd2mission.core.Score.Cue.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import java.util.UUID;

class ScoreTest {
    @Test void invasionSignalSurvivesQuietWaveGapsAndEvacMusicUntilServerClearsIt() {
        var s = new Score();
        assertFalse(s.invasion());
        assertTrue(s.setInvasion(true));
        s.markBreach(1);
        for (int tick = 1; tick < 1420; tick++) {
            if (tick % 20 == 0) {
                s.markCalm();
                assertFalse(s.setInvasion(true));
            }
            if (tick == 400) s.update(UUID.randomUUID(), WAITING, false, 2400);
            if (tick >= 400) assertEquals(Score.Scene.EVAC, s.scene(true, false, tick));
            assertTrue(s.invasion());
        }
        assertTrue(s.setInvasion(false));
        assertFalse(s.invasion());
        assertFalse(s.setInvasion(false));
    }

    @Test void guardMusicFollowsAcceptedCuesOnly() {
        var p=new Score.Playback();
        var evac=Score.Scene.EVAC;
        assertFalse(p.holdMusic(evac));
        for (var end:new Score.Cue[]{EVAC_APPROACH,EVAC_ABORT,EVAC_TOUCHDOWN,BOARD_TICK,EVAC_DEPART}) {
            long visit=12L;
            var run=new Score.Playback();
            assertTrue(run.accept(visit,1,EVAC_ACK));
            assertTrue(run.accept(visit,2,NONE));
            assertTrue(run.accept(visit,3,STIM_READY));
            assertFalse(run.accept(visit,2,EVAC_ABORT));
            assertTrue(run.holdMusic(evac));
            assertFalse(run.holdMusic(Score.Scene.COMBAT));
            assertTrue(run.accept(visit,4,end));
            assertFalse(run.holdMusic(evac));
            assertTrue(run.accept(visit,5,EVAC_ACK));
            assertTrue(run.accept(visit+1,1,NONE));
            assertFalse(run.holdMusic(evac));
        }
    }
    @Test void sceneRestoredWithoutReplayingApproachOrBoardingClock() {
        Score score=new Score();
        UUID call=UUID.randomUUID();
        assertEquals(Score.Scene.SILENCE,score.scene(false,false));
        assertEquals(Score.Scene.FRONTIER,score.scene(true,false));
        assertEquals(EVAC_ACK,score.update(call,WAITING,false,500));
        assertEquals(Score.Scene.EVAC,score.scene(true,false));
        assertEquals(NONE,score.update(call,WAITING,false,240));
        assertEquals(EVAC_APPROACH,score.update(call,APPROACH,false,40));
        assertEquals(NONE,score.update(call,SUPPORTING,false,0));
        assertEquals(NONE,score.update(call,APPROACH,false,10));
        assertEquals(NONE,score.update(call,LANDING,false,30));
        assertEquals(EVAC_TOUCHDOWN,score.update(call,BOARDING,false,400));
        assertEquals(NONE,score.update(call,BOARDING,false,300));
        int ticks=0;
        for(int t=200;t>=0;--t) if (score.update(call,BOARDING,true,t)==BOARD_TICK) ticks++;
        assertEquals(10,ticks);
        assertEquals(EVAC_DEPART,score.update(call,DEPARTING,true,20));
        assertEquals(NONE,score.update(call,COMPLETE,true,0));
        assertEquals(Score.Scene.SILENCE,score.scene(true,true));
    }
    @Test void refusedHullOrDepartureIsAnAbortAndRetryGetsFreshCues() {
        var score=new Score();
        for (int i=0;i<2;i++) {
            UUID call=UUID.randomUUID();
            assertEquals(EVAC_ACK,score.update(call,WAITING,false,480));
            assertEquals(EVAC_APPROACH,score.update(call,APPROACH,false,40));
            if(i==1) assertEquals(EVAC_TOUCHDOWN,score.update(call,BOARDING,false,90));
            assertEquals(EVAC_ABORT,score.update(call,ABORTED,false,0));
            assertEquals(NONE,score.update(call,ABORTED,false,0));
            assertEquals(Score.Scene.FRONTIER,score.scene(true,false));
        }
    }
    @Test void rampIsDelayedOnlyForTheListenerWhoHeardTouchdown() {
        for (var interrupt:new Score.Cue[]{NONE,EVAC_ABORT,EVAC_DEPART,EVAC_ACK}) {
            var playback=new Score.Playback();
            assertTrue(playback.accept(12,45,EVAC_TOUCHDOWN));
            assertFalse(playback.accept(12,45,EVAC_TOUCHDOWN));
            assertFalse(playback.accept(11,99,EVAC_ABORT));
            assertTrue(playback.accept(12,46,interrupt));
            for(int i=0;i<8;i++) assertFalse(playback.rampReady());
            assertEquals(interrupt==NONE,playback.rampReady());
            assertFalse(playback.rampReady());
            assertTrue(playback.accept(12,47,EVAC_TOUCHDOWN));
            assertTrue(playback.accept(13,1,NONE));
            for(int i=0;i<20;i++) assertFalse(playback.rampReady());
        }
    }
}
