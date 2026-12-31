package com.myhd2.hd2mission.field;

import java.util.*;
import com.myhd2.hd2mission.launch.LaunchManifest.Drop;
import org.junit.jupiter.api.Test;
import static com.myhd2.hd2mission.field.TacticalMap.*;
import static org.junit.jupiter.api.Assertions.*;

class TacticalMapTest {
    @Test void fieldFitsAllScales(){
        for(int[] screen:new int[][]{{1280,720},{1920,1080},{2560,1080},{854,480},{640,360}}){
            for(int scale=1;scale<=5;scale++){
                int w=Math.max(320,screen[0]/scale),h=Math.max(240,screen[1]/scale);
                var l=FieldHud.Layout.fit(w,h);
                assertTrue(l.baseline()+28<l.height());
                assertTrue(l.left()+233<l.width()/2);
                assertTrue(l.baseline()-89>l.height()/2);
                assertTrue(l.width()-l.left()-192>l.width()/2);
            }
        }
    }
    @Test void enduranceRemainsCenteredAndFlashes(){
        class Meter implements FieldHud.Pen {
            int x,w,c,n;
            public void box(int x,int y,int w,int h,int color){this.x=x;this.w=w;c=color;n++;}
            public void text(String v,int x,int y,int limit,int color){}
            public int width(String s){return 0;}
            public void weaponIcon(int x,int y){}
            public void reinforcementIcon(int x,int y,boolean empty){}
        }
        var m=new Meter();
        var l=FieldHud.Layout.fit(960,540);
        FieldHud.endurance(m,l,100,false,false,0);
        assertEquals(0,m.n);
        FieldHud.endurance(m,l,50,true,false,0);
        assertEquals(480,m.x+m.w/2);
        assertEquals(148,m.w);
        assertEquals(0xffffffff,m.c);
        FieldHud.endurance(m,l,0,true,false,0);
        assertEquals(0xffff3232,m.c);
        FieldHud.endurance(m,l,0,true,false,450);
        assertEquals(0x4bff3232,m.c);
        FieldHud.endurance(m,l,50,false,true,450);
        assertEquals(0x4bffffff,m.c);
    }

