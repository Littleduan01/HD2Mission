package com.myhd2.hd2mission.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The two observation points, cooling towers, tracks, moving probe, distress replay and public crossing. */
final class SideSurvey {
    private SideSurvey() {}

    static final class Fissure extends SideGame {
        static final Point SEAM = new Point(0, -7);
        static final Point EXIT = new Point(0, -11);
        int views;
        Fissure() { super(row(-7, -6, 6)); }
        @Override boolean act(Round r, Player p, int i) {
            if (!p.near(point(i), 1.05) || !p.grounded()) return reject(r, p, "站上观测台的黄色标记");
            if ((views & 1 << i) != 0) return reject(r, p, "此侧已记录，请绕到另一侧");
            if (!r.aimed(p, SEAM)) return reject(r, p, "将准星对准裂缝上的白色光点");
            views |= 1 << i;
            r.cue(Cue.POWER, point(i));
            if (views == 3) {
                r.pin(EXIT);
                complete();
            }
            return true;
        }
        @Override String hint() {
            return views == 0 ? "{key} 站在东西观测台对准裂缝白点" : "{key} 前往" + (views == 1 ? "东" : "西") + "侧补齐轮廓";
        }
        @Override int progress() { return views == 0 ? 0 : 50; }
    }

    static final class Coolant extends SideGame {
        final int[] temperature = {85, 91, 95};
        long warming = Long.MAX_VALUE;
        int stable;

        Coolant() { super(row(-4, -5, 0, 5)); }
        boolean ready(int i) { return temperature[i] >= 38 && temperature[i] <= 54; }
        int count() {
            int n = 0;
            for (int i = 0; i < 3; i++) if (ready(i)) n++;
            return n;
        }
        @Override boolean act(Round r, Player p, int i) {
            if (warming == Long.MAX_VALUE) warming = r.now() + 80;
            temperature[i] = Math.clamp(temperature[i] + (p.crouched() ? 6 : -15), 0, 100);
            stable = 0;
            r.cue(ready(i) ? Cue.POWER : Cue.TAP, point(i));
            r.tell(p.id(), "温度 " + temperature[i] + "°C · 目标 38–54°C · 潜行回温");
            return true;
        }
        @Override void advance(Round r) {
            if (done()) return;
            if (count() == 3) {
                if (++stable >= 40) complete();
            } else if (r.now() >= warming) {
                for (int i = 0; i < 3; i++) temperature[i] = Math.min(100, temperature[i] + 1);
                warming = r.now() + 80;
            }
        }
        @Override int progress() { return count() * 26 + stable / 2; }
        @Override String hint() {
            return count() == 3 ? "保持三塔温度 2 秒" : "{key} 降温至 38–54°C · 潜行回温";
        }
    }

    static final class Trail extends SideGame {
        final Point cache;
        int next;
        boolean lost;
        Trail(long seed) {
            super(new Point(-2, 3), new Point(-6, 5), new Point(-9, 1), new Point(-9, -4), new Point(-5, -8),
                    new Point(5, 5), new Point(8, 1));
            cache = new Point(7 + Math.floorMod(seed, 4), -9);
        }
        @Override boolean act(Round r, Player p, int i) {
            if (i >= 5) {
                lost = true;
                r.tell(p.id(), "鞋底花纹不符 · 回到西侧的双齿印");
                return true;
            }
            if (i != next) return reject(r, p, "这段记录缺少上一处足迹");
            lost = false;
            r.cue(Cue.TAP, point(i));
            if (++next == 5) {
                r.pin(cache);
                r.nearby("巡检日志 · 补给在东北侧，已标注位置");
                complete();
            }
            return true;
        }
        @Override int progress() { return next * 19; }
        @Override String hint() {
            if (lost) return "返回西侧双齿印，保留已查过的足迹";
            return "{key} " + switch (next) {
                case 0 -> "检查中控西南方第一对脚印";
                case 1 -> "沿脚印去西南侧";
                case 2 -> "沿西侧岩石向北";
                case 3 -> "沿西缘继续北行";
                default -> "检查西北方的巡检记录";
            };
        }
    }

