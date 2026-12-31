package com.myhd2.hd2mission.client.launch;

/** Five second performance in the launch bay's frame. Positive Z faces out
 * towards the table. Heights are measured from the R3.1 display origin. */
record BoardMotion(double x, double y, double z, double turn, double drop, double lid,
                   double glance, double swing, double balance, Leg left, Leg right) {
    private static final double FLOOR = 17.5 / 16;
    private static final double PAD = 19.6 / 16;
    private static final double RAIL = 6.5 / 16;
    private static final double TOES = .055;
    private static final double MARK = 1.06;

    record Leg(double pitch, double roll, double lift) {}

    static double smooth(double t, double start, double end) {
        double u = Math.clamp((t - start) / (end - start), 0, 1);
        return u * u * (3 - 2 * u);
    }

    private static double bump(double u) {
        return 4 * u * (1 - u);
    }

    static BoardMotion at(double t, double startX, double startY, double startZ, double unit) {
        // Approach, push off the deck and clear the raised forward sill before turning.
        double up = Math.clamp((t - .26) / .77, 0, 1);
        double align = smooth(t, 0, .48);
        double leap = smooth(t, .47, 1.035);
        double turn = smooth(t, .98, 1.61);
        double left = smooth(t, 1.86, 2.30);
        double right = smooth(t, 2.40, 2.84);
        double glance = smooth(t, 1.47, 1.91) - smooth(t, 2.86, 3.18);
        double drop = 3.78 * smooth(t, 3.24, 4.18);
        double lid = smooth(t, 4.16, 4.93);
        double shift = -.105 * bump(left) + .13 * bump(right);
        double brace = bump(smooth(t, .87, 1.23));
        double walk = .31 * Math.sin(t * 15) * (1 - smooth(t, .24, .55))
                + .41 * Math.sin(up * Math.PI * 2)
                + .23 * Math.sin(turn * Math.PI * 2);
        double spread = bump(up) + .37 * bump(turn) + .50 * bump(left) + .50 * bump(right);
        double swing = walk - .34 * bump(left) + .34 * bump(right);

        if (t < 1.82) {
            // A 1.50-scale pilot starts 1.56 blocks below the sill, or a block
            // higher if already standing on the lip. Preserve that starting height.
            double edge = startY < .6 ? 3.22 : 2.53;
            double z = startZ + (edge - startZ) * align;
            double jump = (startY < .6 ? 1.43 : .91) * bump(up);
            double y = startY + (FLOOR - startY) * up + jump - .095 * brace;
            return new BoardMotion(startX * (1 - align), y, z + (MARK - z) * leap, turn, 0, 0,
                    glance, swing, spread, new Leg(-walk, 0, .07 * Math.max(0, walk)),
                    new Leg(walk, 0, .07 * Math.max(0, -walk)));
        }

        // The stance foot stays put. First transfer to the right to free the
        // left boot, then move the hips over the left rail for the second step.
        // The forward foot is on the lower tread. Hold the hips over the
        // front third until it lifts so the two legs meet the same belt line.
        double z = MARK + (TOES - MARK) * (.32 * smooth(t, 1.92, 2.30) + .68 * smooth(t, 2.40, 2.85));
        double len = 12 * unit;
        double hipOffset = 1.9 * unit;
        double dxL = (RAIL - hipOffset) * left - shift;
        double dxR = -(RAIL - hipOffset) * right - shift;
        double dzL = MARK + (TOES - MARK) * left - z;
        double dzR = MARK + (TOES - MARK) * right - z;
        double soleL = FLOOR + (PAD - FLOOR) * left;
        double soleR = FLOOR + (PAD - FLOOR) * right;
        double rootL = soleL + rise(dxL, dzL, len, unit);
        double rootR = soleR + rise(dxR, dzR, len, unit);
        double y = rootR + (rootL - rootR) * smooth(t, 2.27, 2.44);
        return new BoardMotion(shift, y - drop, z, 1, drop, lid, glance, swing, spread,
                lock(dxL, dzL, len, y - rootL, .175 * bump(left)),
                lock(dxR, dzR, len, y - rootR, .195 * bump(right)));
    }

    /** Find the hip height at which the lowest corner of a rigid Minecraft
     * boot touches its pad. The rotation axes are Z then X in ModelPart. */
    private static double rise(double x, double z, double length, double unit) {
        double yz = Math.sqrt(Math.max(.01, length * length - z * z));
        double down = Math.sqrt(Math.max(.01, yz * yz - x * x));
        double corner = 2 * unit * (Math.abs(x) / yz + Math.abs(z) / length * down / yz);
        return down + corner - length;
    }

    private static Leg lock(double x, double z, double length, double excess, double lift) {
        double yz = Math.sqrt(Math.max(.01, length * length - z * z));
        double down = Math.sqrt(Math.max(.01, yz * yz - x * x));
        return new Leg(Math.atan2(-z, yz), Math.atan2(-x, down), lift - excess);
    }
}
