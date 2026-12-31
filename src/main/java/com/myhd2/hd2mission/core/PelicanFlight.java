package com.myhd2.hd2mission.core;

/** Bedrock export's airframe keys, in world units after the renderer's axis conversion. */
public final class PelicanFlight {
    public static final int APPROACH_TICKS = 40;
    public static final int HOVER_TICKS = 60;
    public static final int LANDING_TICKS = 80;
    public static final int TAKEOFF_TICKS = 80;
    public static final int EXIT_TICKS = 88;
    public static final double HOVER_HEIGHT = 8;
    public static final double SUPPORT_HEIGHT = 12;
    public static final double HATCH_Z = 1.7145;
    public static final double CABIN_FLOOR = 0.815625;
    public static final int VISUAL_HOVER = 4;
    public static final int VISUAL_APPROACH = 5;

    private static final double[][] LAND = {
        {0, 54, -60}, {13, 47, -30}, {24, 40, -12}, {37, 31, -2},
        {49, 17, 0}, {58, 4, 0}, {64, 0, 0}, {80, 0, 0}
    };
    private static final double[][] LAND_PITCH = {
        {0, 0}, {22, 2.2}, {37, 2.6}, {57, 0}, {80, 0}
    };
    private static final double[][] TAKEOFF = {
        {0, 0, 0}, {16, 0, 0}, {22, 4, 0}, {31, 17, 0},
        {43, 31, -2}, {56, 40, -12}, {67, 47, -30}, {80, 54, -60}
    };
    private static final double[][] TAKEOFF_PITCH = {
        {0, 0}, {23, 0}, {43, 2.6}, {58, 2.2}, {80, 0}
    };

    public record Pose(double y, double z, float pitch, int visualPhase, int visualAge,
                       double x, float yaw, float roll) {
        public Pose(double y, double z, float pitch, int visualPhase, int visualAge) {
            this(y, z, pitch, visualPhase, visualAge, 0, 0, 0);
        }
    }
    public record Offset(double x, double z) {}

    /** Ordered cabin jumpseats matching pelican.geo.json: 0=左前, 1=右前, 2=左后, 3=右后. */
    public record Seat(int index, double x, double y, double z, float facingYaw) {}

    public static final int SEAT_COUNT = 4;
    private static final Seat[] CABIN_SEATS = {
        new Seat(0, -1.28, 18.75 / 16.0, -10.0 / 16.0, -90.0F), // jumpseat_fore_l -> face inward (+X)
        new Seat(1,  1.28, 18.75 / 16.0, -10.0 / 16.0,  90.0F), // jumpseat_fore_r -> face inward (-X)
        new Seat(2, -1.28, 18.75 / 16.0,  10.0 / 16.0, -90.0F), // jumpseat_aft_l  -> face inward (+X)
        new Seat(3,  1.28, 18.75 / 16.0,  10.0 / 16.0,  90.0F)  // jumpseat_aft_r  -> face inward (-X)
    };

    public static Seat seat(int index) {
        if (index < 0 || index >= CABIN_SEATS.length) {
            throw new IllegalArgumentException("Pelican seat out of bounds: " + index);
        }
        return CABIN_SEATS[index];
    }

    private PelicanFlight() {}

    public static Pose arrival(int age) {
        return age < APPROACH_TICKS ? approach(age) : landing(age - APPROACH_TICKS);
    }

    public static Pose approach(int age) {
        if (age >= APPROACH_TICKS) return hover(0);
        double fraction = Math.clamp(age / (double) APPROACH_TICKS, 0, 1);
        return new Pose(36 + (HOVER_HEIGHT - 36) * fraction,
                -16 + (-60 / 16.0 + 16) * fraction,
                (float) (-65 * (1 - fraction) * (1 - fraction)), VISUAL_APPROACH, age);
    }

    public static Pose hover(int age) {
        return new Pose(HOVER_HEIGHT, -60 / 16.0, 0, VISUAL_HOVER, age);
    }

    public static Offset supportOffset(long age, double side) {
        return new Offset(Math.copySign(6, side) + 2 * Math.sin(age * Math.PI / 45.0), -8);
    }

    public static Pose landing(int age) {
        var pose = sample(LAND, LAND_PITCH, age, 0);
        return new Pose(pose.y() * HOVER_HEIGHT / (54 / 16.0),
                pose.z(), pose.pitch(), pose.visualPhase(), age);
    }

    public static Pose departure(int age) {
        if (age < TAKEOFF_TICKS) return sample(TAKEOFF, TAKEOFF_PITCH, age, 2);
        double fraction = Math.min(EXIT_TICKS, age - TAKEOFF_TICKS) / (double) EXIT_TICKS;
        return new Pose(54 / 16.0 + 28 * fraction, -60 / 16.0 - 8 * fraction,
                (float) (18 * Math.sin(fraction * Math.PI / 2)), 3, age - TAKEOFF_TICKS);
    }

    /** Vector from the pad to this mission's actual destroyer port, limited to checked airspace.
     * Keep the authored ramp close and gear lift, then yaw into a climbing acceleration. */
    public record Homeward(double x, double y, double z, float heading) {
        public static Homeward toward(double dx, double dy, double dz, double range) {
            double distance = Math.hypot(dx, dz);
            double fraction = Math.min(1, range / Math.max(.001, distance));
            return new Homeward(dx*fraction, Math.min(76, dy), dz*fraction,
                    distance < .01 ? 0 : (float)Math.toDegrees(Math.atan2(dx, -dz)));
        }

        public Pose at(int age) {
            Pose base = departure(age);
            double turn = smooth((age - 54) / 64.0);
            float yaw = (float)(heading * turn);
            float bank = (float)(-Math.sin(Math.PI * turn) * heading / 18);
            if (age < TAKEOFF_TICKS) {
                return new Pose(base.y, base.z, base.pitch, 2, age, 0, yaw, bank);
            }
            double u = Math.clamp((age-TAKEOFF_TICKS)/(double)EXIT_TICKS, 0, 1);
            double climb = u*u;
            double forward = climb*u;
            return new Pose(3.375+(y-3.375)*climb, -3.75+(z+3.75)*forward,
                    (float)(26*smooth(u*1.9)), 3, age-TAKEOFF_TICKS, x*forward, yaw, bank);
        }
    }

    public static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t*t*(3-2*t);
    }

    private static Pose sample(double[][] motion, double[][] pitch, int age, int phase) {
        return new Pose(interpolate(motion, age, 1) / 16, interpolate(motion, age, 2) / 16,
                (float) interpolate(pitch, age, 1), phase, age);
    }

    private static double interpolate(double[][] keys, int age, int column) {
        for (int i = 1; i < keys.length; i++) {
            double[] next = keys[i];
            if (age <= next[0]) {
                double[] previous = keys[i - 1];
                double fraction = Math.max(0, age - previous[0]) / (next[0] - previous[0]);
                return previous[column] + (next[column] - previous[column]) * fraction;
            }
        }
        return keys[keys.length - 1][column];
    }
}
