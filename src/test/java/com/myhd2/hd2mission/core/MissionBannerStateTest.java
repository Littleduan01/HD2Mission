package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MissionBannerStateTest {
    @Test
    void deathBannerFadesInHoldsAndDismissesEarlyOnReinforce() {
        var state = new MissionBannerState();
        assertNull(state.currentDeath(1000L));

        state.showDeath("吐酸泰坦", 1000L);
        var start = state.currentDeath(1000L);
        assertNotNull(start);
        assertEquals("吐酸泰坦", start.cause());
        assertEquals(0.0F, start.alpha(), 1e-4F);

        var mid = state.currentDeath(2500L);
        assertNotNull(mid);
        assertEquals(1.0F, mid.alpha(), 1e-4F);

        // Early dismiss trims remaining time to fade-out window
        state.fadeDeathEarly(2600L);
        assertNotNull(state.currentDeath(2800L));
        assertTrue(state.currentDeath(2800L).alpha() < 1.0F);
        assertNull(state.currentDeath(2600L + MissionBannerState.DEATH_FADE_OUT_MS));
    }

    @Test
    void objectiveBannersQueueFifoAndBoundSize() {
        var state = new MissionBannerState();
        long t0 = 10_000L;
        state.enqueueObjective("目标达成", "雷达站", 200, 50, t0);
        state.enqueueObjective("目标达成", "终结虫巢穴", 400, 100, t0 + 100L);
        assertEquals(1, state.queuedObjectives());

        var first = state.currentObjective(t0 + 1000L);
        assertNotNull(first);
        assertEquals("雷达站", first.subtitle());
        assertEquals(200, first.requisition());
        assertEquals(50, first.xp());

        // Advance past first banner duration -> second banner becomes active
        long t1 = t0 + MissionBannerState.OBJECTIVE_DURATION_MS + 10L;
        var second = state.currentObjective(t1);
        assertNotNull(second);
        assertEquals("终结虫巢穴", second.subtitle());
        assertEquals(400, second.requisition());
        assertEquals(100, second.xp());
        assertEquals(0, state.queuedObjectives());

        // Bounded queue cap prevents unbounded growth
        for (int i = 0; i < 20; i++) {
            state.enqueueObjective("目标达成", "obj-" + i, -5, -1, t1 + i);
        }
        assertEquals(MissionBannerState.MAX_OBJECTIVE_QUEUE, state.queuedObjectives());

        state.clearAll();
        assertNull(state.currentObjective(t1 + 50L));
        assertNull(state.currentDeath(t1 + 50L));
    }

    @Test
    void sanitizeStripsControlCharsAndCapsLength() {
        assertEquals("敌方火力", MissionBannerState.sanitize("   ", "敌方火力"));
        assertEquals("ab", MissionBannerState.sanitize("a\nb\u0000", "x"));
        String overlong = "X".repeat(120);
        assertEquals(MissionBannerState.MAX_TEXT_LENGTH, MissionBannerState.sanitize(overlong, "x").length());
    }
}
