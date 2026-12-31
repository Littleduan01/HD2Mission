package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.SupplyConfig;
import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2weapons.data.SupplyItems;
import com.myhd2.hd2weapons.stratagem.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.myhd2.hd2weapons.stratagem.StratagemRejectReason.*;

/** A claim starts at the first valid beacon landing. Only a matching mission attempt
 * can launch or service its pod. The reinforcement budget is never consulted or mutated. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID)
public final class SupplyPayload implements HellpodPayload {
    public static final String TYPE="hd2mission:squad_supply";
    private static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath("hd2weapons","resupply");
    private static final Map<ResourceKey<Level>,Team> TEAMS=new HashMap<>();
    private static final class Team {
        final UUID attempt;
        final SupplyOrder order=new SupplyOrder();
        int life;
        Team(UUID attempt){this.attempt=attempt;}
    }

    private static boolean running(ServerLevel level) {
        var squad=MissionLifeServer.peek(level);
        return SupplyConfig.ENABLED.get() && squad!=null && ExtractionServer.result(level)==null
                && squad.missionLifeState()!=MissionLifeState.CLEANUP
                && squad.missionLifeState()!=MissionLifeState.WIPE_CONFIRMED;
    }

    private static Team current(ServerLevel level) {
        if(level==null || !MissionLifeServer.isMissionWorld(level) || !running(level))return null;
        var attempt=FieldMedic.attempt(level);
        if(attempt==null)return null;
        var team=TEAMS.get(level.dimension());
        if(team==null || !team.attempt.equals(attempt)) {
            team=new Team(attempt);
            TEAMS.put(level.dimension(),team);
        }
        return team;
    }

    private static boolean member(ServerLevel level,ServerPlayer p) {
        if(p==null || !p.isAlive() || p.isSpectator() || p.level()!=level
                || !MissionLifeServer.belongsToMission(p.getUUID(),level.dimension())
                || InitialMissionInsertion.locked(p) || FieldMedic.life(p)<=0)return false;
        var life=MissionLifeServer.peek(level).playerLifeState(p.getUUID());
        return life!=null && life.countsLiving();
    }

    /** Send through the existing menu only when availability or the shared deadline changes. */
    private static void publish(ServerLevel level,Team team,long now) {
        var def=StratagemRegistry.get(ID);
        if(def==null)return;
        for(var p:level.players()) {
            var state=StratagemRuntime.peek(p.getUUID());
            if(state==null)continue;
            boolean available=team!=null && def.enabled() && def.defaultEquipped() && member(level,p);
            boolean changed=available && state.equip(def);
            changed |= StratagemAvailability.onAvailability(p.getUUID(),ID,available);
            changed |= state.syncTeamCooldown(def,team==null?0:team.order.deadline(),now);
            if(changed)StratagemService.sendLoadout(p,state,now);
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if(!(event.getLevel() instanceof ServerLevel level) || !MissionLifeServer.isMissionWorld(level))return;
        long now=MissionLifeServer.now(level.getServer());
        if(now%5!=0)return;
        var team=current(level);
        if(team==null) {
            if(TEAMS.remove(level.dimension())!=null)publish(level,null,now);
            return;
        }
        var order=team.order;
        UUID id=order.request();
        if(id!=null && (order.expired(now) || (!order.inbound() && StratagemRuntime.call(id)==null))) {
            if(order.inbound()){
                HellpodService.abortInLevel(level,id);
                EquipmentPodPayload.removeMarker(level.dimension(),id);
            }
            order.finish(id,false);
        }
        publish(level,team,now);
    }
    static void forget(ResourceKey<Level> key){TEAMS.remove(key);}
    @SubscribeEvent public static void stopping(ServerStoppingEvent event){TEAMS.clear();}

    @SubscribeEvent public static void land(StratagemUtilityLandingEvent e) {
        if(!ID.equals(e.stratagemId()) || e.rejection()!=NONE)return;
        var level=e.level();
        var team=current(level);
        var caller=level.getServer().getPlayerList().getPlayer(e.callerId());
        var id=e.callInstanceId();
        var call=id==null?null:StratagemRuntime.call(id);
        if(team==null || !member(level,caller) || call==null || call.landed()
                || !call.levelKey().equals(level.dimension()) || !e.callerId().equals(call.ownerId())) {
            e.reject(NO_VALID_TARGET);return;
        }
        long now=MissionLifeServer.now(level.getServer());
        long timeout=call.definition().callInTicks()+call.payload().delayTicks()+100L;
        if(!team.order.claim(id,now,SupplyConfig.COOLDOWN.get(),timeout,SupplyConfig.REFUND.get())){
            e.reject(team.order.request()==null?ON_COOLDOWN:ALREADY_ACTIVE);return;
        }
        team.life=FieldMedic.life(caller);
        publish(level,team,now);
    }

    private static ServerLevel level(String key) {
        var server=ServerLifecycleHooks.getCurrentServer();
        var location=ResourceLocation.tryParse(key);
        return server==null || location==null?null:server.getLevel(ResourceKey.create(Registries.DIMENSION,location));
    }

    @SubscribeEvent public static void resolve(StratagemUtilityResolveEvent e) {
        if(!ID.equals(e.stratagemId()))return;
        var level=level(e.dimensionKey());
        Team team=current(level);
        UUID id=e.callInstanceId();
        if(team==null || id==null || !id.equals(team.order.request()) || team.order.inbound()) {
            e.reject(NO_VALID_TARGET);return;
        }
        var caller=level.getServer().getPlayerList().getPlayer(e.callerId());
        var config=MissionLifeServer.peek(level).config();
        long now=MissionLifeServer.now(level.getServer());
        try {
            if(e.rejection()!=NONE || !member(level,caller) || FieldMedic.life(caller)!=team.life
                    || !team.order.launch(id,now,config.podTimeoutTicks()+5))
                throw new IllegalStateException("caller no longer eligible");
            var beacon=new LandingPoint(e.x(),e.y(),e.z());
            LandingPoint landing = null;
            try {
                var direct = MissionLandingSafety.directSurface(level, beacon);
                if (MissionLandingSafety.isSafe(level, direct, 0)) {
                    landing = direct;
                }
            } catch (RuntimeException ignored) {
                // Fall back to nearest safe column.
            }
            if (landing == null) {
                landing = MissionLandingSafety.insertionColumn(level,beacon,config.safeLandingAttempts(),
                        config.podSpawnAltitude()).orElseThrow(()->new IllegalStateException("no clear landing"));
            }
            var descriptor=new HellpodPayloadDescriptor(TYPE,id,Map.of("attempt",team.attempt.toString()));
            HellpodService.launch(level,id,e.callerId(),landing,config.podSpawnAltitude(),
                    config.safeLandingAttempts(),config.podTimeoutTicks(),descriptor);
            EquipmentPodPayload.trackMarker(level,id,(int)Math.floor(landing.x()),(int)Math.floor(landing.z()),
                    "补给舱",com.myhd2.hd2mission.field.TacticalMap.RESUPPLY_ICON);
            HD2Mission.logger().info("[Supply] attempt={} request={} phase=inbound",team.attempt,id);
        } catch(RuntimeException ex) {
            team.order.finish(id,false);
            publish(level,team,now);
            e.reject(NO_VALID_TARGET);
            HD2Mission.logger().warn("[Supply] attempt={} request={} denied: {}",team.attempt,id,ex.toString());
        }
    }

    private static Team owner(ServerLevel level,HellpodContext ctx) {
        var team=current(level);
        return team!=null && TYPE.equals(ctx.descriptor().typeId())
                && ctx.podInstanceId().equals(ctx.descriptor().claimId())
                && team.attempt.toString().equals(ctx.descriptor().data().get("attempt"))?team:null;
    }

    @Override public boolean validateBeforeLaunch(HellpodContext ctx) {
        var level=level(ctx.missionKey());
        var team=owner(level,ctx);
        return team!=null && team.order.inbound() && ctx.podInstanceId().equals(team.order.request())
                && MissionLandingSafety.isSafe(level,ctx.target(),0);
    }
    @Override public boolean deploy(HellpodContext ctx) {
        var level=level(ctx.missionKey());
        var team=owner(level,ctx);
        //  planting: the impact shaft is two blocks deep; put them back before isSafe, which
        // requires a sturdy floor under the landing column (an open shaft would refuse deploy).
        var pod=HellpodService.findPod(level,ctx.podInstanceId());
        if(pod!=null)pod.restoreSupport(level);
        if(team==null || !MissionLandingSafety.isSafe(level,ctx.target(),0))return false;
        boolean ok=team.order.finish(ctx.podInstanceId(),true);
        if(ok){
            if(pod!=null){
                EquipmentPodPayload.trackMarker(level,ctx.podInstanceId(),pod.getBlockX(),pod.getBlockZ(),
                        "补给舱",com.myhd2.hd2mission.field.TacticalMap.RESUPPLY_ICON);
            }
            HD2Mission.logger().info("[Supply] attempt={} request={} phase=open mask=15",team.attempt,ctx.podInstanceId());
        }
        return ok;
    }
    @Override public void abort(HellpodContext ctx) {
        var level=level(ctx.missionKey());
        if(level!=null)EquipmentPodPayload.removeMarker(level.dimension(),ctx.podInstanceId());
        var team=owner(level,ctx);
        if(team!=null && team.order.finish(ctx.podInstanceId(),false)) {
            publish(level,team,ctx.gameTick());
            HD2Mission.logger().info("[Supply] request={} phase=aborted cooldownEnd={}",ctx.podInstanceId(),team.order.deadline());
        }
    }

    /** The dropped shell crushes what stands under it, exactly like the  reinforcement pod. */
    public static void impactContacts(ServerLevel level,HellpodContext ctx) {
        if(level==null || ctx==null)return;
        ReinforcementHellpodPayload.damageContacts(level,ctx,null);
    }

    /** InteractAt carries entity + face. Verify a fresh server ray and reject through-wall requests. */
    public static void take(ServerPlayer p,HellpodEntity pod,HellpodContext ctx,SupplyBoxes boxes,Vec3 relative) {
        var level=p.serverLevel();
        if(ctx==null || pod.level()!=level || !pod.isPickable() || pod.isRemoved()
                || HellpodService.findPod(level,ctx.podInstanceId())!=pod || owner(level,ctx)==null
                || !FieldMedic.canInteract(p))return;
        var eye=p.getEyePosition();
        var look=p.getLookAngle();
        var hit=pod.getBoundingBox().clip(eye,eye.add(look.scale(Math.min(3.5,p.entityInteractionRange()))));
        if(hit.isEmpty())return;
        var at=hit.get();
        var local=at.subtract(pod.position());
        if(!(local.distanceToSqr(relative)<.25))return;
        if(level.clip(new ClipContext(eye,at,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()!=HitResult.Type.MISS)return;
        var rel=eye.subtract(pod.position());
        int face=SupplyBoxes.hit(rel.x,rel.y,rel.z,look.x,look.y,look.z);
        if(face<0)return;
        if((boxes.mask()&(1<<face))==0){p.displayClientMessage(Component.literal("该箱已取空"),true);return;}
        int amount=Math.min(SupplyConfig.MEDICINE.get(),FieldMedic.missing(p));
        var plan=SupplyItems.plan(p.getInventory());
        int[] received={0,0};
        boolean taken=boxes.take(face,()->{
            if(amount>0)received[0]=FieldMedic.replenish(p,amount);
            received[1]=FieldGrenades.replenish(p,2);
            if(received[0]==0 && received[1]==0 && plan.units()==0)return false;
            plan.apply(p.getInventory());
            return true;
        });
        if(!taken){p.displayClientMessage(Component.literal("物资已满或背包空间不足"),true);return;}
        p.getInventory().setChanged();
        p.inventoryMenu.broadcastChanges();
        p.displayClientMessage(Component.literal("治疗针 +"+received[0]+"  手雷 +"+received[1]+"  备弹 +"+plan.units()
                +"  剩余 "+Integer.bitCount(boxes.mask())+" 盒"),true);
        if(boxes.mask()==0){
            EquipmentPodPayload.removeMarker(level.dimension(),ctx.podInstanceId());
            EnemyMarkServer.removeMark(level,pod.getUUID());
        }
        MissionAudio.supply(level,pod.position(),true);
        HD2Mission.logger().info("[Supply] request={} actor={} life={} box={} medicine={} grenades={} ammo={} mask={}",
                ctx.podInstanceId(),p.getUUID(),FieldMedic.life(p),face,received[0],received[1],plan.units(),boxes.mask());
    }

    /** Picks up either a standard ejected pod crate or one of the 3 POI variant crates. */
    public static void takeCrate(ServerPlayer p, com.myhd2.hd2mission.entity.SupplyCrateEntity crate) {
        if (p == null || crate == null || crate.picked() || crate.isRemoved()) return;
        var level = p.serverLevel();
        if (crate.level() != level || !FieldMedic.canInteract(p)) return;
        var variant = crate.variant();
        switch (variant) {
            case GRENADE -> {
                int miss = FieldGrenades.missing(p);
                if (miss <= 0) {
                    p.displayClientMessage(Component.literal("手雷已满"), true);
                    return;
                }
                int got = FieldGrenades.replenish(p, miss);
                if (got <= 0) {
                    p.displayClientMessage(Component.literal("手雷已满"), true);
                    return;
                }
                crate.pick();
                p.displayClientMessage(Component.literal("手雷补给盒：手雷已回满 (+" + got + ")"), true);
                MissionAudio.supply(level, crate.position(), true);
                HD2Mission.logger().info("[Supply] crate variant=GRENADE actor={} life={} grenades={}",
                        p.getUUID(), FieldMedic.life(p), got);
            }
            case STIM -> {
                int miss = FieldMedic.missing(p);
                if (miss <= 0) {
                    p.displayClientMessage(Component.literal("治疗针已满"), true);
                    return;
                }
                int got = FieldMedic.replenish(p, miss);
                if (got <= 0) {
                    p.displayClientMessage(Component.literal("治疗针已满"), true);
                    return;
                }
                crate.pick();
                p.displayClientMessage(Component.literal("治疗针盒：治疗针已回满 (+" + got + ")"), true);
                MissionAudio.supply(level, crate.position(), true);
                HD2Mission.logger().info("[Supply] crate variant=STIM actor={} life={} stims={}",
                        p.getUUID(), FieldMedic.life(p), got);
            }
            case AMMO -> {
                var plan = SupplyItems.planPercent(p.getInventory(), 0.30D);
                if (plan.units() <= 0) {
                    p.displayClientMessage(Component.literal("备弹已满或背包空间不足"), true);
                    return;
                }
                plan.apply(p.getInventory());
                p.getInventory().setChanged();
                p.inventoryMenu.broadcastChanges();
                crate.pick();
                p.displayClientMessage(Component.literal("子弹补给箱：主/副/支援武器备弹 +" + plan.units() + " (30%)"), true);
                MissionAudio.supply(level, crate.position(), true);
                HD2Mission.logger().info("[Supply] crate variant=AMMO actor={} life={} ammo={}",
                        p.getUUID(), FieldMedic.life(p), plan.units());
            }
            case STANDARD -> {
                int amount = Math.min(SupplyConfig.MEDICINE.get(), FieldMedic.missing(p));
                var plan = SupplyItems.plan(p.getInventory());
                int[] received = {0, 0};
                if (amount > 0) received[0] = FieldMedic.replenish(p, amount);
                received[1] = FieldGrenades.replenish(p, 2);
                if (received[0] == 0 && received[1] == 0 && plan.units() == 0) {
                    p.displayClientMessage(Component.literal("物资已满或背包空间不足"), true);
                    return;
                }
                plan.apply(p.getInventory());
                p.getInventory().setChanged();
                p.inventoryMenu.broadcastChanges();
                crate.pick();
                p.displayClientMessage(Component.literal("治疗针 +" + received[0] + "  手雷 +" + received[1]
                        + "  备弹 +" + plan.units()), true);
                MissionAudio.supply(level, crate.position(), true);
                HD2Mission.logger().info("[Supply] crate actor={} life={} box={} medicine={} grenades={} ammo={}",
                        p.getUUID(), FieldMedic.life(p), crate.boxIndex(), received[0], received[1], plan.units());
            }
        }
    }
}