    static final class Probe extends SideGame {
        private record Waiting(int dock, long since) {}
        private final Map<UUID, Waiting> waiting = new HashMap<>(4);
        long until;
        boolean expired;
        Probe() { super(new Point(-7, -2), new Point(0, -8), new Point(7, -2)); }
        static int station(long now) { return Math.floorMod(now, 360) / 120; }
        static int phase(long now) { return Math.floorMod(now, 120); }
        static double drift(long now) { return Math.max(0, phase(now) - 40) / 80d; }
        @Override void advance(Round r) {
            if (done()) {
                if (!expired && r.now() >= until) {
                    expired = true;
                    r.pin(null);
                    change();
                } else if (!expired && r.now() % 10 == 0) r.trackThreat();
                return;
            }
            waiting.entrySet().removeIf(e -> {
                var p = r.player(e.getKey());
                return p == null || !p.near(point(e.getValue().dock()), 1.5);
            });
            for (var p : r.players()) {
                if (waiting.containsKey(p.id()) || waiting.size() == 4) continue;
                for (int i = 0; i < 3; i++) if (p.near(point(i), 1.5)) {
                    waiting.put(p.id(), new Waiting(i, r.now()));
                    break;
                }
            }
            if (phase(r.now()) == 0) r.cue(Cue.TAP, point(station(r.now())));
        }
        @Override boolean act(Round r, Player p, int i) {
            if (station(r.now()) != i || phase(r.now()) >= 40) return reject(r, p, "提前站上下一处蓝色接收台");
            Waiting w = waiting.get(p.id());
            if (w == null || w.dock() != i || w.since() > r.now() - phase(r.now()) - 10 || !p.near(point(i), 1.5)) {
                return reject(r, p, "到晚了 · 至少提前半秒到场");
            }
            r.cue(Cue.POWER, point(i));
            until = r.now() + 400;
            waiting.clear();
            complete();
            r.nearby("探头回收 · 腕图追踪附近移动威胁 20 秒");
            return true;
        }
        @Override String hint() { return "按西、北、东顺序提前就位 · 停靠时 {key} 接住"; }
        @Override void reset() { waiting.clear(); }
    }

    static final class Radio extends SideGame {
        static final Point SUPPLY = new Point(8, -4);
        static final String MESSAGE = "这里是六号巡线员。我们已从南侧撤离，备用弹药留在东北角的黄箱旁。";
        final int pattern;
        int played, answered;
        UUID listener;
        long next, showUntil;
        boolean listening, delivered;

        Radio(long seed) {
            super(PANEL);
            pattern = (int) seed & 15;
        }
        boolean sustained(int i) { return (pattern & (1 << i)) != 0; }
        int duration(int i) { return sustained(i) ? 26 : 12; }
        String beat(int i) { return sustained(i) ? "长" : "短"; }
        private void flash(Round r, int index) {
            r.cue(sustained(index) ? Cue.LONG : Cue.TAP, PANEL);
            showUntil = r.now() + (sustained(index) ? 15 : 7);
        }
        private void fail(Round r) {
            r.cue(Cue.ERROR, PANEL);
            r.nearby("节奏中断 · 重新收听求救信号");
            reset();
            change();
        }
        @Override void advance(Round r) {
            if (done()) {
                if (!delivered && r.now() >= next) {
                    delivered = true;
                    for (var p : r.players()) r.radio(p.id(), MESSAGE);
                }
                return;
            }
            if (listener == null) return;
            var p = r.player(listener);
            if (p == null || !p.near(PANEL, 4)) {
                reset();
                change();
                return;
            }
            if (!listening && r.now() >= next) {
                if (played < 4) {
                    flash(r, played);
                    r.nearby("求救信号 " + (played + 1) + "/4  ·  " + beat(played));
                    next = r.now() + duration(played++);
                } else {
                    listening = true;
                    next = r.now() + 200;
                    change();
                    r.nearby("现在重放 · 短拍 0.6 秒，潜行长拍 1.3 秒");
                }
            }
            if (listening && r.now() > next + 8) fail(r);
        }
        @Override boolean act(Round r, Player p, int i) {
            if (listener == null) {
                listener = p.id();
                next = r.now() + 10;
            } else if (!listener.equals(p.id())) {
                return reject(r, p, "队友正在操作面板");
            } else if (!listening) {
                return reject(r, p, "等四拍信号播完");
            } else if (p.crouched() != sustained(answered) || answered > 0 && Math.abs(r.now() - next) > 8) {
                fail(r);
                return true;
            } else {
                flash(r, answered);
                next = r.now() + duration(answered++);
                if (answered == 4) {
                    listener = null;
                    r.pin(SUPPLY);
                    next = r.now() + 12;
                    complete();
                }
            }
            return true;
        }
        @Override int progress() { return answered * 23; }
        @Override String hint() {
            if (listener == null) return "{key} 收听四拍求救片段";
            if (!listening) return "观察长短灯光和文字提示";
            return "{key} 短拍 · 潜行长拍 " + answered + "/4";
        }
        @Override void reset() {
            listener = null;
            played = answered = 0;
            next = showUntil = 0;
            listening = false;
        }
    }

