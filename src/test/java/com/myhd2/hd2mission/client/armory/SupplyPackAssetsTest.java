package com.myhd2.hd2mission.client.armory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SupplyPackAssetsTest {
    private static final String ASSET = "/assets/hd2mission/armory/supply_pack";

    @Test void embeddedAtlasAndSixDistinctDetachablePanels() throws Exception {
        try (var png = getClass().getResourceAsStream(ASSET + ".png")) {
            assertNotNull(png);
            // The loose PNG beside the original project is NOT the embedded atlas.
            assertEquals("bfaea29360a6c904bdfe76fe3873f62a97c16b74dabce675486c6b0e31c4b553",
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png.readAllBytes())));
        }
        try (var json = getClass().getResourceAsStream(ASSET + ".json")) {
            assertNotNull(json);
            var geometry = JsonParser.parseReader(new InputStreamReader(json, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
            var bones = new HashMap<String, JsonObject>();
            for (var element : geometry.getAsJsonArray("bones")) {
                JsonObject bone = element.getAsJsonObject();
                assertNull(bones.put(bone.get("name").getAsString(), bone));
            }
            var frame = bones.remove("frame").getAsJsonArray("cubes");
            assertTrue(frame.size() + 6 <= 50, "pack component budget");
            var box = bones.remove("box").getAsJsonArray("cubes").get(0).getAsJsonObject();
            for (int i = 0; i < 3; i++) {
                double size = box.getAsJsonArray("size").get(i).getAsDouble();
                assertEquals(i == 2 ? .16 : .22, size / 16, 1e-6);
                assertEquals(-size / 2, box.getAsJsonArray("origin").get(i).getAsDouble(), 1e-6);
            }
            assertEquals(Set.of("plate_upper_l", "plate_upper_r", "plate_mid_l", "plate_mid_r",
                    "plate_lower_l", "plate_lower_r"), bones.keySet());
            for (var bone : bones.values()) {
                var cubes = bone.getAsJsonArray("cubes");
                assertEquals(1, cubes.size());
                var north = cubes.get(0).getAsJsonObject().getAsJsonObject("uv").getAsJsonObject("north");
                assertEquals(42, north.getAsJsonArray("uv").get(1).getAsInt());
                var cartridge = cubes.get(0).getAsJsonObject();
                double depth = cartridge.getAsJsonArray("size").get(2).getAsDouble();
                assertEquals(bone.get("name").getAsString().startsWith("plate_lower") ? 3.5 : 4.5, depth);
                // Removing this box must expose a recessed floor, not a front-facing solid plate.
                var pos = cartridge.getAsJsonArray("origin");
                double x = pos.get(0).getAsDouble() + cartridge.getAsJsonArray("size").get(0).getAsDouble()/2;
                double y = pos.get(1).getAsDouble() + cartridge.getAsJsonArray("size").get(1).getAsDouble()/2;
                double floor = Double.POSITIVE_INFINITY;
                for (var part : frame) {
                    var cube = part.getAsJsonObject();
                    if (!cube.getAsJsonObject("uv").has("north") || cube.has("rotation")) continue;
                    var start = cube.getAsJsonArray("origin");
                    var size = cube.getAsJsonArray("size");
                    double dx = x - start.get(0).getAsDouble(), dy = y - start.get(1).getAsDouble();
                    if (dx > 0 && dx < size.get(0).getAsDouble() && dy > 0 && dy < size.get(1).getAsDouble())
                        floor = Math.min(floor, start.get(2).getAsDouble());
                }
                assertEquals(pos.get(2).getAsDouble() + depth, floor, bone.get("name").getAsString());
            }
        }
    }
}
