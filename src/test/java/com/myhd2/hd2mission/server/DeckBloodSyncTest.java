package com.myhd2.hd2mission.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression coverage for non-mission deck blood sync ( Phase 4: deckBloodTick behind mission-only return). */
class DeckBloodSyncTest {

    @Test
    void unloadedNeverAnnounces() {
        assertFalse(FieldMedic.shouldAnnounceDeckBlood(false, false, 3, -1, 10, 0));
        assertFalse(FieldMedic.shouldAnnounceDeckBlood(false, true, 0, 0, 500, 0));
    }

    @Test
    void firstLoadAnnouncesImmediately() {
        assertTrue(FieldMedic.shouldAnnounceDeckBlood(true, false, 3, -1, 4, 0));
        assertTrue(FieldMedic.shouldAnnounceDeckBlood(true, false, 0, -1, 4, 0));
    }

    @Test
    void unchangedValueWithinHeartbeatWindowStaysQuietAndChangesAnnounceAtOnce() {
        assertFalse(FieldMedic.shouldAnnounceDeckBlood(true, true, 3, 3, 50, 0));
        assertTrue(FieldMedic.shouldAnnounceDeckBlood(true, true, 2, 3, 50, 0));
        assertTrue(FieldMedic.shouldAnnounceDeckBlood(true, true, 0, 3, 51, 0));
    }

    @Test
    void fiveSecondHeartbeatRebroadcastsForLateJoinersAndCrossWorldTransfers() {
        assertFalse(FieldMedic.shouldAnnounceDeckBlood(true, true, 3, 3, 99, 0));
        assertTrue(FieldMedic.shouldAnnounceDeckBlood(true, true, 3, 3, 100, 0));
        assertTrue(FieldMedic.shouldAnnounceDeckBlood(true, true, 3, 3, 260, 150));
    }
}
