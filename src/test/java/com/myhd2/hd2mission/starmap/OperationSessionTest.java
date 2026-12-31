package com.myhd2.hd2mission.starmap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static com.myhd2.hd2mission.starmap.StarSession.*;
import static org.junit.jupiter.api.Assertions.*;

/** Same six positions as the legacy catalog. Only the Proxy can supply their operation instances. */
final class OperationSessionTest {
    private static final List<String> POINTS = List.of("cinder_rift","cinder_shelf","cinder_basin",
            "flare_ridge","flare_caldera","flare_breach");
    private static final String MAP = Base64.getEncoder().encodeToString(ByteBuffer.allocate(582)
            .position(576).put((byte)1).putShort((short)-256).putShort((short)255).put((byte)1).array());

    private static UUID id(int n) { return new UUID(123, n); }

    private static String directory(int offset, int current, int completed, int claimed) {
        StringBuilder out = new StringBuilder("1");
        for (int i = 0; i < 6; i++) {
            int seed = offset + i * 10;
            boolean active = current == i;
            out.append('~').append(POINTS.get(i)).append('|').append(id(seed))
                    .append('|').append(active ? 7 : 1).append('|').append(active ? completed : 0)
                    .append('|').append(active ? claimed : 0).append('|').append(active ? 1 : 0)
                    .append("|10|9|12|15|").append(id(seed+1)).append('|').append(id(seed+2))
                    .append('|').append(id(seed+3)).append("|M01|M01|M01");
        }
        return out.toString();
    }

    private static StarSession visit(String text) throws IOException {
        try (var stream = OperationSessionTest.class.getResourceAsStream("/data/hd2mission/starmap/catalog.json")) {
            assertNotNull(stream);
            var catalog = StarCatalog.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(catalog.usesSectors());
            assertEquals("灰烬岭",catalog.planet("cinder").mission("cinder_rift").title());
            var visit = new StarVisit("hd2deck_r31_1",UUID.randomUUID(),UUID.randomUUID(),true);
            var session = new StarSession(visit,catalog);
            session.publish(text);
            return session;
        }
    }

    private static Request intent(StarSession session, int action, SectorView sector, int slot, boolean consent) {
        return new Request(action,session.visit().id(),session.activeSession(),session.catalog().version(),
                sector == null ? "" : sector.planetId(),sector == null ? "" : sector.missionId(),UUID.randomUUID(),
                sector == null ? NONE : sector.id(),sector == null ? 0 : sector.revision(),slot,consent);
    }

    private static void open(StarSession session) {
        assertEquals(OPENED,session.handle(intent(session,OPEN,null,-1,false),10,true).kind());
    }

    private static void preview(StarSession session, SectorView sector) {
        Request req = intent(session,DETAIL,sector,-1,false);
        assertEquals(SNAPSHOT,session.handle(req,11,true).kind());
        assertEquals(1,session.sectors().stream().filter(s -> !s.slots().isEmpty()).count());
        assertEquals(REJECTED,session.handle(intent(session,CONFIRM,sector,0,false),12,true).kind());
        String key = session.previewKey();
        assertNotNull(key);
        assertNull(session.publishPreview("stale~" + MAP,13));
        var reply = session.publishPreview(key + ("~" + MAP).repeat(3),14);
        assertEquals(SNAPSHOT,reply.kind());
        assertEquals(req.requestId(),reply.requestId());
        assertNull(session.previewKey());
        assertNull(session.publishPreview(key + ("~" + MAP).repeat(3),15));
        var detail = session.sectors().stream().filter(s -> !s.slots().isEmpty()).findFirst().orElseThrow();
        assertEquals(3,detail.slots().size());
        assertTrue(detail.slots().stream().allMatch(slot -> slot.hasPreview() && slot.minutes() == 180));
    }

    @Test void allSixEntriesAndThreeFrozenSlots() throws IOException {
        for (int place = 0; place < 6; place++) for (int slot = 0; slot < 3; slot++) {
            var s = visit(directory(0,-1,0,0));
            assertEquals(6,s.sectors().size());
            assertTrue(s.sectors().stream().allMatch(v -> v.slots().isEmpty()));
            var sector = s.sectors().get(place);
            open(s);
            var old = new Request(CONFIRM,s.visit().id(),s.activeSession(),2,sector.planetId(),sector.missionId(),UUID.randomUUID());
            assertEquals(REJECTED,s.handle(old,10,true).kind(),"v2 cannot use bare TEST");
            preview(s,sector);
            var confirm = intent(s,CONFIRM,sector,slot,false);
            var reply = s.handle(confirm,20,true);
            assertEquals(ACCEPTED,reply.kind());
            assertTrue(s.validSelection());
            assertEquals(reply,s.handle(confirm,21,false));
            var op = s.selection().operation();
            assertEquals(id(place * 10 + slot + 1),op.layoutId());
            assertEquals(1,op.revision());
            assertNull(op.previousId());
            assertNull(op.layoutDigest());
            assertThrows(IllegalArgumentException.class,op::encode);
            assertTrue(s.sectors().stream().allMatch(v -> v.slots().isEmpty()));
        }
    }

