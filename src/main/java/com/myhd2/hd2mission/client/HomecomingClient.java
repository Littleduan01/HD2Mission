package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.armory.ArmorStandModel;
import com.myhd2.hd2mission.client.audio.HD2AudioManager;
import com.myhd2.hd2mission.core.Debrief;
import com.myhd2.hd2mission.core.PelicanFlight;
import com.myhd2.hd2mission.network.HomecomingPayload;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import org.joml.Matrix4f;

import java.util.SplittableRandom;
import java.util.UUID;

/** The deck keeps the player grounded. The camera, rider and team follow the moving displays
 * on the same visual clock. No synthetic players are inserted into the level or tab list. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class HomecomingClient {
    private static final com.myhd2.hd2mission.core.ReturnTransition transition =
            new com.myhd2.hd2mission.core.ReturnTransition();
    private static UUID mission;
    private static ResourceLocation deck;
    private static long start, landed=-1;
    private static Debrief report;
    private static SimpleSoundInstance motor, sparks;
    private static boolean showingCards;
    private static double groupCenter;
    // Relative to the actual rider. Leave the rear rail at +1.60 and the two spark jets clear.
    private static final Vec3[] WING = {
            new Vec3(-2.10, 0, 1.06), new Vec3(1.86, 0, .82)
    };
    private static final Vec3[] FULL_SQUAD = {
            WING[0], new Vec3(1.66, 0, .94), new Vec3(3.02, 0, -.22)
    };
    private static Vec3[] formation = WING;
    private HomecomingClient() {}

    private static SimpleSoundInstance cue(String key, float volume) {
        var id=ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,key);
        return HD2AudioManager.playCue(SoundEvent.createVariableRangeEvent(id), SoundSource.BLOCKS, volume, 1f, true);
    }

    public static void transfer(com.myhd2.hd2mission.network.TransferPayload p) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(p.world())
                || !p.world().getPath().equals("mission_" + p.mission().toString().substring(0,8))) return;
        if (p.returning()) transition.begin(p.mission(), net.minecraft.Util.getMillis());
        else com.myhd2.hd2mission.client.launch.LaunchClient.insertionEnded(p.mission());
    }

    /** Runs on the last GUI pass even when Minecraft temporarily has no level or local player. */
    public static void transferFrame() {
        if (!transition.pending()) return;
        var mc=Minecraft.getInstance();
        var screen=mc.screen;
        boolean loading=screen instanceof net.minecraft.client.gui.screens.ReceivingLevelScreen
                || screen instanceof net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
        boolean safe=screen==null || loading && screen.children().stream().noneMatch(widget ->
                widget instanceof net.minecraft.client.gui.components.AbstractWidget button && button.visible && button.active);
        boolean ready=active() && screen==null && mc.getOverlay()==null
                && mc.level.hasChunk(2, 5) && mc.level.hasChunk(2, 6)
                && mc.levelRenderer.isSectionCompiled(new net.minecraft.core.BlockPos(42,72,91));
        long now=net.minecraft.Util.getMillis();
        float opacity=transition.opacity(now,safe,mission,ready);
        if (opacity<=0) return;
        var g=new net.minecraft.client.gui.GuiGraphics(mc,mc.renderBuffers().bufferSource());
        int width=g.guiWidth(), height=g.guiHeight();
        var overlay=RenderType.guiOverlay();
        g.fill(overlay,0,0,width,height,Math.round(255*opacity)<<24);
        // Small activity mark for slow transfers. No screen replacement or input interception.
        long elapsed=transition.elapsed(now);
        if (elapsed>1200 && !ready) {
            for (int i=0;i<3;i++) {
                int x=width/2-12+i*9;
                int a=(int)(145+90*Math.sin(.006*elapsed-i));
                g.fill(overlay,x,height-26,x+6,height-24,(a<<24)|0xffd447);
            }
        }
        g.flush();
    }

    public static void accept(HomecomingPayload p) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || !mc.level.dimension().location().equals(p.world())
                || !p.world().getPath().startsWith("hd2deck_r31_") || p.age()<0 || p.age()>240) return;
        long now=mc.level.getGameTime();
        if (!p.mission().equals(mission) || !p.world().equals(deck)) {
            clear();
            mission=p.mission();
            deck=p.world();
            start=now-p.age();
            if (!p.landed() && p.age()<12) motor=cue("return_lift",.72f);
        }
        if (showingCards || landed>=0) return;
        if (!p.cards().isEmpty()) {
            report=Debrief.decode(p.cards());
            int crew=report==null?1:(int)report.cards().stream().filter(Debrief.Card::extracted).count();
            formation=crew>=4 ? FULL_SQUAD : WING;
            groupCenter=crew==2 ? -.775 : crew>=4 ? .73 : 0;
        }
        if (Math.abs(now-start-p.age())>3) start=now-p.age();
        if (p.landed()) {
            landed=now;
            sparks=cue("iron_sparks",.80f);
        }
    }

    public static boolean inSequence() {
        return active();
    }

    private static boolean active() {
        var mc=Minecraft.getInstance();
        return deck!=null && mc.level!=null && mc.player!=null
                && deck.equals(mc.level.dimension().location()) && mc.player.isAlive();
    }

    public static boolean riding(Entity actor) {
        return landed < 0 && active() && actor == Minecraft.getInstance().player;
    }

    private static double motion(float partial) {
        return landed >= 0 ? 1 : PelicanFlight.smooth(
                (Minecraft.getInstance().level.getGameTime() - start + partial) / 96.0);
    }

    public static Vec3 riderPosition(float partial) {
        double t = motion(partial);
        return new Vec3(42.5, 66 + 7 * t, 103.4 - 12 * t);
    }

    public static Vec3 camera(Entity actor, float partial) {
        var mc=Minecraft.getInstance();
        if (!active() || actor!=mc.player) return null;
        double t=motion(partial);
        // Stay inside the moving opening until the lens has cleared the front lip at z=87.
        double push=pushIn(partial);
        return new Vec3(42.5+groupCenter*push,68.45+7*t,96.1-12*t+(7.3-framingDistance())*push);
    }

    private static double pushIn(float partial) {
        return landed<0 ? 0 : PelicanFlight.smooth(
                (Minecraft.getInstance().level.getGameTime()-landed+partial-18)/24.0);
    }

    private static double framingDistance() {
        var mc=Minecraft.getInstance();
        double aspect=mc.getWindow().getWidth()/(double)Math.max(1,mc.getWindow().getHeight());
        double halfHeight=Math.max(4.15,3.9/aspect);
        return Math.clamp(halfHeight/Math.tan(Math.toRadians(mc.options.fov().get()*.5)),3.2,16);
    }

    public static float pitch(float partial) {
        return (float)(10+(Math.toDegrees(Math.atan2(1.85,framingDistance()))-10)*pushIn(partial));
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Pre event) {
        if (active()) event.setCanceled(true);
    }
    @SubscribeEvent public static void hand(RenderHandEvent event) {
        if (active()) event.setCanceled(true);
    }
    @SubscribeEvent public static void lock(MovementInputUpdateEvent event) {
        if (!active() || event.getEntity()!=Minecraft.getInstance().player) return;
        var input=event.getInput();
        input.forwardImpulse=input.leftImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=input.shiftKeyDown=false;
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
        if (event.getConnection()==null || !event.getConnection().isConnected()) transition.clear();
    }
    private static void clear() {
        var sounds=Minecraft.getInstance().getSoundManager();
        if (motor!=null) sounds.stop(motor);
        if (sparks!=null) sounds.stop(sparks);
        motor=sparks=null;
        report=null;
        deck=null;
        mission=null;
        landed=-1;
        showingCards=false;
        formation=WING;
        groupCenter=0;
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (deck==null) return;
        var mc=Minecraft.getInstance();
        if (mc.player==null || mc.level==null || !deck.equals(mc.level.dimension().location()) || !mc.player.isAlive()) {
            clear();
            return;
        }
        if (showingCards) {
            // Keep the live deck and the whole squad in frame until the report closes.
            if (!(mc.screen instanceof DebriefScreen)) clear();
            return;
        }
        long now=mc.level.getGameTime();
        if (landed<0) {
            if (now-start>135) clear();
            return;
        }
        if (now-landed<42) return;
        if (mc.screen!=null && now-landed<150) return;
        if (mc.screen!=null) { clear(); return; }
        showingCards=true;
        mc.setScreen(new DebriefScreen(report,deck));
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || !active()) return;
        var mc=Minecraft.getInstance();
        var pose=event.getPoseStack();
        var eye=event.getCamera().getPosition();
        var buffers=mc.renderBuffers().bufferSource();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        pose.pushPose();
        try {
            pose.translate(-eye.x,-eye.y,-eye.z);
            var at = riding(mc.player) ? riderPosition(partial) : mc.player.getPosition(partial);
            if (riding(mc.player)) {
                // Render the original player (including YSM) at the visual floor, bypassing
                // culling of the stationary player behind the camera at the beginning.
                var player = mc.player;
                var dispatcher = mc.getEntityRenderDispatcher();
                int light = dispatcher.getPackedLightCoords(player, partial);
                pose.pushPose();
                try {
                    pose.translate(at.x, at.y, at.z);
                    dispatcher.getRenderer(player).render(player, player.getYRot(), partial,
                            pose, buffers, light);
                } finally {
                    pose.popPose();
                }
                int blood = com.myhd2.hd2mission.client.medic.FieldBodyClient.bloodLevel(player.getUUID());
                if (blood > 0) {
                    var rt = ArmorStandModel.bloodRenderType(blood);
                    if (rt != null) {
                        buffers.endBatch();
                        var suit = com.myhd2.hd2mission.client.armory.ArmoryClient.outfit(player.getUUID());
                        String helmet = suit != null ? suit.helmet() : "basic";
                        String armor = suit != null ? suit.armor() : "basic";
                        float yaw = net.minecraft.util.Mth.rotLerp(partial, player.yBodyRotO, player.yBodyRot);
                        float scale = player.getScale();
                        pose.pushPose();
                        try {
                            pose.translate(at.x, at.y, at.z);
                            pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180.0F - yaw));
                            pose.scale(scale, scale, scale);
                            com.myhd2.hd2mission.client.armory.YsmArmorBlood.render(
                                    player, pose, buffers.getBuffer(rt), light, helmet, armor);
                        } finally {
                            pose.popPose();
                        }
                        buffers.endBatch(rt);
                    }
                }
            }
            if (report!=null) {
                // Each destroyer is private. Show only teammates who actually boarded.
                int count=0;
                for (var card:report.cards()) {
                    if (!card.extracted() || card.id().equals(mc.player.getUUID())) continue;
                    Vec3 slot=formation[count++];
                    pose.pushPose();
                    pose.translate(42.5+slot.x,at.y,at.z+slot.z);
                    pose.scale(1.5f,1.5f,1.5f);
                    ArmorStandModel.draw(pose,buffers,0x00e000e0,card.scoutHelmet()?"scout":"basic",
                            card.scoutArmor()?"scout":"basic");
                    pose.popPose();
                    if (count==formation.length) break;
                }
            }
            if (landed>=0 && !showingCards) {
                double age=mc.level.getGameTime()-landed+partial;
                var type=RenderType.lightning();
                var vertices=buffers.getBuffer(type);
                for(int side=-1;side<=1;side+=2) {
                    fountain(vertices,pose.last().pose(),side,age);
                }
                buffers.endBatch(type);
            }
        } finally { pose.popPose(); }
    }

    /** Independent ballistic sparks with a hot head, cooling tail and a wider amber halo. */
    private static void fountain(VertexConsumer v, Matrix4f m, int side, double age) {
        for (int burst=Math.max(0,(int)age-20);burst<=Math.min(26,(int)age);burst++) {
            var random=new SplittableRandom(313L+side*911L+burst*7127L);
            for (int i=0;i<(burst<4?22:10);i++) {
                double t=age-burst-random.nextDouble();
                double vx=side*random.nextDouble(-.115,.145), vz=random.nextDouble(-.07,.13);
                double vy=random.nextDouble(.24,.68);
                double y=vy*t-.032*t*t;
                if (t<0 || y<0) continue;
                double x=42.5+side*3.55+vx*t, z=89.3+vz*t;
                double dy=vy-.064*t, norm=Math.max(.05,Math.hypot(vx,dy));
                float life=(float)Math.clamp(1-t/21,0,1);
                for(int pass=0;pass<2;pass++) {
                    double w=(pass==0?.037:.010)*life/norm;
                    float a=(float)(w*dy), b=(float)(w*vx);
                    float px=(float)x, py=(float)(y+73.12), pz=(float)z;
                    float tx=px-(float)vx*.64f, ty=py-(float)dy*.64f;
                    int col=((int)(life*(pass==0?75:255))<<24) | (pass==0?0xff7309:0xffdb85);
                    v.addVertex(m,px-a,py+b,pz).setColor(col);
                    v.addVertex(m,px+a,py-b,pz).setColor(col);
                    v.addVertex(m,tx+a,ty-b,pz).setColor(0x08ff4800);
                    v.addVertex(m,tx-a,ty+b,pz).setColor(0x08ff4800);
                }
            }
        }
    }
}
