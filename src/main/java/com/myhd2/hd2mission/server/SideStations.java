package com.myhd2.hd2mission.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Beacon field, tower, cargo bridge, treatment ward, seal vent and salvage depot. */
final class SideStations {
    private SideStations() {}

    static final class Beacons extends SideGame {
        final int falseIndex;
        int inspected;
        int offline = -1;
        boolean marked;

        Beacons(long seed) {
            super(row(-4, -6, 0, 6));
            falseIndex = Math.floorMod(seed, 3);
        }
        int source() { return (falseIndex + 1) % 3; }
        int period(int i) { return i == falseIndex || i == source() ? 32 : 22; }
        boolean flashing(int i, long now) {
            if (i == offline) return false;
            int phase = Math.floorMod(now, period(i));
            return phase < 4 || i == falseIndex && phase >= 8 && phase < 12;
        }
        @Override void advance(Round r) {
            if (done() || !r.occupied(PANEL, 23)) return;
            if (!marked) {
                r.pin(point(falseIndex));
                marked = true;
            }
            for (int i = 0; i < 3; i++) {
                if (flashing(i, r.now()) && !flashing(i, r.now() - 1)) r.cue(Cue.TAP, point(i));
            }
        }
        @Override boolean act(Round r, Player p, int i) {
            if (offline >= 0) {
                if (i != offline) return reject(r, p, "先在熄灭的真信标恢复供电");
                offline = -1;
                r.cue(Cue.POWER, point(i));
                return true;
            }
            if (!p.crouched()) {
                inspected |= 1 << i;
                String echo = i == falseIndex ? " · 有重复回波" : " · 单脉冲";
                r.tell(p.id(), "信标 " + (i + 1) + " · 周期 " + period(i) * 50 + " 毫秒" + echo);
                return true;
            }
            if (inspected != 7) return reject(r, p, "先逐台读取信标");
            offline = i;
            if (i == falseIndex) {
                r.pin(point(source()));
                complete();
            } else {
                r.cue(Cue.ERROR, point(i));
                r.tell(p.id(), "切断了真信标 · 再按一次复位");
            }
            return true;
        }
        @Override String hint() {
            return offline >= 0 ? "{key} 恢复熄灭的真信标"
                    : inspected == 7 ? "潜行 {key} 关闭双闪伪信标" : "{key} 比较三个信标的周期 " + Integer.bitCount(inspected) + "/3";
        }
        @Override int progress() { return Integer.bitCount(inspected) * 25; }
    }

    static final class Lighthouse extends SideGame {
        static final Point LIGHT = new Point(0, 6, -7);
        Lighthouse() { super(LIGHT); }
        @Override boolean act(Round r, Player p, int i) {
            if (!p.grounded() || Math.abs(p.y() - LIGHT.y()) > .35) return reject(r, p, "站上塔顶平台再接通");
            r.pin(LIGHT.up());
            r.cue(Cue.POWER, LIGHT);
            complete();
            return true;
        }
        @Override String hint() { return "沿维护梯或东侧阶梯登顶 · {key} 接通引路灯"; }
    }

    static final class Bridge extends SideGame {
        static final int HOME = -1, HELD = -2;
        final int[] tray = {HOME, HOME, HOME};
        final UUID[] carriers = new UUID[3];
        int deck;
        long lowering = -1;