    @Test void expansionAndFullSlotsStayBoundFromPreviewThroughFollowAndRetry() throws IOException {
        var templates = new java.util.HashSet<String>();
        for (String trio : List.of("M01|M06|M08","M02|M01|M06","M08|M02|M01","M06|M08|M02",
                "M01|M08|M02","M06|M01|M08","M02|M04|M05","M03|M07|M09","M10|M08|M04",
                "M05|M02|M07","M06|M03|M10")) {
            String raw = directory(100,-1,0,0).replace("M01|M01|M01",trio);
            String[] main = trio.split("[|]");
            var s = visit(raw);
            for (int slot = 0; slot < 3; ++slot) {
                var sector = s.sectors().getFirst();
                open(s);
                preview(s,sector);
                var request = intent(s,CONFIRM,sector,slot,false);
                var reply = s.handle(request,20,true);
                assertEquals(ACCEPTED,reply.kind());
                assertEquals(reply,s.handle(request,22,true));
                var op = s.selection().operation();
                assertEquals(main[slot],op.template());
                templates.add(op.template());
                assertEquals(slot,op.slot());
                assertEquals(id(101+slot),op.layoutId());
                var mate = visit(directory(500,-1,0,0));
                assertNotNull(mate.follow(s.selectedSector(),s.selection(),25));
                assertEquals(op,mate.selection().operation());
                assertTrue(mate.validSelection());
                var frozen = op.withDigest("bc".repeat(32));
                assertEquals(frozen,com.myhd2.hd2protocol.OperationBinding.parse(frozen.encode()));
            }
        }
        assertEquals(10,templates.size());
        for (var slots : List.of("M01|M02|M01","M04|M04|M04","M06|S13|M08","M01|M02|M11","M00|M02|M03"))
            assertFalse(visit(directory(100,-1,0,0).replace("M01|M01|M01",slots)).directoryReady());
    }

    @Test void switchingNeedsConsentAndCancelDoesNotAbandon() throws IOException {
        var s = visit(directory(0,0,5,2));
        var here = s.sectors().getFirst();
        var away = s.sectors().get(1);
        assertTrue(here.active());
        assertTrue(here.warning().isEmpty());
        assertEquals(2,here.claimedMask());
        assertTrue(away.warning().contains("灰烬岭（已完成 2/3）"));
        open(s);
        preview(s,here);
        assertEquals(REJECTED,s.handle(intent(s,CONFIRM,here,2,false),18,true).kind());
        assertEquals(REJECTED,s.handle(intent(s,CONFIRM,here,1,true),19,true).kind());
        preview(s,away);
        assertEquals(REJECTED,s.handle(intent(s,CONFIRM,away,0,false),20,true).kind());
        assertEquals(ACCEPTED,s.handle(intent(s,CONFIRM,away,0,true),21,true).kind());
        assertEquals(here.id(),s.selection().operation().previousId());
        assertEquals(here.revision(),s.selection().operation().previousRevision());
        open(s);
        assertEquals(ACCEPTED,s.handle(intent(s,CANCEL,null,-1,false),25,true).kind());
        assertFalse(s.validSelection());
        assertTrue(s.sectors().getFirst().active());
        assertEquals(5,s.sectors().getFirst().completedMask());
    }

    @Test void staleDetailAndRefreshCannotMutateNewGeneration() throws IOException {
        var s = visit(directory(0,0,0,0));
        open(s);
        var old = s.sectors().get(2);
        preview(s,old);
        var confirm = intent(s,CONFIRM,old,0,true);
        assertTrue(s.publish(directory(200,0,0,0)));
        assertEquals(REJECTED,s.handle(confirm,18,true).kind());
        assertEquals(REJECTED,s.handle(intent(s,DETAIL,old,-1,false),19,true).kind());
        assertFalse(s.validSelection());
        assertTrue(s.publish(null));
        assertFalse(s.directoryReady());
        assertTrue(s.sectors().isEmpty());
    }

    @Test void membersKeepSeparateConsentAndCannotBorrowAnotherSlot() throws IOException {
        var lead = visit(directory(0,0,1,1));
        open(lead);
        var spot = lead.sectors().getFirst();
        preview(lead,spot);
        assertEquals(ACCEPTED,lead.handle(intent(lead,CONFIRM,spot,2,false),20,true).kind());
        var member = visit(directory(200,1,3,2));
        assertNotNull(member.follow(lead.selectedSector(),lead.selection(),21));
        assertTrue(member.needsConfirmation());
        assertFalse(member.validSelection());
        assertEquals(1,member.sectors().size());
        var shared = member.sectors().getFirst();
        assertEquals(spot.id(),shared.id());
        assertEquals(2,shared.requiredSlot());
        assertEquals(0,shared.claimedMask());
        open(member);
        preview(member,shared);
        assertEquals(REJECTED,member.handle(intent(member,CONFIRM,shared,1,true),25,true).kind());
        assertEquals(REJECTED,member.handle(intent(member,CONFIRM,shared,2,false),26,true).kind());
        assertEquals(ACCEPTED,member.handle(intent(member,CONFIRM,shared,2,true),27,true).kind());
        assertEquals(id(210),member.selection().operation().previousId());
        assertTrue(lead.selection().operation().sameMission(member.selection().operation()));
        assertTrue(member.leaveSquad());
        assertFalse(member.validSelection());
        var free = visit(directory(400,-1,0,0));
        assertNotNull(free.follow(lead.selectedSector(),lead.selection(),21));
        assertFalse(free.needsConfirmation());
        assertTrue(free.validSelection());
        assertNull(free.selection().operation().previousId());
    }

