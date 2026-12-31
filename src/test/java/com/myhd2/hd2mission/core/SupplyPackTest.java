package com.myhd2.hd2mission.core;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static com.myhd2.hd2mission.core.SupplyPack.Outcome.*;

class SupplyPackTest {
    @Test void sixDrawsAreSingleUseAndOnlyResolveAfterTheAnimation() {
        var pack = new SupplyPack();
        assertEquals(6, pack.boxes());
        int[] calls = {0};
        for (int i = 0; i < 6; i++) {
            UUID ticket = pack.ticket();
            long start = 30L * i;
            assertTrue(pack.begin(ticket, start));
            for (int t = 0; t < 20; t++) {
                assertFalse(pack.begin(ticket, start+t));
                assertEquals(WAIT, pack.tick(start+t, true, () -> fail("early")));
                assertEquals(6-i, pack.boxes());
            }
            assertEquals(SUPPLIED, pack.tick(start+20, true, () -> { calls[0]++; return true; }));
            assertEquals(5-i, pack.boxes());
            assertEquals(-1, pack.elapsed(start+20));
            assertEquals(WAIT, pack.tick(start+20, true, () -> fail("twice")));
            assertFalse(pack.begin(ticket, start+25));
        }
        assertEquals(6, calls[0]);
        assertFalse(pack.begin(pack.ticket(), 1000));
    }

    @Test void rejectedOrInterruptedDrawDoesNotSpendStock() {
        var pack = new SupplyPack();
        assertFalse(pack.begin(UUID.randomUUID(), 0));
        assertTrue(pack.begin(pack.ticket(), 0));
        assertEquals(CANCELLED, pack.tick(10, false, () -> fail("interrupted")));
        assertFalse(pack.begin(pack.ticket(), 11));
        assertTrue(pack.begin(pack.ticket(), 14));
        assertEquals(FULL, pack.tick(34, true, () -> false));
        assertEquals(6, pack.boxes());
        var before = pack.ticket();
        assertTrue(pack.begin(before, 40));
        pack.cancel(41);
        assertEquals(WAIT, pack.tick(100, true, () -> fail("session changed")));
        assertFalse(pack.begin(before, 100));
        assertEquals(6, pack.boxes());
    }
}
