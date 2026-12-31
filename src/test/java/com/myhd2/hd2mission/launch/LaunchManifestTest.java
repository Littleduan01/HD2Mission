package com.myhd2.hd2mission.launch;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LaunchManifestTest {
    private final UUID mission=UUID.randomUUID(), player=UUID.randomUUID(), visit=UUID.randomUUID();

    @Test void allFourBaysAndGaps() {
        for(int b=0;b<4;b++) for (int i=-1;i<3;i++) {
            var slots=new ArrayList<>(LaunchManifest.BLANK);
            if(i>=0) slots.set(b,LaunchManifest.OPTIONS.get(i));
            var m=new LaunchManifest(mission,player,visit,"cinder","cinder_rift",b,slots);
            assertEquals(m,LaunchManifest.read(m.encode(),mission,player));
            assertNull(LaunchManifest.read(m.encode(),UUID.randomUUID(),player));
            assertNull(LaunchManifest.read(m.encode(),mission,UUID.randomUUID()));
            assertNull(LaunchManifest.read(m.encode()+"|bad",mission,player));
        }
    }

    @Test void supplyPackUsesOneOptionalSlotAndOnlyTheStratagemId() {
        String pack="hd2weapons:bp6_hive";
        var slots=List.of("hd2weapons:support_apw1",pack,"-","-");
        var m=new LaunchManifest(mission,player,visit,"cinder","cinder_rift",0,slots);
        assertEquals(m,LaunchManifest.read(m.encode(),mission,player));
        assertFalse(LaunchManifest.valid(slots,List.of("hd2weapons:support_apw1")));
        assertNull(LaunchManifest.read(m.encode().replace(pack,"hd2mission:supply_pack"),mission,player));
        assertNull(LaunchManifest.read(m.encode().replace(pack,"hd2weapons:supply_pack"),mission,player));
        assertNull(LaunchManifest.read(m.encode().replace("hd2weapons:support_apw1",pack),mission,player));
    }

    @Test void selectedDrop() {
        var v=new LaunchManifest(mission,player,visit,"cinder","cinder_rift",0,
                LaunchManifest.BLANK,new LaunchManifest.Drop(-256,255));
        assertEquals(v,LaunchManifest.read(v.encode(),mission,player));
        assertEquals(v,LaunchManifest.squad(v.encode(),mission,mission+"/"+player));
        assertNull(LaunchManifest.squad(v.encode(),mission,mission+"/"+visit));
        assertNull(LaunchManifest.squad(v.encode(),mission,visit+"/"+player));
        assertNull(LaunchManifest.squad(v.encode(),mission,null));
        assertNull(LaunchManifest.read(v.encode(),mission,visit));
        for(String bad:List.of("256","-257","+1","1.5","01","65535",""))
            assertNull(LaunchManifest.read(v.encode().replace("|255","|"+bad),mission,player));
    }

    @Test void onlyEnabledUniqueSelections() {
        var ids=LaunchManifest.OPTIONS;
        var slots=List.of(ids.get(0),ids.get(1),"-",ids.get(2));
        assertTrue(LaunchManifest.valid(slots,ids));
        assertFalse(LaunchManifest.valid(slots,ids.subList(0,2)));
        assertFalse(LaunchManifest.valid(List.of(ids.get(0),"-","-",ids.get(0)),ids));
        assertFalse(LaunchManifest.valid(List.of("hd2weapons:reinforce","-","-","-"),ids));
        assertFalse(LaunchManifest.valid(List.of("-","-","-"),ids));
        assertTrue(LaunchManifest.valid(LaunchManifest.BLANK,List.of()));
        assertThrows(IllegalArgumentException.class,()->new LaunchManifest(mission,player,visit,"cinder","cinder_rift",4,slots));
    }
}
