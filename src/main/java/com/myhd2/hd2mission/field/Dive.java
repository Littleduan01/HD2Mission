package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.armory.Endurance;

/** One server-side action per life. Only contact, never an elapsed timer, starts a slide. */
public final class Dive {
    public enum Phase { UP, LAUNCH, AIR, SLIDE, PRONE, RISE }
    public enum Result { START, STAND, TIRED, LOW, BLOCKED }
    public record Direction(double x, double z) {}
    private Phase phase = Phase.UP;
    private long since, ready;
    private Direction heading;
    private boolean leftGround;

    public Phase phase() { return phase; }
    public boolean active() { return phase != Phase.UP; }
    public boolean moving() { return phase == Phase.LAUNCH || phase == Phase.AIR || phase == Phase.SLIDE; }
    public Direction heading() { return heading; }

    public static Direction direction(float yaw, int forward, int left) {
        if (forward == 0 && left == 0) forward = 1;
        double angle = Math.toRadians(yaw) - Math.atan2(left, forward);
        return new Direction(-Math.sin(angle), Math.cos(angle));
    }
    private void enter(Phase next, long tick) {
        phase = next;
        since = tick;
    }
    /** A delayed sprint packet must never turn into a new dive. */
    public Result sprintRise(boolean grounded,boolean room) {
        if (phase!=Phase.PRONE || !grounded) return Result.BLOCKED;
        if (!room) return Result.LOW;
        reset();
        return Result.STAND;
    }
    public Result request(long tick, boolean grounded, boolean room, Endurance energy, Direction aim) {
        if (!grounded) return Result.BLOCKED;
        if (phase == Phase.PRONE) {
            if (!room) return Result.LOW;
            enter(Phase.RISE, tick);
            return Result.STAND;
        }
        if (active() || tick < ready) return Result.BLOCKED;
        if (!energy.spendDive()) return Result.TIRED;
        heading = aim;
        leftGround = false;
        ready = tick + 22;
        enter(Phase.LAUNCH, tick);
        return Result.START;
    }
    public boolean step(long tick, boolean contact, boolean room, boolean cancel) {
        if (cancel) { reset(); return false; }
        long age = tick - since;
        switch (phase) {
            case LAUNCH, AIR -> {
                if (!contact) leftGround = true;
                if (contact && (leftGround || age >= 10)) {
                    enter(Phase.SLIDE, tick);
                    return true;
                }
                if (phase == Phase.LAUNCH && age >= 2) enter(Phase.AIR, tick);
                if (phase == Phase.AIR && age > 80) reset();
            }
            case SLIDE -> { if (age >= 5 || !contact) enter(Phase.PRONE, tick); }
            case RISE -> {
                if (!room) enter(Phase.PRONE, tick);
                else if (age >= 4) reset();
            }
            default -> { }
        }
        return false;
    }
    public void reset() { phase = Phase.UP; heading = null; }
}
