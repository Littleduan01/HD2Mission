package com.myhd2.hd2mission.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Spectator A/D target selection (including single surviving teammate lock). */
class SpectateCycleTargetTest {
    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    @Test
    void emptyCandidateListYieldsNull() {
        assertNull(MissionLifeServer.pickCyclicTarget(List.of(), null, 1));
        assertNull(MissionLifeServer.pickCyclicTarget(List.of(), A, -1));
    }

    @Test
    void singleAliveTeammateAlwaysResolvesForEitherDirection() {
        List<UUID> one = List.of(A);
        assertEquals(A, MissionLifeServer.pickCyclicTarget(one, null, 1));
        assertEquals(A, MissionLifeServer.pickCyclicTarget(one, null, -1));
        assertEquals(A, MissionLifeServer.pickCyclicTarget(one, A, 1));
        assertEquals(A, MissionLifeServer.pickCyclicTarget(one, A, -1));
        // Even if currentId was stale (not in alive list), single teammate still resolves.
        assertEquals(A, MissionLifeServer.pickCyclicTarget(one, B, -1));
    }

    @Test
    void multipleTeammatesCycleAndWrap() {
        List<UUID> two = List.of(A, B);
        assertEquals(B, MissionLifeServer.pickCyclicTarget(two, A, 1));
        assertEquals(B, MissionLifeServer.pickCyclicTarget(two, A, -1));
        assertEquals(A, MissionLifeServer.pickCyclicTarget(two, B, 1));

        List<UUID> three = List.of(A, B, C);
        assertEquals(B, MissionLifeServer.pickCyclicTarget(three, A, 1));
        assertEquals(C, MissionLifeServer.pickCyclicTarget(three, A, -1));
        assertEquals(A, MissionLifeServer.pickCyclicTarget(three, C, 1));
    }
}
