package com.myhd2.hd2mission.starmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static com.myhd2.hd2mission.starmap.StarSession.*;
import static org.junit.jupiter.api.Assertions.*;

final class StarSessionTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID visit = UUID.randomUUID();
    private final String world = "hd2deck_r31_1";
    private final String pdc = "r31|" + owner + "|" + visit + "|1|" + world;
    private String source;
    private StarCatalog catalog;
    private StarSession session;

    @BeforeEach void start() throws IOException {
        try (var input = getClass().getResourceAsStream("/starmap/legacy-v1.json")) {
            assertNotNull(input);
            source = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        catalog = StarCatalog.parse(source);
        session = new StarSession(StarVisit.read(world, pdc, owner), catalog);
    }

    private Request request(int action, UUID operation, String planet, String mission) {
        return new Request(action, visit, operation, catalog.version(), planet, mission, UUID.randomUUID());
    }

    private UUID open(long now) {
        Reply reply = session.handle(request(OPEN, NONE, "", ""), now, true);
        assertEquals(OPENED, reply.kind());
        assertNotEquals(NONE, reply.sessionId());
        return reply.sessionId();
    }

    @Test void legacyCatalogIsExplicitAboutTheSharedTemplate() {
        assertEquals(6, catalog.planets().size());
        assertEquals(0.28, catalog.planet("earth").radius());
        assertEquals(2, catalog.planets().stream().filter(p -> p.status().equals("open")).count());
        for (String id : List.of("cinder", "flare")) {
            var planet = catalog.planet(id);
            assertEquals(List.of(0., 60., 170.), planet.missions().stream().map(StarCatalog.Mission::lon).toList());
            for (var mission : planet.missions()) {
                assertEquals("TEST", mission.content());
                assertTrue(mission.summary().contains("共用玄武岩任务模板"));
                assertTrue(catalog.selectable(id, mission.id()));
            }
        }
    }

    private void invalid(Consumer<JsonObject> mutation) {
        var root = JsonParser.parseString(source).getAsJsonObject();
        mutation.accept(root);
        assertThrows(RuntimeException.class, () -> StarCatalog.parse(root.toString()));
    }

    @Test void rejectMalformedOrDanglingCatalogEntries() {
        invalid(root -> root.addProperty("version", 1.5));
        invalid(root -> root.getAsJsonArray("planets").add(root.getAsJsonArray("planets").get(1).deepCopy()));
        invalid(root -> root.getAsJsonArray("planets").get(1).getAsJsonObject().addProperty("appearance", "missing"));
        invalid(root -> root.getAsJsonArray("planets").get(1).getAsJsonObject().remove("x"));
        invalid(root -> root.getAsJsonArray("planets").get(1).getAsJsonObject().addProperty("radius", -1));
        invalid(root -> root.getAsJsonArray("planets").get(1).getAsJsonObject().addProperty("y", .99));
        invalid(root -> root.getAsJsonArray("planets").get(1).getAsJsonObject().addProperty("id", "bad/path"));
        for (var bad : List.of("id", "status", "content", "lat", "lon")) {
            invalid(root -> {
                var mission = root.getAsJsonArray("planets").get(1).getAsJsonObject()
                        .getAsJsonArray("missions").get(0).getAsJsonObject();
                switch (bad) {
                    case "id" -> mission.addProperty(bad, "flare_ridge");
                    case "status", "content" -> mission.addProperty(bad, "unknown");
                    default -> mission.addProperty(bad, 181);
                }
            });
        }
        assertThrows(IllegalArgumentException.class, () -> StarCatalog.parse(" ".repeat(StarCatalog.MAX_BYTES + 1)));
        assertThrows(IllegalArgumentException.class,
                () -> new StarCatalog.Mission("x", "x", "x", Double.NaN, 1, "open", "TEST"));
        assertThrows(IllegalArgumentException.class,
                () -> new StarCatalog.Planet("x", "x", "gas", 0, Double.POSITIVE_INFINITY,
                        .1, "locked", "不可用", List.of()));
    }

    @Test void invalidPdcOtherPlayersAndArrivalHaveNoAccess() {
        assertNull(StarVisit.read(world, null, owner));
        assertNull(StarVisit.read(world, pdc, UUID.randomUUID()));
        assertNull(StarVisit.read("hd2deck_r31_2", pdc, owner));
        assertNull(StarVisit.read("world", pdc.replace(world, "world"), owner));
        for (var bad : List.of("r31|", pdc + "|extra", pdc.replace("r31|", "r32|"),
                pdc.replace("|1|", "|yes|"), pdc.replace(visit.toString(), NONE.toString()),
                pdc.replace(visit.toString(), "1-2-3-4-5"), pdc + "x".repeat(128))) {
            assertNull(StarVisit.read(world, bad, owner));
        }
        var locked = StarVisit.read(world, pdc.replace("|1|", "|0|"), owner);
        assertNotNull(locked);
        assertFalse(locked.unlocked());
        assertThrows(IllegalArgumentException.class, () -> new StarSession(locked, catalog));
    }

    @Test void oneOpenCannotReacquireAfterClosingOrInterruptNewerOperation() {
        Request first = request(OPEN, NONE, "", "");
        assertEquals(REJECTED, session.handle(first, 0, false).kind());
        assertFalse(session.operating());
        Reply opened = session.handle(first, 1, true);
        assertEquals(OPENED, opened.kind());
        assertNull(session.handle(first, 2, true));
        Request close = request(CLOSE, opened.sessionId(), "", "");
        assertEquals(CLOSED, session.handle(close, 3, false).kind());
        assertNull(session.handle(first, 4, true));
        UUID next = open(5);
        assertNotEquals(opened.sessionId(), next);
        assertNull(session.handle(close, 6, false));
        assertEquals(next, session.handle(request(SYNC, NONE, "", ""), 7, false).sessionId());
    }

    @Test void confirmOnceAndRecoverReceiptAfterNetworkLoss() {
        UUID handle = open(10);
        Request choose = request(CONFIRM, handle, "cinder", "cinder_rift");
        Reply ok = session.handle(choose, 14, true);
        assertEquals(ACCEPTED, ok.kind());
        assertEquals(choose.requestId(), ok.requestId());
        assertTrue(session.logTransition(ok, 14));
        assertFalse(session.operating());
        for (int i = 0; i < 40; i++) {
            Reply replay = session.handle(choose, 20 + i, false);
            assertEquals(ok, replay);
            assertFalse(session.logTransition(replay, 20 + i));
        }
        assertNull(session.handle(request(CLOSE, handle, "", ""), 70, false));
        assertEquals(REJECTED, session.handle(request(CONFIRM, handle, "flare", "flare_ridge"), 71, true).kind());
        var sync = session.handle(request(SYNC, NONE, "", ""), 72, false);
        assertEquals(SNAPSHOT, sync.kind());
        assertEquals(NONE, sync.sessionId());
        assertEquals(new Selection("cinder", "cinder_rift", 1, 14), session.selection());
    }

    @Test void invalidConfirmAndCancelledChangesPreserveThePreviousSelection() {
        UUID handle = open(0);
        var old = request(CONFIRM, handle, "flare", "flare_ridge");
        session.handle(old, 3, true);
        var saved = session.selection();
        UUID next = open(7);
        assertEquals(REJECTED, session.handle(old, 10, true).kind());
        for (String id : List.of("earth", "flare", "dune", "storm", "not_a_planet")) {
            assertEquals(REJECTED, session.handle(request(CONFIRM, next, id, "cinder_rift"), 11, true).kind());
        }
        assertEquals(REJECTED, session.handle(request(CONFIRM, next, "cinder", "cinder_rift"), 12, false).kind());
        assertEquals(REJECTED, session.handle(new Request(CONFIRM, visit, next, 99,
                "cinder", "cinder_rift", UUID.randomUUID()), 13, true).kind());
        assertTrue(session.operating());
        session.handle(request(CLOSE, next, "", ""), 14, true);
        assertEquals(saved, session.selection());
        var current = open(15);
        assertEquals(ACCEPTED, session.handle(request(CONFIRM, current, "cinder", "cinder_rift"), 16, true).kind());
        assertEquals(new Selection("cinder", "cinder_rift", 2, 16), session.selection());
    }

    @Test void confirmedStateIsPrivateAcrossIdenticalCoordinatesAndReusedWorldNames() {
        UUID first = open(1);
        var a = request(CONFIRM, first, "cinder", "cinder_basin");
        assertEquals(ACCEPTED, session.handle(a, 2, true).kind());
        var bVisit = new StarVisit("hd2deck_r31_2", UUID.randomUUID(), UUID.randomUUID(), true);
        var b = new StarSession(bVisit, catalog);
        UUID second = b.handle(new Request(OPEN, bVisit.id(), NONE, 1, "", "", UUID.randomUUID()), 1, true).sessionId();
        assertNull(b.handle(a, 2, true));
        assertEquals(ACCEPTED, b.handle(new Request(CONFIRM, bVisit.id(), second, 1,
                "flare", "flare_ridge", UUID.randomUUID()), 3, true).kind());
        var replacement = new StarSession(new StarVisit(world, owner, UUID.randomUUID(), true), catalog);
        assertNull(replacement.handle(a, 4, true));
        assertNull(replacement.handle(request(OPEN, NONE, "", ""), 5, true));
        assertEquals(0, replacement.selection().revision());
        assertEquals("flare_ridge", b.selection().missionId());
        assertEquals("cinder_basin", session.selection().missionId());
    }

    @Test void timeoutRateLimitReloadAndTwentyCycles() {
        for (int i = 0; i < 8; i++) assertTrue(session.allow(0));
        assertFalse(session.allow(19));
        assertTrue(session.allow(20));
        open(0);
        assertNull(session.maintain(TIMEOUT - 1, true));
        assertEquals(CLOSED, session.maintain(TIMEOUT, true).kind());
        assertNull(session.maintain(TIMEOUT + 1, true));
        var handles = new HashSet<UUID>();
        for (int i = 0; i < 20; i++) {
            assertTrue(handles.add(open(TIMEOUT + 2L * i)));
            assertEquals(CLOSED, session.maintain(TIMEOUT + 2L * i + 1, false).kind());
        }
        UUID before = open(TIMEOUT + 50);
        assertEquals(CLOSED, session.reload(new StarCatalog(2, catalog.planets())).kind());
        assertEquals(REJECTED, session.handle(request(CONFIRM, before, "cinder", "cinder_rift"),
                TIMEOUT + 55, true).kind());
        assertEquals(0, session.selection().revision());
    }

    @Test void transitionLogIsBoundedPerVisitAndExcludesUntrustedInput() {
        var first = session.handle(request(OPEN, NONE, "", ""), 5, true);
        assertTrue(session.logTransition(first, 5));
        assertFalse(session.logTransition(session.handle(request(CONFIRM,
                first.sessionId(), "not_a_planet", "bad_id"), 6, true), 6));
        assertFalse(session.logTransition(session.handle(request(SYNC, NONE, "", ""), 7, false), 7));
        assertTrue(session.logTransition(session.interrupt(""), 8));
        var second = session.handle(request(OPEN, NONE, "", ""), 9, true);
        assertFalse(session.logTransition(second, 9));
        assertFalse(session.logTransition(session.interrupt(""), 10));
        assertTrue(session.logTransition(session.handle(request(OPEN, NONE, "", ""), 25, true), 25));
    }

    @Test void cancelClearsActiveMissionKeepsSessionOpenAndSupportsReplayAndFollow() {
        // Cannot cancel when nothing is selected.
        UUID first = open(10);
        assertEquals(REJECTED, session.handle(request(CANCEL, first, "", ""), 11, true).kind());
        assertNull(session.handle(request(CANCEL, first, "cinder", ""), 12, true));

        // Select a mission first.
        assertEquals(ACCEPTED, session.handle(request(CONFIRM, first, "cinder", "cinder_rift"), 15, true).kind());
        assertEquals(new Selection("cinder", "cinder_rift", 1, 15), session.selection());

        // Reopen and cancel the active mission.
        UUID second = open(20);
        assertEquals(REJECTED, session.handle(request(CANCEL, second, "", ""), 21, false).kind());
        Request cancelReq = request(CANCEL, second, "", "");
        Reply cancelled = session.handle(cancelReq, 22, true);
        assertEquals(ACCEPTED, cancelled.kind());
        assertEquals(second, cancelled.sessionId());
        assertEquals(cancelReq.requestId(), cancelled.requestId());
        assertTrue(session.operating(), "CANCEL keeps the star map session open for immediate re-selection");
        assertEquals(new Selection("", "", 2, 0), session.selection());
        assertTrue(session.logTransition(cancelled, 22));

        // Idempotent replay of the exact cancel request succeeds without incrementing revision.
        Reply replay = session.handle(cancelReq, 25, false);
        assertEquals(cancelled, replay);
        assertEquals(2, session.selection().revision());
        assertFalse(session.logTransition(replay, 25));

        // A second distinct cancel fails cleanly because selection is already empty.
        assertEquals(REJECTED, session.handle(request(CANCEL, second, "", ""), 26, true).kind());

        // Can immediately confirm a new mission inside the same open session.
        assertEquals(ACCEPTED, session.handle(request(CONFIRM, second, "flare", "flare_ridge"), 30, true).kind());
        assertEquals(new Selection("flare", "flare_ridge", 3, 30), session.selection());
        assertFalse(session.operating());

        // Follower follows empty selection when leader cancels.
        var followerVisit = new StarVisit("hd2deck_r31_2", UUID.randomUUID(), UUID.randomUUID(), true);
        var follower = new StarSession(followerVisit, catalog);
        assertNotNull(follower.follow(session.selection(), 31));
        assertEquals("flare_ridge", follower.selection().missionId());
        assertNotNull(follower.follow(new Selection("", "", 4, 0), 32));
        assertEquals("", follower.selection().planetId());
        assertEquals("", follower.selection().missionId());
    }
}
