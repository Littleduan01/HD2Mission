package com.myhd2.hd2mission.client.launch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoadoutGeometryTest {
    @Test void everyColumnHasFiveDistinctHitTargetsAndTheSameReadyLineAcrossGuiScales(){
        int checked=0;
        for(int[] display:new int[][]{{320,240},{360,640},{375,812},{640,360},{800,600},{1280,720},
                {1366,768},{1672,940},{1920,1080},{2560,1080},{3840,2160},{5120,1440}}){
            for(int scale=1;scale<=6;scale++){
                int w=display[0]/scale,h=display[1]/scale;
                if(w<220 || h<150)continue;
                var l=new LoadoutGeometry(w,h);
                assertTrue(l.top>=24 && l.bottom+17<l.height-21);
                assertTrue(l.side>=18 && l.left(3)+l.card<=l.width);
                for(int col=0;col<4;col++){
                    assertTrue(l.portrait(col).h()>64);
                    assertTrue(l.header(col).bottom()<=l.portrait(col).y());
                    assertTrue(l.portrait(col).bottom()<=l.config(col).y());
                    assertTrue(l.config(col).bottom()<=l.mission(col,0).y()-13);
                    assertTrue(l.mission(col,3).right()<l.left(col)+l.card);
                    assertTrue(l.mission(col,3).bottom()<l.slot(col,3).y());
                    assertEquals(l.bar(0).y(),l.bar(col).y());
                    for(int slot=0;slot<=LoadoutGeometry.BOOSTER;slot++){
                        var b=l.slot(col,slot);
                        assertTrue(b.x()>=l.left(col) && b.right()<=l.left(col)+l.card);
                        if(slot>0)assertTrue(b.x()>l.slot(col,slot-1).right());
                        assertTrue(b.bottom()<l.bar(col).y());
                        int px=Math.round(b.cx()*l.scale),py=Math.round(b.cy()*l.scale);
                        assertEquals(slot,l.hot(col,l.cursor(px),l.cursor(py)));
                        for(int other=0;other<4;other++)if(other!=col)
                            assertEquals(-1,l.hot(other,l.cursor(px),l.cursor(py)));
                        assertEquals(-1,l.hot(col,b.right(),b.cy()));
                    }
                    assertEquals(LoadoutGeometry.GEAR,l.hot(col,l.config(col).cx(),l.config(col).cy()));
                    assertEquals(LoadoutGeometry.READY,l.hot(col,l.bar(col).cx(),l.bar(col).cy()));
                }
                checked++;
            }
        }
        assertTrue(checked>=40);
    }
}
