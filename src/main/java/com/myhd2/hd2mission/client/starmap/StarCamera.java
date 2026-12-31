package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.DeckGeometry;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.SuitActor;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A detached pose for this render frame only. Vanilla computes the underlying
 * first/rear/front view every frame, so no user camera setting has to be mutated. */
public final class StarCamera {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    static final Vec3 TARGET = DeckGeometry.CENTER.add(0, -.65, 0);
    public record Pose(Vec3 position, float yaw, float pitch) {}
    private StarCamera() {}

    /** Aim from the player's eyes at the actual globe. TARGET is intentionally
     * lower than the globe for camera framing and is not a gaze target. */
    record Gaze(float bodyYaw,float headYaw,float pitch) {}
    static Gaze gaze(Vec3 eyes,float body,float head,float pitch,float travel) {
        return gaze(eyes, body, head, pitch, travel, 0, 0);
    }

    /** Frame-local neck pose. The body continues to face the terminal even
     * when the head tracks an off-centre job; nothing mutates the live player. */
    private static Gaze gaze(Vec3 eyes,float body,float head,float pitch,float travel,float yawDelta,float pitchDelta) {
        Vec3 to=DeckGeometry.CENTER.subtract(eyes);
        float yaw=(float)Math.toDegrees(Math.atan2(-to.x,to.z));
        float up=(float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance()));
        float torso=Mth.rotLerp(travel,body,yaw);
        // Blend in neck space. Adjacent angles across +/-180 must never send the head the long way.
        float neck=Mth.lerp(travel, Mth.wrapDegrees(head-body),yawDelta);
        return new Gaze(torso,neck,Mth.lerp(travel,pitch,up+pitchDelta));
    }

    /** Owned by a single open screen, sampled exactly once per camera frame.
     * The cape, shoulder equipment and pilot all consume the same sample. */
    static final class Tracking {
        private float yawDelta, pitchDelta;

        void update(Vec3 eyes, Vec3 focus, double millis) {
            Vec3 center = DeckGeometry.CENTER.subtract(eyes);
            Vec3 target = focus.subtract(eyes);
            double yaw = Math.atan2(-target.x,target.z) - Math.atan2(-center.x,center.z);
            float pitch = (float)-Math.toDegrees(Math.atan2(target.y,target.horizontalDistance()));
            float base = (float)-Math.toDegrees(Math.atan2(center.y,center.horizontalDistance()));
            float k = (float)(1-Math.exp(-Math.clamp(millis,0,100) / 74));
            yawDelta = Mth.lerp(k, yawDelta, Math.clamp(Mth.wrapDegrees((float)Math.toDegrees(yaw)), -42, 42));
            pitchDelta = Mth.lerp(k, pitchDelta, Math.clamp(pitch,-56,40) - base);
        }

        Gaze sample(Vec3 eyes,float body,float head,float pitch,float travel) {
            return gaze(eyes,body,head,pitch,travel,yawDelta,pitchDelta);
        }
    }

    public static boolean posed(Entity actor) {
        if(actor==null || actor!=Minecraft.getInstance().player || ArmoryClient.self()==null)return false;
        var screen=StarMapClient.active();
        return screen!=null && screen.shoulder()>0;
    }

    private static Gaze sample(float partial) {
        var p=Minecraft.getInstance().player;
        var screen=StarMapClient.active();
        var eyes=p.getEyePosition(partial);
        float body=Mth.rotLerp(partial,p.yBodyRotO,p.yBodyRot);
        float head=Mth.rotLerp(partial,p.yHeadRotO,p.yHeadRot);
        if(screen==null)return gaze(eyes,body,head,p.getViewXRot(partial),0);
        return screen.tracking.sample(eyes,body,head,p.getViewXRot(partial),(float)screen.shoulder());
    }

    public static float bodyYaw(float partial) { return sample(partial).bodyYaw(); }

    static void renderPilot(RenderLevelStageEvent event) {
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(!posed(p) || p.isInvisible() || event.getCamera()!=mc.gameRenderer.getMainCamera())return;
        var screen=StarMapClient.active();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var camera=event.getCamera().getPosition();
        // During a transition from first person the camera starts inside the helmet.
        if(camera.distanceToSqr(p.getEyePosition(partial))<Math.pow(.43*p.getScale(),2))return;
        if(screen.pilot==null)screen.pilot=new SuitActor();
        var model=screen.pilot.model;
        Gaze g=sample(partial);
        model.head.setRotation((float)Math.toRadians(g.pitch()),(float)Math.toRadians(g.headYaw()),0);
        model.leftArm.setRotation(-.06f,0,-.08f);
        model.rightArm.setRotation(-.06f,0,.08f);
        screen.pilot.draw(event.getPoseStack(),p.getPosition(partial).subtract(camera),g.bodyYaw(),partial);
    }

    public static Pose frame(Camera camera, Entity actor, float partial) {
        StarMapScreen screen = StarMapClient.active();
        Minecraft mc = Minecraft.getInstance();
        if (screen == null || actor != mc.player || mc.gameRenderer.getMainCamera() != camera) return null;
        Vec3 eye = actor.getEyePosition(partial);
        screen.updateFrame(eye);
        float progress = (float) screen.shoulder();
        if (progress <= 0) return null;
        double aspect = (double)mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        double zoom = screen.zoom();
        Vec3 offset = offset(eye,mc.player.getScale(),aspect,
                SectorGlobe.fill(screen.width,screen.height,screen.corridor()),zoom);
        Vec3 end = eye.add(offset);
        double allowed = offset.length();
        for (int i = 0; i < 8; i++) {
            Vec3 corner = new Vec3((i&1)==0 ? -.11:.11, (i&2)==0 ? -.11:.11, (i&4)==0 ? -.11:.11);
            Vec3 start = eye.add(corner);
            var hit = actor.level().clip(new ClipContext(start, end.add(corner),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
            if (hit.getType() == HitResult.Type.BLOCK)
                allowed = Math.min(allowed, Math.max(0, start.distanceTo(hit.getLocation())-.12));
        }
        end = eye.add(offset.normalize().scale(allowed));
        screen.distance = end.distanceTo(DeckGeometry.CENTER);
        Vec3 look = TARGET.lerp(DeckGeometry.CENTER,zoom).subtract(end);
        float yaw = (float)Math.toDegrees(Math.atan2(-look.x, look.z));
        float pitch = (float)-Math.toDegrees(Math.atan2(look.y, look.horizontalDistance()));
        return new Pose(camera.getPosition().lerp(end, progress),
                Mth.rotLerp(progress, camera.getYRot(), yaw), Mth.lerp(progress, camera.getXRot(), pitch));
    }

    /** Narrowing the lens at the original shoulder position would crop the
     * helmet entirely. Pull back along the eye-to-globe ray and leave room at
     * the lower left. The same eight-corner obstruction test applies throughout. */
    static Vec3 offset(Vec3 eye,float scale,double aspect,double fill,double zoom) {
        Vec3 to = DeckGeometry.CENTER.subtract(eye);
        Vec3 forward = to.multiply(1,0,1).normalize();
        double back = 2.55;
        double range = Math.clamp(to.horizontalDistance(),3.95,6.4);
        double framing = Math.clamp(aspect*9/16*.81/fill,.78,1.26);
        double side = .37*scale-.15 + (.82+.18*(scale-1))*5/range*framing;
        double lift = Math.clamp(.44*scale-back*to.y/range,-.75,.43);
        double overviewSide = 1.10 * Math.clamp(aspect*9/16,.45,1);
        return forward.scale(-Mth.lerp(zoom,1.6,back)).add(forward.cross(UP).scale(Mth.lerp(zoom,overviewSide,side)))
                .add(0,Mth.lerp(zoom,.25,lift),0);
    }
}
