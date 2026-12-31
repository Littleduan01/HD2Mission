package com.myhd2.hd2mission.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Attempt-local rules. All coordinates refer to the centre of the anchor's feet block.
 * The round exists only during the callback, and is never retained by a game.
 */
abstract class SideGame {
    static final Point PANEL = new Point(0, 0);
    record Point(int x, int y, int z) {
        Point(int x, int z) { this(x, 0, z); }
        Point up() { return new Point(x, y + 1, z); }
    }
    record Player(UUID id, double x, double y, double z, boolean crouched, boolean grounded,
                  boolean noisy, int heading, int capacity) {
        boolean near(Point at, double distance) {
            double dx = x - at.x, dz = z - at.z;
            return Math.abs(y - at.y) < 1.35 && dx * dx + dz * dz <= distance * distance;
        }
        boolean within(double distance) {
            return x * x + y * y + z * z <= distance * distance;
        }
        boolean inYard() { return within(21) && y > -1.5; }
    }
    enum Cue { TAP, LONG, ERROR, POWER, SCRATCH, ALERT }

    interface Round {
        long now();
        List<Player> players();
        boolean clear(Player actor, Point target);
        boolean aimed(Player actor, Point target);
        void tell(UUID player, String text);
        default void radio(UUID player, String text) { tell(player, text); }
        void cue(Cue type, Point point);
        void wave(int number, Point point);
        void pin(Point point);
        void orderSeal();
        UUID holder();
        boolean consume(UUID player);
        boolean healTeam();
        void trackThreat();
        boolean sail(int fromZ, int toZ);

        default Player player(UUID id) {
            for (var p : players()) if (p.id().equals(id)) return p;
            return null;
        }
        default void nearby(String text) {
            for (var p : players()) if (p.within(22)) tell(p.id(), text);
        }
        default boolean occupied(Point point, double radius) {
            for (var p : players()) if (p.near(point, radius)) return true;
            return false;
        }
    }

    static SideGame create(String slot, long seed) {
        return switch (slot) {
            case "S03" -> new SideExpedition.Fan(seed);
            case "S04" -> new SideExpedition.Circuit(seed);
            case "S05" -> new SideExpedition.Badge(seed);
            case "S06" -> new SideExpedition.Balloon(seed);
            case "S07" -> new SideExpedition.Rover();
            case "S08" -> new SideExpedition.Passage();
            case "S09" -> new SideStations.Beacons(seed);
            case "S10" -> new SideStations.Lighthouse();
            case "S11" -> new SideStations.Bridge();
            case "S12" -> new SideStations.Clinic(seed);
            case "S13" -> new SideStations.Vents(seed);
            case "S14" -> new SideStations.Haul();
            case "S15" -> new SideSurvey.Fissure();
            case "S16" -> new SideSurvey.Coolant();
            case "S17" -> new SideSurvey.Trail(seed);
            case "S18" -> new SideSurvey.Probe();
            case "S19" -> new SideSurvey.Radio(seed);
            case "S20" -> new SideSurvey.Ferry();
            default -> throw new IllegalArgumentException("Unknown side mission");
        };
    }

    final List<Point> controls;
    private final Map<UUID, Long> cooldown = new HashMap<>(4);
    private long lastTick = Long.MIN_VALUE;
    private int revision;
    private boolean won, closed;

    SideGame(Point... controls) {
        this.controls = List.of(controls);
    }
    static Point[] row(int z, int... xs) {
        var points = new Point[xs.length];
        for (int i = 0; i < xs.length; i++) points[i] = new Point(xs[i], z);
        return points;
    }

    final boolean press(Round r, UUID id) {
        if (closed || won || id == null) return false;
        Player actor = r.player(id);
        if (actor == null || !actor.within(24) || r.now() < cooldown.getOrDefault(id, Long.MIN_VALUE)) return false;
        if (cooldown.size() >= 4 && !cooldown.containsKey(id)) return false;
        cooldown.put(id, r.now() + 4);
        int control = closest(actor);
        Point target = control < 0 ? null : point(control);
        if (target == null || !r.clear(actor, target)) {
            return reject(r, actor, "靠近操作位，确保面前没有遮挡");
        }
        if (!act(r, actor, control)) return false;
        change();
        return true;
    }

    // At most eight controls, and the proximity test runs only on an actual use request.
    int closest(Player player) {
        double best = Double.POSITIVE_INFINITY;
        int nearest = -1;
        for (int i = 0; i < controls.size(); i++) {
            Point at = point(i);
            if (!player.near(at, 2.35)) continue;
            double d = Math.hypot(player.x() - at.x(), player.z() - at.z());
            if (d < best) {
                best = d;
                nearest = i;
            }
        }
        return nearest;
    }
    Point point(int index) { return controls.get(index); }

    final void tick(Round r) {
        if (closed || r.now() <= lastTick) return;
        lastTick = r.now();
        if (!cooldown.isEmpty()) cooldown.entrySet().removeIf(e -> e.getValue() <= lastTick || r.player(e.getKey()) == null);
        advance(r);
    }
    final void close() {
        closed = true;
        cooldown.clear();
        reset();
    }
    final boolean done() { return won; }
    final int revision() { return revision; }
    final void change() { revision++; }
    final void complete() {
        if (!won) {
            won = true;
            change();
        }
    }
    static boolean reject(Round r, Player actor, String text) {
        r.tell(actor.id(), Objects.requireNonNull(text));
        return false;
    }

    abstract boolean act(Round round, Player actor, int control);
    abstract String hint();
    int progress() { return 0; }
    void advance(Round round) {}
    void reset() {}
}
