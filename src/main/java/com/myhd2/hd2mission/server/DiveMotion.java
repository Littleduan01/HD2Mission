package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.field.Dive;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

public final class DiveMotion {
    private DiveMotion() {}
    public static boolean room(ServerPlayer p) {
        return p.level().noCollision(p, p.getDimensions(Pose.STANDING).makeBoundingBox(p.position()).deflate(1e-7));
    }
    public static boolean contact(ServerPlayer p) {
        return p.onGround() && !p.level().noCollision(p, p.getBoundingBox().deflate(1e-6).move(0,-0.055,0));
    }
    /** Check the actual low box, including entities, shapes and border. Vanilla move performs
     * subsequent sweeps and step resolution. Never teleport or clear accumulated fall damage. */
    public static Vec3 clipped(ServerPlayer p, Vec3 wanted) {
        var level=p.serverLevel();
        var box=p.getBoundingBox();
        Vec3 result=Vec3.ZERO;
        int segments=Math.max(1,(int)Math.ceil(wanted.length()/.18));
        Vec3 part=wanted.scale(1d/segments);
        for(int i=0;i<segments;i++) {
            var sweep=box.expandTowards(part);
            if(!level.hasChunksAt(net.minecraft.core.BlockPos.containing(sweep.minX,sweep.minY,sweep.minZ),
                                  net.minecraft.core.BlockPos.containing(sweep.maxX,sweep.maxY,sweep.maxZ))) break;
            Vec3 step=Entity.collideBoundingBox(p,part,box,level,level.getEntityCollisions(p,sweep));
            result=result.add(step);
            box=box.move(step);
        }
        return result;
    }
    static void push(ServerPlayer p,Dive.Direction heading,boolean launch) {
        double speed=launch?.73:.32;
        Vec3 velocity=clipped(p,new Vec3(heading.x()*speed,launch?.31:0,heading.z()*speed));
        p.setSprinting(false);
        p.setDeltaMovement(velocity);
        p.hurtMarked=true;
    }
}
