package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.field.TacticalMap.*;
import com.myhd2.hd2mission.network.TacticalPayload.Snapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.model.data.ModelData;
import java.util.*;

/** Additive, world-space device models. The server chooses each pose; no local
 * proximity guess can reveal an undiscovered station or activate a module. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class EchoModels {
    private static final ModelResourceLocation BASE=model("base"), LEFT=model("left"),
            RIGHT=model("right"), RECORDER=model("recorder");
    private static final ModelResourceLocation SEAL=model("seal"),STABILIZER=model("stabilizer"),
            FOOT_L=model("foot_l"),FOOT_R=model("foot_r");
    private static final RandomSource RAND=RandomSource.create(19);
    private record Motion(Rig phase,long since,int value){}
    private static final Map<Kind,Motion> motions=new EnumMap<>(Kind.class);
    private EchoModels(){}
    private static ModelResourceLocation model(String part){
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath("hd2mission","block/echo/"+part));
    }
    @SubscribeEvent public static void register(ModelEvent.RegisterAdditional event){
        for(var key:List.of(BASE,LEFT,RIGHT,RECORDER,SEAL,STABILIZER,FOOT_L,FOOT_R))event.register(key);
    }
    @SubscribeEvent public static void leave(ClientPlayerNetworkEvent.LoggingOut event){motions.clear();}
    static void observe(Snapshot previous,Snapshot next){
        var level=Minecraft.getInstance().level;
        if(previous==null || !previous.attempt().equals(next.attempt()))motions.clear();
        if(level==null)return;
        long now=level.getGameTime();
        for(var s:next.view().sites())if(s.device()!=null && s.kind()!=Kind.FIELD) {
            Device d=s.device();
            Motion before=motions.get(s.kind());
            if(before==null || d.pose()!=before.phase || before.value!=d.value())
                motions.put(s.kind(),new Motion(d.pose(),before==null?now-40:now,d.value()));
        }
    }

    private static void draw(ModelResourceLocation id,PoseStack pose,MultiBufferSource buffers,int light) {
        var model=Minecraft.getInstance().getModelManager().getModel(id);
        var sink=buffers.getBuffer(Sheets.solidBlockSheet());
        RAND.setSeed(0);
        for(var quad:model.getQuads(null,null,RAND,ModelData.EMPTY,null))
            sink.putBulkData(pose.last(),quad,1,1,1,1,light,OverlayTexture.NO_OVERLAY);
    }
    static void recorder(PoseStack pose,MultiBufferSource buffers,int light){
        pose.pushPose();
        pose.translate(-.5,0,-.5);
        draw(RECORDER,pose,buffers,light);
        pose.popPose();
    }
    static void module(String id,float opened,PoseStack pose,MultiBufferSource buffers,int light) {
        if("hd2mission:echo_recorder".equals(id)){recorder(pose,buffers,light);return;}
        pose.pushPose();
        pose.translate(-.5,0,-.5);
        if("hd2mission:cave_seal".equals(id))draw(SEAL,pose,buffers,light);
        else if("hd2mission:field_stabilizer".equals(id)) {
            draw(STABILIZER,pose,buffers,light);
            float angle=ease(opened)*54;
            for(int sign=-1;sign<=1;sign+=2){
                double x=(8+sign*4.6)/16,y=6.7/16;
                pose.pushPose();
                pose.translate(x,y,.5);
                pose.mulPose(Axis.ZP.rotationDegrees(sign*angle));
                pose.translate(-x,-y,-.5);
                draw(sign<0?FOOT_L:FOOT_R,pose,buffers,light);
                pose.popPose();
            }
        }
        pose.popPose();
    }
    private static void sensor(PoseStack pose, MultiBufferSource buffers,int light,float open) {
        pose.translate(-.5,0,-.5);
        draw(BASE,pose,buffers,light);
        for(int sign=-1;sign<=1;sign+=2) {
            pose.pushPose();
            double pivot=.5+sign*.15;
            pose.translate(pivot,.5,.5);
            pose.mulPose(Axis.ZP.rotationDegrees(-sign*48*open));
            pose.translate(-pivot,-.5,-.5);
            draw(sign<0?LEFT:RIGHT,pose,buffers,light);
            pose.popPose();
        }
    }
    private static float ease(double v){
        float t=(float)Math.clamp(v,0,1);
        return t*t*(3-2*t);
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES)return;
        var mc=Minecraft.getInstance();
        var view=TacticalClient.current();
        if(view==null || mc.level==null)return;
        var camera=event.getCamera().getPosition();
        var pose=event.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        float delta=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        boolean touched=false;
        for(var site:view.sites()){
            Device d=site.device();
            if(d==null || site.kind()==Kind.FIELD && d.pose()==Rig.READY)continue;
            var position=new Vec3(site.x()+.5,d.y(),site.z()+.5);
            if(d.carrier()!=null) {
                var holder=mc.level.getPlayerByUUID(d.carrier());
                if(holder==null || holder==mc.player && mc.options.getCameraType().isFirstPerson())continue;
                position=holder.getPosition(delta).add(0,1,0).subtract(holder.getLookAngle().multiply(.4,0,.4));
            }
            if(camera.distanceToSqr(position)>112*112 || !mc.level.hasChunkAt(BlockPos.containing(position)))continue;
            var frustum=event.getFrustum();
            if(frustum!=null && !frustum.isVisible(new AABB(position.x-6,position.y-2,position.z-6,position.x+6,position.y+8,position.z+6)))continue;
            var offset=position.subtract(camera);
            int light=LevelRenderer.getLightColor(mc.level,BlockPos.containing(position).above());
            var motion=motions.get(site.kind());
            double age=motion==null?40:mc.level.getGameTime()-motion.since+delta;
            pose.pushPose();
            try {
                pose.translate(offset.x,offset.y,offset.z);
                int sign=d.north()?-1:1;
                switch(site.kind()){
                    case STATION_A,STATION_B,STATION_C,RECEIVER -> {
                        touched=true;
                        boolean receiver=site.kind()==Kind.RECEIVER;
                        float open=d.pose()==Rig.FOLDED?0:d.pose()==Rig.CALIBRATE && site.progress()>12?1:ease(age/18);
                        pose.translate(0,5,-3*sign);
                        if(receiver) {
                            pose.translate(0,.6*open,0);
                            pose.mulPose(Axis.YP.rotationDegrees(d.pose()==Rig.SEARCH?
                                    (mc.level.getGameTime()%180+delta)*2:180-d.value()));
                        }
                        pose.scale(1.85f,1.85f,1.85f);
                        sensor(pose,buffers,light,open);
                    }
                    case ECHO,ECHO_CLEAR -> {
                        if(d.pose()==Rig.RECORD || d.pose()==Rig.SAMPLE)pose.translate(0,1.05,0);
                        else if(d.pose()==Rig.DROPPED)pose.translate(3,0,0);
                        else if(d.pose()==Rig.CARRY)pose.scale(.65f,.65f,.65f);
                        else continue;
                        if(!d.north())pose.mulPose(Axis.YP.rotationDegrees(180));
                        touched=true;
                        recorder(pose,buffers,d.pose()==Rig.SAMPLE?LightTexture.FULL_BRIGHT:light);
                    }
                    case FIELD -> {
                        if(d.pose()==Rig.DROPPED)pose.translate(3,0,0);
                        else if(d.pose()!=Rig.CARRY)continue;
                        touched=true;
                        pose.scale(.65f,.65f,.65f);
                        module("hd2mission:cave_seal",0,pose,buffers,light);
                    }
                    case CRANE -> {
                        if(d.pose()==Rig.DELIVERED)continue;
                        touched=true;
                        if(d.pose()!=Rig.CARRY) {
                            double t=d.pose()==Rig.LIFT?Math.clamp((d.value()+Math.min(5,age))/60d,0,1):0;
                            double y=d.pose()==Rig.BOX?0:1.8+2.2*ease(t*6)-4*ease((t-.68)*3.125);
                            pose.translate(sign*(-4+8*ease((t-.16)*1.95)),y,sign*(d.pose()==Rig.BOX?2:-2+4*ease((t-.48)*4)));
                        } else pose.scale(.6f,.6f,.6f);
                        pose.translate(-.5,0,-.5);
                        mc.getBlockRenderer().renderSingleBlock(Blocks.BARREL.defaultBlockState(),pose,buffers,
                                light,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,RenderType.solid());
                    }
                    default -> {}
                }
            } finally {pose.popPose();}
        }
        if(touched){
            buffers.endBatch(Sheets.solidBlockSheet());
            buffers.endBatch(RenderType.solid());
        }
    }
}
