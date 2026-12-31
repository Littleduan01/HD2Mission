package com.myhd2.hd2mission.client.starmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

final class MissionCardAssetsTest {
    private static final String ART = "/assets/hd2mission/textures/gui/mission/";

    static BufferedImage image(String id) throws IOException {
        try (var input = Objects.requireNonNull(MissionCardAssetsTest.class.getResourceAsStream(ART + id + ".png"), id)) {
            return ImageIO.read(input);
        }
    }

    static JsonObject locale(String id) throws IOException {
        try (var input = Objects.requireNonNull(MissionCardAssetsTest.class.getResourceAsStream(
                "/assets/hd2mission/lang/" + id + ".json"), id)) {
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    static String id(int index) {
        if (index == 30) return "vitality";
        int n = index < 10 ? index + 1 : index - 9;
        return (index < 10 ? "m" : "s") + (n < 10 ? "0" : "") + n;
    }

    @Test void thirtyLocalizedTitlesAndBriefingsWithNoPlanningColumns() throws IOException {
        for (var lang : List.of("zh_cn", "en_us")) {
            var strings = locale(lang);
            assertEquals(60, strings.keySet().stream().filter(k -> k.startsWith("hd2mission.mission.")).count());
            var titles = new HashSet<String>();
            var descriptions = new HashSet<String>();
            for (int i = 0; i < 30; i++) {
                String key = "hd2mission.mission." + id(i);
                String title = strings.get(key + ".title").getAsString();
                String briefing = strings.get(key + ".briefing").getAsString();
                assertFalse(title.isBlank() || briefing.isBlank());
                assertTrue(titles.add(title) && descriptions.add(briefing), key);
                assertFalse((title + briefing).matches(".*(?:design|mechanic|artPlan|expected|Basalt|[SMN][0-9]{2}).*"));
            }
            assertTrue(strings.has("hd2mission.sector.pending"));
        }
    }

    @Test void imageMasksAreTransparentWhiteAndDistinctWithAndWithoutFilteringAt18Pixels() throws IOException {
        for (Object filter : List.of(RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR)) {
            var outlines = new HashSet<BitSet>();
            for (int i = 0; i <= 30; i++) {
                String key = id(i);
                var glyph = image(key);
                assertEquals(64, glyph.getWidth());
                assertEquals(64, glyph.getHeight());
                assertTrue(glyph.getColorModel().hasAlpha());
                var tiny = new BufferedImage(18, 18, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = tiny.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, filter);
                    g.drawImage(glyph, 0, 0, 18, 18, null);
                } finally { g.dispose(); }
                var mask = new BitSet(18 * 18);
                for (int y = 0; y < 18; y++) for (int x = 0; x < 18; x++) {
                    int pixel = tiny.getRGB(x, y);
                    if ((pixel >>> 24) < 128) continue;
                    assertEquals(0xffffff, pixel & 0xffffff, key);
                    mask.set(y * 18 + x);
                }
                assertTrue(mask.cardinality() >= 32 && mask.cardinality() < 200, key + " " + mask.cardinality());
                assertTrue(outlines.add(mask), key);
            }
        }
    }

    @Test void bothBannersAndAllNeutralOverlaysArePresent() throws IOException {
        for (String key : List.of("cinder", "flare")) {
            var art = image(key);
            assertEquals(512, art.getWidth());
            assertEquals(208, art.getHeight());
        }
        assertNotEquals(image("cinder").getRGB(0, 0), image("flare").getRGB(0, 0));
        for (String key : List.of("unknown", "medal", "plate", "timer", "swarm")) {
            assertEquals(64, image(key).getHeight());
            assertEquals(0, image(key).getRGB(0, 0) >>> 24);
        }
    }
}