    @Test void exhaustedPoolUsesServerClockAndRestoresImmediately(){
        assertEquals("01:30",FieldHud.countdown(0,rechargeSeconds(0,1800)));
        assertEquals("01:00",FieldHud.countdown(0,rechargeSeconds(0,1199)));
        assertEquals("00:59",FieldHud.countdown(0,rechargeSeconds(0,1180)));
        assertEquals("00:01",FieldHud.countdown(0,rechargeSeconds(0,1)));
        assertEquals("",FieldHud.countdown(0,rechargeSeconds(0,0)));
        assertEquals("",FieldHud.countdown(1,90));
        assertEquals(0,rechargeSeconds(1,1800));
        assertThrows(IllegalArgumentException.class,()->new View(1,20,List.of(),List.of()));
    }
    @Test void criticalUsesExactRatioNotRoundedPercent(){
        assertEquals(FieldHud.CRITICAL,FieldHud.healthColor(1.9999f,20));
        assertEquals(FieldHud.IVORY,FieldHud.healthColor(2f,20));
        assertEquals(FieldHud.IVORY,FieldHud.healthColor(2.0001f,20));
        assertEquals(FieldHud.CRITICAL,FieldHud.healthColor(9.95f,100));
        assertEquals(FieldHud.IVORY,FieldHud.healthColor(25,100));
    }
    @Test void serverKeepsLaunchOrderThroughReverseEntryAndReconnect(){
        var mission=UUID.randomUUID();
        List<com.myhd2.hd2mission.launch.LaunchManifest> seats=new ArrayList<>();
        for(int i=0;i<4;i++)seats.add(new com.myhd2.hd2mission.launch.LaunchManifest(
                mission,UUID.randomUUID(),UUID.randomUUID(),"cinder","cinder_rift",i,
                com.myhd2.hd2mission.launch.LaunchManifest.BLANK,new Drop(0,0),
                new com.myhd2.hd2mission.launch.Equipment("qa:main","qa:side")));
        String raw=com.myhd2.hd2mission.launch.DeckParty.bundle(seats);
        var owner=seats.getFirst().owner();
        var orders=new HashSet<List<Badge>>();
        for(int seed=0;seed<64;seed++){
            var attempt=new UUID(1,seed);
            var roster=new Roster(owner,mission,raw,attempt);
            var seen=new HashSet<Tint>();
            for(int i=3;i>=0;i--){
                var id=seats.get(i).owner();
                var b=roster.assign(id);
                assertEquals("P"+(i+1),b.tag());
                assertTrue(seen.add(b.tint()));
                assertSame(b,roster.assign(id));
            }
            orders.add(seats.stream().map(m->roster.assign(m.owner())).toList());
            assertNull(roster.assign(UUID.randomUUID()));
        }
        assertEquals(1,orders.size());
        var fixed=orders.iterator().next();
        assertEquals(Tint.AMBER,fixed.get(0).tint());
        assertEquals(Tint.CYAN,fixed.get(1).tint());
        assertEquals(Tint.VIOLET,fixed.get(2).tint());
        assertEquals(Tint.MINT,fixed.get(3).tint());
        var fallback=new Roster(owner,mission,null,mission);
        assertEquals(2,fallback.assign(UUID.randomUUID()).slot());
        assertEquals(1,fallback.assign(owner).slot());
        assertThrows(IllegalArgumentException.class,()->new Badge(5,Tint.MINT));
    }
    @Test void projectionUsesDropTableCellCentresAndExclusiveSouthEast(){
        for(int size:new int[]{72,140,192,312,512,720,1080})for(int zoom=0;zoom<=3;zoom++){
            for(int center:new int[]{-260,0,255}){
                var a=Window.around(23,7,size,zoom,center,-center);
                for(int i=0;i<size;i++){
                    var cell=a.pick(23+i+.5,7+i+.5);
                    assertNotNull(cell);
                    assertTrue(Math.abs(a.horizontal(cell.x()+.5)-23-i)<=1+size/(2*a.span()));
                    assertTrue(Math.abs(a.vertical(cell.z()+.5)-7-i)<=1+size/(2*a.span()));
                }
                assertNull(a.pick(Double.NaN,20));
                assertNull(a.pick(22,8));
                assertNull(a.pick(23+size,8));
                assertNull(a.pick(23,7+size));
            }
        }
    }
    @Test void anonymousAreasHaveIdenticalWireFieldsAndNoProgress(){
        var a=reveal(0,0,false,false,false,5,1,3,false);
        assertEquals(a,reveal(0,0,true,false,false,81,5,6,false));
        assertEquals(Kind.AREA,a.kind());
        assertEquals(Kind.NEST,reveal(0,0,false,true,false,0,1,3,false).kind());
        assertEquals(Kind.RADAR,reveal(0,0,true,false,true,7,1,4,false).kind());
        assertTrue(reveal(0,0,true,false,false,100,4,4,true).done());
    }
    @Test void isolatedPinsRejectReplaySpamWrongOwnerOldSessionAndInvalidCell(){
        var pins=new Pins();
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        var first=pins.session(a);var second=pins.session(b);
        assertFalse(pins.submit(a,second,1,0,0,0,false));
        assertTrue(pins.submit(a,first,1,0,-256,255,false));
        assertFalse(pins.submit(a,first,2,4,1,0,false));
        assertFalse(pins.submit(a,first,1,5,1,0,false));
        assertFalse(pins.submit(a,first,2,5,256,0,false));
        assertTrue(pins.submit(b,second,1,5,2,3,false));
        assertEquals(-256,pins.get(a).x());
        assertTrue(pins.submit(a,first,2,5,1,0,true));
        assertNull(pins.get(a));
        assertEquals(3,pins.get(b).z());
        pins.retain(Set.of(b));
        assertNotEquals(first,pins.session(a));
        assertFalse(pins.submit(a,first,3,20,0,0,false));
        for(int i=2;i<MEMBERS;i++)assertNotNull(pins.session(UUID.randomUUID()));
        assertNull(pins.session(UUID.randomUUID()));
    }
}
