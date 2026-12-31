package com.myhd2.hd2mission.escort;

import java.util.List;

/** M04 road coordinates are block centres. Y is the first air block above the deck.
 * Distance is horizontal arc length so a one-block riser cannot change the chosen lane. */
public final class EscortRoute {
    public static final double WIDTH = 2.4, LENGTH = 3.6, HEIGHT = 2.5;
    public static final double TRACK = 1.9, AXLES = 2.4, TIRE = .6, CLEARANCE = .6;
    public static final double MIN_RADIUS = 5, MAX_GRADE = .25;
    public record Point(int x, int y, int z) {}
    @FunctionalInterface public interface Surface {
        int roadY(int x, int z);
    }

    /** Forward is local -Z. Positive heading points toward +X, positive pitch lifts the nose. */
    public record Pose(double x, double y, double z, float heading, float pitch, float steering,
                       float frontTravel, float rearTravel) {
        public double along(double dx, double dz) {
            double yaw = Math.toRadians(heading);
            return dx*Math.sin(yaw) - dz*Math.cos(yaw);
        }
        public double lateral(double dx, double dz) {
            double yaw = Math.toRadians(heading);
            return dx*Math.cos(yaw) + dz*Math.sin(yaw);
        }
        private double halfWidth() {
            double steer=Math.toRadians(steering);
            return Math.max(WIDTH*.5,TRACK*.5+.25*Math.cos(steer)+TIRE*Math.abs(Math.sin(steer)));
        }
        private double longitudinal() {
            double tilt = Math.toRadians(pitch);
            double steer=Math.toRadians(steering);
            double length=Math.max(LENGTH*.5,AXLES*.5+TIRE*Math.cos(steer)+.25*Math.abs(Math.sin(steer)));
            return length*Math.cos(tilt)+(HEIGHT-TIRE)*Math.abs(Math.sin(tilt));
        }
        public double extentX() {
            double yaw=Math.toRadians(heading);
            return Math.abs(Math.sin(yaw))*longitudinal() + Math.abs(Math.cos(yaw))*halfWidth();
        }
        public double extentZ() {
            double yaw=Math.toRadians(heading);
            return Math.abs(Math.cos(yaw))*longitudinal() + Math.abs(Math.sin(yaw))*halfWidth();
        }
        public double roof() {
            double tilt=Math.toRadians(pitch);
            return y + TIRE + (HEIGHT-TIRE)*Math.cos(tilt) + LENGTH*.5*Math.abs(Math.sin(tilt));
        }
        public double low() {
            return y - AXLES*.5*Math.abs(Math.sin(Math.toRadians(pitch)))
                    - Math.max(Math.abs(frontTravel),Math.abs(rearTravel));
        }
    }

    private record Position(double x, double z) {}

    private final List<Point> path;
    private final double[] lengths;
    private final Surface surface;
    private final int fork, service;

    public EscortRoute(List<Point> path, int fork, int service, Surface surface) {
        if (path.size()<4 || path.size()>512 || fork<1 || fork>=service || service>=path.size()-1 || surface==null)
            throw new IllegalArgumentException("M04 road/checkpoints");
        this.path=List.copyOf(path);
        this.fork=fork;
        this.service=service;
        this.surface=surface;
        lengths=new double[path.size()];
        for (int i=0;i<path.size();i++) {
            var p=path.get(i);
            if (Math.abs((long)p.x)>252 || Math.abs((long)p.z)>252 || p.y<1 || p.y>300)
                throw new IllegalArgumentException("M04 road bounds");
            if (i==0) continue;
            var before=path.get(i-1);
            double span=Math.hypot(p.x-before.x,p.z-before.z);
            if (span<1 || span>512) throw new IllegalArgumentException("M04 degenerate road");
            lengths[i]=lengths[i-1]+span;
        }
    }

    public double fork() { return lengths[fork]; }
    public double service() { return lengths[service]; }
    public double end() { return lengths[lengths.length-1]; }
    public int roadY(int x,int z) { return surface.roadY(x,z); }
    public boolean sameApproach(EscortRoute second) {
        return fork==second.fork && path.subList(0,fork+1).equals(second.path.subList(0,fork+1))
                && path.getLast().equals(second.path.getLast());
    }

    private Position at(double distance) {
        double d=Math.clamp(distance,0,end());
        int low=0, high=lengths.length-1;
        while (low+1<high) {
            int mid=(low+high)>>>1;
            if (lengths[mid]<=d) low=mid;
            else high=mid;
        }
        Point a=path.get(low), b=path.get(high);
        double t=(d-lengths[low])/(lengths[high]-lengths[low]);
        return new Position(a.x+.5+(b.x-a.x)*t,a.z+.5+(b.z-a.z)*t);
    }

    private double bearing(double distance) {
        Position front=at(distance+AXLES/2), rear=at(distance-AXLES/2);
        return Math.atan2(front.x-rear.x,rear.z-front.z);
    }

    /** Active suspension pre-lifts a tire approaching a whole-block riser.
     * Both lanes have constant crossfall and full-width risers along Z. */
    private double tireHeight(double x, double z) {
        int u=(int)Math.floor(x), v=(int)Math.floor(z);
        int y=roadY(u,v);
        double top=y;
        for (int side=-1;side<=1;side+=2) {
            for (int steps=1;steps<=2;steps++) {
                double gap = side>0 ? v+steps-z : z-v+steps-1;
                if (gap>1.32) break;
                if (roadY(u,v+side*steps) <= y) continue;
                double lift=Math.clamp((1.32-gap)/1.06,0,1);
                top=Math.max(top,y+lift*lift*(3-2*lift));
            }
        }
        return top;
    }

    public Pose sample(double distance) {
        double d=Math.clamp(distance,0,end());
        var p=at(d);
        double yaw=bearing(d), s=Math.sin(yaw), c=Math.cos(yaw);
        double frontX=p.x+s*AXLES*.5, frontZ=p.z-c*AXLES*.5;
        double rearX=p.x-s*AXLES*.5, rearZ=p.z+c*AXLES*.5;
        double dx=c*TRACK*.5, dz=s*TRACK*.5;
        double fl=tireHeight(frontX-dx,frontZ-dz), fr=tireHeight(frontX+dx,frontZ+dz);
        double rl=tireHeight(rearX-dx,rearZ-dz), rr=tireHeight(rearX+dx,rearZ+dz);
        double front=(fl+fr)*.5, rear=(rl+rr)*.5;
        double pitch=Math.asin(Math.clamp((front-rear)/AXLES,-.5,.5));
        double steering = Math.IEEEremainder(bearing(d+AXLES/2)-bearing(d-AXLES/2),Math.TAU);
        return new Pose(p.x,(front+rear)*.5,p.z,(float)Math.toDegrees(yaw),(float)Math.toDegrees(pitch),
                (float)Math.clamp(Math.toDegrees(steering),-26,26),
                (float)((fr-fl)*.5),(float)((rr-rl)*.5));
    }
}
