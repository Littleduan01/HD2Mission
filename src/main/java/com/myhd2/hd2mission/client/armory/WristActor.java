package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.TacticalClient;
import com.myhd2.hd2mission.client.medic.MedicClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;

/** Render the equipped original armour while reading. The game camera and server look never move. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class WristActor {
    private WristActor() {}
    private static SuitActor actor;
    // The shoulder pose is expressed in the Y-up, feet-origin model. The elbow
    // applies only the difference between that frame and the desired watch roll.
    private static final Quaternionf ELBOW = new Quaternionf().rotationZYX(.06f,.28f,1.16f)
            .invert().mul(new Quaternionf().rotationZYX(-.65f,-.55f,1.89f));

    static void bend(PoseStack poses,float lift) {
        poses.translate(-6f/16,17.5f/16,0);
        poses.mulPose(new Quaternionf().slerp(ELBOW,lift));
        poses.translate(6f/16,-17.5f/16,0);
    }

    static void stance(PlayerModel<?> model,float lift,float walk,float headYaw,float pitch) {
        model.leftArm.setRotation(Mth.lerp(lift,-walk,-1.16f),-.28f*lift,.06f*lift);
        model.rightArm.setRotation(walk*.72f-.10f*lift,0,.10f);
        model.head.setRotation(Mth.lerp(lift,pitch,.851f),Mth.lerp(lift,headYaw,-.765f),0);
        model.leftLeg.setRotation(walk,0,0);
        model.rightLeg.setRotation(-walk,0,0);
    }

    public static boolean posed(Entity entity) {
        return entity instanceof AbstractClientPlayer p && p.isAlive() && !p.isInvisible()
                && !p.isSpectator() && !p.isPassenger() && !p.isSleeping() && !p.isVisuallySwimming()
                && !p.isFallFlying() && ArmoryClient.outfit(p.getUUID())!=null
                && TacticalClient.wrist(p.getUUID(),1)>0 && !MedicClient.posed(p);
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){actor=null;}

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES)return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null)return;
        var camera=event.getCamera();
        var buffers=mc.renderBuffers().bufferSource();
        float t=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var pose=event.getPoseStack();
        for(var p:mc.level.players()){
            if(!posed(p) || p==camera.getEntity() && !camera.isDetached()
                    || !event.getFrustum().isVisible(p.getBoundingBox().inflate(.5)))continue;
            var suit=ArmoryClient.outfit(p.getUUID());
            if(actor==null)actor=new SuitActor();
            float lift=TacticalClient.wrist(p.getUUID(),t);
            float yaw=Mth.rotLerp(t,p.yBodyRotO,p.yBodyRot);
            float look=Mth.wrapDegrees(Mth.rotLerp(t,p.yHeadRotO,p.yHeadRot)-yaw);
            float walk=.93f*p.walkAnimation.speed(t)*Mth.cos(p.walkAnimation.position(t)*.6662f);
            stance(actor.model,lift,walk,look*Mth.DEG_TO_RAD,p.getViewXRot(t)*Mth.DEG_TO_RAD);
            int light=mc.getEntityRenderDispatcher().getPackedLightCoords(p,t);
            pose.pushPose();
            try {
                var offset=p.getPosition(t).subtract(camera.getPosition());
                if(p.isCrouching())offset=offset.add(0,-.16*p.getScale(),0);
                SuitActor.transform(pose,offset,yaw,p.getScale());
                ArmorStandModel.drawPosed(pose,buffers,light,suit.helmet(),suit.armor(),actor.model,lift);
                int blood=com.myhd2.hd2mission.client.medic.FieldBodyClient.bloodLevel(p.getUUID());
                if(blood>0){
                    ArmorStandModel.drawPosedBlood(pose,buffers,light,suit.helmet(),suit.armor(),actor.model,lift,blood);
                    var brt=ArmorStandModel.bloodRenderType(blood);
                    if(brt!=null)buffers.endBatch(brt);
                }
            } finally {pose.popPose();}
        }
    }

    static void firstPerson(PoseStack pose,float lift) {
        // Keep the screen to the left of the circular map. Only this shot uses view-space units.
        pose.translate(-.24,-.24-.57*(1-lift),-.58);
        pose.mulPose(Axis.ZP.rotation(1.90f-.60f*(1-lift)));
        pose.mulPose(Axis.YP.rotationDegrees(180));
        pose.mulPose(Axis.XP.rotation(-.52f));
        pose.scale(.87f,.87f,.87f);
        pose.translate(6f/16,-15.35f/16,2.8f/16);
    }

    public static void drawHand(PoseStack pose, MultiBufferSource buffers, int light, float lift) {
        var suit=ArmoryClient.self();
        if(suit==null)return;
        pose.pushPose();
        try {
            firstPerson(pose,lift);
            ArmorStandModel.drawLeftArm(pose,buffers,light,suit.armor());
            var player=Minecraft.getInstance().player;
            if(player!=null){
                int blood=com.myhd2.hd2mission.client.medic.FieldBodyClient.bloodLevel(player.getUUID());
                if(blood>0)ArmorStandModel.drawFirstPersonArmBlood(pose,buffers,light,suit.armor(),true,blood);
            }
        } finally {pose.popPose();}
    }
}
