package com.myhd2.hd2mission.server;

import java.util.UUID;

/** The first six remote sites. Each class owns one independent, optional puzzle. */
final class SideExpedition {
    private SideExpedition() {}

    static final class Fan extends SideGame {
        static final String[] CARDINAL = {"南", "西", "北", "东"};
        final int wind;
        int facing = -1;
        int vented;

        Fan(long seed) {
            super(PANEL);
            wind = Math.floorMod(seed, 4);
        }
        boolean venting() { return facing == wind; }

        @Override boolean act(Round r, Player p, int i) {
            facing = p.heading();
            if (!venting()) {
                vented = 0;
                r.cue(Cue.ERROR, PANEL);
                r.tell(p.id(), "逆流！看风向片，朝" + CARDINAL[wind] + "排雾");
            } else r.cue(Cue.POWER, PANEL);
            return true;
        }
        @Override void advance(Round r) {
            if (!done() && venting() && ++vented >= 60) complete();
        }
        @Override String hint() {
            return venting() ? "排风中 · 保持风向" : "{key} 在中控面向" + CARDINAL[wind] + "方沟谷排雾";
        }
        @Override int progress() { return Math.min(99, vented * 100 / 60); }
    }

    static final class Circuit extends SideGame {
        final int[] gears = new int[3], required = new int[3];
        Circuit(long seed) {
            super(row(-3, -6, -3, 3));
            for (int i = 0; i < 3; i++) required[i] = 1 + Math.floorMod(seed + i, 2);
        }
        int connected() {
            int connected = 0;
            while (connected < 3 && gears[connected] == required[connected]) connected++;
            return connected;
        }
        @Override boolean act(Round r, Player p, int i) {
            gears[i] = Math.floorMod(gears[i] + (p.crouched() ? -1 : 1), 3);
            if (connected() == 3) complete();
            r.cue(gears[i] == required[i] ? Cue.POWER : Cue.TAP, point(i));
            r.tell(p.id(), "第 " + (i + 1) + " 段 · 接点 " + gears[i] + " / " + required[i]
                    + " · 已通电 " + connected() + "/3");
            return true;
        }
        @Override String hint() {
            return "{key} 调三块配电板 · 从西到东 " + required[0] + " " + required[1] + " " + required[2];
        }
        @Override int progress() { return connected() * 33; }
    }

    static final class Badge extends SideGame {
        static final int[] X = {-8, -5, -2, 2, 5, 8};
        static final Point PRIVATE = new Point(0, 3);
        private static Point[] locations() {
            var points = new Point[8];
            points[0] = PANEL;
            System.arraycopy(row(-4, X), 0, points, 1, 6);
            points[7] = PRIVATE;
            return points;
        }

        final int correct;
        boolean read;
        UUID carrier;
        int card = -1;

        Badge(long seed) {
            super(locations());
            correct = Math.floorMod(seed, 6);
        }
        static String number(int index) {
            return (index < 3 ? "蓝班" : "橙班") + (index % 3 + 1) + "号";
        }
        @Override boolean act(Round r, Player p, int i) {
            if (i == 0) {
                read = true;
                r.tell(p.id(), "夜班日志 · " + number(correct) + "遗失工牌。北排按颜色由西至东 1、2、3 号。");
                return true;
            }
            if (!read) return reject(r, p, "先到中控查夜班日志");
            if (carrier != null && !carrier.equals(p.id())) return reject(r, p, "工牌在队友手里");
            if (i == 7) {
                if (carrier == null) return reject(r, p, "到北排柜取回工牌");
                if (card != correct) {
                    r.cue(Cue.ERROR, PRIVATE);
                    return reject(r, p, "刷卡失败 · 请把 " + number(card) + " 工牌放回原柜");
                }
                reset();
                complete();
                return true;
            }
            if (carrier == null) {
                card = i - 1;
                carrier = p.id();
                r.tell(p.id(), "已取 " + number(card) + " 工牌 · 在原柜再次操作可归还");
            } else if (card == i - 1) {
                reset();
                r.tell(p.id(), "工牌已归还");
            } else return reject(r, p, "先归还 " + number(card) + " 工牌");
            return true;
        }
        @Override void advance(Round r) {
            if (carrier == null) return;
            Player p = r.player(carrier);
            if (p == null || !p.inYard()) {
                reset();
                change();
            }
        }
        @Override String hint() {
            if (!read) return "{key} 在中控读取夜班日志";
            if (carrier == null) return "{key} 北排寻找" + number(correct) + "工牌";
            if (card != correct) return "{key} 归还" + number(card) + "工牌";
            return "{key} 在南侧白色个人柜刷卡";
        }
        @Override int progress() { return card == correct ? 70 : read ? 30 : 0; }
        @Override void reset() { card = -1; carrier = null; }
    }

    static final class Balloon extends SideGame {
        final int min;
        private final int offset;
        int length, stable;
        long forecast = Long.MAX_VALUE;

