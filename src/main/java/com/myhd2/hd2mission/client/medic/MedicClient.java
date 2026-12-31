package com.myhd2.hd2mission.client.medic;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.EvacPanelClient;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import com.myhd2.hd2mission.client.armory.SuitActor;
import com.myhd2.hd2mission.field.FieldKit.*;
import com.myhd2.hd2mission.network.FieldPayload;
import com.myhd2.hd2mission.network.FieldPayload.State;
import com.myhd2.hd2weapons.stratagem.StratagemPhase;
import com.myhd2.hd2weapons.stratagem.client.StratagemClient;
import com.myhd2.hd2weapons.stratagem.client.StratagemClientState;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Only the server changes stock and healing. Render-time interpolation never starts a new action. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class MedicClient {
    private MedicClient(){}
    private static final KeyMapping STIM=new KeyMapping("key.hd2mission.stim",KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_V,"key.categories.hd2mission.field");
    private static final ResourceLocation ICON=ResourceLocation.fromNamespaceAndPath("hd2mission","textures/gui/field/stim.png");
    private static final Map<UUID,View> views=new HashMap<>();
    private static int level,ticks;
    private static long sequence,latestEpoch,latestRevision,cancelled,inFlight;
    private static boolean armed;
    private static SuitActor actor;
    private record View(State data,int at) {
        float elapsed(float t){return data.elapsed()+Math.clamp(ticks-at+t,0f,5f);}
        float lift(float t){
            if(data.stage()==Stage.IDLE || ticks-at>12)return 0;
            float age=elapsed(t);
            float rise=Math.clamp(age/data.windup(),0f,1f);
            float fall=Math.clamp((age-data.windup()-Math.min(5,data.duration()))/data.recovery(),0f,1f);
            return rise*rise*(3-2*rise)-fall*fall*(3-2*fall);
        }
        float press(float t){return Math.clamp((elapsed(t)-data.windup())*.5f,0f,1f);}
    }
    @SubscribeEvent public static void register(RegisterKeyMappingsEvent event){event.register(STIM);}

    public static State local(){
        var mc=Minecraft.getInstance();
        return mc.player==null || mc.level==null || level!=System.identityHashCode(mc.level)?null:state(mc.player.getUUID());
    }
    /** 0..1 intensity of the full-screen blue stim overlay during active healing. */
    public static float effectIntensity(float partialTick){
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.level==null || level!=System.identityHashCode(mc.level))return 0f;
        var v=views.get(mc.player.getUUID());
        if(v==null || v.data.stage()!=Stage.HEAL)return 0f;
        float age=v.elapsed(partialTick)-v.data.windup();
        float dur=Math.max(1f,v.data.duration());
        if(age<0f || age>dur+4f)return 0f;
        float fadeIn=Mth.clamp(age/3.0f,0f,1f);
        float fadeOut=Mth.clamp((dur-age)/9.0f,0f,1f);
        return fadeIn*fadeOut;
    }
    static State state(UUID id){
        var v=views.get(id);
        return v==null?null:v.data;
    }
    private static void clear(){
        DiveClient.clear();
        views.clear();actor=null;armed=false;cancelled=inFlight=0;
        STIM.setDown(false);
        while(STIM.consumeClick()){}
    }
    private static void checkLevel(Minecraft mc){
        int next=System.identityHashCode(mc.level);
        if(level!=next){clear();level=next;}
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){
        clear();latestEpoch=latestRevision=sequence=ticks=level=0;
    }
    public static void accept(State s){
        var mc=Minecraft.getInstance();
        checkLevel(mc);
        if(mc.player==null || mc.level==null || !mc.level.dimension().location().equals(s.world()))return;
        boolean local=mc.player.getUUID().equals(s.owner());
        if(local && (s.epoch()<latestEpoch || s.epoch()==latestEpoch && s.revision()<=latestRevision))return;
        if(!local && s.epoch()==0)return;
        var old=views.get(s.owner());
        if(old!=null && !s.newerThan(old.data))return;
        if(local){
            latestEpoch=s.epoch();latestRevision=s.revision();
            if(s.clear()){clear();return;}
            if(old==null || old.data.epoch()!=s.epoch() || old.data.life()!=s.life()){
                armed=false;cancelled=inFlight=0;
                while(STIM.consumeClick()){}
            }
        }
        // Keep the last observer revision until expiry, including idle snapshots,
        // so an older progress message cannot reanimate a finished gesture.
        if(s.clear()){
            views.remove(s.owner());
            DiveClient.syncState(s,local);
            return;
        }
        if(local && s.request()==inFlight && s.reply()!=Reply.NONE)inFlight=0;
        views.put(s.owner(),new View(s,ticks));
        FieldBodyClient.syncFromState(s,local);
        DiveClient.syncState(s,local);
        if(local && s.reply()!=Reply.NONE)notice(s.reply());
    }
    private static void notice(Reply reply){
        String text=switch(reply){
            case UNAVAILABLE -> "当前状态无法治疗";
            case DISABLED -> "本局未启用治疗针";
            case EMPTY -> "治疗针已用尽，请寻找补给";
            case FULL -> "生命值已满";
            case BUSY -> "请先结束当前动作";
            case COOLING -> "治疗针冷却中";
            case INTERRUPTED -> "治疗已中断";
            case EXPIRED -> "操作已过期";
            default -> "";
        };
        if(!text.isEmpty())Minecraft.getInstance().player.displayClientMessage(Component.literal(text),true);
    }
    private static void send(State s,long id,boolean cancel){
        PacketDistributor.sendToServer(new FieldPayload(s.mission(),s.attempt(),s.epoch(),s.life(),id,cancel));
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();ticks++;
        checkLevel(mc);
        boolean click=false;
        while(STIM.consumeClick())click=true;
        if(mc.level==null || mc.player==null || mc.getConnection()==null)return;
        views.entrySet().removeIf(e->ticks-e.getValue().at>150);
        var v=views.get(mc.player.getUUID());
        if(v==null)return;
        State s=v.data;
        var phase=StratagemClientState.phase();
        boolean ui=mc.screen!=null || !mc.isWindowActive() || EvacPanelClient.ownsPanel(mc.player);
        boolean strat=phase==StratagemPhase.INPUTTING || phase==StratagemPhase.READY_TO_THROW
                || StratagemClient.STRATAGEM_KEY.isDown();
        boolean locked=mc.getCameraEntity()!=mc.player || mc.player.isSpectator() || !mc.player.isAlive()
                || mc.player.isPassenger() || s.block()==Block.LOCKED;
        if(ui || locked || strat){
            if(ui || locked)STIM.setDown(false);
            armed=false;
            long action=s.stage()==Stage.START?s.request():inFlight;
            if((ui || strat) && action>0 && action!=cancelled){
                cancelled=action;
                send(s,action,true);
            }
            if(click && !ui)notice(locked?Reply.UNAVAILABLE:Reply.BUSY);
            return;
        }
        if(click && armed){
            armed=false;
            if(s.capacity()==0)notice(Reply.DISABLED);
            else if(s.stage()!=Stage.IDLE)notice(Reply.BUSY);
            else {
                inFlight=++sequence;
                send(s,inFlight,false);
            }
        }
        if(!STIM.isDown())armed=true;
    }

    public static String treatment(){
        var s=local();
        if(s==null)return "";
        int cd=Math.max(0,s.cooldown()-(ticks-views.get(s.owner()).at));
        return switch(s.stage()){
            case START -> "起手";
            case HEAL -> "回复";
            case FINISH -> "收针";
            case IDLE -> cd>0?((cd+19)/20)+"s":"";
        };
    }
    @SubscribeEvent public static void hud(RenderGuiEvent.Post event){
        if(com.myhd2.hd2mission.client.TacticalClient.active())return;
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.screen!=null || mc.options.hideGui || mc.player.isSpectator()
                || StratagemClientState.visible() || EvacPanelClient.ownsPanel(mc.player))return;
        var v=views.get(mc.player.getUUID());
        if(v==null || v.data.capacity()==0 || v.data.block()==Block.LOCKED)return;
        var g=event.getGuiGraphics();
        if(g.guiWidth()<300 || g.guiHeight()<170)return;
        // The vanilla bars start 91 pixels left of centre.
        int y=g.guiHeight()-(g.guiWidth()/2-91<98?82:45);
        var s=v.data;
        int tint=s.count()>0?0xffb7ffdd:0xffff8668;
        int cd=Math.max(0,s.cooldown()-(ticks-v.at));
        String label=switch(s.stage()){
            case START -> "起手";
            case HEAL -> "回复";
            case FINISH -> "收针";
            case IDLE -> cd>0?((cd+19)/20)+"s":"["+STIM.getTranslatedKeyMessage().getString()+"]";
        };
        g.fill(7,y,94,y+23,0xc216252d);
        g.blit(ICON,10,y+2,0,0,16,16,16,16);
        g.drawString(mc.font,s.count()+"/"+s.capacity(),30,y+6,tint,false);
        g.drawString(mc.font,mc.font.plainSubstrByWidth(label,30),60,y+6,0xfff0fcff,false);
        if(s.stage()!=Stage.IDLE) {
            float progress=Math.clamp((s.elapsed()-s.windup())/(float)s.duration(),0f,1f);
            g.fill(9,y+19,92,y+21,0xff4f605e);
            g.fill(9,y+19,9+(int)(83*progress),y+21,tint);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void hand(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        if(mc.player==null || event.getHand()!=InteractionHand.MAIN_HAND || mc.player.isSpectator()
                || mc.getCameraEntity()!=mc.player || mc.options.hideGui || mc.screen!=null)return;
        var view=views.get(mc.player.getUUID());
        if(view==null)return;
        float t=event.getPartialTick(),lift=view.lift(t);
        if(lift<=0)return;
        event.setCanceled(true);
        var pose=event.getPoseStack();
        pose.pushPose();
        try{
            pose.translate(.40-.21*lift,-.72+.48*lift,-.62);
            pose.mulPose(Axis.ZP.rotationDegrees(-18-36*lift));
            pose.scale(.52f,.52f,.52f);
            StimModel.draw(pose,event.getMultiBufferSource(),event.getPackedLight(),view.press(t));
        }finally{pose.popPose();}
    }

    /** The same animated suit geometry used at launch also works when YSM bypasses PlayerModel. */
    public static boolean posed(Entity entity){
        if(!(entity instanceof AbstractClientPlayer p) || !p.isAlive() || p.isSpectator()
                || p.isInvisible() || p.isPassenger() || p.isSleeping() || ArmoryClient.outfit(p.getUUID())==null)return false;
        var view=views.get(p.getUUID());
        return view!=null && view.lift(1)>0 && view.data.block()==Block.FREE;
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || views.isEmpty())return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null)return;
        var eye=event.getCamera().getPosition();
        float t=event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var buffers=mc.renderBuffers().bufferSource();
        for(var p:mc.level.players()){
            if(!posed(p) || p==event.getCamera().getEntity() && !event.getCamera().isDetached())continue;
            var view=views.get(p.getUUID());
            if(actor==null)actor=new SuitActor();
            var model=actor.model;
            var suit=ArmoryClient.outfit(p.getUUID());
            float lift=view.lift(t);
            float yaw=Mth.rotLerp(t,p.yBodyRotO,p.yBodyRot);
            int light=mc.getEntityRenderDispatcher().getPackedLightCoords(p,t);
            model.head.setRotation(.25f*lift,-.24f*lift,0);
            model.rightArm.setRotation(-2.12f*lift,-.41f*lift,.13f);
            model.leftArm.setRotation(-.28f*lift,0,-.32f);
            float walk=.58f*p.walkAnimation.speed(t)*Mth.cos(p.walkAnimation.position(t)*.6662f);
            model.leftLeg.setRotation(walk,0,0);
            model.rightLeg.setRotation(-walk,0,0);
            var pose=event.getPoseStack();
            pose.pushPose();
            try{
                SuitActor.transform(pose,p.getPosition(t).subtract(eye),yaw,p.getScale());
                ArmorStandModel.drawPosed(pose,buffers,light,suit.helmet(),suit.armor(),model);
                int blood=FieldBodyClient.bloodLevel(p.getUUID());
                if(blood>0){
                    ArmorStandModel.drawPosedBlood(pose,buffers,light,suit.helmet(),suit.armor(),model,0f,blood);
                    var brt=ArmorStandModel.bloodRenderType(blood);
                    if(brt!=null)buffers.endBatch(brt);
                }
                model.rightArm.translateAndRotate(pose);
                pose.translate(0,.60,-.09);
                pose.mulPose(Axis.ZP.rotationDegrees(90));
                pose.scale(.7f,.7f,.7f);
                StimModel.draw(pose,buffers,light,view.press(t));
            }finally{pose.popPose();}
        }
    }
}
