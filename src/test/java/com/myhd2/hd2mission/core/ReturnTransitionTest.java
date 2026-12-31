package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ReturnTransitionTest {
    @Test void neverExposesWorkerOrReconfigureBeforeDeckIsReady() {
        var t = new ReturnTransition();
        var id = UUID.randomUUID();
        assertEquals(0F, t.opacity(10, true, null, false));
        t.begin(id, 100);
        for (int i=100; i<8500; ++i) assertEquals(1F, t.opacity(i,true,null,false));
        assertEquals(1F,t.opacity(8500,true,id,false));
        assertEquals(1F,t.opacity(8600,true,id,true));
        assertEquals(.5F,t.opacity(8860,true,id,true));
        assertEquals(0F,t.opacity(9120,true,id,true));
        assertFalse(t.pending());
    }
    @Test void disconnectWrongMissionAndTimeoutAlwaysRestoreRealScreen() {
        var t = new ReturnTransition();
        var id = UUID.randomUUID();
        t.begin(id,10);
        assertEquals(0F,t.opacity(11,false,null,false));
        assertFalse(t.pending());
        t.begin(id,20);
        assertEquals(0F,t.opacity(21,true,UUID.randomUUID(),true));
        assertFalse(t.pending());
        t.begin(id,30);
        t.begin(id,1000);
        assertEquals(0F,t.opacity(20030,true,null,false));
        assertFalse(t.pending());
    }
}
