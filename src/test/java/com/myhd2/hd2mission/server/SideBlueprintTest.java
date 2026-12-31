package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.server.SideBlueprint.Tile;
import com.myhd2.hd2mission.server.SideGame.Point;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class SideBlueprintTest {
    static final class Plan extends SideBlueprint {
        final Map<Point, Tile> blocks = new HashMap<>();
        final Set<Integer> parts = new HashSet<>(), names = new HashSet<>();
        final Map<Integer, Point> crates = new HashMap<>();
        @Override void tile(int x, int y, int z, Tile tile) {
            assertTrue(Math.abs(x) <= 14 && Math.abs(z) <= 14 && y >= -1 && y <= 10);
            assertFalse(x == 0 && z == 0 && y >= 0, "The central terminal belongs to Objectives");
            Point at = new Point(x, y, z);
            if (tile == Tile.AIR) blocks.remove(at); else blocks.put(at, tile);
        }
        @Override void part(int id, Tile tile, double x, double y, double z,
                            double w, double h, double d, double yaw, double pitch) {
            assertTrue(id >= 0 && id < 32 && parts.add(id));
            assertTrue(Math.abs(x) + w/2 <= 15 && Math.abs(z) + d/2 <= 15 && y + h/2 < 16);
            assertTrue(w > 0 && h > 0 && d > 0 && Double.isFinite(yaw + pitch));
        }
        @Override void text(int id, double x, double y, double z, String label) {
            assertTrue(id >= 0 && id < 32 && names.add(id) && !label.isBlank() && label.length() < 90);
            assertTrue(Math.abs(x) <= 14 && Math.abs(z) <= 14 && y < 16);
        }
        @Override void puff(Puff type, double x, double y, double z, int count, double spread) {
            assertTrue(count > 0 && count <= 24 && spread <= 5);
        }
        @Override void stock(int i, Point point, Stock kind) {
            assertTrue(i >= 0 && i < 3 && crates.put(i, point) == null);
            assertFalse(blocks.containsKey(point));
            assertFalse(blocks.containsKey(point.up()));
        }
        void paint(SideGame g, long tick, boolean rebuild) {
            names.clear();
            parts.clear();
            crates.clear();
            draw(g, tick, rebuild);
            assertTrue(blocks.size() < 240);
        }
        boolean solid(Point at) {
            Tile block = blocks.get(at);
            return at.equals(SideGame.PANEL) || block != null && block != Tile.LADDER;
        }

        // Exact centres of the intended player standing cells, relative to the feet block.
        private static Point access(String slot, int control, Point target) {
            return switch (slot) {
                case "S03", "S06", "S19" -> new Point(0, 1);
                case "S04", "S05", "S07", "S09", "S10", "S12", "S13", "S14" ->
                        new Point(target.x(), target.y(), target.z() + 1);
                case "S11" -> new Point(target.x(), control < 3 ? 4 : -1);
                case "S16" -> new Point(target.x(), -3);
                case "S20" -> control == 0 ? new Point(3, -3) : control == 1 ? new Point(3, -12) : target;
                default -> target;
            };
        }

        void check(String slot, SideGame game, int i, boolean crouched) {
            var goal = game.point(i);
            var at = access(slot, i, goal);
            assertFalse(solid(at), slot + " foot space " + at);
            assertFalse(solid(at.up()), slot + " head space " + at);
            var actor = new SideGame.Player(null, at.x(), at.y(), at.z(), crouched, true, false, 0, 3);
            assertEquals(i, game.closest(actor), slot + " control " + i);
            double eye = at.y() + (crouched ? 1.27 : 1.62);
            for (int n = 0; n <= 100; n++) {
                double t = n / 100.;
                Point hit = new Point((int)Math.floor(at.x() + .5 + t * (goal.x() - at.x())),
                        (int)Math.floor(eye + t * (goal.y() + .5 - eye)),
                        (int)Math.floor(at.z() + .5 + t * (goal.z() - at.z())));
                if (!solid(hit)) continue;
                assertTrue(hit.equals(goal) || hit.equals(goal.up()) && blocks.containsKey(goal)
                        && blocks.containsKey(hit), slot + " occluded at " + hit + " toward " + goal);
                break;
            }
        }
    }

    @Test void allEighteenStationsStayOnTheirFoundationAndHaveClearTwoBlockApproaches() {
        for (int n = 3; n <= 20; n++) {
            String id = "S" + (n < 10 ? "0" : "") + n;
            var g = SideGame.create(id, -218);
            var rig = new Plan();
            rig.paint(g, 0, true);
            for (int i = 0; i < g.controls.size(); i++) {
                rig.check(id, g, i, false);
                rig.check(id, g, i, true);
            }
            rig.paint(g, 12, false);
            rig.paint(g, 120, true);
            g.complete();
            rig.paint(g, 127, false);
            rig.paint(g, 242, true);
        }
    }

    @Test void deploymentRingsHaveOpenSkyAndRoverStaysClearOfTheRamp() {
        for (int n = 0; n < 3; n++) {
            var rig = new Plan();
            rig.paint(SideGame.create("S13", n), 10, true);
            for (var p : new Point[]{new Point(-5, 0), new Point(5, 0), new Point(0, 5)}) {
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 0; y < 16; y++) {
                    assertFalse(rig.solid(new Point(p.x() + x, y, p.z() + z)));
                }
            }
        }
        var rover = new SideExpedition.Rover();
        var yard = new Plan();
        yard.paint(rover, 1, true);
        rover.cleared = 3;
        for (int x = -8; x <= 9; x++) {
            rover.x = x;
            yard.paint(rover, x + 10, false);
            assertFalse(yard.solid(new Point(x, -2)));
        }
        assertEquals(new Point(9, 3, -10), SideExpedition.Rover.RAMP);
    }

    @Test void doorBridgeAndFerryChangeThePhysicalRoute() {
        var rig = new Plan();
        var board = new SideExpedition.Circuit(0);
        rig.paint(board, 0, true);
        assertTrue(rig.solid(new Point(0, -6)));
        assertFalse(rig.solid(new Point(11, -6)));
        board.complete();
        rig.paint(board, 4, false);
        for (int x = -1; x <= 1; x++) for (int y = 0; y <= 2; y++) assertFalse(rig.solid(new Point(x, y, -6)));
        var bridge = new SideStations.Bridge();
        rig = new Plan();
        rig.paint(bridge, 0, true);
        for (int d = 0; d <= 6; d++) {
            bridge.deck = d;
            rig.paint(bridge, d * 4, false);
            for (int i = 0; i < 6; i++) for (int x = -2; x <= 2; x++) {
                assertEquals(i < d, rig.solid(new Point(x, -1, -5 - i)));
            }
        }
        var ferry = new SideSurvey.Ferry();
        rig = new Plan();
        for (int z : new int[]{-6, -7, -8, -9, -8, -7, -6}) {
            ferry.z = z;
            rig.paint(ferry, 0, true);
            for (int i = -5; i >= -10; i--) for (int x = -1; x <= 1; x++) {
                assertEquals(Math.abs(z - i) < 2, rig.solid(new Point(x, -1, i)));
                assertFalse(rig.solid(new Point(x, i)));
                assertFalse(rig.solid(new Point(x, 1, i)));
            }
        }
    }

    @Test void treatmentAndSalvageHaveFinitePhysicalRewards() {
        for (String id : new String[]{"S05", "S14", "S17", "S19"}) {
            var rig = new Plan();
            var game = SideGame.create(id, 0);
            rig.paint(game, 0, true);
            assertEquals(0, rig.crates.size());
            game.complete();
            rig.paint(game, 20, false);
            assertEquals(id.equals("S14") ? 3 : 1, rig.crates.size());
            assertEquals(rig.crates.size(), new HashSet<>(rig.crates.values()).size());
        }
    }
}
