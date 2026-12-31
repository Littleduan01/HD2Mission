package com.myhd2.hd2mission.field;

import org.junit.jupiter.api.Test;
import static com.myhd2.hd2mission.field.WristMap.*;
import static org.junit.jupiter.api.Assertions.*;

class WristMapTest {
    @Test void fullSurveyRoundTripsEveryPlayableCell(){
        var lens=new Lens(0,0,384);
        for(int z=-256;z<256;z++)for(int x=-256;x<256;x++){
            var aim=lens.project(x+.5,z+.5);
            var drop=lens.pick(aim);
            assertNotNull(drop);
            assertEquals(x,drop.x());
            assertEquals(z,drop.z());
        }
        assertNull(lens.pick(new Point(1,1)));
        assertNull(lens.pick(new Point(Double.NaN,0)));
        assertNull(lens.pick(lens.project(256,0)));
        assertNull(lens.pick(lens.project(0,-256.1)));
    }
    @Test void circularMouseLimitAndZoomRetainSelectedPoint(){
        var cursor=new Cursor(-3.5,6.5);
        cursor.move(1.5,-.7);
        assertTrue(cursor.pointer.inside());
        assertEquals(.985,Math.hypot(cursor.pointer.x(),cursor.pointer.z()),1e-9);
        var before=cursor.lens.pick(cursor.pointer);
        cursor.zoom(1);
        assertEquals(before,cursor.lens.pick(cursor.pointer));
        cursor.follow(5,-3);
        var after=cursor.lens.pick(cursor.pointer);
        assertEquals(before.x()+5,after.x());
        assertEquals(before.z()-3,after.z());
        for(int i=0;i<12;i++)cursor.zoom(-1);
        // 2026-12-19: 最小缩放不再强制回中心；右键拖动（pan）在最小缩放也生效
        assertEquals(384,cursor.lens.radius());
        var panned=cursor.lens;
        cursor.pan(.25,0);
        assertEquals(Math.clamp(panned.x()-.25*384,-256,256),cursor.lens.x(),1e-9);
        assertEquals(panned.z(),cursor.lens.z(),1e-9);
        assertEquals(384,cursor.lens.radius());
        var afterPan=cursor.lens;
        cursor.follow(-123,33);
        assertEquals(afterPan,cursor.lens);
    }
    @Test void loadedColumnUpdatesAndNorthWestRelief(){
        var grid=new byte[32+512*512*2];
        var land=new Surface(grid);
        var empty=new Surface(null);
        int unseen=empty.pixel(1,1);
        assertNotEquals(unseen,land.pixel(1,1));
        empty.set(1,1,40,0x808080);
        assertEquals(0x808080,empty.pixel(1,1));
        empty.set(1,0,39,0);
        assertTrue(empty.pixel(1,1)>0x808080);
        empty.set(1,0,41,0);
        assertTrue(empty.pixel(1,1)<0x808080);
        empty.set(1,0,40,0);
        assertEquals(0x808080,empty.pixel(1,1));
        empty.set(256,0,100,0xffffff);
        assertEquals(0x0c151b,empty.pixel(256,0));
        assertEquals(unseen,new Surface(null).pixel(1,1));
    }
    @Test void circleStaysRightOfReticleWithRoomForPrompts(){
        for(int w:new int[]{320,426,640,854,1280,2560})
            for(int h:new int[]{240,360,480,720,1080,1440}){
                var f=Frame.fit(w,h);
                assertTrue(f.x()-f.r()>w/2+4);
                assertTrue(f.x()+f.r()<w);
                assertTrue(f.y()-f.r()>12);
                assertTrue(f.y()+f.r()+23<h);
            }
    }
}