        Bridge() {
            super(new Point(-6, 5), new Point(0, 5), new Point(6, 5), new Point(-5, -2), new Point(5, -2));
        }
        int load(int side) {
            int sum = 0;
            for (int i = 0; i < 3; i++) if (tray[i] == side) sum += i + 1;
            return sum;
        }
        int held(UUID actor) {
            for (int i = 0; i < 3; i++) if (actor.equals(carriers[i])) return i;
            return -1;
        }
        @Override boolean act(Round r, Player p, int i) {
            if (lowering >= 0) return reject(r, p, "桥面正在落下");
            int cargo = held(p.id());
            if (i >= 3 && cargo >= 0) {
                carriers[cargo] = null;
                tray[cargo] = i - 3;
                r.cue(Cue.TAP, point(i));
                if (load(0) == 3 && load(1) == 3) lowering = r.now();
                return true;
            }
            if (cargo >= 0) return reject(r, p, "先把手里货块送到任一侧称重台");
            int picked = -1;
            if (i < 3 && tray[i] == HOME) picked = i;
            if (i >= 3) for (int j = 0; j < 3; j++) if (tray[j] == i - 3) picked = j;
            if (picked == -1) return reject(r, p, "这里没有货块");
            tray[picked] = HELD;
            carriers[picked] = p.id();
            r.tell(p.id(), "搬运 " + (picked + 1) + " 单位 · 在北侧称重台放下");
            return true;
        }
        @Override void advance(Round r) {
            if (done()) return;
            if (lowering >= 0) {
                int segment = Math.clamp((r.now() - lowering) / 4, 0, 6);
                if (segment != deck) { deck = segment; change(); }
                if (deck == 6) complete();
                return;
            }
            for (int i = 0; i < 3; i++) if (carriers[i] != null) {
                Player p = r.player(carriers[i]);
                if (p == null || !p.inYard()) {
                    carriers[i] = null;
                    tray[i] = HOME;
                    change();
                }
            }
        }
        @Override int progress() { return lowering >= 0 ? 85 + deck * 2 : 12 * (load(0) + load(1)); }
        @Override String hint() {
            return lowering >= 0 ? "便桥放下中" : "{key} 搬货配平 · 西秤 " + load(0) + "/3 · 东秤 " + load(1) + "/3";
        }
        @Override void reset() {
            for (int i = 0; i < 3; i++) {
                carriers[i] = null;
                tray[i] = HOME;
            }
        }
    }

    static final class Clinic extends SideGame {
        static final String[] ZONES = {"强热", "中热", "保温"};
        final int first;
        int admitted, wrong = -1;
        boolean treated;

        Clinic(long seed) {
            super(row(-4, -5, 0, 5));
            first = Math.floorMod(seed, 3);
        }
        int need() { return (first + admitted) % 3; }
        int temperature() { return 31 + need() * 2; }
        boolean used(int i) { return Math.floorMod(i - first, 3) < admitted; }

        @Override boolean act(Round r, Player p, int i) {
            if (wrong >= 0) {
                if (i != wrong || !p.crouched()) return reject(r, p, "在红灯舱潜行撤销误配");
                wrong = -1;
                r.cue(Cue.TAP, point(i));
                return true;
            }
            if (used(i)) return reject(r, p, "这台舱内已有伤员");
            if (i != need()) {
                wrong = i;
                r.cue(Cue.ERROR, point(i));
            } else {
                r.cue(Cue.POWER, point(i));
                if (++admitted == 3) {
                    complete();
                    r.nearby("救护站已恢复 · 受伤队员靠近中控可启动一次全队治疗");
                }
            }
            return true;
        }
        @Override void advance(Round r) {
            if (done() && !treated && r.now() % 10 == 0 && r.occupied(PANEL, 4) && r.healTeam()) {
                treated = true;
                change();
            }
        }
        @Override int progress() { return admitted * 33; }
        @Override String hint() {
            return wrong >= 0 ? "潜行 {key} 撤销红灯舱分配"
                    : "{key} 伤员 " + (admitted + 1) + " · " + temperature() + "°C 送" + ZONES[need()] + "舱";
        }
    }

    static final class Vents extends SideGame {
        final int active;
        boolean ordered;
        int wrong = -1, waves;
        long nextWave;
        UUID fittedBy;

