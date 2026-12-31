package com.myhd2.hd2mission.starmap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class OrbitStateTest {
    private static final OrbitNav.Config CFG = new OrbitNav.Config(50.0, 4000, 12000, 9000);
    private StarCatalog catalog;

    @BeforeEach void loadCatalog() throws IOException {
        try (var in = getClass().getResourceAsStream("/data/hd2mission/starmap/catalog.json")) {
            assertNotNull(in);
            catalog = StarCatalog.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test void defaultEarthAndPersistenceExcludeStaleBoardingPermission() {
        var earth = OrbitState.DEFAULT_EARTH;
        assertEquals("earth", earth.planetId());
        assertEquals(OrbitState.IDLE, earth.voyageKind());
        assertFalse(earth.inTransit(1000L));

        var arrived = earth.startVoyage(catalog, "cinder", "cinder_rift", 1L, 1000L, CFG);
        assertEquals(OrbitState.WARP, arrived.voyageKind());
        assertTrue(arrived.inTransit(5000L));
        var sel = new StarSession.Selection("cinder", "cinder_rift", 1, 10L);
        assertFalse(arrived.arrivedForSelection(sel, 5000L), "Must block boarding during FTL warp");
        assertTrue(arrived.arrivedForSelection(sel, 10_000L), "Must allow boarding at exact arrival");

        // Reconnect / slot recycle / restart strips live session permission while preserving planet & coords!
        var persisted = OrbitState.decode(arrived.reconcile(catalog, 10_500L).encode());
        assertNotNull(persisted);
        assertEquals("cinder", persisted.planetId());
        assertEquals(9.0, persisted.lat(), 1e-3);
        assertEquals(0.0, persisted.lon(), 1e-3);
        assertEquals(OrbitState.IDLE, persisted.voyageKind());
        assertFalse(persisted.arrivedForSelection(sel, 10_500L),
                "Persisted orbit must NEVER grant stale mission boarding permission!");

        // Even explicit withoutSessionPermission() clears boarding gate
        var stripped = arrived.withoutSessionPermission();
        assertFalse(stripped.arrivedForSelection(sel, 10_500L));
    }

    @Test void nearbySkipAndDistantCruiseBranches() {
        // Start parked directly at cinder_rift (lat=9, lon=0)
        var atRift = new OrbitState("cinder", 9.0, 0.0, 15.0, OrbitState.IDLE, StarSession.NONE,
                "cinder", 9.0, 0.0, 15.0, 0L, 0L, "cinder_rift", 1L);

        // Selecting cinder_rift again (0 km <= 50 km) -> NEARBY, immediate boarding!
        var nearby = atRift.startVoyage(catalog, "cinder", "cinder_rift", 2L, 2000L, CFG);
        assertEquals(OrbitState.NEARBY, nearby.voyageKind());
        assertFalse(nearby.inTransit(2000L));
        var selNear = new StarSession.Selection("cinder", "cinder_rift", 2, 20L);
        assertTrue(nearby.arrivedForSelection(selNear, 2000L));

        // Selecting cinder_shelf (~5350 km > 50 km) -> CRUISE (4..12s), blocked until endEpochMs!
        var cruise = atRift.startVoyage(catalog, "cinder", "cinder_shelf", 3L, 3000L, CFG);
        assertEquals(OrbitState.CRUISE, cruise.voyageKind());
        long dur = cruise.endEpochMs() - cruise.startEpochMs();
        assertTrue(dur >= 4000 && dur <= 12000, "cruise duration=" + dur);
        var selShelf = new StarSession.Selection("cinder", "cinder_shelf", 3, 30L);
        assertFalse(cruise.arrivedForSelection(selShelf, 3000L + dur / 2));
        assertTrue(cruise.arrivedForSelection(selShelf, 3000L + dur));
    }

    @Test void midVoyageDisconnectResumeAndCatalogRemovalFallback() {
        var atRift = new OrbitState("cinder", 9.0, 0.0, 0.0, OrbitState.IDLE, StarSession.NONE,
                "cinder", 9.0, 0.0, 0.0, 0L, 0L, "", 0L);
        var warp = atRift.startVoyage(catalog, "flare", "flare_ridge", 1L, 10_000L, CFG);
        String wire = warp.encode();

        // Reconnect 4s into 9s warp -> still in transit with exact epoch remaining
        var mid = OrbitState.decode(wire).reconcile(catalog, 14_000L);
        assertEquals(OrbitState.WARP, mid.voyageKind());
        assertTrue(mid.inTransit(14_000L));
        assertEquals(4.0 / 9.0, mid.progress(14_000L), 1e-6);

        // Reconnect 20s later (past endEpochMs) -> immediately settles at destination IDLE
        var settled = OrbitState.decode(wire).reconcile(catalog, 30_000L);
        assertEquals(OrbitState.IDLE, settled.voyageKind());
        assertEquals("flare", settled.planetId());
        assertEquals(-8.0, settled.lat(), 1e-4);
        assertEquals(0.0, settled.lon(), 1e-4);
        assertFalse(settled.inTransit(30_000L));

        // If a catalog reload removes "flare", reconcile falls back safely to Earth
        var reduced = new StarCatalog(2, catalog.planets().stream()
                .filter(p -> !"flare".equals(p.id())).toList());
        var fallback = settled.reconcile(reduced, 31_000L);
        assertEquals("earth", fallback.planetId());
    }

    @Test void squadMembersComputeIndependentPersonalVoyagesForSharedSelection() {
        var leaderStart = new OrbitState("cinder", 9.0, 0.0, 0.0, OrbitState.IDLE, StarSession.NONE,
                "cinder", 9.0, 0.0, 0.0, 0L, 0L, "", 0L);
        var followerStart = OrbitState.DEFAULT_EARTH;

        // Shared mission selection: cinder / cinder_shelf (revision 1)
        var sel = new StarSession.Selection("cinder", "cinder_shelf", 1, 100L);
        var leaderVoyage = leaderStart.startVoyage(catalog, sel.planetId(), sel.missionId(),
                sel.revision(), 50_000L, CFG);
        var followerVoyage = followerStart.startVoyage(catalog, sel.planetId(), sel.missionId(),
                sel.revision(), 50_000L, CFG);

        // Leader does same-planet cruise; follower does cross-planet FTL warp from Earth!
        assertEquals(OrbitState.CRUISE, leaderVoyage.voyageKind());
        assertEquals(OrbitState.WARP, followerVoyage.voyageKind());
        assertEquals("cinder", leaderVoyage.planetId());
        assertEquals("cinder", followerVoyage.planetId());
        assertEquals(leaderVoyage.lat(), followerVoyage.lat(), 1e-6);
        assertEquals(leaderVoyage.lon(), followerVoyage.lon(), 1e-6);

        // Follower still gated while warping even if leader arrived earlier!
        long leaderArrive = leaderVoyage.endEpochMs();
        assertTrue(leaderVoyage.arrivedForSelection(sel, leaderArrive));
        if (leaderArrive < followerVoyage.endEpochMs()) {
            assertFalse(followerVoyage.arrivedForSelection(sel, leaderArrive));
        }
        assertTrue(followerVoyage.arrivedForSelection(sel, followerVoyage.endEpochMs()));
    }

    @Test void decodeRejectsCorruptOrOversizedPayloads() {
        String zero = StarSession.NONE.toString();
        for (String bad : List.of("",
                "v2|earth|0|0|0|0|" + zero + "|earth|0|0|0|0|0",
                "v1|earth|999|0|0|0|" + zero + "|earth|0|0|0|0|0",
                "v1|BAD/PLANET|0|0|0|0|" + zero + "|earth|0|0|0|0|0",
                "v1|earth|0|0|0|9|" + zero + "|earth|0|0|0|0|0",
                "v1|earth|NaN|0|0|0|" + zero + "|earth|0|0|0|0|0",
                "v1|earth|0|0|0|2|not-a-uuid|earth|0|0|0|100|200")) {
            assertNull(OrbitState.decode(bad), "Should reject: " + bad);
        }
    }
}
