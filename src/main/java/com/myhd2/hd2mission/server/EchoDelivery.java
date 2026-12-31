package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import com.myhd2.hd2objectives.core.EchoMission;
import com.myhd2.hd2objectives.server.ObjectiveDirectors;
import com.myhd2.hd2weapons.stratagem.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import java.util.*;
import static com.myhd2.hd2weapons.stratagem.StratagemRejectReason.*;

/** An equipment shell carrying a non-inventory mission module. Registration is
 * conditional on HD2Objectives. All mutable business state belongs to its director. */
public final class EchoDelivery implements HellpodPayload {
    public static final String TYPE="hd2mission:echo_recorder";
    private static final ResourceLocation POD=ResourceLocation.parse("hd2weapons:echo_recorder");
    private static final ResourceLocation UPLOAD=ResourceLocation.parse("hd2weapons:data_upload");

    public static void connect() {
        HellpodService.registerPayload(TYPE,EchoDelivery::new);
        NeoForge.EVENT_BUS.addListener(EchoDelivery::tick);
        NeoForge.EVENT_BUS.addListener(EchoDelivery::land);
        NeoForge.EVENT_BUS.addListener(EchoDelivery::resolve);
        NeoForge.EVENT_BUS.addListener(EchoDelivery::self);
    }
    static ServerLevel level(String key){
        var server=ServerLifecycleHooks.getCurrentServer();
        var id=ResourceLocation.tryParse(key);
        return server==null || id==null?null:server.getLevel(ResourceKey.create(Registries.DIMENSION,id));
    }
    private static EchoMission current(ServerLevel level) {
        if(level==null || !MissionLifeServer.isMissionWorld(level))return null;
        var runtime=MissionLifeServer.peek(level);
        if(runtime==null || runtime.missionLifeState()==MissionLifeState.CLEANUP
                || runtime.missionLifeState()==MissionLifeState.WIPE_CONFIRMED || ExtractionServer.result(level)!=null)return null;
        var director=ObjectiveDirectors.peek(level);
        var echo=director==null || director.isClosed()?null:director.echo();
        return echo!=null && echo.bind(FieldMedic.attempt(level))?echo:null;
    }
    static boolean member(ServerLevel level,ServerPlayer p) {
        if(p==null || p.level()!=level || !p.isAlive() || p.isSpectator() || !p.connection.isAcceptingMessages()
                || !MissionLifeServer.belongsToMission(p.getUUID(),level.dimension()) || p.isPassenger()
                || p.getCamera()!=p || InitialMissionInsertion.locked(p) || FieldMedic.life(p)<=0)return false;
        var life=MissionLifeServer.peek(level).playerLifeState(p.getUUID());
        return life!=null && life.countsLiving();
    }
    static boolean near(ServerPlayer p,BlockPos at,int radius) {
        return Math.abs(p.getY()-at.getY())<=3 && p.distanceToSqr(Vec3.atBottomCenterOf(at))<=radius*radius;
    }
    private static String scope(EchoMission e,String slot) {
        return e.attempt()+"/"+slot+"/"+e.step(slot);
    }
    private static void publish(ServerPlayer p,EchoMission e,BlockPos d,BlockPos radar,long now) {
        var state=StratagemRuntime.peek(p.getUUID());
        if(state==null)return;
        UUID actor=p.getUUID();
        boolean alive=e!=null && e.member(actor);
        boolean call=alive && e.device()==EchoMission.Device.CALL && near(p,d,18);
        boolean main=alive && near(p,d,8) && (e.device()==EchoMission.Device.READY || e.device()==EchoMission.Device.UPLOAD);
        boolean side=alive && near(p,radar,6) && (e.radar()==EchoMission.Radar.READY || e.radar()==EchoMission.Radar.UPLOAD);
        boolean running=main && e.device()==EchoMission.Device.UPLOAD || side && e.radar()==EchoMission.Radar.UPLOAD;
        String target=call || main?scope(e,"D"):side?scope(e,"S01"):null;
        StratagemService.objectiveTarget(p,target);
        var def=StratagemRegistry.get(POD);
        boolean changed=call && def!=null && def.enabled()?state.equip(def):state.isEquipped(POD) && state.unequip(POD);
        changed|=state.caption(main?"上传回声样本":side?"上传雷达扫描":"");
        changed|=StratagemAvailability.onAvailability(actor,POD,call);
        changed|=StratagemAvailability.onAvailability(actor,UPLOAD,main || side);
        StratagemAvailability.onInProgress(actor,UPLOAD,running,running?e.transmitFraction(main?"D":"S01"):0);
        if(changed || running && now%10==0)StratagemService.sendLoadout(p,state,now);
    }
    private static void tick(LevelTickEvent.Post event) {
        if(!(event.getLevel() instanceof ServerLevel l) || !MissionLifeServer.isMissionWorld(l))return;
        var layout=MissionWorldLayout.get(l);
        if(layout==null || layout.operation()==null || !"M01".equals(layout.operation().template()))return;
        var e=current(l);
        long now=MissionLifeServer.now(l.getServer());
        if(e==null){
            for(var p:l.players())publish(p,null,null,null,now);
            return;
        }
        var d=layout.objectives().get(3).anchor();
        var r=layout.objectives().get(4).anchor();
        var c=layout.objectives().get(5);
        var actors=new ArrayList<UUID>(4);
        boolean nearD=false,nearRadar=false;
        for(var p:l.players())if(member(l,p)){
            actors.add(p.getUUID());
            nearD|=near(p,d,8);nearRadar|=near(p,r,6);
        }
        e.members(actors);
        for(UUID id:new UUID[]{e.carrier(),e.boxCarrier()})if(id!=null && !e.member(id)) {
            // The pad is a reserved recovery checkpoint, even when the carrier fell into the void.
            BlockPos pickup=d.offset(3,0,0);
            e.lose(id,usable(l,pickup)?new EchoMission.Point(pickup.getX(),pickup.getY(),pickup.getZ()):null,now);
        }
        UUID prior=e.call();
        if(prior!=null && ((e.device()==EchoMission.Device.BEACON && StratagemRuntime.call(prior)==null)
                || (e.device()==EchoMission.Device.INBOUND || e.device()==EchoMission.Device.OPEN)
                && HellpodService.findPod(l,prior)==null))e.abort(prior);
        int revision=e.revision();
        e.tick(now,nearD,nearRadar);
        if(prior!=null && e.call()==null){
            HellpodService.abortInLevel(l,prior);
            EquipmentPodPayload.removeMarker(l.dimension(),prior);
        }
        if(revision!=e.revision())log(e,"advance",null);
        if(e.cargo()==EchoMission.Cargo.DONE && e.deliveryMask()!=15 && now%10==0)deliverCrates(l,c,e);
        if(now%10==0 && !actors.isEmpty()) {
            if(e.dropped()!=null){
                var pos=e.dropped();
                l.sendParticles(ParticleTypes.END_ROD,pos.x()+.5,pos.y()+.5,pos.z()+.5,4,.2,.18,.2,.012);
            }
            if(e.device()==EchoMission.Device.SAMPLING || e.device()==EchoMission.Device.UPLOAD)
                l.sendParticles(ParticleTypes.ELECTRIC_SPARK,d.getX()+.5,d.getY()+1.4,d.getZ()+.5,6,.2,.24,.2,.02);
        }
        for(var p:l.players())publish(p,e,d,r,now);
    }
    static boolean usable(ServerLevel level,BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),net.minecraft.core.Direction.UP);
    }
    private static void deliverCrates(ServerLevel l,MissionWorldLayout.Objective c,EchoMission e){
        int sign="north".equals(c.facing())?-1:1;
        for(int i=0;i<4;i++) {
            if((e.deliveryMask()&(1<<i))!=0)continue;
            var pos=c.anchor().offset((3+i%2)*sign,0,(2+i/2)*sign);
            if(!usable(l,pos))continue;
            var crate=new SupplyCrateEntity(HD2MissionEntities.SUPPLY_CRATE.get(),l);
            crate.setVariant(SupplyCrateVariant.STANDARD);
            crate.markPoiCrate();
            crate.setPos(Vec3.atBottomCenterOf(pos));
            if(l.addFreshEntity(crate))e.markDelivered(i);
        }
    }
    private static void self(StratagemSelfCallEvent event){
        if(!UPLOAD.equals(event.stratagemId()) || event.objectiveTarget()==null)return;
        var p=event.player();
        if(p==null)return;
        var l=p.serverLevel();
        var e=current(l);
        if(e==null || !member(l,p) || !FieldMedic.canInteract(p)
                || !l.dimension().location().toString().equals(event.dimensionKey()))return;
        String slot=event.objectiveTarget().equals(scope(e,"D"))?"D":"S01";
        var layout=MissionWorldLayout.get(l);
        var site=layout.objectives().get(slot.equals("D")?3:4);
        if(event.objectiveTarget().equals(scope(e,slot)) && near(p,site.anchor(),slot.equals("D")?8:6)
                && e.upload(slot))log(e,"upload-"+slot,p.getUUID());
    }
    /** Explicitly reject impacts outside the gold ring and inside the workbench.
     * A blocked shaft or an elevated roof cannot redirect the call through a ceiling. */
    private static LandingPoint landing(ServerLevel l,Vec3 at) {
        return landing(l,at,MissionWorldLayout.get(l).objectives().get(3).anchor());
    }
    static LandingPoint landing(ServerLevel l, Vec3 at,BlockPos d) {
        if(at==null || !Double.isFinite(at.x+at.y+at.z))return null;
        var ground=BlockPos.containing(at.x,d.getY(),at.z);
        double radius=ground.distSqr(d);
        if(radius>64 || radius<9 || Math.abs(at.y-d.getY())>1.5 || !usable(l,ground))return null;
        var point=new LandingPoint(ground.getX()+.5,d.getY(),ground.getZ()+.5);
        return MissionLandingSafety.isSafe(l,point,MissionLifeServer.peek(l).config().podSpawnAltitude())?point:null;
    }
    private static void land(StratagemUtilityLandingEvent event) {
        if(!POD.equals(event.stratagemId()) || event.rejection()!=NONE)return;
        var l=event.level();
        var e=current(l);
        var p=l.getServer().getPlayerList().getPlayer(event.callerId());
        var id=event.callInstanceId();
        var call=id==null?null:StratagemRuntime.call(id);
        if(e==null || !member(l,p) || call==null || call.landed() || !call.ownerId().equals(event.callerId())
                || !l.dimension().equals(call.levelKey()) || !scope(e,"D").equals(call.objectiveTarget())
                || landing(l,event.target())==null
                || !e.claim(id,MissionLifeServer.now(l.getServer()),call.definition().callInTicks()+100L)){
            event.reject(NO_VALID_TARGET);
            if(p!=null && p.level()==l)p.displayClientMessage(Component.literal("投送未受理 · 请向金环内距底座 3–8 米的空地投球"),true);
            return;
        }
        log(e,"beacon",event.callerId());
    }
    private static void resolve(StratagemUtilityResolveEvent event) {
        if(!POD.equals(event.stratagemId()))return;
        var l=level(event.dimensionKey());
        var e=current(l);
        UUID id=event.callInstanceId();
        if(e==null || id==null || !id.equals(e.call()) || e.device()!=EchoMission.Device.BEACON) {
            event.reject(NO_VALID_TARGET);return;
        }
        try {
            var config=MissionLifeServer.peek(l).config();
            var call=StratagemRuntime.call(id);
            var point=landing(l,new Vec3(event.x(),event.y(),event.z()));
            if(event.rejection()!=NONE || call==null || !call.ownerId().equals(event.callerId())
                    || !call.levelKey().equals(l.dimension()) || point==null
                    || !e.inbound(id,MissionLifeServer.now(l.getServer()),config.podTimeoutTicks()+5))
                throw new IllegalStateException("landing invalidated");
            var descriptor=new HellpodPayloadDescriptor(TYPE,id,Map.of("attempt",e.attempt().toString(),"gunId",TYPE));
            HellpodService.launch(l,id,event.callerId(),point,config.podSpawnAltitude(),config.safeLandingAttempts(),
                    config.podTimeoutTicks(),descriptor);
            EquipmentPodPayload.trackMarker(l,id,(int)Math.floor(point.x()),(int)Math.floor(point.z()),"回声记录仪",TYPE);
            log(e,"inbound",event.callerId());
        } catch(RuntimeException failure) {
            e.abort(id);
            event.reject(NO_VALID_TARGET);
            HD2Mission.logger().warn("invalid delivery {} {}",id,failure.toString());
        }
    }
    private static EchoMission owner(ServerLevel l,HellpodContext ctx){
        var e=current(l);
        return e!=null && TYPE.equals(ctx.descriptor().typeId()) && ctx.podInstanceId().equals(ctx.descriptor().claimId())
                && ctx.podInstanceId().equals(e.call()) && e.attempt().toString().equals(ctx.descriptor().data().get("attempt"))?e:null;
    }
    @Override public boolean validateBeforeLaunch(HellpodContext ctx) {
        var l=level(ctx.missionKey());
        var e=owner(l,ctx);
        return e!=null && e.device()==EchoMission.Device.INBOUND && MissionLandingSafety.isSafe(l,ctx.target(),0);
    }
    @Override public boolean deploy(HellpodContext ctx) {
        var l=level(ctx.missionKey());
        var e=owner(l,ctx);
        if(e==null)return false;
        var pod=HellpodService.findPod(l,ctx.podInstanceId());
        if(pod==null)return false;
        pod.restoreSupport(l);
        if(!e.open(ctx.podInstanceId(),ctx.gameTick()))return false;
        log(e,"open",ctx.callerId());return true;
    }
    @Override public void cleanup(HellpodContext ctx){abort(ctx);}
    @Override public void abort(HellpodContext ctx) {
        var l=level(ctx.missionKey());
        var e=owner(l,ctx);
        if(e!=null)e.abort(ctx.podInstanceId());
        if(l!=null)EquipmentPodPayload.removeMarker(l.dimension(),ctx.podInstanceId());
    }
    public static boolean take(ServerPlayer p,HellpodEntity pod,HellpodContext ctx) {
        var l=p.serverLevel();
        var e=owner(l,ctx);
        if(e==null || !member(l,p) || !FieldMedic.canInteract(p) || pod.level()!=l || pod.isRemoved()
                || !pod.isPickable() || pod.podState()!=PodState.DEPLOYED || pod.phaseAge(0)<HellpodEntity.RECORDER_RISE_REMAINING
                || HellpodService.findPod(l,ctx.podInstanceId())!=pod)return false;
        Vec3 eye=p.getEyePosition(),end=eye.add(p.getLookAngle().scale(Math.min(4,p.entityInteractionRange())));
        var hit=pod.getBoundingBox().clip(eye,end);
        if(hit.isEmpty() || l.clip(new ClipContext(eye,hit.get(),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p)).getType()!=HitResult.Type.MISS || !e.take(ctx.podInstanceId(),p.getUUID()))return false;
        pod.markEquipmentTaken();
        EquipmentPodPayload.removeMarker(l.dimension(),ctx.podInstanceId());
        p.displayClientMessage(Component.literal("已取得回声记录仪 · 前往环坑中心接驳"),true);
        log(e,"pickup",p.getUUID());return true;
    }
    private static void log(EchoMission e,String phase,UUID player){
        HD2Mission.logger().info("mission={} attempt={} event={} actor={} call={} device={} radar={} cargo={} rev={}",
                e.mission(),e.attempt(),phase,player,e.call(),e.device(),e.radar(),e.cargo(),e.revision());
    }
}
