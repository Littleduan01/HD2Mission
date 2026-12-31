package com.myhd2.hd2mission.server;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static com.myhd2.hd2mission.server.MainProgress.Power.Result.*;
import static com.myhd2.hd2mission.server.MainProgress.Recorder.State.*;
import static org.junit.jupiter.api.Assertions.*;

class MainExpansionTest {
    private static final UUID A=new UUID(6,1), B=new UUID(6,2);

    @Test void independentWellsAndBothKindsOfTripNeverEraseTheOtherStation() {
        for(long seed:new long[]{Long.MIN_VALUE,-5,-2,-1,0,1,2,3,Long.MAX_VALUE})for(boolean eastFirst:new boolean[]{true,false}) {
            var grid=new MainProgress.Power(seed);
            assertEquals(DENIED,grid.adjust(0,false));
            assertFalse(grid.breaker(false));
            if(eastFirst)assertTrue(grid.breaker(true));
            assertFalse(grid.valve(1));
            assertTrue(grid.valve(0));
            assertFalse(grid.valve(0));
            assertEquals(DENIED,grid.adjust(1,false));
            assertTrue(grid.valve(1));
            if(!eastFirst)assertTrue(grid.breaker(true));
            assertTrue(grid.online());
            assertFalse(grid.breaker(true));
            for(int side=0;side<2;side++){
                int target=side==0?grid.coldTarget:grid.powerTarget;
                assertEquals(DENIED,grid.adjust(side,true));
                for(int n=0;n<target;n++)assertEquals(CHANGED,grid.adjust(side,false));
                assertEquals(CHANGED,grid.adjust(side,true));
                assertEquals(CHANGED,grid.adjust(side,false));
                assertEquals(TRIPPED,grid.adjust(side,false));
                assertTrue(grid.online());
                assertEquals(0,grid.power+grid.cold);
            }
            for(int i=0;i<5;i++)assertEquals(CHANGED,grid.adjust(i<grid.coldTarget?0:1,false));
            assertEquals(BALANCED,grid.adjust(1,false));
            assertTrue(grid.complete);
            assertEquals(DENIED,grid.adjust(0,true));
        }
    }

    @Test void blackBoxTransferRecoveryAndLockedUploadHaveOneAuthoritativeOwner() {
        for(boolean solo:new boolean[]{true,false}){
            var recorder=new MainProgress.Recorder();
            assertFalse(recorder.place("C",B));
            assertFalse(recorder.pickup("B",B));
            assertTrue(recorder.pickup("A",A));
            assertFalse(recorder.pickup("A",B));
            assertFalse(recorder.handoff(B,A));
            assertFalse(recorder.handoff(A,A));
            assertFalse(recorder.place("C",A));
            assertFalse(recorder.recover(B));
            assertTrue(recorder.recover(A));
            assertEquals(WRECK,recorder.state);
            assertNull(recorder.holder);
            assertTrue(recorder.pickup("A",A));
            if(!solo) {
                assertTrue(recorder.handoff(A,B));
                assertFalse(recorder.recover(A));
                assertFalse(recorder.place("B",A));
            }
            assertTrue(recorder.place("B",solo?A:B));
            assertEquals(DECODING,recorder.state);
            assertNull(recorder.holder);
            for(int tick=1;tick<80;tick++) {
                assertFalse(recorder.advance(true));
                assertFalse(recorder.pickup("B",A));
            }
            assertTrue(recorder.advance(false));
            assertTrue(recorder.pickup("B",A));
            assertTrue(recorder.recover(A));
            assertEquals(DECODED,recorder.state);
            assertFalse(recorder.pickup("A",A));
            assertTrue(recorder.pickup("B",A));
            assertTrue(recorder.place("C",A));
            assertEquals(LATCHED,recorder.state);
            assertFalse(recorder.recover(A));
            assertFalse(recorder.handoff(A,B));
            assertFalse(recorder.pickup("B",B));
            for(int tick=0;tick<300;tick++)assertFalse(recorder.advance(false));
            assertTrue(recorder.advance(true));
            assertEquals(SENT,recorder.state);
            assertFalse(recorder.advance(true));
        }
    }

    @Test void allTwentyFourSealOrdersRerouteAndNoEmptyAreaCountsAsDefense() {
        int orders=0;
        for(int a=0;a<4;a++)for(int b=0;b<4;b++)for(int c=0;c<4;c++)for(int d=0;d<4;d++) {
            if(((1<<a)|(1<<b)|(1<<c)|(1<<d))!=15)continue;
            orders++;
            var tunnels=new MainProgress.Burrows();
            for(int exit:new int[]{a,b,c,d}) {
                assertFalse(tunnels.connect(true));
                assertFalse(tunnels.advance(true,true));
                assertTrue(tunnels.close(exit/2,exit%2));
                assertFalse(tunnels.close(exit/2,exit%2));
                for(int k=0;k<4;k++){
                    int next=tunnels.divert(k);
                    if(exit==d)assertEquals(4+(k&1),next);
                    else assertTrue(next<4 && tunnels.open(next/2,next%2));
                }
            }
            assertTrue(tunnels.clear());
            assertFalse(tunnels.connect(false));
            assertTrue(tunnels.connect(true));
            assertFalse(tunnels.connect(true));
            for(int t=0;t<74;t++)assertFalse(tunnels.advance(true,true));
            for(int t=0;t<200;t++)assertFalse(tunnels.advance(true,false));
            assertEquals(74,tunnels.stable);
            assertFalse(tunnels.advance(false,true));
            assertEquals(0,tunnels.stable);
            assertFalse(tunnels.connected);
            assertTrue(tunnels.connect(true));
            for(int t=1;t<200;t++)assertFalse(tunnels.advance(true,true));
            assertTrue(tunnels.advance(true,true));
            assertFalse(tunnels.advance(true,true));
        }
        assertEquals(24,orders);
    }
}
