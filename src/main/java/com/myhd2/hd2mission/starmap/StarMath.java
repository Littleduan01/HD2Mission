package com.myhd2.hd2mission.starmap;

/** Coordinates shared by rendering, pointer tests and the offline projection suite. */
public final class StarMath {
    public record Disc(double x, double y, double r) {
        public boolean contains(double px, double py) {
            double dx = px - x, dy = py - y;
            return r > 0 && dx*dx + dy*dy <= r*r;
        }
        public Disc toward(Disc next, double t) {
            return new Disc(x+(next.x-x)*t, y+(next.y-y)*t, r+(next.r-r)*t);
        }
    }

    public static Disc layout(StarCatalog.Planet p, int width, int height) {
        double size = Math.min((width - 76) / 1.78, (height - 70) / 1.67);
        size = Math.max(36, size);
        double stretch = Math.clamp((double)width / height * .87, 1, 1.75);
        double horizontal = Math.min((width - 76) / 1.78, size * stretch);
        return new Disc(width*.5 + horizontal*p.x(), height*.5 - 5 + size*p.y(), size*p.radius());
    }

    /** Projection of a point relative to the camera. Matrix uses JOML's column-major order. */
    public static Disc project(float[] m, double x, double y, double z, double width, double height) {
        double w = m[3]*x + m[7]*y + m[11]*z + m[15];
        if (w <= 1e-4) return null;
        double nz = (m[2]*x + m[6]*y + m[10]*z + m[14])/w;
        if (nz < -1 || nz > 1) return null;
        return new Disc((1+(m[0]*x + m[4]*y + m[8]*z + m[12])/w)*width*.5,
                (1-(m[1]*x + m[5]*y + m[9]*z + m[13])/w)*height*.5, 0);
    }

    public record Normal(double x, double y, double z) {}
    public static Normal normal(double lat, double lon) {
        double p = Math.toRadians(lat), a = Math.toRadians(lon);
        return new Normal(Math.sin(a)*Math.cos(p), Math.sin(p), Math.cos(a)*Math.cos(p));
    }

    /** The finite-distance limb excludes a little more than the rear hemisphere. */
    public static boolean facing(double eyeDotNormal, double radius) { return eyeDotNormal > radius + .002; }
    public static double ease(double progress) {
        double t = Math.clamp(progress, 0, 1);
        return t*t*(3-2*t);
    }

    public static final class Drag {
        private double x, y, startYaw, startPitch;
        private boolean down, moved;
        private double yaw, pitch;
        public double yaw() { return yaw; }
        public double pitch() { return pitch; }
        public void press(double x, double y) {
            this.x = x; this.y = y; startYaw = yaw; startPitch = pitch;
            down = true; moved = false;
        }
        public void move(double x, double y, double r) {
            if (!down || r < 1) return;
            if (!moved && Math.hypot(x-this.x, y-this.y) < 3) return;
            moved = true;
            yaw = Math.IEEEremainder(startYaw + (x-this.x)*Math.PI/(2*r), 2*Math.PI);
            pitch = Math.clamp(startPitch + (y-this.y)*Math.PI/(2*r), -Math.PI/2, Math.PI/2);
        }
        public boolean release() {
            boolean click = down && !moved;
            down = moved = false;
            return click;
        }
        public void reset() { down = moved = false; yaw = pitch = 0; }
    }
    private StarMath() {}
}
