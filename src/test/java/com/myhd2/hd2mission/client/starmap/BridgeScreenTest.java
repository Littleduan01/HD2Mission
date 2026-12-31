package com.myhd2.hd2mission.client.starmap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the overhead downward-tilted bridge display geometry, clearances against the
 * Eclipse R3.1 structure, outward CCW quad normals, and all built-in {@code deck_emblems}
 * white-Earth override resources.
 */
final class BridgeScreenTest {

    private static float[] cross(float ax, float ay, float az, float bx, float by, float bz) {
        return new float[]{
                ay * bz - az * by,
                az * bx - ax * bz,
                ax * by - ay * bx
        };
    }

    @Test
    void tiltedScreenFacesDownwardIntoHallAndClearsAllSurroundingDeckBlocks() {
        // Facing +X into hall, tilted ~19.6 deg downward (-Y).
        assertTrue(BridgeScreenGeometry.TILT_DOWN_DEG > 17.0 && BridgeScreenGeometry.TILT_DOWN_DEG < 23.0,
                "Unexpected downward tilt: " + BridgeScreenGeometry.TILT_DOWN_DEG);
        assertTrue(BridgeScreenGeometry.NX > 0.90f, "Screen normal must face +X");
        assertTrue(BridgeScreenGeometry.NY < -0.30f, "Screen normal must angle downward (-Y)");
        assertEquals(1.0f, Math.hypot(BridgeScreenGeometry.NX, BridgeScreenGeometry.NY), 1e-5f);

        // Full module horizontal & vertical coverage: old module spans Z=[70, 81], Y=[79, 83], X=30 ([30, 31]).
        assertTrue(BridgeScreenGeometry.Z_MIN < 70.0f && BridgeScreenGeometry.Z_MAX > 81.0f);
        assertTrue(BridgeScreenGeometry.Y_BOT < 79.0f && BridgeScreenGeometry.Y_TOP > 83.5f);
        assertTrue(BridgeScreenGeometry.X_BACK_BELLY < 30.0f, "Belly plate must cover underside of X=30 sea lanterns");
        assertTrue(BridgeScreenGeometry.X_BOT > 31.0f, "Bottom-front edge must clear X=30 front face");
        // Must clear the forward ceiling beam at X=[33, 34], Y=[84, 85].
        assertTrue(BridgeScreenGeometry.X_TOP < 33.0f && BridgeScreenGeometry.Y_TOP < 84.0f,
                "Top-front edge must clear forward ceiling beam at X=33, Y=84");

        // Recessed glass corners must clear BOTH X=30 wall (X<=31.0) and X=31, Y=83 overhang (X<=32.0 for Y>=83).
        float[][] c = BridgeScreenGeometry.screenQuadCorners();
        assertEquals(4, c.length);
        // BL=0 (Z_MAX), BR=1 (Z_MIN), TR=2 (Z_MIN), TL=3 (Z_MAX)
        assertTrue(c[0][2] > c[1][2], "u=0 (left) must be +Z and u=1 (right) must be -Z for -X viewer");
        assertTrue(c[0][0] > 31.05f, "Bottom recessed glass must clear X=31.0 wall, got " + c[0][0]);
        assertTrue(c[3][0] > 32.10f, "Top recessed glass must clear X=32.0 overhang, got " + c[3][0]);

        // Interpolate X on glass plane at Y=83.0 (overhang bottom) and confirm it clears X=32.0.
        float t83 = (83.0f - c[0][1]) / (c[3][1] - c[0][1]);
        float xAt83 = c[0][0] + t83 * (c[3][0] - c[0][0]);
        assertTrue(xAt83 > 32.10f, "Glass at Y=83.0 must clear X=32.0 cyan overhang, got " + xAt83);

        // Screen quad outward CCW normal must align with (+NX, +NY, 0).
        float[] n = cross(
                c[1][0] - c[0][0], c[1][1] - c[0][1], c[1][2] - c[0][2],
                c[3][0] - c[0][0], c[3][1] - c[0][1], c[3][2] - c[0][2]);
        float len = (float) Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
        assertTrue(len > 30f, "Screen area should be > 30 sq blocks, got " + len);
        assertEquals(BridgeScreenGeometry.NX, n[0] / len, 1e-4f);
        assertEquals(BridgeScreenGeometry.NY, n[1] / len, 1e-4f);
        assertEquals(0f, n[2] / len, 1e-4f);
    }

