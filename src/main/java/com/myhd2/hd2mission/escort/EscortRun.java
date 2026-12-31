package com.myhd2.hd2mission.escort;

import java.util.UUID;

/** Owned by one FieldAccess attempt. No level, player or entity reference survives a callback. */
public final class EscortRun {
    public enum Phase { GARAGE, TO_FORK, FORK, TO_SERVICE, SERVICE, TO_RELAY, RELAY, FINISHED, CLOSED }
    public enum Road { FREE, UNLOADED, BLOCKED }
    public enum Motion { PARKED, MOVING, WAITING, BLOCKED, RECOVERY }
    public enum Loss { WRECKED, STUCK, UNLOADED, REJOIN }
    public static final int OBSTRUCTION_TICKS=120, RECOVER_TICKS=80;
    public static final double MAX_STEP=.16;
    private final UUID attempt;
    private final EscortRoute west, east;
    private final EscortArmor armor = new EscortArmor();
    private UUID vehicle;
    private Phase phase = Phase.GARAGE;
    private Motion motion = Motion.PARKED;
    private String branch = "";
    private double distance, velocity;
    private int blocked;
    private long readyAt;
    private boolean serviced;

    public EscortRun(UUID attempt, EscortRoute west, EscortRoute east) {
        if (attempt==null || !west.sameApproach(east)) throw new IllegalArgumentException("inconsistent M04 lanes");
        this.attempt=attempt;
        this.west=west;
        this.east=east;
    }

    public UUID attempt() { return attempt; }
    public Phase phase() { return phase; }
    public Motion motion() { return motion; }
    public EscortArmor armor() { return armor; }
    public String branch() { return branch; }
    public UUID vehicle() { return vehicle; }
    public boolean serviced() { return serviced; }
    public double distance() { return distance; }
    public EscortRoute lane() { return branch.equals("C") ? east : west; }
    public EscortRoute.Pose pose() { return lane().sample(distance); }
    public boolean closed() { return phase==Phase.CLOSED || phase==Phase.FINISHED; }
    public boolean linked(UUID id) {
        return !closed() && vehicle!=null && vehicle.equals(id);
    }
    public boolean canSpawn(long now) {
        return vehicle==null && !closed() && now>=readyAt;
    }
    public boolean bind(UUID id,long now) {
        if (id==null || !canSpawn(now)) return false;
        vehicle=id;
        motion=travelling()?Motion.WAITING:Motion.PARKED;
        return true;
    }

    /** Caller validates the actual operator, line of sight and step generation first. */
    public boolean use(String slot,boolean chooseRight) {
        if (vehicle==null || armor.destroyed()) return false;
        switch (phase) {
            case GARAGE -> {
                if (!"A".equals(slot)) return false;
                phase=Phase.TO_FORK;
                motion=Motion.WAITING;
            }
            case FORK -> {
                if (!"A".equals(slot) || !branch.isEmpty()) return false;
                branch=chooseRight?"C":"B";
                phase=Phase.TO_SERVICE;
                motion=Motion.WAITING;
            }
            case SERVICE -> {
                if (!branch.equals(slot) || serviced) return false;
                serviced=true;
                armor.repair();
                phase=Phase.TO_RELAY;
                motion=Motion.WAITING;
            }
            case RELAY -> {
                if (!"D".equals(slot) || !serviced) return false;
                phase=Phase.FINISHED;
                motion=Motion.PARKED;
                vehicle=null;
                armor.clear();
            }
            default -> { return false; }
        }
        return true;
    }

    public boolean travelling() {
        return phase==Phase.TO_FORK || phase==Phase.TO_SERVICE || phase==Phase.TO_RELAY;
    }

    public String guidingSlot() {
        return serviced ? "D" : branch.isEmpty() ? "A" : branch;
    }

    private double limit() {
        return switch(phase) {
            case TO_FORK -> lane().fork();
            case TO_SERVICE -> lane().service();
            case TO_RELAY -> lane().end();
            default -> distance;
        };
    }

    public double next() {
        if (!travelling() || vehicle==null || armor.destroyed()) return distance;
        double max=armor.broken(EscortArmor.Zone.WHEELS) ? MAX_STEP*.65 : MAX_STEP;
        double braking=Math.sqrt(Math.max(0,2*.024*(limit()-distance)));
        return Math.min(limit(),distance+Math.min(Math.min(velocity+.012,max),braking));
    }

    public int progress() {
        if (phase==Phase.GARAGE) return 0;
        if (!travelling()) return 99;
        double start=serviced?lane().service():branch.isEmpty()?0:lane().fork();
        return Math.clamp((int)(99*(distance-start)/(limit()-start)),0,99);
    }

    /** All movement is gated by one squad presence decision, independent of team size. */
    public void advance(boolean escorted, Road road) {
        if (!travelling() || vehicle==null || armor.destroyed()) return;
        if (!escorted || road!=Road.FREE) {
            velocity=0;
            motion=escorted && road==Road.BLOCKED ? Motion.BLOCKED : Motion.WAITING;
            blocked=motion==Motion.BLOCKED ? blocked+1 : 0;
            return;
        }
        blocked=0;
        double target=next();
        velocity=target-distance;
        distance=target;
        motion=Motion.MOVING;
        if (distance<limit()) return;
        velocity=0;
        motion=Motion.PARKED;
        phase=switch(phase) {
            case TO_FORK -> Phase.FORK;
            case TO_SERVICE -> Phase.SERVICE;
            case TO_RELAY -> Phase.RELAY;
            default -> throw new IllegalStateException();
        };
    }

    public boolean stuck() { return blocked>=OBSTRUCTION_TICKS; }

    /** Invalidate the previous identity *before* a replacement becomes possible.
     * A diverted convoy keeps its lane. A destroyed or stranded one returns to
     * the garage until the service receipt exists, even if it had reached the bay. */
    public boolean lose(UUID old, Loss reason, long now) {
        if (!linked(old)) return false;
        vehicle=null;
        blocked=0;
        velocity=0;
        motion=Motion.RECOVERY;
        readyAt=now+(reason==Loss.UNLOADED || reason==Loss.REJOIN ? 1 : RECOVER_TICKS);
        if (reason==Loss.WRECKED) armor.repair();
        distance=serviced?lane().service():0;
        if (phase!=Phase.GARAGE)
            phase=serviced ? Phase.TO_RELAY : branch.isEmpty() ? Phase.TO_FORK : Phase.TO_SERVICE;
        return true;
    }

    public void close() {
        vehicle=null;
        phase=Phase.CLOSED;
        motion=Motion.PARKED;
        velocity=0;
        blocked=0;
        armor.clear();
    }
}
