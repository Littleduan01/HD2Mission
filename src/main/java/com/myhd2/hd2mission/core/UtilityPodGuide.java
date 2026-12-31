package com.myhd2.hd2mission.core;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * One server-owned guidance window for a non-passenger shell. The input is a
 * beacon, never a destination altitude. Only a checked ground column can be
 * committed. No actor, level, sampler or payload is retained here.
 */
public final class UtilityPodGuide {
    public static final double LOCK_HEIGHT = 8.0;
    public static final int MAX_TICKS = 180;
    public static final double MAX_STEP = .72;
    public static final double MAX_DISPLACEMENT = 24.0;
    private static final double ACCELERATION = .16;
    private final LandingPoint launch;
    private LandingPoint current;
    private final int lifetime;
    private double speed;
    private int ticks;
    private int corrections;
    private int refused;
    private String lock;

    public UtilityPodGuide(LandingPoint launch, int lifetime) {
        if (!finite(launch) || lifetime < 1 || lifetime > MAX_TICKS)
            throw new IllegalArgumentException("invalid utility guidance");
        this.launch = this.current = launch;
        this.lifetime = lifetime;
    }

    public static int lifetime(double spawnY, double floorY, double descentSpeed) {
        if (!Double.isFinite(spawnY) || !Double.isFinite(floorY) || !(descentSpeed > 0))
            throw new IllegalArgumentException("invalid pod flight");
        // Margin covers a lower final surface, terminal braking and tick order.
        return (int) Math.clamp(Math.ceil((spawnY - floorY) / descentSpeed) + 10, 10, MAX_TICKS);
    }

    private static boolean finite(LandingPoint p) {
        return p != null && Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z());
    }

    public boolean locked() { return lock != null; }
    public String reason() { return lock == null ? "tracking" : lock; }
    public int corrections() { return corrections; }
    public int refused() { return refused; }

    /** Each tick makes at most one terrain request, which may return null to veto the step. */
    public LandingPoint advance(double podY, LandingPoint beacon, UnaryOperator<LandingPoint> validate) {
        if (locked()) return current;
        if (!Double.isFinite(podY) || podY - HellpodGeometry.plantedBaseY(current.y()) <= LOCK_HEIGHT)
            lock = "terminal";
        else if (++ticks > lifetime) lock = "expired";
        else if (!finite(beacon)) lock = "lost";
        else if (launch.horizontalDistanceSquared(beacon) > MAX_DISPLACEMENT * MAX_DISPLACEMENT)
            lock = "range";
        if (locked()) return current;

        double dx = beacon.x() - current.x(), dz = beacon.z() - current.z();
        double length = Math.hypot(dx, dz);
        if (length < .015) {
            speed = 0;
            return current;
        }
        double step = Math.min(length, Math.min(MAX_STEP, speed + ACCELERATION));
        LandingPoint request = new LandingPoint(current.x() + dx * step / length, beacon.y(),
                current.z() + dz * step / length);
        LandingPoint ground = validate.apply(request);
        if (!finite(ground) || ground.x() != request.x() || ground.z() != request.z()
                || Math.abs(ground.y() - current.y()) > 2 || Math.abs(ground.y() - launch.y()) > 6
                || ground.y() > beacon.y() + .25 || beacon.y() - ground.y() > 14
                || podY - HellpodGeometry.plantedBaseY(ground.y()) <= LOCK_HEIGHT) {
            speed = 0;
            refused++;
            return current;
        }
        speed = step;
        corrections++;
        current = ground;
        return current;
    }

    /** The same immutable claim and timestamps flow to interactions and the lifecycle. */
    public HellpodContext retarget(HellpodContext context) {
        Objects.requireNonNull(context);
        return context.target().equals(current) ? context
                : new HellpodContext(context.podInstanceId(), context.callerId(), context.missionKey(),
                current, context.spawnTick(), context.gameTick(), context.descriptor());
    }
}