    @Test
    void chassisQuadsHaveNonDegenerateOutwardNormalsAndValidRecessWinding() {
        record Quad(float nx, float ny, float nz, int color) {}
        List<Quad> quads = new ArrayList<>();
        BridgeScreenGeometry.emitChassis((ax, ay, az, bx, by, bz, cx, cy, cz, dx, dy, dz, argb) -> {
            float[] n = cross(bx - ax, by - ay, bz - az, cx - ax, cy - ay, cz - az);
            float len = (float) Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            assertTrue(Float.isFinite(len) && len > 1e-5f, "Degenerate chassis quad");
            quads.add(new Quad(n[0] / len, n[1] / len, n[2] / len, argb));
        });
        assertTrue(quads.size() >= 30, "Expected rich multi-piece chassis, got " + quads.size());

        // Verify recess bevel normals: bottom sill faces +u, top overhang faces -u, belly faces -Y.
        boolean foundRecessBot = false, foundRecessTop = false, foundBelly = false;
        int recessSides = 0;
        for (Quad q : quads) {
            if (q.color == BridgeScreenGeometry.COL_RECESS_BOT) {
                assertTrue(q.nx * BridgeScreenGeometry.UX + q.ny * BridgeScreenGeometry.UY > 0.99f,
                        "Bottom inner recess sill must face +u");
                foundRecessBot = true;
            } else if (q.color == BridgeScreenGeometry.COL_RECESS_TOP) {
                assertTrue(q.nx * BridgeScreenGeometry.UX + q.ny * BridgeScreenGeometry.UY < -0.99f,
                        "Top inner recess overhang must face -u");
                foundRecessTop = true;
            } else if (q.color == BridgeScreenGeometry.COL_RECESS_SIDE) {
                assertTrue(Math.abs(q.nz) > 0.99f, "Inner side recess wall must face +/-Z");
                recessSides++;
            } else if (q.color == BridgeScreenGeometry.COL_BELLY && q.ny < -0.99f) {
                foundBelly = true;
            }
        }
        assertTrue(foundRecessBot, "Missing bottom recess sill");
        assertTrue(foundRecessTop, "Missing top recess overhang");
        assertEquals(2, recessSides, "Expected 2 inner side recess walls");
        assertTrue(foundBelly, "Missing underside belly plate facing -Y");
    }

    @Test
    void deckEmblemsPackAndDefaultBlackScreenTextureExistWithValidDimensions() throws IOException {
        try (var in = Objects.requireNonNull(
                getClass().getResourceAsStream("/resourcepacks/deck_emblems/pack.mcmeta"))) {
            String meta = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(meta.contains("\"pack_format\": 34"));
        }

        // Overhead globe y=270 must be replaced; armory globe y=90 must remain intact.
        try (var in = Objects.requireNonNull(
                getClass().getResourceAsStream("/resourcepacks/deck_emblems/assets/minecraft/blockstates/mushroom_stem.json"))) {
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int first = json.indexOf("\"eclipse:block/globe\"");
            assertTrue(first >= 0, "Armory globe rule must stay present");
            assertEquals(-1, json.indexOf("\"eclipse:block/globe\"", first + 1),
                    "Overhead globe y=270 rule must be replaced so only armory globe y=90 remains");
            assertTrue(json.contains("\"minecraft:block/gray_concrete\""));
        }

        assertPngDimensions("/assets/hd2mission/textures/starmap/bridge_screen_off.png", 512, 256);
        assertPngDimensions("/resourcepacks/deck_emblems/assets/eclipse/textures/block/insignia.png", 64, 64);
        assertPngDimensions("/resourcepacks/deck_emblems/assets/eclipse/textures/item/stations.png", 256, 256);
        assertPngDimensions("/resourcepacks/deck_emblems/assets/eclipse/textures/block/eclipse.png", 64, 64);
        assertPngDimensions("/resourcepacks/deck_emblems/assets/eclipse/textures/block/nav.png", 64, 64);
        assertPngDimensions("/resourcepacks/deck_emblems/assets/eclipse/textures/block/comms.png", 64, 64);
    }

    private void assertPngDimensions(String resourcePath, int expectedW, int expectedH) throws IOException {
        try (var in = Objects.requireNonNull(getClass().getResourceAsStream(resourcePath), "Missing " + resourcePath)) {
            byte[] png = in.readAllBytes();
            assertTrue(png.length > 32);
            assertEquals((byte) 0x89, png[0]);
            assertEquals('P', (char) png[1]);
            assertEquals('N', (char) png[2]);
            assertEquals('G', (char) png[3]);
            ByteBuffer bb = ByteBuffer.wrap(png, 16, 8);
            assertEquals(expectedW, bb.getInt(), resourcePath + " width");
            assertEquals(expectedH, bb.getInt(), resourcePath + " height");
        }
    }
}
