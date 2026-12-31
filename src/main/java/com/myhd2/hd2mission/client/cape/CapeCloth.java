package com.myhd2.hd2mission.client.cape;

/**
 * A shoulder-pinned cloth. Local axes point across the back, up, and away from
 * the spine. All lengths are in unscaled blocks. No world or player references.
 */
final class CapeCloth {
    static final int COLS = 7, ROWS = 11, N = COLS * ROWS;
    private static final int SUBSTEPS = 3;
    private static final double DT = 1.0 / (20 * SUBSTEPS);
    private static final double LENGTH = 1.20, PITCH = LENGTH / (ROWS - 1);
    static final double BACK = .24;

    private record Link(int a, int b, double rest, double stiffness) {}
    private static final Link[] LINKS = links();

    private static double width(int row) {
        return .68 + .12 * row / (ROWS - 1);
    }

    // A pair of diagonal seams per cell resists shear. Longer, softer seams resist folding.
    private static Link[] links() {
        var links = new java.util.ArrayList<Link>();
        for (int r = 1; r < ROWS; r++) {
            double across = width(r) / (COLS - 1);
            double diagonal = Math.hypot(PITCH, (width(r) + width(r - 1)) / (2 * (COLS - 1)));
            for (int c = 0; c < COLS; c++) {
                int i = r * COLS + c;
                links.add(new Link(i - COLS, i, PITCH, 1));
                if (c > 0) {
                    links.add(new Link(i - 1, i, across, .98));
                    links.add(new Link(i - COLS - 1, i, diagonal, .50));
                    links.add(new Link(i - COLS, i - 1, diagonal, .50));
                }
                if (r > 1) links.add(new Link(i - 2 * COLS, i, 2 * PITCH, .30));
                if (c > 1) links.add(new Link(i - 2, i, 2 * across, .18));
            }
        }
        return links.toArray(Link[]::new);
    }

    private static final class Frame {
        final double[] x = new double[N], y = new double[N], z = new double[N];

        void copy(Frame f) {
            System.arraycopy(f.x, 0, x, 0, N);
            System.arraycopy(f.y, 0, y, 0, N);
            System.arraycopy(f.z, 0, z, 0, N);
        }
    }

    private final Frame now = new Frame(), history = new Frame(), previousTick = new Frame();
    private double px, py, pz, yaw, scale, crouch, windPhase;
    private boolean started;

    void tick(double x, double y, double z, double angle, double size, boolean crouching) {
        double dx = x - px, dy = y - py, dz = z - pz;
        double target = crouching ? 1 : 0;
        if (!started || Math.abs(size - scale) > .05 || dx * dx + dy * dy + dz * dz > 4 * size * size) {
            reset(target);
            started = true;
        } else {
            previousTick.copy(now);
            double turn = Math.IEEEremainder(angle - yaw, 2 * Math.PI) / SUBSTEPS;
            double sin = Math.sin(turn), cos = Math.cos(turn);
            for (int k = 1; k <= SUBSTEPS; k++) {
                double heading = yaw + turn * k;
                double s = Math.sin(heading), c = Math.cos(heading);
                double unit = 1.0 / (size * SUBSTEPS);
                step((-dx * c - dz * s) * unit, dy * unit, (dx * s - dz * c) * unit,
                        sin, cos, crouch + (target - crouch) * k / SUBSTEPS);
            }
        }
        px = x; py = y; pz = z; yaw = angle; scale = size; crouch = target;
    }

    private void reset(double bend) {
        for (int i = 0; i < N; i++) {
            int r = i / COLS;
            now.x[i] = width(r) * ((i % COLS) / (COLS - 1.0) - .5);
            now.y[i] = Math.max(.035, 1.40 - .22 * bend - r * PITCH);
            now.z[i] = BACK + .015 * (i % COLS % 2) + .015 * r + .06 * bend;
        }
        history.copy(now);
        previousTick.copy(now);
    }

    private void step(double dx, double dy, double dz, double sin, double cos, double bend) {
        double top = 1.40 - .22 * bend;
        double forward = Math.clamp(-dz / DT, 0, 7);
        double descent = Math.clamp(-dy / DT, 0, 10);
        // Pressure in a moving air stream raises the hem. In a vertical fall
        // the spine guard redirects the fabric behind the shoulders.
        double wind = (.48 + .25 * forward * forward + .22 * descent * descent) * DT * DT;
        double gravity = (17 - .12 * forward * forward - .15 * descent * descent) * DT * DT;
        windPhase = (windPhase + (4 + forward * 2 + descent) * DT) % (2 * Math.PI);
        double pressure = 0;
        for (int i = 0; i < N; i++) {
            if (i < COLS) {
                now.y[i] = top;
                now.z[i] = BACK + .015 * (i % 2) + .06 * bend;
                continue;
            }
            if (i % COLS == 0) {
                // Vary air pressure along the material. Seams and inertia carry
                // the force through the mesh without directly animating positions.
                double row = (i / COLS) / (ROWS - 1.0);
                pressure = wind * (1 + .44 * row * Math.sin(windPhase - row * 5));
            }
            // Rebase both Verlet samples so yaw changes carry the cloth's
            // existing momentum instead of welding the lower edge to the hips.
            double x = now.x[i], y = now.y[i], z = now.z[i];
            double vx = (x - history.x[i]) * .92;
            double vy = (y - history.y[i]) * .92;
            double vz = (z - history.z[i]) * .92;
            history.x[i] = cos * x + sin * z - dx;
            history.y[i] = y - dy;
            history.z[i] = cos * z - sin * x - dz;
            now.x[i] = history.x[i] + cos * vx + sin * vz;
            now.y[i] = history.y[i] + vy - gravity;
            now.z[i] = history.z[i] + cos * vz - sin * vx + pressure;
        }

        for (int iter = 0; iter < 4; iter++) {
            for (Link l : LINKS) constrain(l);
            for (int r = 1; r < ROWS; r++) {
                // Crouching hips and a swinging rear leg project beyond the spine.
                double clearance = BACK + .06 * bend + Math.sin(Math.PI * r / (ROWS - 1)) *
                        (.06 * bend + .022 * forward);
                for (int i = r * COLS; i < (r + 1) * COLS; i++) {
                    now.z[i] = Math.max(clearance, now.z[i]);
                    now.y[i] = Math.clamp(now.y[i], .035, top + .06);
                }
            }
        }
    }

    private void constrain(Link l) {
        int a = l.a, b = l.b;
        double dx = now.x[b] - now.x[a], dy = now.y[b] - now.y[a], dz = now.z[b] - now.z[a];
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d < 1.0e-8) return;
        double delta = (1 - l.rest / d) * l.stiffness;
        if (a >= COLS) {
            delta *= .5;
            now.x[a] += delta * dx;
            now.y[a] += delta * dy;
            now.z[a] += delta * dz;
        }
        now.x[b] -= delta * dx;
        now.y[b] -= delta * dy;
        now.z[b] -= delta * dz;
    }

    float x(int i, float t) { return (float) (previousTick.x[i] + t * (now.x[i] - previousTick.x[i])); }
    float y(int i, float t) { return (float) (previousTick.y[i] + t * (now.y[i] - previousTick.y[i])); }
    float z(int i, float t) { return (float) (previousTick.z[i] + t * (now.z[i] - previousTick.z[i])); }
}
