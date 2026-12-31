package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.server.SideBlueprint.Tile;

import static com.myhd2.hd2mission.server.SideBlueprint.Puff.GUIDE;
import static com.myhd2.hd2mission.server.SideBlueprint.Tile.*;

/**
 * Site-specific visual language. Ground paint replaces only full cubes. All fittings, including the
 * yellow approach marks, use vanilla non-colliding displays. Interaction and line of sight are
 * entirely independent of these decals. Coordinates and sizes are local block units.
 */
final class SideDressing {
    private SideDressing() {}

    private static void border(SideBlueprint b, int x, int z, int w, int d, Tile color) {
        for (int i = 0; i < w; i++) {
            b.inlay(x + i, z, color);
            b.inlay(x + i, z + d - 1, color);
        }
        for (int i = 1; i < d - 1; i++) {
            b.inlay(x, z + i, color);
            b.inlay(x + w - 1, z + i, color);
        }
    }

    static void floor(SideBlueprint b, SideGame game) {
        switch (game) {
            case SideExpedition.Fan g -> {
                int dx = switch (g.wind) { case 1 -> -1; case 3 -> 1; default -> 0; };
                int dz = switch (g.wind) { case 0 -> 1; case 2 -> -1; default -> 0; };
                for (int step = 3; step < 10; step++) {
                    for (int edge : new int[]{-2, 2}) {
                        b.inlay(step * dx - edge * dz, -5 + step * dz + edge * dx, step % 2 == 1 ? GOLD : DARK);
                    }
                }
                border(b, -3, -8, 7, 7, TRIM);
            }
            case SideExpedition.Circuit g -> {
                for (int i : new int[]{-2, 2}) for (int z = -14; z <= -7; z++) b.inlay(i, z, z % 3 == 0 ? GOLD : DARK);
                for (int x = -8; x <= 6; x++) b.inlay(x, -2, x % 2 == 0 ? COPPER : TRIM);
                for (int i : new int[]{-8, 8}) for (int z = -4; z <= 3; z++) b.inlay(i, z, COPPER);
            }
            case SideExpedition.Badge g -> {
                border(b, -10, -6, 11, 5, BLUE);
                border(b, 0, -6, 11, 5, ORANGE);
                border(b, -2, 2, 5, 4, WHITE);
                for (int i : SideExpedition.Badge.X) b.inlay(i, -2, WHITE);
            }
            case SideExpedition.Balloon g -> {
                border(b, -2, -5, 11, 11, TRIM);
                for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                    int d = x * x + z * z;
                    if (d >= 12 && d <= 19) b.inlay(3 + x, z, d % 2 == 0 ? CYAN : WHITE);
                }
                for (int z = -3; z <= 3; z++) b.inlay(7, z, GOLD);
            }
            case SideExpedition.Rover g -> {
                for (int x = -10; x <= 11; x++) for (int z : new int[]{-3, -1}) {
                    b.inlay(x, z, x % 4 == 0 ? METAL : DARK);
                }
                border(b, -11, -5, 6, 7, TRIM);
            }
            case SideExpedition.Passage g -> {
                border(b, 1, -10, 7, 19, TRIM);
                for (int x = 2; x <= 6; x++) {
                    b.inlay(x, 7, GOLD);
                    b.inlay(x, -9, GREEN);
                }
            }
            case SideStations.Beacons g -> {
                for (int x : new int[]{-6, 0, 6}) {
                    border(b, x - 2, -6, 5, 5, DARK);
                    for (int i = 1; i < 5; i++) b.inlay(x, -6 - i, i % 2 == 0 ? CYAN : TRIM);
                }
                for (int x = -7; x <= 7; x++) b.inlay(x, -11, COPPER);
            }
            case SideStations.Lighthouse g -> {
                border(b, -3, -9, 8, 7, DARK);
                for (int z = -3; z <= 4; z++) b.inlay(3, z, z % 2 == 0 ? GOLD : TRIM);
                b.inlay(0, -4, GOLD);
            }
            case SideStations.Bridge g -> {
                for (int z : new int[]{-11, -4}) for (int x = -10; x <= 10; x++) {
                    b.inlay(x, z, Math.abs(x) <= 2 ? GOLD : (x & 1) == 0 ? DARK : WHITE);
                }
                for (var p : g.controls) border(b, p.x() - 1, p.z() - 1, 3, 3, p.z() > 0 ? TRIM : COPPER);
            }
            case SideStations.Clinic g -> {
                border(b, -7, -6, 15, 5, WHITE);
                border(b, -7, 3, 15, 3, CYAN);
                for (int x : new int[]{-5, 0, 5}) for (int z = -2; z <= 3; z++) {
                    if (x != 0 || z != 0) b.inlay(x, z, z % 2 == 0 ? CYAN : WHITE);
                }
                for (int i = -1; i <= 1; i++) {
                    b.inlay(-9 + i, 0, CYAN);
                    b.inlay(-9, i, CYAN);
                    b.inlay(9 + i, 0, CYAN);
                    b.inlay(9, i, CYAN);
                }
            }
            case SideStations.Vents g -> {
                for (int x = -9; x <= 9; x++) {
                    b.inlay(x, -7, x % 3 == 0 ? ORANGE : ROCK);
                    b.inlay(x, -10, BLACK);
                    if (x % 2 == 0) b.inlay(x, -6, DARK);
                }
            }
            case SideStations.Haul g -> {
                for (int x = -10; x <= 10; x++) {
                    b.inlay(x, -4, x % 4 == 0 ? GOLD : TRIM);
                    b.inlay(x, -8, DARK);
                }
                border(b, -3, -2, 7, 6, COPPER);
            }
            case SideSurvey.Fissure g -> {
                for (int side : new int[]{-1, 1}) {
                    for (int z = -10; z <= -4; z++) b.inlay(side * 3, z, z % 2 == 0 ? GOLD : DARK);
                    border(b, side * 6 - 2, -9, 5, 5, CYAN);
                }
                for (int x = -3; x <= 3; x++) b.inlay(x, -3, TRIM);
            }
            case SideSurvey.Coolant g -> {
                for (int x = -8; x <= 8; x++) b.inlay(x, -8, x % 3 == 0 ? WHITE : CYAN);
                for (int x : new int[]{-5, 0, 5}) {
                    border(b, x - 2, -7, 5, 5, TRIM);
                    b.inlay(x, -7, CYAN);
                    for (int z = -3; z <= -1; z++) b.inlay(x, z, COPPER);
                }
            }
            case SideSurvey.Trail g -> {
                for (var p : g.controls) {
                    b.inlay(p.x() - 1, p.z(), TRIM);
                    b.inlay(p.x() + 1, p.z(), TRIM);
                    b.inlay(p.x(), p.z() - 1, DARK);
                }
                border(b, g.cache.x() - 1, g.cache.z() - 1, 3, 3, DARK);
            }
            case SideSurvey.Probe g -> {
                for (var p : g.controls) {
                    border(b, p.x() - 2, p.z() - 2, 5, 5, CYAN);
                    for (int v : new int[]{-1, 1}) {
                        b.inlay(p.x() + v, p.z(), WHITE);
                        b.inlay(p.x(), p.z() + v, WHITE);
                    }
                }
            }
            case SideSurvey.Radio g -> {
                border(b, -6, -6, 13, 10, TRIM);
                for (int x = -4; x <= 4; x++) b.inlay(x, -4, x % 2 == 0 ? COPPER : TRIM);
                for (int x : new int[]{-2, -1, 1, 2}) b.inlay(x, -2, DARK);
            }
            case SideSurvey.Ferry g -> {
                for (int z : new int[]{-11, -4}) for (int x = -10; x <= 10; x++) {
                    b.inlay(x, z, Math.abs(x) < 2 ? GOLD : (x & 1) == 0 ? DARK : CYAN);
                }
                for (int x : new int[]{-2, 2}) for (int i = 1; i <= 3; i++) {
                    b.inlay(x, -11 - i, WHITE);
                    b.inlay(x, -4 + i, WHITE);
                }
            }
            default -> throw new IllegalArgumentException("Unknown side markings");
        }
    }

    private static void box(SideBlueprint b, int id, Tile c, double x, double y, double z,
                            double width, double height, double depth) {
        b.part(id, c, x, y, z, width, height, depth, 0, 0);
    }
    private static void guide(SideBlueprint b, double x, double y, double z, long t) {
        // Two small illuminated chevrons on the actual standing cell, never on an inaccessible console.
        double p = .045 + .008 * Math.sin((t % 32) * Math.PI / 16);
        b.part(30, LIGHT, x - .18, y + p, z, .12, .035, .64, 36, 0);
        b.part(31, LIGHT, x + .18, y + p, z, .12, .035, .64, -36, 0);
        if (t % 16 < 4) b.puff(GUIDE, x, y + .22, z, 2, .12);
    }

    static void fittings(SideBlueprint b, SideGame game, long t) {
        switch (game) {
            case SideExpedition.Fan g -> {
                for (int i = 0; i < 4; i++) {
                    double a = Math.PI * i / 2;
                    int x = (int) Math.round(-Math.sin(a) * 2);
                    int z = (int) Math.round(Math.cos(a) * 2);
                    b.part(15 + i, i == g.wind ? LIGHT : COPPER, x, 1.09, -5 + z, 2.6, .18, .42, i * 90, 0);
                }
                box(b, 19, DARK, -5, 2.67, -4, 1.16, .28, 1.16);
                box(b, 20, LIGHT, -5, 3.48, -4, .24, .24, .24);
                if (!g.done()) guide(b, 0, 0, 1, t);
            }
            case SideExpedition.Circuit g -> {
                for (int i = 0; i < 3; i++) {
                    int x = g.point(i).x();
                    box(b, 15 + i, DARK, x, .58, -2.49, .78, .56, .05);
                    box(b, 18 + i, g.connected() > i ? LIGHT : RED, x, .65, -2.45, .6, .14, .06);
                }
                for (int i : new int[]{-1, 1}) {
                    box(b, 22 + i, GOLD, i * 1.69, 1.5, -5.47, .26, 3, .08);
                    box(b, 25 + i, TRIM, i * 2.04, 3.47, -5.47, .43, .47, .11);
                }
                box(b, 28, g.done() ? GREEN : ORANGE, 0, 3.52, -5.46, 3.55, .27, .11);
                b.text(24, 0, 3.95, -6, g.done() ? "近路开放" : "北门失电");
                if (!g.done() && g.connected() < 3) guide(b, g.point(g.connected()).x(), 0, -2, t);
            }
            case SideExpedition.Badge g -> {
                for (int i = 0; i < 6; i++) {
                    double x = SideExpedition.Badge.X[i];
                    box(b, 15 + i, DARK, x, .68, -3.476, .81, .27, .064);
                    box(b, 21 + i, g.card == i ? RED : WHITE, x + .29, 1.51, -3.43, .1, .44, .14);
                }
                box(b, 27, METAL, 0, .55, 3.51, .74, .25, .08);
                box(b, 28, g.done() ? GREEN : BLUE, 0, .55, 3.57, .5, .08, .08);
                if (!g.read) guide(b, 0, 0, 1, t);
                else if (!g.done() && g.card >= 0) {
                    if (g.card == g.correct) guide(b, 0, 0, 4, t);
                    else guide(b, SideExpedition.Badge.X[g.card], 0, -3, t);
                }
            }
            case SideExpedition.Balloon g -> {
                double height = 2.6 + g.length;
                for (int i : new int[]{-1, 1}) {
                    box(b, 16 + i, METAL, 3 + i * .68, height + .53, 0, .09, 1.09, .11);
                    box(b, 19 + i, TRIM, 3 + i * .74, 1.45, 0, .16, 1.01, .89);
                }
                box(b, 21, WHITE, 3, height + 1.1, 0, .17, 1.8, 1.78);
                box(b, 22, TRIM, 7, 6.1, 0, .26, 12.2, .26);
                box(b, 23, GREEN, 7, 4.22 + g.min, 0, .46, 1.93, .46);
                box(b, 24, LIGHT, 7, 12.26, 0, .45, .3, .45);
                b.text(24, 7, 4.14 + g.min, 0, "接收高度");
                if (!g.done()) guide(b, 0, 0, 1, t);
            }
            case SideExpedition.Rover g -> {
                for (int i = 0; i < 6; i++) {
                    double x = g.x + (i % 3 - 1) * .6;
                    box(b, 15 + i, METAL, x, .25, i < 3 ? -2.72 : -1.28, .31, .31, .09);
                }
                box(b, 21, DARK, g.x + .2, .99, -2, .6, .33, .71);
                box(b, 22, LIGHT, g.x + .89, .62, -2, .08, .12, .91);
                box(b, 23, COPPER, g.x - .67, 1.34, -1.83, .06, .6, .06);
                if (!g.done()) {
                    int x = g.cleared == 3 ? g.x + 1 : g.point((g.cleared & 1) == 0 ? 0 : 1).x();
                    guide(b, x, 0, -1, t);
                }
            }
            case SideExpedition.Passage g -> {
                for (int i = 0; i < 5; i++) {
                    box(b, 15 + i, TRIM, 4, 3.22, 4 - i * 3, 5.1, .4, .34);
                    box(b, 20 + i, g.gate > i ? GREEN : g.alarmUntil > t ? RED : LIGHT,
                            4, 3, 4 - i * 3, 2.4, .075, .26);
                }
                if (!g.done()) guide(b, 4, 0, g.runner == null ? 6 : 4 - g.gate * 3, t);
            }
            case SideStations.Beacons g -> {
                for (int i = 0; i < 3; i++) {
                    int x = g.point(i).x();
                    boolean on = g.flashing(i, t);
                    box(b, 15 + i, TRIM, x, .25, -4, 1.24, .49, 1.24);
                    box(b, 18 + i, METAL, x, 1.44, -4, 1.2, .17, 1.2);
                    box(b, 21 + i, on ? LIGHT : CYAN, x, 2.5, -4, 1.26, .29, 1.26);
                    box(b, 24 + i, DARK, x, 3.15, -4, .79, .27, .79);
                }
                if (!g.done() && g.offline >= 0) guide(b, g.point(g.offline).x(), 0, -3, t);
            }
            case SideStations.Lighthouse g -> {
                for (int i : new int[]{-1, 1}) {
                    box(b, 16 + i, GOLD, 2 * i, 5.5, -5.44, .66, .64, .10);
                    box(b, 19 + i, METAL, 2 * i, 2.5, -8, 1.09, .49, 1.09);
                    box(b, 22 + i, DARK, .57 * i, 7, -7, .14, 2.16, .82);
                }
                box(b, 24, g.done() ? LIGHT : GOLD, 0, 8.09, -7, 1.81, .17, 1.43);
                box(b, 25, BLACK, 0, 8.21, -7, 1.33, .11, 1.12);
                if (!g.done()) {
                    guide(b, 0, 0, -4, t);
                    b.text(24, 0, 1.86, -4.5, "维护梯  ↑");
                }
            }
            case SideStations.Bridge g -> {
                for (int i : new int[]{-1, 1}) {
                    box(b, 16 + i, DARK, 5 * i, .11, -2, 1.54, .2, 1.49);
                    box(b, 19 + i, g.load(i < 0 ? 0 : 1) == 3 ? GREEN : GOLD, 5 * i, 1.04, -2, 1.25, .09, 1.25);
                    box(b, 22 + i, COPPER, 2.1 * i, .075, -4.2, .66, .15, .54);
                    if (g.deck > 0) box(b, 25 + i, TRIM, 2.13 * i, .12, -4.5 - g.deck / 2., .16, .22, g.deck);
                }
                if (!g.done() && g.lowering < 0) {
                    for (int i = 0; i < 3; i++) if (g.tray[i] == SideStations.Bridge.HOME) {
                        guide(b, g.point(i).x(), 0, 4, t);
                        break;
                    }
                }
            }
            case SideStations.Clinic g -> {
                for (int i = 0; i < 3; i++) {
                    int x = g.point(i).x();
                    box(b, 15 + i, WHITE, x, 2.85, -5, 1.71, .36, 1.46);
                    box(b, 18 + i, CYAN, x, 3.08, -5, 1.08, .1, .32);
                    box(b, 21 + i, CYAN, x, 3.08, -5, .32, .1, 1.08);
                    if (!g.used(i) && i != g.wrong) {
                        box(b, 24 + i, DARK, x, 1.32, 4.26, .43, .17, .08);
                        box(b, 27 + i, CYAN, x, .67, 4.26, .48, .12, .08);
                    }
                }
                if (g.wrong >= 0) guide(b, g.point(g.wrong).x(), 0, -3, t);
                else if (!g.treated) guide(b, 0, 0, 1, t);
            }
            case SideStations.Vents g -> {
                for (int i = 0; i < 3; i++) {
                    int x = g.point(i).x();
                    for (int j = 0; j < 2; j++) {
                        b.part(15 + 2 * i + j, ROCK, x + (j == 0 ? -1 : 1), 1.36, -8.47, .61, 1.35, 1.1, 0, 27);
                    }
                    box(b, 21 + i, DARK, x, 1.28, -9, 2.33, .55, .67);
                    box(b, 24 + i, g.done() && g.active == i ? GREEN : ORANGE, x, 1.42, -8.63, 1.46, .13, .11);
                }
                if (g.wrong >= 0) guide(b, g.point(g.wrong).x(), 0, -7, t);
            }
            case SideStations.Haul g -> {
                for (int i = 0; i < 4; i++) {
                    double x = g.point(i).x();
                    b.part(15 + i, METAL, x - .6, 1.09, -7.05, 1.65, .17, .94, -21 + i * 7, 9);
                    box(b, 19 + i, GOLD, x, .77, -5.46, .79, .11, .09);
                    if (g.stock[i] != 0) box(b, 23 + i, TRIM, x, 1 + g.stock[i] * .19,
                            -6, .23, g.stock[i] * .39, .96);
                }
                if (!g.done()) {
                    if (g.held() > 0) guide(b, 0, 0, 1, t);
                    else for (int i = 0; i < 4; i++) if (g.stock[i] > 0) {
                        guide(b, g.point(i).x(), 0, -5, t);
                        break;
                    }
                }
            }
            case SideSurvey.Fissure g -> {
                for (int i = 0; i < 2; i++) {
                    int x = g.point(i).x();
                    b.part(15 + i, GLASS, x, 1.44, -8, .39, .38, 1.34, i == 0 ? 80 : -80, 9);
                    box(b, 17 + i, (g.views & (1 << i)) == 0 ? GOLD : GREEN, x, 1, -8, .59, .3, .42);
                    for (int s : new int[]{-1, 1}) box(b, 21 + s + i * 3, METAL, x + s * .42, .57, -8, .11, 1.12, .18);
                }
                if (!g.done()) {
                    box(b, 27, LIGHT, 0, .59, -7, .29, .31, .29);
                    guide(b, g.point((g.views & 1) == 0 ? 0 : 1).x(), 0, -7, t);
                }
            }
            case SideSurvey.Coolant g -> {
                for (int i = 0; i < 3; i++) {
                    int x = g.point(i).x();
                    box(b, 15 + i, DARK, x, 5, -5, 1.51, .32, 1.51);
                    box(b, 18 + i, TRIM, x, 1.22, -5, 1.36, .56, 1.36);
                    box(b, 21 + i, g.ready(i) ? GREEN : g.temperature[i] > 54 ? RED : BLUE, x, 2.6, -5, 1.14, .18, 1.14);
                    box(b, 24 + i, BLACK, x, 6, -5, 1.42, .14, 1.42);
                    box(b, 27 + i, TRIM, x, 6.09, -5, .63, .08, .63);
                }
                for (int i = 0; i < 3; i++) if (!g.ready(i)) {
                    guide(b, g.point(i).x(), 0, -3, t);
                    break;
                }
            }
            case SideSurvey.Trail g -> {
                for (int i = 0; i < 7; i++) {
                    var p = g.point(i);
                    int key = i < 5 ? 15 + i : 16 + i;
                    box(b, key, WHITE, p.x() - .21, .028, p.z() + .52, .2, .039, .15);
                    if (i < 5) box(b, 23 + i, WHITE, p.x() + .21, .028, p.z() + .17, .2, .039, .15);
                }
                if (!g.done() && (g.lost || g.next == 0)) {
                    var last = g.point(Math.max(0, g.next - 1));
                    guide(b, last.x(), 0, last.z() + 1, t);
                }
            }
            case SideSurvey.Probe g -> {
                if (!g.done()) {
                    int i = SideSurvey.Probe.station(t);
                    var a = g.point(i);
                    var next = g.point((i + 1) % 3);
                    double f = SideSurvey.Probe.drift(t);
                    double x = a.x() + f * (next.x() - a.x()), z = a.z() + f * (next.z() - a.z());
                    double y = 1.62 + 1.58 * Math.sin(f * Math.PI);
                    for (int s : new int[]{-1, 1}) {
                        box(b, 16 + s, TRIM, x + s * .49, y, z, .44, .22, .38);
                        box(b, 19 + s, LIGHT, x + s * .61, y - .16, z, .16, .12, .17);
                    }
                    guide(b, next.x(), 0, next.z(), t);
                    if (SideSurvey.Probe.phase(t) < 40) b.text(24, a.x(), 2.44, a.z(), "接收窗口");
                }
            }
            case SideSurvey.Radio g -> {
                for (int i = 0; i < 4; i++) {
                    int x = i * 2 - 3;
                    box(b, 15 + i, METAL, x, .73, -2.46, .81, .09, .09);
                    box(b, 19 + i, METAL, x, .44, -2.46, .81, .09, .09);
                    box(b, 23 + i, DARK, x, 2.06, -3, 1.22, .12, 1.14);
                }
                box(b, 27, TRIM, 0, 2.39, -3, 7.28, .54, .31);
                box(b, 28, g.listening ? GREEN : ORANGE, 0, 2.46, -2.82, 5.11, .12, .08);
                if (!g.done()) guide(b, 0, 0, 1, t);
            }
            case SideSurvey.Ferry g -> {
                for (int i : new int[]{-1, 1}) {
                    box(b, 16 + i, COPPER, 2.21 * i, -1.18, -7.5, .21, .18, 6.16);
                    box(b, 19 + i, METAL, 1.54 * i, -.42, g.z, .26, .56, 2.64);
                    box(b, 22 + i, LIGHT, 1.43 * i, .92, g.z, .11, .13, 2.9);
                }
                for (int i = 0; i < 2; i++) {
                    int z = g.point(i).z();
                    box(b, 24 + i, TRIM, 3, 1.98, z, 1.23, .21, 1.23);
                    box(b, 26 + i, METAL, 3, .42, z, 1.18, .25, 1.18);
                }
                if (g.phase == SideSurvey.Ferry.Phase.BOARD) guide(b, 0, 0, g.z, t);
                else if (g.phase == SideSurvey.Ferry.Phase.CHOOSE) guide(b, 3, 0, -3, t);
            }
            default -> throw new IllegalArgumentException("Unknown station fittings");
        }
    }
}
