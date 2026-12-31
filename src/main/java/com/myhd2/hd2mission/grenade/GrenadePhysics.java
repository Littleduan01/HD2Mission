package com.myhd2.hd2mission.grenade;

/**
 * Ported from Yori3o's Explosives 1.1.0, ExplosiveProjectile.tickMovement and GrenadeProjectile.
 * Copyright (c) 2026 yori3o, MIT. See META-INF/licenses/yo_bombs-MIT.txt.
 * Pure collision response shared by the server and the offline checks.
 */
public final class GrenadePhysics {
    private GrenadePhysics() {}
    public static final double VELOCITY=1.1;
    private static final double BOUNCE=.3, FRICTION=.93;
    public record Hit(double x,double y,double z,boolean wall,boolean vertical,boolean floor) {
        public boolean touched(){return wall || vertical;}
    }
    public static Hit resolve(double x,double y,double z,double dx,double dy,double dz){
        boolean hitX=Math.abs(x-dx)>1e-7;
        boolean hitY=Math.abs(y-dy)>1e-7;
        boolean hitZ=Math.abs(z-dz)>1e-7;
        if(!hitX && !hitY && !hitZ)return new Hit(x,y,z,false,false,false);
        boolean floor=hitY && y<0;
        boolean rest=floor && Math.abs(y)<.1;
        double friction=rest?.8:FRICTION;
        return new Hit(hitX?-x*BOUNCE:x*friction,
                hitY?(rest?0:-y*BOUNCE):y*friction,
                hitZ?-z*BOUNCE:z*friction,hitX||hitZ,hitY,floor);
    }
}
