package com.myhd2.hd2mission.core;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SupplyTest {
    @Test void simultaneousClaimsAndOldCallbacksDoNotTouchAnotherOrder() {
        var order=new SupplyOrder();
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        assertTrue(order.claim(a,10,80,60,true));
        assertFalse(order.claim(b,10,80,60,true));
        assertFalse(order.launch(b,12,20));
        assertFalse(order.finish(a,true));
        assertTrue(order.launch(a,30,120));
        assertFalse(order.launch(a,30,120));
        assertFalse(order.claim(b,100,80,60,true)); // pending outlasts the cooldown
        assertTrue(order.finish(a,true));
        assertTrue(order.claim(b,101,80,60,true));
        assertFalse(order.finish(a,false));
        assertEquals(181,order.deadline());
        assertTrue(order.expired(161));
        assertFalse(order.launch(b,161,120));
        assertTrue(order.finish(b,false));
        assertEquals(0,order.deadline());
    }

    @Test void invalidLandingReleasesReservationAndHonoursConfiguredRefund() {
        for(boolean refund:new boolean[]{true,false}) {
            var order=new SupplyOrder();
            var id=UUID.randomUUID();
            assertTrue(order.claim(id,20,80,30,refund));
            assertTrue(order.finish(id,false)); // caller left before release
            assertNull(order.request());
            assertEquals(refund?0:100,order.deadline());
            assertEquals(refund,order.claim(UUID.randomUUID(),50,80,30,refund));
        }
    }

    @Test void fullInventoryInvalidFacesAndReplayedLastBoxCannotConsumeStock() {
        var boxes=new SupplyBoxes();
        var updates=new AtomicInteger();
        assertFalse(boxes.take(1,()->false)); // nothing fits
        assertFalse(boxes.take(-1,()->fail()));
        assertFalse(boxes.take(4,()->fail()));
        assertEquals(15,boxes.mask());
        for(int i=0;i<3;i++) {
            int face=i;
            assertTrue(boxes.take(face,()->{
                assertFalse(boxes.take(face,()->fail())); // same-tick re-entry
                updates.incrementAndGet();
                return true;
            }));
            assertFalse(boxes.take(face,()->fail()));
        }
        assertEquals(8,boxes.mask());
        // Both arrivals are processed on the server thread. Only the first callback may run.
        for(int i=0;i<2;i++)assertEquals(i==0,boxes.take(3,()->{updates.incrementAndGet();return true;}));
        assertEquals(4,updates.get());
        assertEquals(0,boxes.mask());
        assertFalse(boxes.take(3,()->fail()));
    }

    @Test void raysHitTheFourCratesByFaceAndLevel() {
        // 0 = front lower, 1 = front upper, 2 = rear lower, 3 = rear upper (pod-local blocks)
        assertEquals(2,SupplyBoxes.hit(0,3.95,2,-0,0,-1));
        assertEquals(3,SupplyBoxes.hit(0,4.25,2,-0,0,-1));
        assertEquals(0,SupplyBoxes.hit(0,3.95,-2,-0,0,1));
        assertEquals(1,SupplyBoxes.hit(0,4.25,-2,-0,0,1));
        // side, too low, too high and non-finite rays hit nothing
        assertEquals(-1,SupplyBoxes.hit(-2,3.95,0,1,0,0));
        assertEquals(-1,SupplyBoxes.hit(0,1.0,2,0,0,-1));
        assertEquals(-1,SupplyBoxes.hit(0,6.0,2,0,0,-1));
        assertEquals(-1,SupplyBoxes.hit(Double.NaN,3.95,2,0,0,-1));
        // an eye-height ray angled down at the rear lower crate from the south side resolves it
        double rise=3.95-1.62, reach=2.5, len=Math.hypot(rise,reach);
        assertEquals(2,SupplyBoxes.hit(0,1.62,2.5,0,rise/len,-reach/len));
    }

    @Test void shellLandsOpensAndCleansExactlyOnceOrRefundsOnFailure() {
        for(int test=0;test<3;test++){
            final int mode=test;
            var order=new SupplyOrder();
            var id=UUID.randomUUID();
            order.claim(id,0,1600,60,true);
            order.launch(id,30,600);
            var ctx=new HellpodContext(id,UUID.randomUUID(),"minecraft:mission_1",
                    new LandingPoint(1,64,2),30,30,new HellpodPayloadDescriptor("hd2mission:squad_supply",id,Map.of()));
            var deployed=new AtomicInteger();var cleaned=new AtomicInteger();
            var payload=new HellpodPayload() {
                public boolean validateBeforeLaunch(HellpodContext context){return mode!=1;}
                public boolean deploy(HellpodContext context){
                    deployed.incrementAndGet();
                    return mode==0 && order.finish(id,true);
                }
                public void abort(HellpodContext context){order.finish(id,false);}
                public void cleanup(HellpodContext context){cleaned.incrementAndGet();}
            };
            var shell=new HellpodLifecycle(payload,ctx,630);
            assertEquals(mode!=1,shell.validate(30));
            assertEquals(mode!=1,shell.spawned(30));
            for(int t=31;t<1400;t++){
                shell.tick(t,t>=60);
                if(mode==0 && t==60)assertEquals(PodState.IMPACT,shell.state());
                if(mode==0 && t==66)assertEquals(PodState.OPENING,shell.state());
                if(mode==0 && t==86)assertEquals(PodState.DEPLOYED,shell.state());
            }
            shell.abort(1400);
            assertNull(order.request());
            assertEquals(mode==1?0:1,deployed.get());
            assertEquals(1,cleaned.get());
            assertEquals(mode==0?1600:0,order.deadline());
        }
    }
}
