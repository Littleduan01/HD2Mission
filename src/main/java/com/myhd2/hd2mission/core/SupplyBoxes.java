package com.myhd2.hd2mission.core;

import java.util.function.BooleanSupplier;

/**
 * Four supply crates on the double-sided pod: two faces (front = north / -Z, rear = south / +Z)
 * by two levels. Index 0 = front lower, 1 = front upper, 2 = rear lower, 3 = rear upper.
 * <p>
 * Hit boxes are pod-local blocks at the risen (deployed) carriage position:
 * crate x +-0.22, lower y 3.78..4.10, upper y 4.10..4.42, front z -0.36..-0.04, rear z 0.04..0.36.
 */
public final class SupplyBoxes {
    public static final int FULL=15;
    private static final double[][] BOX={
        {-0.22,3.78,-0.36, 0.22,4.10,-0.04},
        {-0.22,4.10,-0.36, 0.22,4.42,-0.04},
        {-0.22,3.78, 0.04, 0.22,4.10, 0.36},
        {-0.22,4.10, 0.04, 0.22,4.42, 0.36},
    };
    private int mask=FULL;
    private boolean committing;

    public int mask() { return mask; }

    /** Nearest crate hit by a pod-local ray (origin + direction), or -1. */
    public static int hit(double ox,double oy,double oz,double dx,double dy,double dz) {
        if (!Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)
                || !Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) return -1;
        double best=Double.POSITIVE_INFINITY;
        int index=-1;
        for(int i=0;i<4;i++) {
            double t=rayBox(ox,oy,oz,dx,dy,dz,BOX[i]);
            if(t<best){best=t;index=i;}
        }
        return index;
    }

    private static double rayBox(double ox,double oy,double oz,double dx,double dy,double dz,double[] box) {
        double[] o={ox,oy,oz};
        double[] d={dx,dy,dz};
        double tmin=0, tmax=Double.POSITIVE_INFINITY;
        for(int a=0;a<3;a++) {
            if (Math.abs(d[a])<1e-9) {
                if (o[a]<box[a] || o[a]>box[a+3]) return Double.POSITIVE_INFINITY;
            } else {
                double t1=(box[a]-o[a])/d[a];
                double t2=(box[a+3]-o[a])/d[a];
                if (t1>t2) { double swap=t1; t1=t2; t2=swap; }
                if (t1>tmin) tmin=t1;
                if (t2<tmax) tmax=t2;
                if (tmin>tmax) return Double.POSITIVE_INFINITY;
            }
        }
        return tmin;
    }

    /** Vanilla interact-at includes the requested face. Replaying it can never consume another. */
    public boolean take(int index,BooleanSupplier grant) {
        if (committing || index<0 || index>=4 || (mask & (1<<index))==0) return false;
        committing=true;
        try {
            if (!grant.getAsBoolean()) return false;
            mask &= ~(1<<index);
            return true;
        } finally { committing=false; }
    }
}
