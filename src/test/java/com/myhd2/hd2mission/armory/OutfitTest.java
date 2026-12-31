package com.myhd2.hd2mission.armory;

import com.myhd2.hd2mission.launch.Equipment;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OutfitTest {
    @Test void separateHelmetBodyCapeAndGear() {
        var names=new HashSet<String>();
        for(String h:List.of("basic","scout")) for(String a:List.of("basic","scout"))
            for(String c:List.of("gold","green","none")) {
                var o=new Outfit(h,a,c,"test:primary","test:secondary");
                assertEquals(o,Outfit.read(o.encode()));
                assertEquals(a.equals("scout"),o.scout());
                names.add(o.model());
                assertTrue(o.available(List.of(new Equipment.Choice(o.primary(),"P",true),
                        new Equipment.Choice(o.secondary(),"S",false))));
                assertFalse(o.available(List.of(new Equipment.Choice(o.primary(),"P",false),
                        new Equipment.Choice(o.secondary(),"S",true))));
            }
        assertEquals(4,names.size());
        assertEquals(Outfit.DEFAULT,Outfit.read("v1|basic|basic|gold|-|-"));
        assertEquals("frag",Outfit.read("v1|basic|basic|gold|-|-").grenade());
        assertEquals("impact",Outfit.read("v2|basic|basic|gold|-|-|impact").grenade());
        assertEquals("v2|basic|basic|gold|-|-|impact",Outfit.read("v2|basic|basic|gold|-|-|impact").encode());
        for(String raw: List.of("v1|basic|other|gold|-|-","v1|basic|basic|gold|-|-|evil",
                "v1|basic|basic|gold|x:y|x:y","v1|../|basic|gold|-|-","v1|basic|basic|speed|-|-",
                "v2|basic|basic|gold|-|-|smoke","v2|basic|basic|gold|-|-","v3|basic|basic|gold|-|-|frag"))
            assertNull(Outfit.read(raw));
    }
    @Test void reserveHasHysteresisAndTwentyPercentFasterRecovery() {
        var standard=new Endurance();var scout=new Endurance();
        for(int i=0;i<105;i++){standard.step(true,false);scout.step(true,true);}
        assertTrue(standard.tired());assertTrue(scout.tired());
        for(int i=0;i<10;i++){standard.step(false,false);scout.step(false,true);}
        assertEquals(20,standard.percent());assertEquals(24,scout.percent());
        scout.step(false,true);assertFalse(scout.tired());assertTrue(standard.tired());
        for(int i=0;i<70;i++)scout.step(false,true);
        assertEquals(100,scout.percent());
    }
}
