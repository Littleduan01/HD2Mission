package com.myhd2.hd2mission.server;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.myhd2.hd2mission.server.MainProgress.Gates.Decision.*;
import static com.myhd2.hd2mission.server.SurveyPath.Foot;

class MainFullTest {
    @Test void adjacentChunkWaitExpiresAndCannotBeInheritedByAnotherPilot(){
        UUID actor=new UUID(19,1),teammate=new UUID(19,2);
        var wake=SurveyPath.Wake.start(actor,100);
        for(long tick=100;tick<160;tick++) {
            assertEquals(SurveyPath.Wake.Result.WAIT,wake.poll(actor,true,false,tick));
            assertEquals(SurveyPath.Wake.Result.SPAWN,wake.poll(actor,true,true,tick));
            assertEquals(SurveyPath.Wake.Result.RELEASE,wake.poll(teammate,true,true,tick));
            assertEquals(SurveyPath.Wake.Result.RELEASE,wake.poll(null,false,false,tick));
            assertEquals(SurveyPath.Wake.Result.RELEASE,wake.poll(actor,false,true,tick));
        }
        assertEquals(SurveyPath.Wake.Result.TIMEOUT,wake.poll(actor,true,true,160));
        assertEquals(SurveyPath.Wake.Result.TIMEOUT,wake.poll(actor,true,false,161));
    }
    @Test void eachSurveyorMustWalkTheEntireLaneAndCanResumeAtTheLastEarnedCheckpoint(){
        for(int x:new int[]{-113,-104,99,112})for(int z:new int[]{100,107,118}) {
            var end=new Foot(4,78,-z);
            var lane=new SurveyPath(List.of(new Foot(x+4,78,z),new Foot(x+4,78,0),new Foot(4,78,0),end));
            assertTrue(lane.count()>70 && lane.count()<94);
            assertEquals(0,lane.percent());
            for(int i=0;i<20;i++)lane.observe(4.5,78,.5-z,true,true);
            assertTrue(lane.stuck());
            assertFalse(lane.done());
            assertEquals(0,lane.percent());
            lane.waitHere();
            assertFalse(lane.stuck());
            int steps=0;
            while(!lane.done()){
                var current=lane.current();
                var next=lane.next();
                int distance=Math.abs(current.x()-next.x())+Math.abs(current.z()-next.z());
                assertTrue(distance>0 && distance<=4);
                lane.observe(next.x()+.5,next.y(),next.z()+.5,true,false);
                assertFalse(lane.walking());
                assertEquals(current,lane.current());
                lane.observe(next.x()+.5,next.y()+2,next.z()+.5,true,true);
                lane.observe(next.x()+.5,next.y(),next.z()+.5,false,true);
                assertEquals(current,lane.current());
                lane.observe(next.x()+.5,next.y(),next.z()+.5,true,true);
                assertEquals(next,lane.current());
                if(++steps>lane.count())fail("unreachable lane");
            }
            assertEquals(lane.count()-1,steps);
            assertEquals(100,lane.percent());
            assertEquals(end,lane.current());
            assertFalse(lane.walking());
        }
        assertThrows(IllegalArgumentException.class,()->new SurveyPath(List.of(new Foot(1,1,1))));
        assertThrows(IllegalArgumentException.class,()->new SurveyPath(List.of(new Foot(0,1,1),
                new Foot(3,1,4),new Foot(7,1,4),new Foot(7,1,5))));
    }
    @Test void recoveryCanOnlyRevisitNearbyCheckpoints(){
        var route=new SurveyPath(List.of(new Foot(-100,76,100),new Foot(-100,76,0),
                new Foot(0,76,0),new Foot(0,76,-100)));
        assertEquals(0,route.fallbackCount());
        assertThrows(IllegalArgumentException.class,()->route.resume(-1));
        assertThrows(IllegalArgumentException.class,()->route.resume(1));
        for(int step=0;step<12;step++){
            var p=route.next();
            route.observe(p.x()+.5,p.y(),p.z()+.5,true,true);
        }
        var old=route.fallback(3);
        assertThrows(IllegalArgumentException.class,()->route.resume(4));
        route.resume(3);
        assertEquals(old,route.current());
        assertFalse(route.walking());
        assertFalse(route.stuck());
        assertFalse(route.done());
    }

    @Test void bothFlowsRejectReverseOrderAndUnavailableGateGeometry(){
        for(long seed:new long[]{Long.MIN_VALUE,-1,0,1,Long.MAX_VALUE}) {
            var g=new MainProgress.Gates(seed);
            int first=seed<0?2:1, last=3-first;
            assertEquals(DENIED,g.operate(first,false,true));
            assertEquals(DENIED,g.operate(3,false,true));
            assertEquals(READ,g.operate(0,false,false));
            assertEquals(first,g.next());
            assertEquals(LOCK,g.operate(last,false,true));
            assertTrue(g.locked(last));
            assertEquals(DENIED,g.operate(last,false,true));
            assertEquals(RESET,g.operate(last,true,false));
            assertFalse(g.opened(last));
            assertEquals(DENIED,g.operate(first,false,false));
            assertEquals(LIFT,g.operate(first,false,true));
            assertEquals(DENIED,g.operate(first,false,true));
            assertEquals(last,g.next());
            assertEquals(DENIED,g.operate(3,false,true));
            assertEquals(LIFT,g.operate(last,false,true));
            assertEquals(DENIED,g.operate(3,false,false));
            assertEquals(LIFT,g.operate(3,false,true));
            assertEquals(-1,g.next());
            assertEquals(DENIED,g.operate(3,false,true));
        }
    }

