package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.server.SideGame.Point;

import static com.myhd2.hd2mission.server.SideBlueprint.Tile.*;
import static com.myhd2.hd2mission.server.SideGame.PANEL;

/**
 * Original  station geometry in local block units. North is -Z. The play surface is y=-1.
 * Solids, non-colliding moving parts and very short labels are authored separately so that
 * interpolation never opens a passage or creates a floor on the authoritative side.
 */
abstract class SideBlueprint {
    enum Tile { AIR, METAL, TRIM, DARK, GLASS, CRATE, COPPER, ROCK, LIGHT, GREEN, BLUE, CYAN,
        GOLD, ORANGE, RED, WHITE, BLACK, LADDER, DECK }
    enum Puff { MIST, VENT, SPORE, DUST, SPARK, GUIDE, STEAM, PULSE }
    enum Stock { AMMO, STIM, GRENADE }

    abstract void tile(int x, int y, int z, Tile tile);
    abstract void part(int id, Tile tile, double x, double y, double z,
                       double width, double height, double depth, double yaw, double pitch);
    abstract void text(int id, double x, double y, double z, String label);
    abstract void puff(Puff type, double x, double y, double z, int count, double spread);
    abstract void stock(int i, Point point, Stock kind);
    /** Decorative ground inlay only. Never fills a gap or changes headroom. */
    void inlay(int x, int z, Tile tile) { tile(x, -1, z, tile); }

    private void sign(int key, Point at, double y, String label) {
        text(key, at.x(), at.y() + y, at.z(), label);
    }
    private void block(Point at, Tile block) {
        tile(at.x(), at.y(), at.z(), block);
    }
    private void plate(Point at, Tile block) {
        tile(at.x(), at.y() - 1, at.z(), block);
    }
    private void box(int id, Tile tile, double x, double y, double z, double w, double h, double d) {
        part(id, tile, x, y, z, w, h, d, 0, 0);
    }
    private void light(int x, int y, int z, boolean lit) {
        tile(x, y, z, lit ? LIGHT : TRIM);
    }

    final void draw(SideGame game, long tick, boolean structure) {
        if (structure) {
            SideDressing.floor(this, game);
            for (var p : game.controls) if (!p.equals(PANEL) && !(game instanceof SideSurvey.Ferry)) {
                if (p.y() == 0) plate(p, GOLD);
            }
        }
        switch (game) {
            case SideExpedition.Fan g -> fan(g, tick, structure);
            case SideExpedition.Circuit g -> circuit(g, structure);
            case SideExpedition.Badge g -> lockers(g, structure);
            case SideExpedition.Balloon g -> balloon(g, tick, structure);
            case SideExpedition.Rover g -> rover(g, tick, structure);
            case SideExpedition.Passage g -> passage(g, tick, structure);
            case SideStations.Beacons g -> beacons(g, tick, structure);
            case SideStations.Lighthouse g -> tower(g, tick, structure);
            case SideStations.Bridge g -> bridge(g, structure);
            case SideStations.Clinic g -> clinic(g, structure);
            case SideStations.Vents g -> vents(g, structure);
            case SideStations.Haul g -> salvage(g, structure);
            case SideSurvey.Fissure g -> fissure(g, structure);
            case SideSurvey.Coolant g -> cooling(g, structure);
            case SideSurvey.Trail g -> trail(g, structure);
            case SideSurvey.Probe g -> probe(g, tick, structure);
            case SideSurvey.Radio g -> radio(g, tick, structure);
            case SideSurvey.Ferry g -> ferry(g, structure);
            default -> throw new IllegalArgumentException("Unknown side equipment");
        }
        SideDressing.fittings(this, game, tick);
    }

