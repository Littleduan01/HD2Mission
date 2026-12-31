package com.myhd2.hd2mission.armory;

/** The four R3.1 eclipse:block/eclipse displays under the armory rack.
 * Their collision barriers occupy the same cells, so do not raycast to the
 * centre via Level.clip. This class has no Minecraft or client dependencies.
 */
public final class ArmoryStations {
    private static final double[] Z = {55.5, 57.5, 61.5, 63.5};
    private static final double REACH = 3.25;
    private static final double SIN = Math.sin(Math.PI/8), COS = Math.cos(Math.PI/8);

    private ArmoryStations() {}

    public static boolean near(double x, double y, double z) {
        if (!(x >= 36 && x <= 36 + REACH && y >= 73.4 && y < 77)) return false;
        for (double centre : Z) {
            double dx = x-36, dy = Math.max(0, Math.abs(y-74.5)-.5);
            double dz = Math.max(0, Math.abs(z-centre)-.5);
            if (dx*dx + dy*dy + dz*dz <= REACH*REACH) return true;
        }
        return false;
    }

    /** Eye and look vector in deck world coordinates. Index increases southward. */
    public static int target(double x, double y, double z, double dx, double dy, double dz) {
        if (!near(x,y,z) || !(dx < 0)) return -1;
        double length = Math.sqrt(dx*dx + dy*dy + dz*dz);
        if (!(length > 1e-9 && Double.isFinite(length))) return -1;
        dx /= length;
        dy /= length;
        dz /= length;
        // R3.1 rotates the terminal 270 degrees. The 16x10x3 display
        // pivots at (8,11,4.5) by -22.5 degrees around its horizontal axis.
        double rx = x - 35.28125, ry = y - 74.6875;
        double nx = COS*rx + SIN*ry, ny = COS*ry - SIN*rx;
        double vx = COS*dx + SIN*dy, vy = COS*dy - SIN*dx;
        int best = -1;
        double nearest = Double.POSITIVE_INFINITY;
        for (int i=0; i<Z.length; i++) {
            double rz = z-Z[i];
            // Include a 1 pixel selection margin around the screen and the
            // lower keyboard shelf. Leave the empty space over the shelf free.
            double screen = hit(nx,ny,rz,vx,vy,dz,.15625,.375,.5625);
            double keyboard = hit(x-35.5,y-74.1875,rz,dx,dy,dz,.5,.1875,.5);
            double t = Math.min(screen,keyboard);
            if (t < nearest) {
                nearest = t;
                best = i;
            }
        }
        return best;
    }

    private static double hit(double x, double y, double z, double dx, double dy, double dz,
                              double halfX, double halfY, double halfZ) {
        double min = 0, max = REACH;
        for (int i=0; i<3; i++) {
            double p = i==0 ? x : i==1 ? y : z;
            double d = i==0 ? dx : i==1 ? dy : dz;
            double r = i==0 ? halfX : i==1 ? halfY : halfZ;
            if (Math.abs(d)<1e-9) {
                if (Math.abs(p)>r) return Double.POSITIVE_INFINITY;
            } else {
                double a=(-r-p)/d, b=(r-p)/d;
                min=Math.max(min, Math.min(a,b));
                max=Math.min(max, Math.max(a,b));
                if (max<min) return Double.POSITIVE_INFINITY;
            }
        }
        return min;
    }
}
