package com.myhd2.hd2mission.client.input;

import com.myhd2.hd2mission.starmap.BoardingCopy;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClientInputRouterTest {
    @Test
    void routeHandlersShortCircuitsInExactListOrder() {
        for (int firstTrue = -1; firstTrue < 8; firstTrue++) {
            final int stopAt = firstTrue;
            List<Integer> calls = new ArrayList<>();
            List<ClientInputRouter.KeyHandler> handlers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final int idx = i;
                handlers.add((key, scan, action) -> {
                    calls.add(idx);
                    assertEquals(65, key);
                    assertEquals(30, scan);
                    assertEquals(1, action);
                    return idx == stopAt;
                });
            }
            boolean handled = ClientInputRouter.routeHandlers(handlers, 65, 30, 1);
            if (firstTrue < 0) {
                assertFalse(handled);
                assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7), calls);
            } else {
                assertTrue(handled);
                List<Integer> expected = new ArrayList<>();
                for (int i = 0; i <= firstTrue; i++) expected.add(i);
                assertEquals(expected, calls);
            }
        }
    }

    @Test
    void movementLockFlagsPreserveExactFieldSemantics() {
        int evac = ClientInputRouter.evacPanelMovementLock(true);
        assertEquals(ClientInputRouter.WASD | ClientInputRouter.JUMP, evac);
        assertFalse(ClientInputRouter.locks(evac, ClientInputRouter.SHIFT), "EvacPanel must keep shiftKeyDown");
        assertEquals(0, ClientInputRouter.evacPanelMovementLock(false));

        int star = ClientInputRouter.starMapMovementLock(true, true);
        assertEquals(ClientInputRouter.WASD | ClientInputRouter.JUMP | ClientInputRouter.SHIFT, star);
        assertEquals(0, ClientInputRouter.starMapMovementLock(false, true));
        assertEquals(0, ClientInputRouter.starMapMovementLock(true, false));

        int launch = ClientInputRouter.launchMovementLock(true, true);
        assertEquals(ClientInputRouter.WASD | ClientInputRouter.JUMP | ClientInputRouter.SHIFT, launch);
        assertEquals(0, ClientInputRouter.launchMovementLock(false, true));

        int climb = ClientInputRouter.climbMovementLock(true);
        assertTrue(ClientInputRouter.locks(climb, ClientInputRouter.WASD));
        assertTrue(ClientInputRouter.locks(climb, ClientInputRouter.JUMP));
        assertTrue(ClientInputRouter.locks(climb, ClientInputRouter.SPRINT));
        assertFalse(ClientInputRouter.locks(climb, ClientInputRouter.SHIFT));

        int leg = ClientInputRouter.fieldSprintLock(true, false);
        assertEquals(ClientInputRouter.SPRINT, leg, "Broken leg / low HP must only block sprint");
        assertEquals(ClientInputRouter.SPRINT, ClientInputRouter.fieldSprintLock(false, true));
        assertEquals(0, ClientInputRouter.fieldSprintLock(false, false));
    }

    @Test
    void d5PromptTemplatesMatchOriginalLiteralsWithDefaultE() {
        assertEquals("[ E ]  军械库", ClientInputRouter.armoryPrompt("E"));
        assertEquals("[ F ]  军械库", ClientInputRouter.armoryPrompt("F"));

        assertEquals("[E]  切换全队统计", ClientInputRouter.interactBracket("E", "  切换全队统计"));
        assertEquals("[R]  切换全队统计", ClientInputRouter.interactBracket("R", "  切换全队统计"));

        assertEquals("E   星图终端", ClientInputRouter.promptWithLabel("E", "   星图终端"));
        assertEquals("R   星图终端", ClientInputRouter.promptWithLabel("R", "   星图终端"));

        assertEquals("E  短撤离 02:00", ClientInputRouter.evacShortPrompt("E"));
        assertEquals("Shift+E  长撤离 03:00", ClientInputRouter.evacLongPrompt("E"));
        assertEquals("Q  短撤离 02:00", ClientInputRouter.evacShortPrompt("Q"));
        assertEquals("Shift+Q  长撤离 03:00", ClientInputRouter.evacLongPrompt("Q"));

        assertEquals("E  转动阀门", ClientInputRouter.radarValvePrompt("E"));
        assertEquals("F  转动阀门", ClientInputRouter.radarValvePrompt("F"));
        assertEquals("A  ↶     ↷  D     E  松开", ClientInputRouter.radarReleasePrompt("E"));
        assertEquals("A  ↶     ↷  D     F  松开", ClientInputRouter.radarReleasePrompt("F"));

        String prevProp = System.getProperty("hd2mission.starmap.legacyBoardingCopy");
        boolean prevLegacy = BoardingCopy.legacy();
        try {
            System.setProperty("hd2mission.starmap.legacyBoardingCopy", "false");
            BoardingCopy.setLegacy(false);
            assertEquals("E   进入喷射舱   01", BoardingCopy.bayPrompt(0));
            assertEquals("E   进入喷射舱   01", BoardingCopy.bayPrompt(0, "E"));
            assertEquals("K   进入喷射舱   03", BoardingCopy.bayPrompt(2, "K"));
            System.setProperty("hd2mission.starmap.legacyBoardingCopy", "true");
            assertEquals("E   请进入空降舱   02", BoardingCopy.bayPrompt(1, "E"));
        } finally {
            if (prevProp != null) System.setProperty("hd2mission.starmap.legacyBoardingCopy", prevProp);
            else System.clearProperty("hd2mission.starmap.legacyBoardingCopy");
            BoardingCopy.setLegacy(prevLegacy);
        }
    }
}
