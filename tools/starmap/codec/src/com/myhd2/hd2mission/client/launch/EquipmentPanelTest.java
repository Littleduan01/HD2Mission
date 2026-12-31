package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.launch.Equipment;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class EquipmentPanelTest {
    @Test void placeholdersStayEmptyAndSelectionsSurviveBackAndRefresh() {
        var items=new ArrayList<Equipment.Choice>();
        items.add(new Equipment.Choice("p:side","副手",false));
        for (int i=0;i<30;i++) items.add(new Equipment.Choice("p:item"+i,"主手"+i,true));
        var panel=new EquipmentPanel(items);
        for (int slot : new int[]{0,1,2}) {
            panel.show();
            panel.click(54+slot%3*93,68+slot/3*79,0);
            panel.back();
            assertFalse(panel.open());
        }
        panel.show();
        panel.click(54+2*93,68+79,0); // grenade tile
        panel.click(162,44,0);         // second grenade option returns to the overview
        assertEquals("impact",panel.grenade());
        assertTrue(panel.open());
        assertTrue(panel.overview());
        panel.back();
        assertFalse(panel.open());
        panel.show();
        panel.click(54,147,0);
        panel.click(260,202,0);
        panel.turn(1);
        panel.click(162,92,0); // last option of page 3
        assertNull(panel.selected());
        panel.click(147,147,0);
        panel.click(28,44,0);
        var gear=new Equipment("p:item29","p:side");
        assertEquals(gear,panel.selected());
        panel.back();
        assertFalse(panel.open());
        panel.show();
        panel.click(54,147,0);
        panel.back();
        assertTrue(panel.open());
        assertEquals(gear,panel.selected());
        panel.refresh(List.of(items.getFirst()));
        assertNull(panel.selected());
    }

    @Test void refreshingAnOpenListNeverSelectsRetiredEntries() {
        var first=new Equipment.Choice("pack:first","主手",true);
        var second=new Equipment.Choice("pack:second","副手",false);
        var panel=new EquipmentPanel(List.of(first,second));
        panel.show();
        panel.click(54,147,0);
        panel.refresh(List.of(second));
        panel.click(28,44,0);
        assertFalse(panel.overview());
        panel.back();
        panel.click(147,147,0);
        panel.click(28,44,0);
        assertNull(panel.selected());
        assertEquals("请选择主手",panel.requirement());
    }
}
