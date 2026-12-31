package com.myhd2.hd2mission.client.starmap;

import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class MissionCardLayoutTest {
    @Test void dispatchIsLocalizedAndDependsOnTheThreeFrozenTemplates() throws java.io.IOException {
        for (String language : List.of("zh_cn","en_us")) {
            String path = "/assets/hd2mission/lang/" + language + ".json";
            try (var resource = getClass().getResourceAsStream(path)) {
                assertNotNull(resource);
                var text = com.google.gson.JsonParser.parseString(new String(resource.readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                var distinct = new java.util.HashSet<String>();
                for (String trio : List.of("M01|M06|M08","M02|M01|M06","M08|M02|M01","M06|M08|M02",
                        "M01|M08|M02","M06|M01|M08","M02|M04|M05","M03|M07|M09","M10|M08|M04",
                        "M05|M02|M07","M06|M03|M10")) {
                    var slots = java.util.Arrays.stream(trio.split("[|]")).map(id ->
                            new com.myhd2.hd2mission.starmap.SectorView.Slot(java.util.UUID.randomUUID(),id,180)).toList();
                    String key = MissionCardLayout.dispatch(slots,false);
                    assertEquals(key,MissionCardLayout.dispatch(slots.reversed(),true));
                    assertNotEquals("dispatch",key);
                    String report = text.get("hd2mission.sector." + key).getAsString();
                    assertFalse(report.isBlank());
                    distinct.add(report);
                    for (var slot : slots) {
                        String name = "hd2mission.mission." + slot.template().toLowerCase(java.util.Locale.ROOT);
                        assertFalse(text.get(name+".title").getAsString().isBlank());
                        assertFalse(text.get(name+".briefing").getAsString().isBlank());
                        String label = text.get("hd2mission.drop."+MissionCardLayout.key(slot.template(),false)).getAsString();
                        assertFalse(label.isBlank());
                        assertTrue(label.length()<=8);
                    }
                }
                assertEquals(9,distinct.size());
                var trial = java.util.Collections.nCopies(3,new com.myhd2.hd2mission.starmap.SectorView.Slot(
                        java.util.UUID.randomUUID(),"M01",180));
                assertEquals("echo",MissionCardLayout.dispatch(trial,false));
                assertEquals("echo_flare",MissionCardLayout.dispatch(trial,true));
            }
        }
    }

    @Test void projectionAndPickingUseTheSameScaleIncludingTabAndLetterboxing() {
        for (int w = 320; w <= 2560; w += 11) for (int h = 240; h <= 1440; h += 41) {
            var l = MissionCardLayout.of(w, h);
            assertTrue(l.centerWidth() >= w * .30);
            assertTrue(l.report().right() * l.scale() < (w - l.centerWidth()) / 2.);
            assertTrue(l.mission().x() * l.scale() > (w + l.centerWidth()) / 2.);
            for (var r : List.of(l.report(), l.mission())) {
                assertTrue(r.x() > 0 && r.y() >= 26);
                assertTrue(r.right() < l.width() && r.bottom() <= l.height() - 34);
            }
            var b = l.button();
            assertTrue(l.mission().contains(b.x(), b.y()) && l.mission().contains(b.right(), b.bottom()));
            double x = (b.x() + .5) * l.scale(), y = (b.y() + .5) * l.scale();
            for (boolean tab : new boolean[]{false, true}) {
                assertFalse(l.contains(w / 2., h / 2., tab));
                assertEquals(!l.compact() || !tab, l.choose(x, y, tab));
                assertEquals(l.choose(x, y, tab), l.contains(x, y, tab));
                assertFalse(l.choose((b.right() + .2) * l.scale(), y, tab));
                assertFalse(l.choose(x, (b.bottom() + .2) * l.scale(), tab));
                assertEquals(!l.compact() || tab,
                        l.contains(l.report().cx() * l.scale(), (l.report().y() + 6) * l.scale(), tab));
            }
        }
        assertTrue(MissionCardLayout.of(411, 240).compact());
        assertFalse(MissionCardLayout.of(412, 240).compact());
    }

    @Test void wrappingKeepsPunctuationAndEntireWordsWithoutLosingSupplementaryCharacters() {
        java.util.function.BiFunction<String, Integer, String> fit =
                (s, w) -> s.substring(0, s.offsetByCodePoints(0, Math.min(w, s.codePointCount(0, s.length()))));
        assertEquals(List.of("侦测", "站。"), MissionCardLayout.wrap("侦测站。", 3, fit));
        assertEquals(List.of("Track", "the", "echo"), MissionCardLayout.wrap("Track the echo", 7, fit));
        assertEquals(List.of("🛰", "。"), MissionCardLayout.wrap("🛰。", 1, fit));
    }

    @Test void sideObjectivesRequireDiscoveryAndCatalogFieldsAreNeverPaths() {
        for (String id : new String[]{null, "", "m00", "m11", "n01", "s00", "S21", "M０１", "s01/../m01",
                "S01:debug", "../", "m01\n", "vitality", "design"}) {
            assertEquals("unknown", MissionCardLayout.key(id, true));
        }
        assertEquals("m01", MissionCardLayout.key("M01", false));
        assertEquals("m10", MissionCardLayout.key("m10", true));
        assertEquals("unknown", MissionCardLayout.key("S01", false));
        assertEquals("s01", MissionCardLayout.key("S01", true));
        assertEquals("s20", MissionCardLayout.key("S20", true));
    }

    @Test void skippedExtractionNeverClaimsAPaymentAndWinningTheLastSlotFirstEarnsTierOne() {
        assertEquals("next", MissionCardLayout.tier(0, 0, 0));
        assertEquals("tier", MissionCardLayout.tier(0, 0, 2));
        assertEquals("claimed", MissionCardLayout.tier(4, 1, 0));
        assertEquals("next", MissionCardLayout.tier(4, 1, 1));
        assertEquals("missed", MissionCardLayout.tier(6, 2, 0));
        assertEquals("claimed", MissionCardLayout.tier(6, 2, 1));
        assertEquals("next", MissionCardLayout.tier(6, 2, 2));
    }

    static byte[] sample(int... marks) {
        var out = ByteBuffer.allocate(577 + marks.length / 3 * 5);
        for (int i = 0; i < 576; i++) out.put((byte) (64 + i / 24));
        out.put((byte) (marks.length / 3));
        for (int i = 0; i < marks.length; i += 3) {
            out.putShort((short) marks[i]).putShort((short) marks[i + 1]).put((byte) marks[i + 2]);
        }
        return out.array();
    }

    @Test void mapRejectsUnknownCategoriesOutOfBoundsAndPartialPayloads() {
        assertNull(MissionPreview.read(null));
        assertNull(MissionPreview.read(sample()));
        assertNull(MissionPreview.read(sample(-257, 0, 1)));
        assertNull(MissionPreview.read(sample(0, 256, 2)));
        assertNull(MissionPreview.read(sample(0, 0, 3)));
        assertNull(MissionPreview.read(sample(new int[30])));
        var full = sample(new int[27]);
        assertNotNull(MissionPreview.read(full));
        for (int i = 0; i <= full.length + 1; i++) if (i != full.length) {
            assertNull(MissionPreview.read(Arrays.copyOf(full, i)));
        }
    }

    private static long count(MissionPreview image, int color) {
        long n = 0;
        for (int y = 0; y < MissionPreview.SIZE; y++) for (int x = 0; x < MissionPreview.SIZE; x++) {
            if (image.pixel(x, y) == color) n++;
        }
        return n;
    }

    @Test void northStaysUpOnlyPublicCoordinatesAreMarkedAndCornersStayVisible() {
        var side = MissionPreview.read(sample(0, 0, 0));
        assertEquals(0, side.pixel(0, 0));
        assertEquals(0, count(side, 0xffffb030));
        assertEquals(0, count(side, 0xffb1faff));
        assertTrue((side.pixel(80, 80) >> 16 & 255) > (side.pixel(80, 80) & 255));
        var chart = MissionPreview.read(sample(0, 0, 0, 0, -128, 1, 128, 0, 2));
        assertEquals(0xffffb030, chart.pixel(84, 40));
        assertEquals(0xffb1faff, chart.pixel(120, 80));
        assertNotEquals(0xffffb030, chart.pixel(84, 120));
        assertNotEquals(0xffb1faff, chart.pixel(40, 80));
        var corner = MissionPreview.read(sample(-256, -256, 1, 255, 255, 2));
        assertTrue(count(corner, 0xffffb030) > 55);
        assertTrue(count(corner, 0xffb1faff) > 40);
    }
}
