package com.myhd2.hd2mission.launch;

import com.myhd2.hd2mission.field.TacticalMap;
import com.myhd2.hd2mission.starmap.StarVisit;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Pure-JDK contract tests for multiplayer adaptation invariants. */
class SquadMultiplayerContractTest {
    private static final List<String> SLOTS = List.of(
            LaunchManifest.OPTIONS.get(0),
            LaunchManifest.OPTIONS.get(1),
            LaunchManifest.EMPTY,
            LaunchManifest.EMPTY);
    private static final Equipment GEAR = new Equipment("tacz:m4a1", "tacz:glock_17");

    @Test
    void selfCardIsAlwaysLeftmostWhilePreservingTrueRosterSlotOrder() {
        assertArrayEquals(new int[]{0}, SquadColors.displayOrder(1, 0));
        assertArrayEquals(new int[]{0, 1, 2, 3}, SquadColors.displayOrder(4, 0));
        assertArrayEquals(new int[]{1, 0, 2, 3}, SquadColors.displayOrder(4, 1));
        assertArrayEquals(new int[]{2, 0, 1, 3}, SquadColors.displayOrder(4, 2));
        assertArrayEquals(new int[]{3, 0, 1, 2}, SquadColors.displayOrder(4, 3));
        assertArrayEquals(new int[]{1, 0}, SquadColors.displayOrder(2, 1));
    }

    @Test
    void p1ThroughP4ColorsMatchBetweenDropZoneLoadoutAndFieldTacticalMap() {
        assertEquals(SquadColors.P1, TacticalMap.Tint.AMBER.rgb);
        assertEquals(SquadColors.P2, TacticalMap.Tint.CYAN.rgb);
        assertEquals(SquadColors.P3, TacticalMap.Tint.VIOLET.rgb);
        assertEquals(SquadColors.P4, TacticalMap.Tint.MINT.rgb);
        for (int slot = 1; slot <= 4; slot++) {
            assertEquals(SquadColors.ARGB[slot - 1], SquadColors.forSlot(slot));
        }
    }

    @Test
    void sharedDestroyerStarVisitAdmitsHostAndListedGuestsButRejectsOutsiders() {
        UUID host = UUID.randomUUID();
        UUID guest1 = UUID.randomUUID();
        UUID guest2 = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID visitId = UUID.randomUUID();
        String world = "hd2deck_r31_1";
        String pdc = "r31|" + host + "|" + visitId + "|1|" + world;
        String members = host + "," + guest1 + "," + guest2;

        StarVisit hostVisit = StarVisit.read(world, pdc, host, members);
        assertNotNull(hostVisit);
        assertTrue(hostVisit.isHost(host));
        assertFalse(hostVisit.isHost(guest1));

        StarVisit guestVisit = StarVisit.read(world, pdc, guest1, members);
        assertNotNull(guestVisit);
        assertEquals(host, guestVisit.owner());
        assertEquals(visitId, guestVisit.id());
        assertFalse(guestVisit.isHost(guest1));

        assertNull(StarVisit.read(world, pdc, outsider, members));
        assertNull(StarVisit.read(world, pdc, guest1, null));
    }

    @Test
    void sharedDestroyerLaunchManifestAcceptsSharedVisitAndStaggersDropsWellApart() {
        UUID sharedVisit = UUID.randomUUID();
        UUID missionToken = UUID.randomUUID();
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        List<LaunchManifest> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            seats.add(new LaunchManifest(
                    i == 0 ? missionToken : UUID.randomUUID(),
                    ids.get(i),
                    sharedVisit,
                    "cinder", "cinder_rift", i,
                    SLOTS, new LaunchManifest.Drop(20, -30), GEAR, "frag"));
        }

        String wire = DeckParty.bundle(seats);
        List<LaunchManifest.Drop> drops = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            LaunchManifest parsed = LaunchManifest.read(wire, missionToken, ids.get(i));
            assertNotNull(parsed, "Member " + i + " should parse with shared visit UUID");
            assertEquals(i, LaunchManifest.slotIndex(wire, ids.get(i)));
            drops.add(parsed.insertion(wire));
        }

        // Every pair of landing drops must be at least 9 blocks apart so players never land together!
        for (int i = 0; i < drops.size(); i++) {
            for (int j = i + 1; j < drops.size(); j++) {
                double dist = Math.hypot(drops.get(i).x() - drops.get(j).x(), drops.get(i).z() - drops.get(j).z());
                assertTrue(dist >= 9.0, "Drops " + i + " and " + j + " too close: " + dist);
            }
        }
    }

    @Test
    void anyOrderReadyAllowsHostReadyFirstAndGuestReadyLast() {
        UUID host = UUID.randomUUID();
        UUID guest = UUID.randomUUID();
        UUID sharedVisit = UUID.randomUUID();
        UUID hostTok = UUID.randomUUID();
        UUID guestTok = UUID.randomUUID();

        DeckParty party = new DeckParty();
        party.syncRoster(List.of(host, guest));
        party.board(host, hostTok);
        party.board(guest, guestTok);

        LaunchManifest hostRow = new LaunchManifest(hostTok, host, sharedVisit, "cinder", "cinder_rift",
                0, SLOTS, new LaunchManifest.Drop(0, 0), GEAR, "frag");
        LaunchManifest guestRow = new LaunchManifest(guestTok, guest, sharedVisit, "cinder", "cinder_rift",
                1, SLOTS, new LaunchManifest.Drop(0, 0), GEAR, "frag");

        // Host presses B FIRST
        assertTrue(party.submitAny(hostRow));
        assertTrue(party.assembleAny(host, List.of(host, guest)).isEmpty());

        // Host cancels B, re-presses B, then Guest presses B LAST -> launches with Host as index 0!
        party.unready(host);
        assertFalse(party.waiting(host));
        assertTrue(party.submitAny(hostRow));
        assertTrue(party.submitAny(guestRow));

        List<LaunchManifest> assembled = party.assembleAny(host, List.of(host, guest));
        assertEquals(2, assembled.size());
        assertEquals(host, assembled.get(0).owner());
        assertEquals(guest, assembled.get(1).owner());
    }
}