    private void fan(SideExpedition.Fan g, long t, boolean build) {
        if (build) {
            for (int i = -2; i <= 2; i++) for (int k = -2; k <= 2; k++) {
                int ring = Math.max(Math.abs(i), Math.abs(k));
                tile(i, 0, -5 + k, ring == 2 ? METAL : DARK);
            }
            for (int i = 0; i < 3; i++) tile(-5, i, -4, TRIM);
            for (int s : new int[]{-1, 1}) {
                for (int z = 1; z < 12; z++) tile(s * 4, -1, z, z % 3 == 0 ? WHITE : DARK);
            }
        }
        double direction = g.wind * Math.PI / 2;
        double ux = -Math.sin(direction), uz = Math.cos(direction);
        part(0, GOLD, -5, 3.2, -4, .3, .15, 2.6, -g.wind * 90, 0);
        box(1, ORANGE, -5 + ux * 1.3, 3.2, -4 + uz * 1.3, .58, .42, .58);
        text(0, -5, 3.7, -4, "风向  " + SideExpedition.Fan.CARDINAL[g.wind]);
        double angle = g.facing == -1 ? 0 : (t % 120) * (g.venting() ? 9 : -9);
        for (int k = 0; k < 2; k++) part(2 + k, METAL, 0, 1.25, -5, .46, .18, 3.7, angle + k * 90, 0);
        box(4, g.venting() ? GREEN : ORANGE, 0, 1.42, -5, .72, .36, .72);
        if (!g.done()) {
            puff(Puff.SPORE, 0, 1.6, 0, 17, 3.8);
            boolean reverse = g.facing >= 0 && !g.venting();
            double travel = (t % 24) / 4d;
            double d = reverse ? 6 - travel : travel;
            if (g.facing >= 0) puff(reverse ? Puff.DUST : Puff.VENT, ux * d, 1.8, -5 + uz * d, 5, .38);
            text(1, 0, 2.4, -5, reverse ? "逆流" : g.venting() ? "排雾中" : "排风扇");
        }
    }

    private void circuit(SideExpedition.Circuit g, boolean build) {
        if (build) {
            for (int x = -10; x <= 10; x++) for (int y = 0; y <= 3; y++) {
                if (Math.abs(x) > 1 || y == 3) tile(x, y, -6, y == 3 ? TRIM : y == 1 ? GLASS : DARK);
            }
            for (var p : g.controls) block(p, METAL);
        }
        for (int x = -1; x <= 1; x++) for (int y = 0; y <= 2; y++) {
            tile(x, y, -6, g.done() ? AIR : y == 1 ? ORANGE : TRIM);
        }
        light(0, 3, -6, g.done());
        for (int i = 0; i < 3; i++) {
            var p = g.point(i);
            boolean aligned = g.gears[i] == g.required[i];
            part(i, aligned ? GREEN : COPPER, p.x(), 1.09, -3, .23, .16, .89, g.gears[i] * 60, 0);
            sign(i, p, 1.45, "接点 " + g.gears[i] + " / " + g.required[i]);
            int end = i == 2 ? 5 : g.point(i + 1).x();
            for (int x = p.x(); x < end; x++) tile(x, -1, -4, g.connected() > i ? LIGHT : COPPER);
        }
    }

    private void lockers(SideExpedition.Badge g, boolean build) {
        for (int i = 0; i < 6; i++) {
            var p = g.point(i + 1);
            if (build) {
                block(p, TRIM);
                block(p.up(), i < 3 ? BLUE : ORANGE);
            }
            sign(i, p, 2.35, SideExpedition.Badge.number(i));
            if (!g.done() && g.card != i) box(i, WHITE, p.x(), 1.2, p.z() + .53, .45, .33, .07);
        }
        if (build) block(SideExpedition.Badge.PRIVATE, WHITE);
        block(SideExpedition.Badge.PRIVATE.up(), g.done() ? AIR : METAL);
        sign(7, SideExpedition.Badge.PRIVATE, 2.4, g.done() ? "已解锁" : "个人柜");
        if (g.done()) stock(0, new Point(2, 3), Stock.STIM);
    }

    private void balloon(SideExpedition.Balloon g, long t, boolean build) {
        if (build) for (int x = 2; x <= 4; x++) tile(x, 0, 0, x == 3 ? DARK : TRIM);
        double y = 2.6 + g.length;
        box(0, DARK, 3, 1 + (y - 1) / 2, 0, .06, y - 1, .06);
        box(1, TRIM, 3, y, 0, .64, .55, .64);
        box(2, g.good() ? CYAN : ORANGE, 3, y + 1.12, 0, 1.75, 1.78, 1.75);
        box(3, WHITE, 3, y + 1.1, 0, 1.77, .28, 1.77);
        box(4, WHITE, 3, y + 1.95, 0, 1.22, .51, 1.22);
        part(5, COPPER, 3, 1.4, 0, 1.17, .43, .72, 0, g.length * 74);
        text(0, 3, 1.95, 0, "缆绳 " + g.length + " 米");
        if (g.squall(t)) puff(Puff.DUST, 0, 2.3, 0, 22, 5);
        if (g.done()) text(1, 0, 2.15, 0, (g.squall(t) ? "转晴 " : "灰暴 ") + (g.next(t) + 19) / 20 + " 秒");
    }

