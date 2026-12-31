package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.SectorView;
import com.myhd2.hd2mission.starmap.StarCatalog.Mission;
import com.myhd2.hd2mission.starmap.StarSession;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.myhd2.hd2mission.client.starmap.SectorChoice.*;
import static org.junit.jupiter.api.Assertions.*;

class SectorChoiceTest {
    private static final UUID ID = new UUID(1,19);
    private static final Mission PIN = new Mission("cinder_rift","灰烬岭","测试",9,0,"open","SECTOR");
    private static final String CHANGE = "开始新战区后，将无法返回灰烬岭（已完成 2/3）。已获得的奖励保留。";

    private static SectorView view(int mask, String warning, int required, long revision, int stage) {
        byte[] data = new byte[582];
        data[576] = 1;
        var slots = IntStream.range(0,3).mapToObj(i -> new SectorView.Slot(new UUID(19,i+1),"M01",180,
                stage==2?data:new byte[0])).toList();
        return new SectorView(PIN.title(),ID,revision,mask,List.of(9,12,15),
                stage==0 ? List.of() : slots,warning,"cinder",PIN.id(),false,10,0,required);
    }

    private static SectorChoice open(SectorView v) {
        var c = new SectorChoice(PIN,v,StarSession.NONE,-1);
        assertFalse(c.activate(0));
        c.globe.advance(SectorGlobe.IN_MS+1);
        return c;
    }

    @Test void completionMaskAndPersonalConsentAreSeparate() {
        int scenarios=0;
        for (int mask=0;mask<7;mask++) for (int required=-1;required<3;required++) {
            for (int slot=0;slot<3;slot++) {
                var c=open(view(mask,"",required,1,2));
                assertTrue(c.prepared());
                assertEquals(c.view().available(slot),c.activate(slot));
                assertEquals(((mask>>slot)&1)!=0,c.complete(slot));
                assertEquals(c.view().available(slot),c.disabled().isEmpty());
                assertFalse(c.warning());
                c.globe.back();
                assertFalse(c.activate(slot));
                scenarios++;
            }
        }
        assertEquals(84,scenarios);
    }

    @Test void dragAwayAndReturnCannotTurnIntoAClickOrSwitchTask() {
        var c=open(view(0,"",-1,1,2));
        c.press(2,100,100);
        c.move(106,99);
        assertEquals(NOTHING,c.release(2,100,100));
        c.press(0,100,100);
        assertEquals(NOTHING,c.release(0,103,100));
        c.press(1,100,100);
        assertEquals(NOTHING,c.release(2,100,100));
        c.press(2,100,100);
        assertEquals(2,c.release(2,101,101));
        c.hover(1);
        assertEquals(1,c.focus());
        c.hover(CHOOSE);
        assertEquals(NOTHING,c.focus());
        assertEquals(1,c.detail());
        c.cycle(1);
        assertEquals(2,c.detail());
        c.cycle(1);
        assertEquals(0,c.detail());
        c.cycle(-1);
        assertEquals(2,c.detail());
        assertTrue(c.activate(CHOOSE));
    }

    @Test void revealNeedsLayoutAndRepeatedEnterCannotAcceptASwitch() {
        var c=open(view(2,CHANGE,-1,1,0));
        assertFalse(c.loaded());
        assertFalse(c.activate(0));
        assertTrue(c.refresh(view(2,CHANGE,-1,1,1)));
        assertTrue(c.loaded());
        assertFalse(c.prepared());
        c.cycle(-1);
        assertEquals(2,c.detail());
        assertFalse(c.activate(CHOOSE));
        assertFalse(c.warning());
        assertTrue(c.refresh(view(2,CHANGE,-1,1,2)));
        assertTrue(c.prepared());
        assertFalse(c.activate(CHOOSE));
        assertTrue(c.warning());
        assertFalse(c.accept());
        assertFalse(c.activate(CHOOSE));
        c.hover(0);
        assertEquals(2,c.detail());
        assertFalse(c.activate(CANCEL));
        assertFalse(c.warning());
        assertFalse(c.activate(1));
        assertFalse(c.warning());
        assertFalse(c.activate(2));
        c.cycle(1);
        assertTrue(c.accept());
        assertTrue(c.activate(SWITCH));
    }

    @Test void staleSummaryCannotReuseThePrompt() {
        var c=open(view(3,CHANGE,-1,1,2));
        assertEquals(2,c.detail());
        assertFalse(c.activate(2));
        assertTrue(c.warning());
        assertFalse(c.refresh(null));
        assertFalse(c.refresh(view(3,CHANGE,-1,2,2)));
        assertFalse(c.refresh(view(3,"",-1,1,2)));
        assertFalse(c.refresh(view(3,CHANGE,2,1,2)));
        assertFalse(c.refresh(view(1,CHANGE,-1,1,2)));
        assertFalse(c.refresh(view(3,CHANGE,-1,1,0)));
        assertFalse(c.refresh(view(3,CHANGE,-1,1,1)));
        c.dismiss();
        assertFalse(c.activate(SWITCH));
        assertFalse(c.warning());
    }
}
