package com.myhd2.hd2mission.core;

/** An approach from the resident destroyer to the north-facing hover anchor. */
public final class PelicanDive {
    private static final int ORBIT_TICKS = 176;
    private static final double RADIUS = 16;
    public record Point(double x, double y, double z) {}
    public record Frame(Point position, float yaw, float pitch, int animationAge, float roll) {
        public Frame(Point position, float yaw, float pitch, int animationAge) {
            this(position, yaw, pitch, animationAge, 0);
        }
    }

    private final Point launch;
    private final Point anchor;
    private final double deltaX;
    private final double deltaY;
    private final double deltaZ;
    private final float heading;
    private final double divePitch;
    private final int ticks;
    private final boolean aboveTerrain;

    public PelicanDive(Point launch, Point anchor) {
        this(launch, anchor, 0, false);
    }

    /** Cross a mission's mountain ridges at launch height, then descend into its reserved deck. */
    public static PelicanDive aboveTerrain(Point launch, Point anchor) {
        return new PelicanDive(launch, anchor, 0, true);
    }

    private PelicanDive(Point launch, Point anchor, int reservedTicks, boolean aboveTerrain) {
        this.launch = launch;
        this.anchor = anchor;
        this.aboveTerrain = aboveTerrain;
        deltaX = anchor.x() - launch.x();
        deltaY = anchor.y() - launch.y();
        deltaZ = anchor.z() - launch.z();
        if (!Double.isFinite(deltaX) || !Double.isFinite(deltaY) || !Double.isFinite(deltaZ) || deltaY >= 0)
            throw new IllegalArgumentException("A Pelican dive requires finite positions and a higher launch port");
        double horizontal = Math.hypot(deltaX, deltaZ);
        heading = horizontal < .01 ? 0 : (float) Math.toDegrees(Math.atan2(deltaX, -deltaZ));
        divePitch = -Math.clamp(Math.toDegrees(Math.atan2(-deltaY, horizontal)), 40, 72);
        ticks = reservedTicks > 0 ? reservedTicks
                : aboveTerrain ? ORBIT_TICKS + Math.clamp((int) Math.ceil(horizontal / 2.2), 36, 230)
                : Math.clamp((int) Math.ceil(Math.hypot(horizontal, deltaY) / 1.8), PelicanFlight.APPROACH_TICKS, 180);
    }

    public int ticks() { return ticks; }

    /** From the first drop in altitude through the step onto the hover anchor. */
    public boolean inBankedDescent(int age) {
        return aboveTerrain && age > ticks - ORBIT_TICKS && age <= ticks;
    }

    public PelicanDive launchFrom(Point currentPort) {
        return launch.equals(currentPort) ? this : new PelicanDive(currentPort, anchor, ticks, aboveTerrain);
    }

    public Frame at(int age) {
        if (age <= 0) return new Frame(launch, heading, aboveTerrain ? 0 : (float) divePitch, 0);
        if (age >= ticks) return new Frame(anchor, 0, 0, PelicanFlight.APPROACH_TICKS);
        if (aboveTerrain) return circling(age);
        double fraction = age / (double) ticks;
        double along = smooth(fraction);
        double descent = smooth(Math.pow(fraction, .87));
        var position = new Point(launch.x() + deltaX * along,
                launch.y() + deltaY * descent, launch.z() + deltaZ * along);
        double settle = smooth(Math.clamp((fraction - .48) / .52, 0, 1));
        return new Frame(position, (float) (heading * (1 - settle)),
                (float) (divePitch * (1 - settle)), (int) (fraction * PelicanFlight.APPROACH_TICKS));
    }

    /** Hold altitude over the ridges. The inbound curve and shrinking turn share a tangent
     * and speed at entry. At rest the last inward tangent points along the pad's -Z axis. */
    private Frame circling(int age) {
        int cruise = ticks - ORBIT_TICKS;
        int clip = age * PelicanFlight.APPROACH_TICKS / ticks;
        double h = Math.toRadians(heading);
        double arc = 2 * Math.TAU - h - Math.PI / 2;
        if (age < cruise) {
            double t = age / (double) cruise;
            double dx = deltaX - RADIUS * Math.cos(h), dz = deltaZ - RADIUS * Math.sin(h);
            double v = RADIUS * arc * cruise / ORBIT_TICKS;
            double tangent = t * (1 - t) * (1 - 2*t) * v;
            double side = Math.sin(Math.PI * t);
            double bend = -Math.atan2(6*t*(1-t)*RADIUS, v + 6*t*(1-t)*(Math.hypot(deltaX,deltaZ)-v));
            return new Frame(new Point(launch.x()+dx*smooth(t)+tangent*Math.sin(h), launch.y(),
                    launch.z()+dz*smooth(t)-tangent*Math.cos(h)),
                    (float)(heading+Math.toDegrees(bend)), 0, clip, (float)(6*side*Math.cos(Math.PI*t)));
        }
        double u = (age-cruise)/(double)ORBIT_TICKS;
        double angle = h + arc*u;
        double radius = RADIUS * (1-u*u) * (1-u*u);
        double yaw = angle + Math.atan2(4*u, (1-u*u)*arc);
        double ease = Math.sin(Math.PI*u);
        return new Frame(new Point(anchor.x()-radius*Math.cos(angle), launch.y()+deltaY*smooth(u),
                anchor.z()-radius*Math.sin(angle)), (float)Math.toDegrees(yaw),
                (float)(-17*ease), clip, (float)(-19*ease));
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }
}