    private void rover(SideExpedition.Rover g, long t, boolean build) {
        if (build) for (int x = -9; x <= 10; x++) tile(x, -1, -2, x % 2 == 0 ? GOLD : TRIM);
        for (int i = 0; i < 2; i++) {
            var p = g.point(i);
            boolean blocked = (g.cleared & 1 << i) == 0;
            block(p, blocked ? ROCK : AIR);
            if (blocked) sign(i, p, 1.5, "履带障碍");
        }
        box(0, DARK, g.x, .24, -2.53, 1.83, .5, .35);
        box(1, DARK, g.x, .24, -1.47, 1.83, .5, .35);
        box(2, GOLD, g.x, .59, -2, 1.72, .54, 1.19);
        box(3, METAL, g.x - .34, 1.02, -2, .74, .38, .7);
        part(4, CYAN, g.x + .55, 1.09, -2, .15, .28, .87, (t % 180) * 2, 0);
        text(2, g.x, 1.76, -2, g.done() ? "巡线中" : "勘探机");
        if (g.done()) puff(Puff.GUIDE, 9, 3.45, -10, 3, .42);
    }

    private void passage(SideExpedition.Passage g, long t, boolean build) {
        if (build) for (int x : new int[]{2, 6}) for (int z = -9; z <= 7; z++) {
            tile(x, 0, z, TRIM);
            tile(x, 1, z, GLASS);
        }
        for (int i = 0; i < 5; i++) {
            int z = 4 - i * 3;
            boolean passed = g.done() || g.gate > i;
            Tile color = t < g.alarmUntil ? RED : passed ? GREEN : CYAN;
            tile(2, 2, z, color);
            tile(6, 2, z, color);
            for (int x = 3; x <= 5; x++) tile(x, -1, z, color);
            if (!passed) box(i, color, 4, .37, z, 3.05, .048, .07);
        }
        sign(0, SideExpedition.Passage.ENTRY, 2.85, g.done() ? "警报解除" : t < g.alarmUntil ? "触发警报" : "南端入口 · 潜行向北");
    }

    private void beacons(SideStations.Beacons g, long t, boolean build) {
        for (int i = 0; i < 3; i++) {
            var p = g.point(i);
            if (build) {
                block(p, DARK);
                tile(p.x(), 1, p.z(), GLASS);
            }
            boolean lit = g.flashing(i, t);
            light(p.x(), 2, p.z(), lit);
            if (lit) puff(Puff.PULSE, p.x(), 3.2, p.z(), 4, .25);
            if (g.done() && i == g.falseIndex) continue;
            String label = "信标 " + (i + 1);
            if (i == g.offline) label += " · 失电";
            else if ((g.inspected & 1 << i) != 0) label += " · " + (g.period(i) * 50) + " 毫秒";
            sign(i, p, 3.45, label);
        }
    }

    private void tower(SideStations.Lighthouse g, long t, boolean build) {
        if (build) {
            for (int y = 0; y < 6; y++) {
                tile(0, y, -6, METAL);
                tile(0, y, -5, LADDER);
                tile(3, y, 1 - y, y % 2 == 0 ? TRIM : GOLD);
            }
            for (int x = -2; x <= 3; x++) for (int z = -8; z <= -6; z++) tile(x, 5, z, TRIM);
            tile(3, 5, -5, GOLD);
            for (int x : new int[]{-2, 2}) for (int y = 0; y <= 4; y++) tile(x, y, -8, METAL);
        }
        block(SideStations.Lighthouse.LIGHT, g.done() ? LIGHT : DARK);
        block(SideStations.Lighthouse.LIGHT.up(), g.done() ? LIGHT : GLASS);
        sign(0, SideStations.Lighthouse.LIGHT, 2.6, g.done() ? "引路灯" : "塔顶开关");
        if (g.done()) {
            for (int z = -4; z <= 14; z += 2) light(-2, -1, z, true);
            part(0, LIGHT, 0, 8.27, -7, .31, .29, 4, t % 180 * 2, 0);
            puff(Puff.GUIDE, 0, 9 + t % 32 * .2, -7, 3, .2);
        }
    }