        Balloon(long seed) {
            super(PANEL);
            min = 3 + Math.floorMod(seed, 3);
            offset = Math.floorMod(seed, 600);
        }
        boolean good() { return length >= min && length <= min + 1; }
        private int time(long now) { return Math.floorMod(now + offset, 600); }
        boolean squall(long now) { return time(now) >= 460; }
        int next(long now) { return (squall(now) ? 600 : 460) - time(now); }
        @Override boolean act(Round r, Player p, int i) {
            int next = Math.clamp(length + (p.crouched() ? -1 : 1), 0, 8);
            if (next == length) return reject(r, p, length == 0 ? "缆绳已收紧" : "已到上限，潜行收线");
            length = next;
            stable = 0;
            r.tell(p.id(), "缆绳 " + length + " 米 · " + (good() ? "正在锁定" : length < min ? "山脊遮挡" : "高空乱流"));
            r.cue(Cue.TAP, PANEL);
            return true;
        }
        @Override void advance(Round r) {
            if (!done() && good() && r.occupied(PANEL, 12) && ++stable >= 80) {
                complete();
                forecast = r.now();
            }
            if (done() && r.now() >= forecast) {
                int remaining = next(r.now());
                String event = squall(r.now()) ? "灰暴结束" : "灰暴抵达气象站";
                for (var p : r.players()) r.tell(p.id(), "气象预报 · " + (remaining + 19) / 20 + " 秒后" + event);
                forecast = r.now() + Math.min(remaining, 100);
            }
        }
        @Override String hint() {
            return good() ? "留在卷扬机 12 米内，稳定接收 4 秒"
                    : "{key} 放线 · 潜行收线 " + length + " 米 · 目标 " + min + "–" + (min + 1) + " 米";
        }
        @Override int progress() { return Math.min(99, stable * 100 / 80); }
    }

    static final class Rover extends SideGame {
        static final Point RAMP = new Point(9, 3, -10);
        int cleared, x = -8;
        long nextMove;
        int patrol = -1;

        Rover() { super(row(-2, -5, 2)); }
        @Override boolean act(Round r, Player p, int i) {
            if ((cleared & (1 << i)) != 0) return reject(r, p, "此处履带已清理");
            cleared |= 1 << i;
            r.cue(Cue.TAP, point(i));
            return true;
        }
        @Override void advance(Round r) {
            if (cleared != 3 || r.now() < nextMove || !r.occupied(PANEL, 20)) return;
            if (!done()) {
                if (!r.occupied(new Point(x, -2), 3.8)) return;
                nextMove = r.now() + 8;
                if (++x == 8) {
                    r.pin(RAMP);
                    complete();
                }
            } else {
                if (x <= 4 || x >= 9) patrol = x >= 9 ? -1 : 1;
                x += patrol;
                nextMove = r.now() + 18;
            }
        }
        @Override String hint() {
            return cleared == 3 ? "靠近西侧勘探机 · 沿黄色轨迹向东引导" : "{key} 清理履带碎石 " + Integer.bitCount(cleared) + "/2";
        }
        @Override int progress() { return 25 * Integer.bitCount(cleared) + 3 * (x + 8); }
    }

    static final class Passage extends SideGame {
        static final Point ENTRY = new Point(4, 6);
        static final Point EXIT = new Point(4, -8);
        UUID runner;
        double lastX, lastZ;
        long alarmUntil;
        int alarms, gate;

        Passage() { super(ENTRY); }
        @Override boolean act(Round r, Player p, int i) {
            if (runner != null) return reject(r, p, "走廊有人正在通过");
            if (!p.near(ENTRY, 1.1) || !p.crouched() || !p.grounded()) return reject(r, p, "站在南侧入口黄线上潜行");
            runner = p.id();
            lastX = p.x();
            lastZ = p.z();
            gate = 0;
            return true;
        }
        @Override void advance(Round r) {
            if (runner == null || done()) return;
            Player p = r.player(runner);
            if (p == null) {
                reset();
                change();
                return;
            }
            boolean alarm = !p.crouched() || !p.grounded() || p.noisy()
                    || Math.abs(p.x() - 4) > 1.55 || Math.abs(p.y()) > .4 || p.z() > 7.15
                    || Math.hypot(lastX - p.x(), lastZ - p.z()) > 1.2;
            if (alarm) {
                alarmUntil = r.now() + 40;
                r.cue(Cue.ALERT, ENTRY);
                if (alarms < 2) r.wave(alarms++, EXIT);
                r.tell(p.id(), "传感器报警 · 返回南端入口重试");
                reset();
                change();
                return;
            }
            lastX = p.x();
            lastZ = p.z();
            if (p.z() <= 4 - gate * 3) gate++;
            if (gate == 5) {
                runner = null;
                alarmUntil = 0;
                complete();
            }
        }
        @Override String hint() {
            return runner == null ? "{key} 潜行进入东侧走廊南端" : "沿走廊潜行穿过五道光带 · 别跳跃或冲刺";
        }
        @Override int progress() { return gate * 19; }
        @Override void reset() { runner = null; gate = 0; }
    }
}
