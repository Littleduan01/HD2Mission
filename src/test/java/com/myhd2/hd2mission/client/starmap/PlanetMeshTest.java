package com.myhd2.hd2mission.client.starmap;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

final class PlanetMeshTest {
    record Vertex(double x, double y, double z, double u, double v) {}

    private static List<Vertex> vertices(PlanetMesh mesh) {
        var list = new ArrayList<Vertex>();
        mesh.write((x,y,z,u,v) -> list.add(new Vertex(x,y,z,u,v)));
        assertEquals(mesh.vertexCount(), list.size());
        return list;
    }

    @Test
    void sphereNormalsMatchTaskCoordinatesIncludingSeamAndPoles() {
        for (var mesh : List.of(PlanetMesh.SPHERE, PlanetMesh.SPHERE_LOW)) {
            for (var p : vertices(mesh)) {
                double lon = Math.TAU * (p.u - .5);
                double lat = Math.PI * (.5 - p.v);
                assertEquals(Math.sin(lon) * Math.cos(lat), p.x, 1e-6);
                assertEquals(Math.sin(lat), p.y, 1e-6);
                assertEquals(Math.cos(lon) * Math.cos(lat), p.z, 1e-6);
            }
        }
    }

    @Test
    void outwardFacingOnlyAndNoVisibleTrianglesAcrossTheSeam() {
        for (var mesh : PlanetMesh.values()) {
            var v = vertices(mesh);
            int drawn = 0;
            for (int i = 2; i < v.size(); i++) {
                Vertex a = v.get(i-2+(i&1)), b = v.get(i-1-(i&1)), c = v.get(i);
                double ux = b.x-a.x, uy = b.y-a.y, uz = b.z-a.z;
                double vx = c.x-a.x, vy = c.y-a.y, vz = c.z-a.z;
                double facing = a.x*(uy*vz-uz*vy) + a.y*(uz*vx-ux*vz) + a.z*(ux*vy-uy*vx);
                if (Math.abs(facing) < 1e-9) continue;
                assertTrue(facing > 0);
                assertTrue(Math.abs(a.u-c.u) < .11);
                drawn++;
            }
            assertEquals(switch (mesh) {
                case SPHERE -> 64 * 31 * 2;
                case SPHERE_LOW -> 32 * 15 * 2;
                case BAND -> 200;
                case BAND_LOW -> 100;
            }, drawn);
        }
    }

    @Test
    void fiveUprightPhrasesTravelRightToLeftFromAnySideInTwelveSeconds() {
        for (var mesh : List.of(PlanetMesh.BAND, PlanetMesh.BAND_LOW)) {
            var v = vertices(mesh);
            for (int i = 0; i < v.size(); i += 2) {
                Vertex top = v.get(i), bottom = v.get(i+1);
                assertEquals(1.21, Math.hypot(top.x, top.z), 1e-6);
                assertEquals(.248, top.y-bottom.y, 1e-6);
                assertEquals(0, top.v);
                assertEquals(1, bottom.v);
                assertEquals(top.u, bottom.u);
                if (i == 0) continue;
                Vertex prev = v.get(i-2);
                assertTrue(top.u > prev.u);
                // Increasing longitude is the viewer's right on the near side.
                assertTrue((top.x-prev.x)*prev.z - (top.z-prev.z)*prev.x > 0);
            }
            assertEquals(5, v.getLast().u - v.getFirst().u);
        }
        assertEquals(-Math.PI/2, PlanetMesh.bandAngle(3), 1e-6);
        assertEquals(PlanetMesh.bandAngle(1.2), PlanetMesh.bandAngle(13.2), 1e-6);
    }

    @Test
    void originalTexturesIncludeBoardingCopyInkCellsAndAnUnbrokenSeam() throws IOException {
        for (var name : List.of("earth", "basalt", "ice", "desert", "gas", "ember", "boarding", "boarding_legacy")) {
            String path = "/assets/hd2mission/textures/starmap/" + name + ".png";
            try (var in = Objects.requireNonNull(getClass().getResourceAsStream(path))) {
                var image = ImageIO.read(in);
                if (!name.startsWith("boarding")) {
                    assertEquals(256, image.getWidth());
                    assertEquals(128, image.getHeight());
                    continue;
                }
                assertEquals(320, image.getWidth());
                assertEquals(52, image.getHeight());
                for (int y = 0; y < image.getHeight(); y++) {
                    assertEquals(image.getRGB(0,y), image.getRGB(image.getWidth()-1,y));
                }
                int chars = name.equals("boarding") ? "进入喷射舱".length() : "请进入空降舱".length();
                int step = name.equals("boarding") ? 54 : 46;
                int offset = name.equals("boarding") ? 6 : 0;
                for (int i = 0; i < chars; i++) {
                    int ink = 0;
                    for (int x = 0; x < step; x++) {
                        for (int y = 0; y < image.getHeight(); y++) {
                            if ((image.getRGB(offset + step * i + x, y) & 0xffffff) == 0x100e0a) ink++;
                        }
                    }
                    assertTrue(ink >= 240 && ink < 1050, name + " glyph " + i + " ink=" + ink);
                }
            }
        }
        assertEquals("进入喷射舱", com.myhd2.hd2mission.starmap.BoardingCopy.JET_PHRASE);
        assertEquals("请进入空降舱", com.myhd2.hd2mission.starmap.BoardingCopy.LEGACY_PHRASE);
    }
}
