package com.myhd2.hd2mission.escort;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.myhd2.hd2mission.escort.EscortArmor.Kind.*;
import static com.myhd2.hd2mission.escort.EscortArmor.Zone.*;
import static com.myhd2.hd2mission.escort.EscortRun.*;
import static org.junit.jupiter.api.Assertions.*;

class EscortRunTest {
    private static UUID id(int n) { return new UUID(19,n); }
    private static EscortRoute lane(int sign) {
        return new EscortRoute(List.of(new EscortRoute.Point(6,74,20),new EscortRoute.Point(6,74,10),
                new EscortRoute.Point(sign*12+6,74,0),new EscortRoute.Point(6,74,-10),
                new EscortRoute.Point(6,74,-20)),1,2,(x,z)->74);
    }

    private static EscortRun run() {
        EscortRun r=new EscortRun(id(1),lane(-1),lane(1));
        assertFalse(r.use("A",false));
        assertTrue(r.bind(id(2),0));
        assertFalse(r.bind(id(3),0));
        return r;
    }

    private static void advance(EscortRun r,Phase phase) {
        int steps=0;
        while(r.travelling()) {
            double before=r.distance();
            r.advance(true,Road.FREE);
            assertTrue(r.distance()>before && r.distance()-before<=MAX_STEP+1e-8);
            assertTrue(r.progress()>=0 && r.progress()<=99);
            assertTrue(++steps<5000);
        }
        assertEquals(phase,r.phase());
        assertEquals(Motion.PARKED,r.motion());
    }

    @Test void garageForkServiceAndRelayAreStrictAndSingleUse() {
        for(boolean right:new boolean[]{false,true}) {
            var r=run();
            assertFalse(r.use("D",right));
            assertFalse(r.use("C",right));
            assertTrue(r.use("A",right));
            assertFalse(r.use("A",!right));
            advance(r,Phase.FORK);
            assertFalse(r.use("C",right));
            assertTrue(r.use("A",right));
            assertFalse(r.use("A",!right),"a simultaneous second choice cannot switch lane");
            assertEquals(right?"C":"B",r.branch());
            assertFalse(r.use("D",right));
            advance(r,Phase.SERVICE);
            assertFalse(r.use(right?"B":"C",false));
            assertFalse(r.use("D",right));
            r.armor().apply(12,id(8),DIRECT,LEFT,5,50,50);
            assertTrue(r.use(r.branch(),false));
            assertEquals(EscortArmor.MAX_HP,r.armor().health());
            assertFalse(r.use(r.branch(),false));
            advance(r,Phase.RELAY);
            assertTrue(r.use("D",right));
            assertFalse(r.use("D",right));
            assertFalse(r.canSpawn(10000));
            assertFalse(r.linked(id(2)));
        }
    }

    @Test void brakeWhenAbandonedAndResumeWithoutCountingTeammates() {
        var r=run();
        assertTrue(r.use("A",false));
        for (int i=0;i<20;i++) r.advance(true,Road.FREE);
        double before=r.distance();
        for (int i=0;i<600;i++) r.advance(false,Road.FREE);
        assertEquals(Motion.WAITING,r.motion());
        assertEquals(before,r.distance());
        for (int i=0;i<150;i++) r.advance(true,Road.UNLOADED);
        assertEquals(before,r.distance());
        assertFalse(r.stuck());
        for (int i=1;i<OBSTRUCTION_TICKS;i++) r.advance(true,Road.BLOCKED);
        assertEquals(before,r.distance());
        assertFalse(r.stuck());
        r.advance(true,Road.FREE);
        assertTrue(r.distance()>before);
        for (int i=0;i<OBSTRUCTION_TICKS;i++) r.advance(true,Road.BLOCKED);
        assertTrue(r.stuck());
        assertTrue(r.lose(id(2),Loss.STUCK,1500));
        assertEquals(0,r.distance());
        assertFalse(r.bind(id(3),1579));
        assertTrue(r.bind(id(3),1580));
        assertFalse(r.lose(id(2),Loss.STUCK,1600));
        advance(r,Phase.FORK);
    }

