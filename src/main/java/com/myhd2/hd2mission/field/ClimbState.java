package com.myhd2.hd2mission.field;

/**
 * Pure server-side two-stage wall climb state machine (>1.0 to <=2.5 block ledges).
 * Stage 1 (HOOK): jump up, both arms reach/hook wall lip.
 * Stage 2 (VAULT): curl torso sideways (left/right), swing one leg up onto top, finish standing or PRONE.
 */
public final class ClimbState {

    public enum Phase { NONE, HOOK, VAULT }
    public enum Finish { STAND, PRONE }

    public static final int HOOK_TICKS = 6;
    public static final int VAULT_TICKS = 8;
    public static final int TOTAL_TICKS = HOOK_TICKS + VAULT_TICKS;
    public static final double MIN_WALL_HEIGHT = 1.05D;
    public static final double MAX_WALL_HEIGHT = 2.55D;
    public static final double MAX_WALL_DIST = 0.85D;
    public static final double STAMINA_COST = 15.0D;

    public record Target(double startX, double startY, double startZ,
                         double topX, double topY, double topZ,
                         double dirX, double dirZ, Finish finish, boolean swingRight) {}

    private Phase phase = Phase.NONE;
    private Target target;
    private long startedTick;
    private long cooldownUntil;

    public Phase phase() { return phase; }
    public Target target() { return target; }
    public boolean active() { return phase != Phase.NONE; }

    public boolean start(long nowTick, Target next) {
        if (active() || nowTick < cooldownUntil || next == null) return false;
        this.target = next;
        this.startedTick = nowTick;
        this.phase = Phase.HOOK;
        return true;
    }

    /** Advances by one tick. Returns true on the tick the climb finishes. */
    public boolean step(long nowTick) {
        if (!active()) return false;
        long age = nowTick - startedTick;
        if (age < HOOK_TICKS) {
            phase = Phase.HOOK;
            return false;
        }
        if (age < TOTAL_TICKS) {
            phase = Phase.VAULT;
            return false;
        }
        cooldownUntil = nowTick + 6;
        phase = Phase.NONE;
        return true;
    }

    public Finish consumeFinish() {
        Finish f = target == null ? Finish.STAND : target.finish();
        target = null;
        return f;
    }

    public double progress(long nowTick) {
        if (!active()) return 0.0D;
        return Math.clamp((double) (nowTick - startedTick) / TOTAL_TICKS, 0.0D, 1.0D);
    }

    /** Smoothly interpolates player position through the two-stage hook-then-vault arc. */
    public double[] samplePosition(long nowTick) {
        if (target == null) return null;
        long age = Math.max(0L, nowTick - startedTick);
        if (age <= HOOK_TICKS) {
            double t = Math.clamp((double) age / HOOK_TICKS, 0.0D, 1.0D);
            double ease = t * (2.0D - t);
            double x = target.startX + (target.topX - target.startX) * (0.20D * ease);
            double y = target.startY + (target.topY - target.startY) * (0.72D * ease);
            double z = target.startZ + (target.topZ - target.startZ) * (0.20D * ease);
            return new double[]{x, y, z};
        }
        double t = Math.clamp((double) (age - HOOK_TICKS) / VAULT_TICKS, 0.0D, 1.0D);
        double smooth = t * t * (3.0D - 2.0D * t);
        double x = target.startX + (target.topX - target.startX) * (0.20D + 0.80D * smooth);
        double y = target.startY + (target.topY - target.startY) * (0.72D + 0.28D * smooth);
        double z = target.startZ + (target.topZ - target.startZ) * (0.20D + 0.80D * smooth);
        return new double[]{x, y, z};
    }

    public void reset() {
        phase = Phase.NONE;
        target = null;
    }

    /** Pure check: validates wall rise and clearance above ledge top. */
    public static Finish classifyLedge(double startY, double topY, double clearanceAboveTop) {
        double rise = topY - startY;
        if (rise < MIN_WALL_HEIGHT || rise > MAX_WALL_HEIGHT) return null;
        if (clearanceAboveTop >= 1.80D) return Finish.STAND;
        if (clearanceAboveTop >= 0.85D) return Finish.PRONE;
        return null;
    }
}
