package com.myhd2.hd2mission.grenade;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static com.myhd2.hd2mission.grenade.GrenadePouch.Result.*;
import static org.junit.jupiter.api.Assertions.*;

class GrenadeTest {
    @Test void singleAuthoritativeSpawnAndCooldown(){
        var events=new AtomicInteger();
        var p=new GrenadePouch(2,10);
        assertEquals(IGNORED,p.request(9,2,1,0,true,()->true));
        assertEquals(IGNORED,p.request(10,1,1,0,true,()->true));
        assertEquals(BLOCKED,p.request(10,2,1,0,false,()->true));
        assertEquals(BLOCKED,p.request(10,2,2,1,true,()->false));
        assertEquals(4,p.count());
        assertEquals(THROWN,p.request(10,2,3,2,true,()->events.incrementAndGet()>0));
        for(long i=4;i<100;i++)assertEquals(IGNORED,p.request(10,2,i,2,true,()->events.incrementAndGet()>0));
        assertEquals(1,events.get());
        assertEquals(3,p.count());
        assertEquals(COOLING,p.request(10,2,100,21,true,()->true));
        assertEquals(IGNORED,p.request(10,2,100,22,true,()->true));
        assertEquals(THROWN,p.request(10,2,101,22,true,()->true));
    }
    @Test void reconnectRetainsCountAndLifeRotationRestoresFour(){
        var p=new GrenadePouch(1,1);
        for(int i=0;i<4;i++)assertEquals(THROWN,p.request(1,1,i+1,20L*i,true,()->true));
        assertEquals(EMPTY,p.request(1,1,5,81,true,()->true));
        assertEquals(0,p.count());
        assertTrue(p.reconnect(2));
        assertFalse(p.reconnect(1));
        assertEquals(IGNORED,p.request(1,1,6,82,true,()->true));
        assertEquals(2,p.refill(2));
        assertEquals(THROWN,p.request(2,1,1,82,true,()->true));
        assertTrue(p.reconnect(3));
        assertEquals(COOLING,p.request(3,1,1,83,true,()->true));
        assertEquals(1,p.count());
        assertEquals(2,p.refill(2));assertEquals(1,p.refill(2));assertEquals(0,p.refill(2));
        assertEquals(0,p.refill(-1));
        var next=new GrenadePouch(2,3);
        assertEquals(4,next.count());
        assertEquals(IGNORED,next.request(3,1,8,90,true,()->true));
    }
    @Test void fragBouncesAndSettlesImpactRequiresContact(){
        var bounce=GrenadePhysics.resolve(1,-.5,-1,.7,-.2,-.9);
        assertTrue(bounce.wall() && bounce.floor());
        assertEquals(-.3,bounce.x(),1e-6);
        assertEquals(.15,bounce.y(),1e-6);
        assertEquals(.3,bounce.z(),1e-6);
        var rest=GrenadePhysics.resolve(1,-.09,.25,1,0,.25);
        assertEquals(0,rest.y());assertEquals(.8,rest.x(),1e-6);
        assertFalse(GrenadePhysics.resolve(1,-.25,0,1,-.25,0).touched());
        assertFalse(GrenadeType.FRAG.detonates(47,true));
        assertTrue(GrenadeType.FRAG.detonates(48,false));
        assertTrue(GrenadeType.IMPACT.detonates(1,true));
        assertFalse(GrenadeType.IMPACT.detonates(100,false));
        assertEquals(16,GrenadeType.FRAG.shards);
        assertEquals(0,GrenadeType.IMPACT.shards);
    }
}
