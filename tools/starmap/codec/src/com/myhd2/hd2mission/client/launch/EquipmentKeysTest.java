package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.launch.Equipment;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.glfw.GLFW.*;

class EquipmentKeysTest {
    @Test void arrowsAndMouseUseTheSameSixPanelHitboxesAndRefreshClearsFocus(){
        var items=new ArrayList<Equipment.Choice>();
        for(int i=0;i<15;i++)items.add(new Equipment.Choice("kit:item"+i,"主手 "+i,true));
        items.add(new Equipment.Choice("kit:side","副手",false));
        var panel=new EquipmentPanel(items);
        panel.show();
        panel.key(GLFW_KEY_ENTER);
        assertFalse(panel.overview());
        panel.key(GLFW_KEY_PAGE_DOWN);
        panel.key(GLFW_KEY_RIGHT);
        panel.key(GLFW_KEY_RIGHT);
        panel.key(GLFW_KEY_ENTER);
        assertTrue(panel.overview());
        panel.key(GLFW_KEY_RIGHT);
        panel.key(GLFW_KEY_SPACE);
        panel.key(GLFW_KEY_ENTER);
        assertEquals(new Equipment("kit:item13","kit:side"),panel.selected());
        panel.mouseMoved();
        panel.click(240,144,0);
        panel.key(GLFW_KEY_RIGHT);
        panel.key(GLFW_KEY_RIGHT);
        panel.key(GLFW_KEY_ENTER);
        assertEquals("impact",panel.grenade());
        panel.key(GLFW_KEY_ESCAPE);
        assertFalse(panel.open());
        panel.show();
        panel.key(GLFW_KEY_ENTER);
        panel.key(GLFW_KEY_PAGE_DOWN);
        panel.refresh(List.of(items.getFirst(),items.getLast()));
        panel.key(GLFW_KEY_ENTER);
        assertEquals(new Equipment("kit:item0","kit:side"),panel.selected());
    }
}
