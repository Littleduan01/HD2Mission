package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.medic.MedicClient;
import com.myhd2.hd2mission.field.FieldKit;
import com.myhd2.hd2mission.grenade.FieldGrenadeEntity;
import com.myhd2.hd2mission.grenade.GrenadePhysics;
import com.myhd2.hd2mission.grenade.GrenadePouch;
import com.myhd2.hd2mission.grenade.GrenadeType;
import com.myhd2.hd2mission.grenade.MissionGrenades;
import com.myhd2.hd2mission.network.FieldPayload;
import com.myhd2.hd2mission.network.GrenadePayload;
import com.myhd2.hd2weapons.stratagem.client.StratagemClient;
import com.myhd2.hd2weapons.stratagem.client.StratagemClientState;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Throwing is one authoritative request per action. Holding the grenade raises the arm and the
 * release throws. The quick key first swaps the gun out for the carried grenade, throws, and
 * only then swaps the previous slot back in.
 */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class GrenadeClient {
    private GrenadeClient(){}
    private static final ResourceLocation ICON=ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"textures/gui/field/grenade.png");
    private static final ResourceLocation FRAG_ICON=ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"textures/item/frag_grenade.png");
    private static final ResourceLocation IMPACT_ICON=ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"textures/item/impact_grenade.png");
    private static final KeyMapping THROW=binding("throw_grenade",GLFW.GLFW_KEY_G);
    /** Ticks between putting the gun away and the throw, then between the throw and taking the gun back. */
    private static final int HOLSTER_TICKS=6, REGRIP_TICKS=10;
    private static final int IDLE=0, HOLSTERING=1, THROWN=2;

    private static GrenadePayload.State latest;
    private static long sequence;
    private static boolean throwArmed,aiming;
    private static int stage,timer,returnSlot=-1,grenadeSlot=-1;

    private static KeyMapping binding(String key,int code){
        return new KeyMapping("key.hd2mission."+key,KeyConflictContext.IN_GAME,InputConstants.Type.KEYSYM,
                code,"key.categories.hd2mission.field");
    }
    public static KeyMapping key(){return THROW;}
    public static String keyName(){return THROW.getTranslatedKeyMessage().getString();}
    /** The server publishes the carried variant; the client never picks one. */
    public static GrenadeType type(){return latest==null?GrenadeType.FRAG:latest.variant();}
    public static String typeName(){return type()==GrenadeType.IMPACT?"冲击":"破片";}
    public static ResourceLocation icon(){return type()==GrenadeType.IMPACT?IMPACT_ICON:FRAG_ICON;}
    public static int capacity(){return GrenadePouch.CAPACITY;}
    public static int count(){return current()?latest.count():0;}
    private static boolean current(){
        var state=MedicClient.local();
        return state!=null && latest!=null && latest.attempt().equals(state.attempt()) &&
                latest.visit()==state.epoch() && latest.life()==state.life();
    }
    @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e){e.register(THROW);}
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e){
        e.registerEntityRenderer(MissionGrenades.TYPE.get(),Renderer::new);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){
        latest=null;sequence=0;
        throwArmed=aiming=false;
        reset();
        THROW.setDown(false);
        while(THROW.consumeClick()){}
    }
    public static void accept(GrenadePayload.State state){
        if(latest!=null && (state.visit()<latest.visit() || state.visit()==latest.visit() &&
                (state.life()<latest.life() || state.life()==latest.life() && state.revision()<=latest.revision())))return;
        latest=state;
        if(!current())return;
        switch(state.result()){
            case EMPTY -> message("手雷已用尽，请寻找补给");
            case COOLING -> message("手雷冷却中");
            case BLOCKED -> message("当前无法投掷");
            default -> {}
        }
    }
    private static void message(String text){
        var player=Minecraft.getInstance().player;
        if(player!=null)player.displayClientMessage(Component.literal(text),true);
    }
    private static void reset(){stage=IDLE;timer=0;returnSlot=grenadeSlot=-1;}

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(ClientTickEvent.Post event){
        boolean fire=false;
        while(THROW.consumeClick())fire=true;
        var mc=Minecraft.getInstance();var p=mc.player;
        var state=MedicClient.local();
        if(p==null || state==null || !current() || mc.screen!=null || mc.getConnection()==null ||
                !mc.isWindowActive() || p.isPassenger() || p.isSpectator() || !p.isAlive() ||
                mc.getCameraEntity()!=p || EvacPanelClient.ownsPanel(p) || StratagemClient.STRATAGEM_KEY.isDown() ||
                StratagemClientState.inputting() || (state.block()!=FieldKit.Block.FREE && state.block()!=FieldKit.Block.DIVING) || state.stage()!=FieldKit.Stage.IDLE){
            throwArmed=aiming=false;
            reset();
            return;
        }
        if(!THROW.isDown())throwArmed=true;

        // Right button: hold to aim with the carried grenade, release to throw.
        if(p.isUsingItem() && MissionGrenades.typeOf(p.getUseItem())!=null){aiming=true;emitAim(mc,p);}
        else if(aiming){aiming=false;request(p);}

        if(stage!=IDLE){step(mc,p);return;}
        if(fire && throwArmed){
            throwArmed=false;
            quick(mc,p);
        }
    }

    /**
     * Left click with the grenade in hand throws at once; the vanilla attack is swallowed so the
     * same click never digs a block. Driven by the interaction event because vanilla's
     * handleKeybinds consumes the keyAttack click queue before this tick handler runs.
     */
    @SubscribeEvent public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event){
        if(!event.isAttack())return;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null || MissionGrenades.typeOf(p.getMainHandItem())==null)return;
        var state=MedicClient.local();
        if(state==null || !current() || mc.screen!=null || mc.getConnection()==null || !mc.isWindowActive()
                || p.isPassenger() || p.isSpectator() || !p.isAlive() || mc.getCameraEntity()!=p
                || EvacPanelClient.ownsPanel(p) || StratagemClient.STRATAGEM_KEY.isDown()
                || StratagemClientState.inputting() || (state.block()!=FieldKit.Block.FREE && state.block()!=FieldKit.Block.DIVING)
                || state.stage()!=FieldKit.Stage.IDLE)return;
        event.setCanceled(true);
        event.setSwingHand(false);
        p.swing(InteractionHand.MAIN_HAND);
        request(p);
    }

    /** Predicted arc + landing ring while the use key is held. Mirrors GrenadePhysics integration. */
    private static void emitAim(Minecraft mc,LocalPlayer p){
        var level=mc.level;
        if(level==null)return;
        Vec3 pos=p.getEyePosition();
        Vec3 v=p.getLookAngle().scale(GrenadePhysics.VELOCITY);
        for(int i=0;i<60;i++){
            v=v.add(0,-.04,0).scale(.99);
            pos=pos.add(v);
            var cell=net.minecraft.core.BlockPos.containing(pos);
            if(level.getBlockState(cell).isSolidRender(level,cell))break;
            if(i%3==0)level.addParticle(net.minecraft.core.particles.ParticleTypes.END_ROD,pos.x,pos.y,pos.z,0,0,0);
        }
        for(int k=0;k<8;k++){
            double a=k*Math.PI/4;
            level.addParticle(net.minecraft.core.particles.ParticleTypes.FLAME,
                    pos.x+Math.cos(a)*.25,pos.y+.05,pos.z+Math.sin(a)*.25,0,0,0);
        }
    }

    private static void quick(Minecraft mc,LocalPlayer p){
        int slot=hotbarSlot(p);
        if(slot<0){message("手雷不在快捷栏");return;}
        int selected=p.getInventory().selected;
        if(selected==slot){request(p);return;}
        returnSlot=selected;grenadeSlot=slot;
        select(mc,p,slot);
        stage=HOLSTERING;timer=HOLSTER_TICKS;
    }

    private static void step(Minecraft mc,LocalPlayer p){
        // The player took over the hotbar; never fight their choice.
        if(p.getInventory().selected!=grenadeSlot){reset();return;}
        if(--timer>0)return;
        if(stage==HOLSTERING){
            p.swing(InteractionHand.MAIN_HAND);
            request(p);
            stage=THROWN;timer=REGRIP_TICKS;
        }else{
            if(returnSlot>=0)select(mc,p,returnSlot);
            reset();
        }
    }

    private static void select(Minecraft mc,LocalPlayer p,int slot){
        p.getInventory().selected=slot;
        if(mc.getConnection()!=null)mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
    }

    private static int hotbarSlot(LocalPlayer p){
        var inv=p.getInventory();
        for(int i=0;i<9;i++)if(MissionGrenades.typeOf(inv.getItem(i))!=null)return i;
        return -1;
    }

    private static void request(LocalPlayer p){
        var local=MedicClient.local();
        if(local==null)return;
        PacketDistributor.sendToServer(new GrenadePayload(local.attempt(),local.epoch(),local.life(),++sequence,type()));
    }

    private static final class Renderer extends EntityRenderer<FieldGrenadeEntity> {
        Renderer(EntityRendererProvider.Context context){super(context);}
        @Override public ResourceLocation getTextureLocation(FieldGrenadeEntity entity){
            return entity.isImpact() ? IMPACT_ICON : FRAG_ICON;
        }
        @Override public void render(FieldGrenadeEntity entity,float yaw,float partial,PoseStack pose,
                                     MultiBufferSource buffers,int light){
            pose.pushPose();
            pose.translate(0,.125,0);
            pose.mulPose(entityRenderDispatcher.cameraOrientation());
            pose.mulPose(Axis.ZP.rotationDegrees(14*(entity.tickCount+partial)));
            var v=buffers.getBuffer(RenderType.entityCutoutNoCull(getTextureLocation(entity)));
            var m=pose.last();
            corner(v,m,0,0,light);corner(v,m,0,1,light);corner(v,m,1,1,light);corner(v,m,1,0,light);
            pose.popPose();
            super.render(entity,yaw,partial,pose,buffers,light);
        }
        private static void corner(VertexConsumer v,PoseStack.Pose pose,float u,float t,int light){
            v.addVertex(pose,(u-.5f)*.34f,(.5f-t)*.34f,0).setColor(0xffffffff).setUv(u,t)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,0,0,1);
        }
    }
}