    @Test void everyRecoveryInvalidatesTheOldInstanceAndRetainsOnlyReceiptedStops() {
        for(var why:Loss.values()) for(boolean right:new boolean[]{true,false}) {
            var r=run();
            assertTrue(r.use("A",false));
            advance(r,Phase.FORK);
            assertTrue(r.use("A",right));
            advance(r,Phase.SERVICE);
            assertTrue(r.lose(id(2),why,0));
            assertEquals(0,r.distance());
            assertFalse(r.use("D",false));
            assertTrue(r.bind(id(3),90));
            assertFalse(r.use("A",!right));
            assertEquals(right?"C":"B",r.branch());
            advance(r,Phase.SERVICE);
            assertTrue(r.use(r.branch(),false));
            advance(r,Phase.RELAY);
            assertTrue(r.lose(id(3),why,200));
            assertEquals(r.lane().service(),r.distance());
            assertTrue(r.bind(id(4),300));
            assertFalse(r.use("D",false));
            assertFalse(r.linked(id(3)));
            advance(r,Phase.RELAY);
            r.close();
            r.close();
            assertFalse(r.use("D",false));
            assertFalse(r.linked(id(4)));
            assertFalse(r.canSpawn(Long.MAX_VALUE));
        }
    }

    @Test void nativeArmorStopsOrPassesOnceAndBlastRemainsIndependent() {
        for(var z:EscortArmor.Zone.values()) {
            var a=new EscortArmor();
            var low=a.apply(10,id(3),DIRECT,z,z.armor-1,100,100);
            assertEquals(0,low.dealt());
            assertEquals(50,a.apply(10,id(4),DIRECT,z,z.armor,100,100).dealt());
            assertNull(a.apply(11,id(4),DIRECT,z,z.armor+1,100,100));
            var high=a.apply(11,id(4),BLAST,z,z.armor+1,200,200);
            assertEquals(200,high.dealt());
            assertTrue(high.broke());
            assertEquals(z.armor-1,a.armor(z));
            assertEquals(1<<z.ordinal(),a.brokenMask());
            assertNull(a.apply(11,id(4),BLAST,z,z.armor+1,200,200));
            assertNotNull(a.apply(11,id(5),BLAST,z,z.armor+1,100,100));
            assertEquals(550,a.health());
            assertNotNull(a.apply(12,id(6),FRAGMENT,z,z.armor+1,10000,10000));
            assertTrue(a.destroyed());
            assertNull(a.apply(13,id(7),DIRECT,z,10,100,100));
        }
    }

    @Test void rejectedHitsAndBrokenWheelSpeedAreLocalToOneHull() {
        var r=run();
        var a=r.armor();
        assertNull(a.apply(0,null,BLAST,REAR,10,1,1));
        assertNull(a.apply(0,id(8),DIRECT,FRONT,10,Float.NaN,10));
        assertNull(a.apply(0,id(8),DIRECT,FRONT,10,1,Float.POSITIVE_INFINITY));
        assertEquals(40,a.apply(0,id(8),DIRECT,FRONT,5,120,20).dealt());
        assertEquals(.5,a.apply(1,id(9),DIRECT,RIGHT,4,.5f,.5f).dealt());
        assertEquals(EscortArmor.MAX_HP,run().armor().health());
        assertTrue(a.apply(2,id(10),DIRECT,WHEELS,5,120,120).broke());
        assertTrue(r.use("A",false));
        for(int i=0;i<20;i++) r.advance(true,Road.FREE);
        assertEquals(MAX_STEP*.65,r.next()-r.distance(),1e-7);
    }

    @Test void sixZonesFollowHeadingAndPitch() {
        for(float yaw:new float[]{-180,-90,0,37,115}) {
            double s=Math.sin(Math.toRadians(yaw)),c=Math.cos(Math.toRadians(yaw));
            var p = new EscortRoute.Pose(0,0,0,yaw,0,0,0,0);
            assertEquals(FRONT,EscortArmor.zone(p,s*1.8,1,-c*1.8));
            assertEquals(REAR,EscortArmor.zone(p,-s*1.8,1,c*1.8));
            assertEquals(LEFT,EscortArmor.zone(p,-c*1.2,1,-s*1.2));
            assertEquals(RIGHT,EscortArmor.zone(p,c*1.2,1,s*1.2));
            assertEquals(WHEELS,EscortArmor.zone(p,c*.9+s*1.2,.6,s*.9-c*1.2));
            assertEquals(ROOF,EscortArmor.zone(p,0,2.5,0));
            var pitched = new EscortRoute.Pose(0,0,0,yaw,20,0,0,0);
            assertEquals(FRONT,EscortArmor.zone(pitched,s*1.46,1.77,-c*1.46));
        }
    }

    @Test void malformedOrMismatchedRoadsFailBeforeLaunch() {
        assertThrows(IllegalArgumentException.class,()->new EscortRoute(List.of(),0,1,(x,z)->74));
        var wrong=new EscortRoute(List.of(new EscortRoute.Point(6,74,20),new EscortRoute.Point(6,74,9),
                new EscortRoute.Point(16,74,0),new EscortRoute.Point(6,74,-20)),1,2,(x,z)->74);
        assertThrows(IllegalArgumentException.class,()->new EscortRun(id(1),lane(-1),wrong));
    }
}