        Vents(long seed) {
            super(row(-8, -6, 0, 6));
            active = Math.floorMod(seed, 3);
        }
        @Override void advance(Round r) {
            if (done()) return;
            if (wrong >= 0 && !fittedBy.equals(r.holder())) {
                reset();
                change();
            }
            if (!r.occupied(PANEL, 22)) return;
            if (r.now() % 32 == 0 || r.now() % 32 == 6) r.cue(Cue.SCRATCH, point(active));
            if (r.now() >= nextWave && waves < 4) {
                r.wave(waves++, new Point(point(active).x(), -10));
                nextWave = r.now() + 400;
            }
        }
        @Override boolean act(Round r, Player p, int i) {
            if (!ordered) {
                if (i != active) return reject(r, p, "这里没有爪声 · 再听相邻洞口");
                ordered = true;
                r.orderSeal();
                return true;
            }
            if (!p.id().equals(r.holder())) return reject(r, p, "先从任务舱取出封堵模块");
            if (wrong >= 0) {
                if (i != wrong || !p.id().equals(fittedBy)) return reject(r, p, "在红灯洞口取回插错的模块");
                reset();
                r.tell(p.id(), "模块已取回");
                return true;
            }
            if (i != active) {
                wrong = i;
                fittedBy = p.id();
                r.cue(Cue.ERROR, point(i));
                return true;
            }
            if (!r.consume(p.id())) return reject(r, p, "模块未就绪");
            r.cue(Cue.POWER, point(i));
            complete();
            return true;
        }
        @Override int progress() { return ordered ? 45 : 0; }
        @Override String hint() {
            if (!ordered) return "{key} 听爪声，检查冒烟的洞口";
            if (wrong >= 0) return "{key} 在红灯洞口取回模块";
            return "洞外金环呼叫封堵模块 · 取件后在活跃洞口 {key} 安装";
        }
        @Override void reset() { wrong = -1; fittedBy = null; }
    }

    static final class Haul extends SideGame {
        static final int GOAL = 8;
        final int[] stock = {3, 3, 3, 3};
        private final Map<UUID, int[]> bags = new HashMap<>(4);
        int deposited;

        Haul() {
            super(new Point(-8, -6), new Point(-4, -6), new Point(4, -6), new Point(8, -6), PANEL);
        }
        static int total(int[] bag) {
            if (bag == null) return 0;
            return bag[0] + bag[1] + bag[2] + bag[3];
        }
        int held() {
            int count = 0;
            for (var bag : bags.values()) count += total(bag);
            return count;
        }
        @Override boolean act(Round r, Player p, int i) {
            int[] bag = bags.get(p.id());
            if (i == 4) {
                if (bag == null) return reject(r, p, "没有随身物资");
                deposited += total(bag);
                bags.remove(p.id());
                r.cue(Cue.POWER, PANEL);
                if (deposited == GOAL) complete();
                return true;
            }
            if (stock[i] == 0) return reject(r, p, "这片废墟已经清空");
            int room = Math.clamp(p.capacity(), 1, 3) - total(bag);
            if (room <= 0) return reject(r, p, "背包已满，先回中控交付");
            int n = Math.min(Math.min(room, stock[i]), GOAL - deposited - held());
            if (n <= 0) return reject(r, p, "物资已够，等待小队交付");
            if (bag == null) {
                if (bags.size() >= 4) return false;
                bag = new int[4];
                bags.put(p.id(), bag);
            }
            stock[i] -= n;
            bag[i] += n;
            r.tell(p.id(), "背包物资 " + total(bag) + "/" + p.capacity() + " · 回中控交付");
            return true;
        }
        @Override void advance(Round r) {
            var iterator = bags.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                Player p = r.player(entry.getKey());
                if (p != null && p.inYard()) continue;
                for (int i = 0; i < 4; i++) stock[i] += entry.getValue()[i];
                iterator.remove();
                change();
            }
        }
        @Override int progress() { return deposited * 12; }
        @Override String hint() {
            return "{key} 北侧废墟取件，中控交付 " + deposited + "/" + GOAL + " · 途中 " + held();
        }
        @Override void reset() { bags.clear(); }
    }
}