    static final class Ferry extends SideGame {
        static final int SOUTH = -6, NORTH = -9;
        enum Phase { CHOOSE, FETCH, BOARD, OUT, BACK, RESET, OPEN, PUBLIC }
        Phase phase = Phase.CHOOSE;
        int z = SOUTH, target = SOUTH, origin = SOUTH;
        UUID pilot;
        long next;
        boolean mustLeave, carrying;

        Ferry() { super(new Point(3, -4), new Point(3, -11), new Point(0, SOUTH)); }
        @Override Point point(int index) { return index == 2 ? new Point(0, z) : super.point(index); }
        static boolean aboard(Player p, int z) {
            return p != null && Math.abs(p.y()) <= .3 && Math.abs(p.x()) <= 1.40 && Math.abs(p.z() - z) <= 1.40;
        }
        @Override boolean act(Round r, Player p, int i) {
            if (phase != Phase.CHOOSE && phase != Phase.BOARD) return reject(r, p, "渡运平台正在移动");
            if (i != 2) {
                origin = target = i == 0 ? SOUTH : NORTH;
                phase = z == target ? Phase.BOARD : Phase.FETCH;
                next = r.now() + 8;
                return true;
            }
            if (phase != Phase.BOARD || !aboard(p, z) || !p.grounded()) return reject(r, p, "先在岸边选好码头，再站上平台");
            target = opposite();
            pilot = p.id();
            phase = Phase.OUT;
            next = r.now() + 12;
            return true;
        }
        private int opposite() { return z == SOUTH ? NORTH : SOUTH; }
        private void arrival(Round r) {
            next = r.now() + 24;
            switch (phase) {
                case FETCH -> phase = Phase.BOARD;
                case OUT -> { phase = Phase.BACK; target = origin; }
                case BACK -> {
                    pilot = null;
                    r.pin(point(0));
                    complete();
                    phase = Phase.OPEN;
                    mustLeave = true;
                    r.nearby("渡运已开放 · 登上平台出发，站在对岸蓝标可叫船");
                }
                case RESET -> {
                    phase = done() ? Phase.OPEN : Phase.CHOOSE;
                    mustLeave = false;
                }
                case PUBLIC -> { phase = Phase.OPEN; mustLeave = true; carrying = false; }
                default -> { }
            }
            r.cue(Cue.POWER, point(2));
            change();
        }
        @Override void advance(Round r) {
            boolean occupied = false;
            for (var p : r.players()) if (aboard(p, z)) occupied = true;
            // Do not abandon remaining passengers when one of them disconnects. An empty return
            // requested from the opposite shore is distinct from a public journey that lost its riders.
            if (phase == Phase.PUBLIC && occupied) carrying = true;
            if (pilot != null && !aboard(r.player(pilot), z) || phase == Phase.PUBLIC && carrying && !occupied) {
                pilot = null;
                carrying = false;
                target = origin;
                phase = Phase.RESET;
                next = r.now() + 6;
                r.nearby("乘员离开 · 平台复位");
                change();
            }
            if (phase == Phase.CHOOSE || phase == Phase.BOARD || r.now() < next) return;
            if (phase == Phase.OPEN) {
                if (!occupied) mustLeave = false;
                if (mustLeave || !occupied && !r.occupied(point(z == SOUTH ? 1 : 0), 1.5)) return;
                phase = Phase.PUBLIC;
                carrying = occupied;
                origin = z;
                target = opposite();
                next = r.now() + 10;
                change();
                return;
            }
            next = r.now() + 8;
            if (target != z) {
                int newZ = z + Integer.signum(target - z);
                if (!r.sail(z, newZ)) return;
                z = newZ;
            }
            if (z == target) arrival(r);
            else change();
        }
        @Override int progress() {
            return switch (phase) {
                case CHOOSE, RESET -> 0;
                case FETCH, BOARD -> 15;
                case OUT -> 25 + Math.abs(z - origin) * 10;
                case BACK -> 95 - Math.abs(z - origin) * 10;
                default -> 99;
            };
        }
        @Override String hint() {
            return switch (phase) {
                case CHOOSE -> "{key} 选择南岸或北岸蓝色码头";
                case BOARD -> "登上黄色平台 · {key} 启动往返试航";
                case OUT, BACK -> "留在平台上完成往返";
                case FETCH, RESET -> "等待平台靠岸";
                default -> "渡运已开放";
            };
        }
        @Override void reset() { pilot = null; }
    }
}