    @Test void calmWindowsCycleAndPreservePriorSamplesWithoutNeedingSimultaneousObservers(){
        for(int seed=-24;seed<=24;seed++){
            var weather=new MainProgress.Storm(seed,100);
            int first=weather.first;
            assertFalse(weather.valid(0,false,0,0));
            assertTrue(weather.valid(0,true,0,0));
            assertTrue(weather.valid(1,false,weather.wind*45-360+20,0));
            assertFalse(weather.valid(1,false,weather.wind*45+21,0));
            assertTrue(weather.valid(2,false,0,-45));
            assertFalse(weather.valid(2,false,0,-44));
            assertFalse(weather.begin(first,100,false));
            assertFalse(weather.begin((first+1)%3,100,true));
            assertTrue(weather.begin(first,100,true));
            assertFalse(weather.begin(first,101,true));
            assertEquals(-1,weather.advance(101,false));
            assertEquals(0,weather.ticks);
            assertFalse(weather.begin(first,301,true));
            assertEquals(699,weather.waitFor(first,301));
            for(int i=0;i<3;i++) {
                int station=(first+i)%3;
                long t=100+900L+i*1200L+200;
                assertTrue(weather.begin(station,t,true));
                for(int j=1;j<40;j++)assertEquals(-1,weather.advance(t+j,true));
                assertEquals(station,weather.advance(t+40,true));
                assertTrue(weather.done(station));
                assertFalse(weather.begin(station,t+900,true));
                assertEquals(i+1,Integer.bitCount(weather.readings));
            }
            assertEquals(7,weather.readings);
        }
    }

    @Test void mirrorsRememberTheirAnglesAfterUpstreamDetuningAndRealRayObstructions(){
        assertEquals(0,MainProgress.Optics.cardinal(0,1));
        assertEquals(2,MainProgress.Optics.cardinal(-1,0));
        assertEquals(4,MainProgress.Optics.cardinal(0,-1));
        assertEquals(6,MainProgress.Optics.cardinal(1,0));
        assertThrows(IllegalArgumentException.class,()->MainProgress.Optics.cardinal(1,1));
        for(long seed=-128;seed<128;seed++){
            var mirror=new MainProgress.Optics(seed,6,0);
            assertFalse(mirror.act(3,true,0));
            assertFalse(mirror.act(1,false,0));
            assertTrue(mirror.act(0,false,0));
            assertEquals(1,mirror.lit);
            for(int n=0;mirror.lit<2;n++){
                assertTrue(n<7);
                assertTrue(mirror.act(1,false,0));
            }
            for(int n=0;mirror.lit<3;n++){
                assertTrue(n<7);
                assertTrue(mirror.act(2,true,0));
            }
            assertEquals(4,mirror.visible);
            assertTrue(mirror.act(1,false,0));
            assertEquals(1,mirror.lit);
            assertEquals(0,mirror.heading[1]);
            assertFalse(mirror.act(3,true,0));
            assertTrue(mirror.act(1,true,0));
            assertEquals(3,mirror.lit);
            if(mirror.filter==mirror.color)assertTrue(mirror.act(3,false,0));
            assertFalse(mirror.act(3,true,0));
            while(mirror.filter!=mirror.color)assertTrue(mirror.act(3,false,0));
            for(int i=0;i<3;i++){
                assertFalse(mirror.act(3,true,1<<i));
                assertEquals(i,mirror.lit);
                assertEquals(4,mirror.visible);
                assertFalse(mirror.complete);
            }
            assertTrue(mirror.act(3,true,0));
            assertTrue(mirror.complete);
            assertFalse(mirror.act(3,true,0));
        }
    }

    @Test void archiveEitherStartExclusiveTransferAndPausedVault(){
        for(int start=0;start<2;start++){
            var data=new MainProgress.Archives();
            assertFalse(data.start(2));
            for(int station:new int[]{start,1-start,2}){
                assertTrue(data.start(station));
                assertFalse(data.start(1-start));
                int duration=station==2?240:160;
                assertEquals(duration,data.duration());
                for(int tick=0;tick<duration-1;tick++){
                    assertEquals(-1,data.advance(false));
                    assertEquals(tick,data.elapsed);
                    assertEquals(-1,data.advance(true));
                }
                assertEquals(station,data.advance(true));
                assertEquals(-1,data.advance(true));
                assertFalse(data.start(station));
            }
            assertEquals(start,data.first);
            assertEquals(3,data.finished);
            for(int station=0;station<3;station++)assertFalse(data.start(station));
        }
    }
}