    @Test void mismatchedLeaderSnapshotFailsClosedAfterPartialExtraction() throws IOException {
        var leader = visit(directory(0,0,0,0));
        var late = visit(directory(0,0,1,1));
        open(leader);
        var sector = leader.sectors().getFirst();
        preview(leader,sector);
        assertEquals(ACCEPTED,leader.handle(intent(leader,CONFIRM,sector,1,false),20,true).kind());
        assertNull(late.follow(leader.selectedSector(),leader.selection(),21));
        assertFalse(late.validSelection());
        assertEquals(1,late.sectors().getFirst().claimedMask());
        var early = visit(directory(0,0,0,0));
        assertNotNull(early.follow(leader.selectedSector(),leader.selection(),21));
        assertTrue(early.validSelection());
        assertTrue(early.publish(directory(0,0,1,1)));
        assertFalse(early.inSquad());
        assertFalse(early.validSelection());

        // A normal DAO completion also advances the version, including cases where my slot stays open.
        var nextRevision = visit(directory(0,0,0,0));
        assertNotNull(nextRevision.follow(leader.selectedSector(),leader.selection(),21));
        assertTrue(nextRevision.publish(directory(0,0,1,1).replace("|7|1|1|1|","|8|1|1|1|")));
        assertFalse(nextRevision.inSquad());
        assertFalse(nextRevision.validSelection());
        assertEquals(8,nextRevision.sectors().getFirst().revision());
    }

    @Test void directoryBadRowsAndMapBoundsFailClosed() throws IOException {
        String ok = directory(0,0,1,1);
        for (var bad : List.of("", "2"+ok.substring(1),ok+"~extra",ok.substring(0,ok.length()-1),
                ok.replace("M01","M09"),ok.replace("cinder_rift","flare_ridge"),ok.replace("cinder_rift","missing"),
                ok.replace("|9|12|15|","|9|9|15|"),ok.replace("|10|9|","|11|9|"),
                ok.replace(id(1).toString(),id(2).toString()),ok.replace("|7|1|1|1|","|7|0|1|1|"),
                ok.replace("|7|1|1|1|","|7|7|1|1|"),ok.replace("|1|0|0|0|10|","|1|0|0|1|10|"))) {
            var s = visit(bad);
            assertFalse(s.directoryReady(),bad);
            assertTrue(s.sectors().isEmpty());
        }
        var s = visit(ok);
        open(s);
        var sector = s.sectors().getFirst();
        s.handle(intent(s,DETAIL,sector,-1,false),15,true);
        assertEquals(REJECTED,s.publishPreview(s.previewKey()+"~bad",20).kind());
        s.handle(intent(s,DETAIL,sector,-1,false),25,true);
        assertEquals(REJECTED,s.publishPreview(null,325).kind());
        assertFalse(s.validSelection());
        var markers = Base64.getDecoder().decode(MAP);
        var slot = new SectorView.Slot(id(1),"M01",180,markers);
        markers[581] = 3;
        assertThrows(IllegalArgumentException.class,() -> new SectorView.Slot(id(1),"M01",180,markers));
        assertEquals(1,slot.preview()[581]);
        slot.preview()[581] = 2;
        assertEquals(1,slot.preview()[581]);
        assertThrows(IllegalArgumentException.class,() -> new SectorView.Slot(id(1),"M01",180,new byte[623]));
    }

    @Test void legacyRadarTestMissionCoexistsWithSectors() throws IOException {
        var session = visit(directory(0,0,0,0));
        var radar = session.catalog().planet("cinder").mission("cinder_radar");
        assertNotNull(radar);
        assertEquals("TEST", radar.content());
        assertTrue(com.myhd2.hd2mission.launch.LaunchManifest.destination("cinder", "cinder_radar"));
        open(session);
        var confirm = new Request(CONFIRM, session.visit().id(), session.activeSession(),
                session.catalog().version(), "cinder", "cinder_radar", UUID.randomUUID());
        assertEquals(ACCEPTED, session.handle(confirm, 15, true).kind());
        assertTrue(session.validSelection());
        assertNull(session.selection().operation());
        assertEquals("cinder_radar", session.selection().missionId());
    }
}