    private void bridge(SideStations.Bridge g, boolean build) {
        for (int i = 0; i < 3; i++) {
            var p = g.point(i);
            if (build) block(p, TRIM);
            sign(i, p, 2.2, "重量 " + (i + 1));
            if (g.tray[i] == SideStations.Bridge.HELD) continue;
            int x = g.tray[i] == -1 ? p.x() : g.tray[i] == 0 ? -5 : 5;
            int z = g.tray[i] == -1 ? p.z() : -2;
            double y = 1.23;
            if (g.tray[i] >= 0) for (int j = 0; j < i; j++) if (g.tray[j] == g.tray[i]) y += .44;
            box(i, i == 0 ? WHITE : i == 1 ? GOLD : COPPER, x, y, z, .57 + i * .17, .43, .57 + i * .17);
        }
        for (int i = 0; i < 2; i++) {
            var p = g.point(i + 3);
            if (build) block(p, COPPER);
            sign(i + 3, p, 2.65, (i == 0 ? "西秤 " : "东秤 ") + g.load(i) + "/3");
        }
        for (int i = 0; i < g.deck; i++) for (int x = -2; x <= 2; x++) tile(x, -1, -5 - i, Math.abs(x) == 2 ? GOLD : DECK);
        if (g.deck < 6) part(3, TRIM, 0, 1.35, -4.65, 4.9, .22, .22, 0, 0);
    }

    private void clinic(SideStations.Clinic g, boolean build) {
        for (int i = 0; i < 3; i++) {
            var p = g.point(i);
            if (build) {
                block(p, WHITE);
                tile(p.x(), 0, -5, WHITE);
                tile(p.x(), 1, -5, GLASS);
            }
            sign(i, p, 2.25, SideStations.Clinic.ZONES[i] + "舱 " + (31 + i * 2) + "°C");
            tile(p.x(), 2, -5, g.wrong == i ? RED : g.used(i) ? LIGHT : CYAN);
            if (g.used(i) || g.wrong == i) {
                box(i, ORANGE, p.x(), 1.21, p.z(), .84, .34, .78);
                box(i + 3, GLASS, p.x(), 1.62, p.z(), .94, .19, .91);
            } else {
                box(i, METAL, p.x(), .52, 4, .68, 1.04, .51);
                box(i + 3, WHITE, p.x(), 1.32, 4, .51, .51, .51);
            }
        }
        if (g.done()) sign(3, PANEL, 2.2, g.treated ? "救护已使用" : "靠近中控启动团队治疗");
        else sign(3, PANEL, 2.2, "当前伤员 " + g.temperature() + "°C");
    }

