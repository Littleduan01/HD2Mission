package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.escort.EscortRoute;
import software.bernie.geckolib.cache.object.GeoBone;
import java.util.function.Function;

/** All angles and visibility are written in both directions to avoid shared-model pose leaks. */
final class EscortRig {
    private EscortRig() {}
    static void apply(Function<String,GeoBone> bones,float travel,float degrees,float pitchDegrees,
                      float front,float rear,float stands,
                      boolean braking,boolean west,boolean east,boolean critical) {
        float roll=(float)Math.IEEEremainder(-travel/EscortRoute.TIRE, Math.TAU);
        float steering=(float)-Math.toRadians(degrees);
        double tilt=Math.toRadians(pitchDegrees);
        wheel(bones,"axle_fl","tire_fl",roll,steering,tilt,-front*16);
        wheel(bones,"axle_fr","tire_fr",roll,steering,tilt,front*16);
        wheel(bones,"axle_rl","tire_rl",roll,0,tilt,-rear*16);
        wheel(bones,"axle_rr","tire_rr",roll,0,tilt,rear*16);
        var jack=bones.apply("parking");
        if (jack!=null) jack.setPosY(.35f-9.95f*stands);
        light(bones,"brake",braking);
        light(bones,"west",west);
        light(bones,"east",east);
        light(bones,"alarm",critical);
    }

    private static void wheel(Function<String,GeoBone> bones,String axle,String tire,
                              float roll,float steer,double tilt,float lift) {
        double cosine=Math.cos(tilt);
        var pivot=bones.apply(axle);
        if(pivot!=null) {
            pivot.setRotY(steer);
            pivot.setPosY((float)(lift/cosine));
        }
        var wheel=bones.apply(tire);
        if(wheel==null) return;
        wheel.setRotX(roll);
        // Project the actual four crossed tread boxes onto gravity. Correct
        // only the tire, so its rotating facets cannot make the chassis bob.
        double sin=Math.sin(tilt);
        double slope=sin*Math.cos(steer);
        double angle=roll+Math.atan2(slope,cosine), support=0;
        for(int i=0;i<4;i++) {
            double a=angle+i*Math.PI/4;
            support=Math.max(support,8.86*Math.abs(Math.cos(a))+3.67*Math.abs(Math.sin(a)));
        }
        double reach=support*Math.hypot(slope,cosine)+3.625*Math.abs(sin*Math.sin(steer));
        // On an oblique riser, retain the high ledge briefly under the
        // outer tread during initial droop. Both-flat axles get zero lip lift.
        double droop=Math.max(0,-2*lift);
        double lip=Math.max(0,Math.min(droop,.48-droop));
        wheel.setPosY((float)((reach+.001+lip-EscortRoute.TIRE*16)/cosine));
    }

    private static void light(Function<String,GeoBone> bones,String part,boolean on) {
        var bone=bones.apply(part);
        if (bone!=null) bone.setHidden(!on);
    }
}
