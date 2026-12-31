package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2weapons.stratagem.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;

import java.util.*;
import static com.myhd2.hd2weapons.stratagem.StratagemRejectReason.*;

/** The order owns the attempt and current call. A delivery callback never locates a
 * target by proximity. Replacements increment the generation, invalidating old balls. */
public final class FieldOrders implements HellpodPayload {
    public static final String TYPE="hd2mission:field_module";
    private static final ResourceLocation STABILIZER=ResourceLocation.parse("hd2weapons:field_stabilizer");
    private static final ResourceLocation SEAL=ResourceLocation.parse("hd2weapons:cave_seal");
    private static final ResourceLocation UPLOAD=ResourceLocation.parse("hd2weapons:data_upload");
    private enum Phase { ORDER, WAIT, FALL, OPEN, ACTIVE, HELD, RECOVER, COMPLETE }
    private static final class Order {
        final UUID attempt;
        final String slot;
        final ResourceLocation id;
        final BlockPos anchor;
        final int radius, duration;
        Phase phase=Phase.ORDER;
        UUID call,holder;
        int generation,ticks;
        long until;
        Order(FieldAccess c,String slot,ResourceLocation id,int radius,int duration) {
            this.attempt=c.attempt();this.slot=slot;this.id=id;this.anchor=c.at(slot).immutable();
            this.radius=radius;this.duration=duration;
        }
        String token(){return attempt+"/"+slot+"/"+generation;}
        boolean available(){return phase==Phase.ORDER || phase==Phase.ACTIVE && id.equals(UPLOAD);}
        boolean near(ServerPlayer p){return EchoDelivery.near(p,anchor,radius);}
        String moduleId(){return "hd2mission:"+id.getPath();}
        String label(){return id.equals(SEAL)?"支洞封堵模块":id.equals(STABILIZER)?"巢群稳定器":"上传飞行记录";}
        boolean named(UUID expected){return expected!=null && expected.equals(call);}
    }
    private final Map<String,Order> orders=new LinkedHashMap<>();
    private int revision;
    private boolean closed;
    static void connect(){
        HellpodService.registerPayload(TYPE,FieldOrders::new);
        NeoForge.EVENT_BUS.addListener(FieldOrders::land);
        NeoForge.EVENT_BUS.addListener(FieldOrders::resolve);
        NeoForge.EVENT_BUS.addListener(FieldOrders::self);
    }
    int revision(){return revision;}
    private void advance(Order o,Phase next){
        o.phase=next;o.generation++;revision++;
        HD2Mission.logger().info("attempt={} site={} order={} phase={} call={} generation={}",
                o.attempt,o.slot,o.id,next,o.call,o.generation);
    }
    void upload(FieldAccess ctx,String slot,int radius,int duration){
        if(!ctx.template().equals("M06") || !"C".equals(slot) || radius<1 || radius>24 || duration<1 || duration>3600)
            throw new IllegalArgumentException("unsupported transfer");
        orders.computeIfAbsent(slot,s->new Order(ctx,s,UPLOAD,radius,duration));
    }
    void module(FieldAccess ctx,String slot,String key){
        boolean seal="S13".equals(slot) && "seal".equals(key);
        if(!seal && !(ctx.template().equals("M08") && "C".equals(slot) && "stabilizer".equals(key)))
            throw new IllegalArgumentException("unsupported module");
        orders.computeIfAbsent(slot,s->new Order(ctx,s,seal?SEAL:STABILIZER,18,0));
    }
    boolean uploaded(String slot){
        Order o=orders.get(slot);
        return o!=null && o.id.equals(UPLOAD) && o.phase==Phase.COMPLETE;
    }
    boolean dropped(String slot){
        Order o=orders.get(slot);
        return o!=null && o.phase==Phase.RECOVER;
    }
    boolean deployed(String slot){
        Order o=orders.get(slot);
        return o!=null && !o.id.equals(UPLOAD) && (o.phase==Phase.ACTIVE || o.phase==Phase.HELD || o.phase==Phase.COMPLETE);
    }
    UUID holder(String slot){Order o=orders.get(slot);return o==null?null:o.holder;}
    boolean consume(String slot,UUID actor){
        Order o=orders.get(slot);
        if(o==null || actor==null || !actor.equals(o.holder) || o.phase!=Phase.HELD)return false;
        o.holder=null;advance(o,Phase.COMPLETE);return true;
    }
    String hint(String slot,UUID player,String fallback){
        Order o=orders.get(slot);
        if(o==null)return fallback;
        return switch(o.phase){
            case ORDER -> o.id.equals(UPLOAD)?"守在发射台旁上传飞行记录":"向金环内投送"+o.label();
            case WAIT,FALL -> o.label()+" · 等待着陆";
            case OPEN -> o.id.equals(SEAL)?"在任务舱取出封堵模块":"稳定器正在展开";
            case RECOVER -> "{key} 回收底座东侧的模块";
            case ACTIVE -> o.id.equals(UPLOAD)?"留在发射台 "+o.radius+" 米内 · "+(100*o.ticks/o.duration)+"%":fallback;
            default -> fallback;
        };
    }
    boolean recover(FieldAccess ctx,ServerPlayer p,String slot){
        Order o=orders.get(slot);
        if(o==null || o.phase!=Phase.RECOVER || !EchoDelivery.near(p,o.anchor.east(3),3))return false;
        o.holder=p.getUUID();advance(o,Phase.HELD);return true;
    }
    private Order nearest(ServerPlayer p){
        Order selected=null;
        double distance=Double.MAX_VALUE;
        for(var o:orders.values())if(o.available() && o.near(p)){
            double next=p.distanceToSqr(Vec3.atBottomCenterOf(o.anchor));
            if(next<distance){distance=next;selected=o;}
        }
        return selected;
    }
    private static void publish(ServerPlayer p,Order o,long now){
        UUID id=p.getUUID();
        var state=StratagemRuntime.peek(id);
        if(state==null)return;
        boolean running=o!=null && o.phase==Phase.ACTIVE && o.id.equals(UPLOAD);
        String scope=o==null?null:o.token();
        StratagemService.objectiveTarget(p,scope);
        boolean changed=state.caption(o==null?"":o.id.equals(UPLOAD)?o.label():"呼叫"+o.label());
        for(ResourceLocation action:List.of(UPLOAD,SEAL,STABILIZER)){
            boolean show=o!=null && action.equals(o.id);
            var def=StratagemRegistry.get(action);
            if(show && def!=null && def.enabled())changed|=state.equip(def);
            else if(!action.equals(UPLOAD) && state.isEquipped(action))changed|=state.unequip(action);
            changed|=StratagemAvailability.onAvailability(id,action,show);
        }
        StratagemAvailability.onInProgress(id,UPLOAD,running,running?(float)o.ticks/o.duration:0);
        if(changed || running && now%10==0)StratagemService.sendLoadout(p,state,now);
    }
    void tick(FieldAccess ctx) {
        if(closed)return;
        var l=ctx.level();
        long now=ctx.now();
        for(var o:orders.values()) {
            if(ctx.done(o.slot) || o.phase==Phase.COMPLETE) {
                if(o.phase!=Phase.COMPLETE)advance(o,Phase.COMPLETE);
                if(o.call!=null)EquipmentPodPayload.removeMarker(l.dimension(),o.call);
                o.call=null;
                o.holder=null;
                continue;
            }
            if(o.phase==Phase.ACTIVE && o.id.equals(UPLOAD)){
                if(ctx.members().stream().anyMatch(o::near)){
                    if(++o.ticks>=o.duration)advance(o,Phase.COMPLETE);
                    else if(o.ticks%10==0)revision++;
                }
                continue;
            }
            if(o.phase==Phase.HELD && ctx.members().stream().noneMatch(p->p.getUUID().equals(o.holder))){
                o.holder=null;
                o.until=now+600;
                advance(o,Phase.RECOVER);
            }
            if(o.phase==Phase.RECOVER) {
                var at=o.anchor.east(3);
                if(now>=o.until || !EchoDelivery.usable(l,at))advance(o,Phase.ORDER);
                else if(now%10==0)l.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,at.getX()+.5,
                        at.getY()+.5,at.getZ()+.5,4,.18,.1,.18,.01);
            }
            if(o.call==null)continue;
            var pod=HellpodService.findPod(l,o.call);
            boolean waiting=o.phase==Phase.WAIT;
            if((waiting && StratagemRuntime.call(o.call)==null) || (!waiting && pod==null)
                    || ((waiting || o.phase==Phase.FALL) && now>=o.until)){
                UUID old=o.call;
                reset(l,o);HellpodService.abortInLevel(l,old);continue;
            }
            if(o.phase==Phase.OPEN && o.id.equals(STABILIZER) && pod!=null && pod.podState()==PodState.DEPLOYED
                    && pod.phaseAge(0)>=HellpodEntity.RECORDER_RISE_REMAINING)
                advance(o,Phase.ACTIVE);
        }
        for(var p:l.players())publish(p,ctx.members().contains(p)?nearest(p):null,now);
    }
    private void reset(ServerLevel l,Order o){
        if(o.call!=null)EquipmentPodPayload.removeMarker(l.dimension(),o.call);
        o.call=null;o.holder=null;
        var field=FieldOperations.lookup(l);
        advance(o,field!=null && field.progress(o.slot)==100?Phase.COMPLETE:Phase.ORDER);
    }
    void close(ServerLevel l) {
        if(closed)return;
        closed=true;
        if(l!=null){
            for(var p:l.players())publish(p,null,0);
            for(var o:orders.values())if(o.call!=null){
                EquipmentPodPayload.removeMarker(l.dimension(),o.call);
                HellpodService.abortInLevel(l,o.call);
            }
        }
        orders.clear();
    }
    private static FieldOrders of(ServerLevel level){
        var f=FieldOperations.lookup(level);
        return f==null || f.orders().closed?null:f.orders();
    }
    private Order find(UUID call){
        for(var o:orders.values())if(o.named(call))return o;
        return null;
    }
    private static void self(StratagemSelfCallEvent event){
        if(!UPLOAD.equals(event.stratagemId()) || event.objectiveTarget()==null || event.player()==null)return;
        var p=event.player();
        var l=p.serverLevel();
        var f=of(l);
        if(f==null || !l.dimension().location().toString().equals(event.dimensionKey())
                || !EchoDelivery.member(l,p) || !FieldMedic.canInteract(p))return;
        var o=f.nearest(p);
        if(o!=null && o.id.equals(UPLOAD) && o.phase==Phase.ORDER && o.token().equals(event.objectiveTarget()))
            f.advance(o,Phase.ACTIVE);
    }
    private static boolean module(ResourceLocation action){return SEAL.equals(action)||STABILIZER.equals(action);}
    private static void land(StratagemUtilityLandingEvent event){
        if(!module(event.stratagemId()) || event.rejection()!=NONE)return;
        var l=event.level();
        var f=of(l);
        var p=l.getServer().getPlayerList().getPlayer(event.callerId());
        var call=event.callInstanceId()==null?null:StratagemRuntime.call(event.callInstanceId());
        Order o=f!=null && EchoDelivery.member(l,p)?f.nearest(p):null;
        if(o==null || call==null || o.phase!=Phase.ORDER || !o.id.equals(event.stratagemId()) || call.landed()
                || !call.levelKey().equals(l.dimension()) || !event.callerId().equals(call.ownerId())
                || !o.token().equals(call.objectiveTarget()) || EchoDelivery.landing(l,event.target(),o.anchor)==null){
            event.reject(NO_VALID_TARGET);
            if(p!=null && p.level()==l)p.displayClientMessage(Component.literal("请向目标外侧 3–8 米的开阔金环投球"),true);
            return;
        }
        o.call=event.callInstanceId();
        o.until=MissionLifeServer.now(l.getServer())+call.definition().callInTicks()+100L;
        f.advance(o,Phase.WAIT);
    }
    private static void resolve(StratagemUtilityResolveEvent event){
        if(!module(event.stratagemId()))return;
        var l=EchoDelivery.level(event.dimensionKey());
        var f=of(l);
        var o=f==null?null:f.find(event.callInstanceId());
        if(o==null || !o.id.equals(event.stratagemId()) || o.phase!=Phase.WAIT) {
            event.reject(NO_VALID_TARGET);return;
        }
        try {
            var point=EchoDelivery.landing(l,new Vec3(event.x(),event.y(),event.z()),o.anchor);
            var call=StratagemRuntime.call(o.call);
            if(point==null || event.rejection()!=NONE || call==null || !l.dimension().equals(call.levelKey())
                    || !event.callerId().equals(call.ownerId()))throw new IllegalStateException("landing no longer valid");
            var config=MissionLifeServer.peek(l).config();
            o.until=MissionLifeServer.now(l.getServer())+config.podTimeoutTicks()+5;
            f.advance(o,Phase.FALL);
            var descriptor=new HellpodPayloadDescriptor(TYPE,o.call,Map.of("attempt",o.attempt.toString(),"gunId",o.moduleId()));
            HellpodService.launch(l,o.call,event.callerId(),point,config.podSpawnAltitude(),config.safeLandingAttempts(),
                    config.podTimeoutTicks(),descriptor);
            EquipmentPodPayload.trackMarker(l,o.call,(int)Math.floor(point.x()),(int)Math.floor(point.z()),o.label(),o.moduleId());
        } catch(RuntimeException bad){
            f.reset(l,o);event.reject(NO_VALID_TARGET);
            HD2Mission.logger().warn("delivery rejected {}",bad.toString());
        }
    }
    private static Order owner(FieldOrders f,HellpodContext ctx) {
        var o=f==null?null:f.find(ctx.podInstanceId());
        return o!=null && ctx.descriptor().typeId().equals(TYPE) && ctx.podInstanceId().equals(ctx.descriptor().claimId())
                && o.attempt.toString().equals(ctx.descriptor().data().get("attempt"))
                && o.moduleId().equals(ctx.descriptor().data().get("gunId"))?o:null;
    }
    @Override public boolean validateBeforeLaunch(HellpodContext ctx) {
        var l=EchoDelivery.level(ctx.missionKey());
        var o=owner(of(l),ctx);
        return o!=null && o.phase==Phase.FALL && MissionLandingSafety.isSafe(l,ctx.target(),0);
    }
    @Override public boolean deploy(HellpodContext ctx) {
        var l=EchoDelivery.level(ctx.missionKey());
        var f=of(l);
        var o=owner(f,ctx);
        if(o==null || o.phase!=Phase.FALL)return false;
        var pod=HellpodService.findPod(l,ctx.podInstanceId());
        if(pod==null)return false;
        pod.restoreSupport(l);
        f.advance(o,Phase.OPEN);
        return true;
    }
    @Override public void cleanup(HellpodContext ctx){abort(ctx);}
    @Override public void abort(HellpodContext ctx) {
        var l=EchoDelivery.level(ctx.missionKey());
        var f=of(l);
        var o=owner(f,ctx);
        if(o!=null)f.reset(l,o);
    }
    public static boolean take(ServerPlayer p,HellpodEntity pod,HellpodContext ctx){
        var l=p.serverLevel();
        var f=of(l);
        var o=owner(f,ctx);
        if(o==null || o.phase!=Phase.OPEN || !o.id.equals(SEAL) || !EchoDelivery.member(l,p)
                || !FieldMedic.canInteract(p) || pod.level()!=l || pod.isRemoved() || !pod.isPickable()
                || HellpodService.findPod(l,ctx.podInstanceId())!=pod)return false;
        Vec3 eye=p.getEyePosition();
        var hit=pod.getBoundingBox().clip(eye,eye.add(p.getLookAngle().scale(Math.min(4,p.entityInteractionRange()))));
        if(hit.isEmpty() || l.clip(new ClipContext(eye,hit.get(),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p)).getType()!=HitResult.Type.MISS)return false;
        EquipmentPodPayload.removeMarker(l.dimension(),o.call);
        o.holder=p.getUUID();o.call=null;pod.markEquipmentTaken();f.advance(o,Phase.HELD);
        p.displayClientMessage(Component.literal("已取出封堵模块 · 找到活跃支洞并安装"),true);
        return true;
    }
}