    private void vents(SideStations.Vents g, boolean build) {
        if (build) {
            for (Point landing : new Point[]{new Point(-5, 0), new Point(5, 0), new Point(0, 5)}) {
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) == 2) tile(landing.x() + x, -1, landing.z() + z, GOLD);
                }
            }
        }
        for (int i = 0; i < 3; i++) {
            var p = g.point(i);
            if (build) for (int x = -1; x <= 1; x++) {
                tile(p.x() + x, 0, -9, ROCK);
                if (x != 0) tile(p.x() + x, 0, -8, DARK);
            }
            boolean sealed = i == g.active && g.done();
            block(p, sealed ? METAL : g.wrong == i ? RED : BLACK);
            if (sealed || g.wrong == i) box(i, sealed ? GREEN : RED, p.x(), 1.23, -8, .84, .46, .84);
            if (i == g.active && !sealed) puff(Puff.MIST, p.x(), 1.36, -8, 6, .4);
        }
    }

    private void salvage(SideStations.Haul g, boolean build) {
        for (int i = 0; i < 4; i++) {
            var p = g.point(i);
            if (build) {
                block(p, DARK);
                tile(p.x() - 1, 0, -7, ROCK);
                tile(p.x(), 0, -7, ROCK);
                tile(p.x(), 1, -7, TRIM);
            }
            for (int k = 0; k < g.stock[i]; k++) box(i * 3 + k, CRATE, p.x(), 1.2 + k * .39, -6, .91, .38, .91);
            sign(i, p, 2.52, "剩余 " + g.stock[i]);
        }
        text(4, 0, 2, 0, "物资柜 " + g.deposited + "/8");
        if (g.done()) {
            stock(0, new Point(-2, 0), Stock.AMMO);
            stock(1, new Point(2, 0), Stock.STIM);
            stock(2, new Point(0, 2), Stock.GRENADE);
        }
    }

    private void fissure(SideSurvey.Fissure g, boolean build) {
        for (int i = 0; i < 2; i++) {
            var p = g.point(i);
            if (build) tile(p.x(), 0, -8, TRIM);
            part(10 + i, METAL, p.x(), 1.13, -8, .23, .28, .89, i == 0 ? 90 : -90, 0);
            sign(i, p, 2.6, (g.views & 1 << i) == 0 ? "观测台" : "已测绘");
            if ((g.views & 1 << i) != 0) {
                for (int k = 1; k <= 5; k++) puff(Puff.GUIDE, p.x() * k / 6d, .44, -7, 1, .04);
            }
        }
        puff(Puff.GUIDE, 0, .55, -7, 7, .11);
        if (g.done()) {
            light(0, -1, -11, true);
            sign(2, SideSurvey.Fissure.EXIT, 1.6, "断层出口");
        }
    }

    private void cooling(SideSurvey.Coolant g, boolean build) {
        for (int i = 0; i < 3; i++) {
            var p = g.point(i);
            if (build) {
                block(p, COPPER);
                for (int y = 0; y <= 4; y++) tile(p.x(), y, -5, y == 3 ? WHITE : METAL);
            }
            int degrees = g.temperature[i];
            Tile color = g.ready(i) ? GREEN : degrees < 38 ? BLUE : RED;
            tile(p.x(), 5, -5, color);
            part(i, color, p.x(), 1.1, -4, .88, .19, .22, degrees * 3.6, 0);
            sign(i, p, 1.55, degrees + "°C");
            if (degrees > 54 && !g.done()) {
                puff(Puff.STEAM, p.x(), 6, -5, 7, .6);
                puff(Puff.STEAM, p.x(), 1.5, -2, 8, 1.4);
            }
        }
    }

    private void trail(SideSurvey.Trail g, boolean build) {
        for (int i = 0; i < 7; i++) {
            var p = g.point(i);
            if (build) plate(p, DARK);
            Tile tint = i < g.next ? GREEN : WHITE;
            box(i, tint, p.x() - .21, .025, p.z() + .17, .19, .035, .43);
            if (i < 5) box(10 + i, tint, p.x() + .21, .025, p.z() - .17, .19, .035, .43);
            if (i == 4) box(20, COPPER, p.x(), .15, p.z(), .44, .29, .36);
        }
        if (g.done()) {
            sign(0, g.cache, 1.6, "巡线员补给");
            stock(0, g.cache, Stock.AMMO);
        }
    }

    private void probe(SideSurvey.Probe g, long now, boolean build) {
        if (build) for (var p : g.controls) plate(p, BLUE);
        if (g.done()) {
            sign(0, PANEL, 1.8, g.expired ? "恢复常规探测" : "移动威胁扫描中");
            return;
        }
        int i = SideSurvey.Probe.station(now);
        var a = g.point(i);
        var b = g.point((i + 1) % 3);
        double f = SideSurvey.Probe.drift(now);
        double x = a.x() + f * (b.x() - a.x()), z = a.z() + f * (b.z() - a.z());
        double y = 1.62 + 1.58 * Math.sin(f * Math.PI);
        box(0, WHITE, x, y, z, .62, .53, .62);
        box(1, CYAN, x, y, z, .69, .19, .69);
        part(2, METAL, x, y + .4, z, .15, .1, 1.42, now % 36 * 10, 0);
        puff(Puff.GUIDE, x, y - .32, z, 3, .18);
        sign(0, b, 1.17, "下一站");
    }

    private void radio(SideSurvey.Radio g, long now, boolean build) {
        int current = g.listening ? g.answered - 1 : g.played - 1;
        for (int i = 0; i < 4; i++) {
            int x = -3 + 2 * i;
            if (build) tile(x, 0, -3, DARK);
            boolean show = g.done() || i == current && now < g.showUntil;
            light(x, 1, -3, show);
            if (show) sign(i, new Point(x, -3), 2.4, g.beat(i));
        }
        if (g.done()) {
            sign(4, PANEL, 2.4, SideSurvey.Radio.MESSAGE);
            stock(0, SideSurvey.Radio.SUPPLY, Stock.AMMO);
        }
    }

    private void ferry(SideSurvey.Ferry g, boolean build) {
        for (int i = 0; i < 2; i++) {
            var p = g.point(i);
            if (build) {
                block(p, BLUE);
                plate(p, CYAN);
            }
            boolean docked = (i == 0 ? SideSurvey.Ferry.SOUTH : SideSurvey.Ferry.NORTH) == g.z;
            light(p.x(), 1, p.z(), docked);
            sign(i, p, 2.26, (i == 0 ? "南岸" : "北岸") + (docked ? " · 已靠岸" : g.done() ? " · 等候叫船" : ""));
        }
        for (int x = -1; x <= 1; x++) for (int z = -10; z <= -5; z++) {
            boolean deck = Math.abs(z - g.z) <= 1;
            tile(x, -1, z, deck ? x == 0 ? GOLD : DECK : AIR);
        }
        box(0, TRIM, 0, -.59, g.z, 3.15, .47, 3.15);
        for (int i = 0; i < 2; i++) box(1 + i, GOLD, i == 0 ? -1.45 : 1.45, .43, g.z, .09, .86, 2.91);
    }
}
