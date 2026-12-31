package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Endurance;
import com.myhd2.hd2mission.core.MissionLifeState;
import com.myhd2.hd2mission.field.BloodStain;
import com.myhd2.hd2mission.field.ClimbState;
import com.myhd2.hd2mission.field.Dive;
import com.myhd2.hd2mission.field.DivePose;
import com.myhd2.hd2mission.field.FieldKit;
import com.myhd2.hd2mission.field.HitFlinch;
import com.myhd2.hd2mission.field.PlayerBodyState;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.network.BloodSyncPayload;
import com.myhd2.hd2mission.network.ClimbPayload;
import com.myhd2.hd2mission.network.DivePayload;
import com.myhd2.hd2mission.network.HitFlinchPayload;
import com.myhd2.hd2weapons.combat.PlayerCombatModifiers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import com.myhd2.hd2mission.field.FieldKit.Block;
import com.myhd2.hd2mission.field.FieldKit.Reply;
import com.myhd2.hd2mission.field.FieldKit.Stage;
import com.myhd2.hd2mission.field.PlayerConfig;
import com.myhd2.hd2mission.network.FieldPayload;
import com.myhd2.hd2mission.network.FieldPayload.State;
import com.myhd2.hd2weapons.stratagem.StratagemPhase;
import com.myhd2.hd2weapons.stratagem.StratagemRuntime;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**  owns life transitions. One attempt is the lifetime of the loaded mission level.
 * Only immutable keys, scalar snapshots and game state survive a player disconnect. */
public final class FieldMedic {
    private FieldMedic(){}
    private static final Map<ResourceKey<Level>,Crew> CREWS=new HashMap<>();
    private static long serial;
    private record Crew(UUID mission,UUID attempt,FieldKit.Rules rules,Map<UUID,Member> members,MissionAudio audio) {}
    static MissionAudio audio(ServerLevel level){
        var c=CREWS.get(level.dimension());
        return c==null?null:c.audio;
    }
    static long audioVisit(ServerPlayer player){
        var m=member(player);
        return m==null || !m.online ? 0 : m.epoch;
    }
    private static final ResourceLocation BROKEN_LEG_MOD =
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "broken_leg");
    /** Diving from >= 2 blocks high (0.05 tolerance for floating-point surface precision) triggers ragdoll. */
    private static final double DIVE_RAGDOLL_DROP_BLOCKS = 1.95D;
    private static final ThreadLocal<Boolean> APPLYING_BLEED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final class Member {
        final FieldKit kit;
        final PlayerBodyState body = new PlayerBodyState();
        final BloodStain blood = new BloodStain();
        final ClimbState climb = new ClimbState();
        com.myhd2.hd2mission.core.Score.Scene music;
        long epoch,revision,lastRequestTick=Long.MIN_VALUE;
        boolean online;
        final Dive dive=new Dive();
        double diveStartY;
        boolean diveFallArmed;
        long diveSeq,climbSeq,nextInput;
        Dive.Phase sent=Dive.Phase.UP;
        ClimbState.Phase climbSent=ClimbState.Phase.NONE;
        int slot=-1,pose=-1,stamina=-1,staminaSent=-1,brokenSent=-1,bloodSent=-1,bloodEmptyPolls=0;
        boolean bloodLoaded, bloodDirty, bloodCleared;
        Block block;
        Stage stage;
        Member(FieldKit.Rules rules,String boosterId){kit=new FieldKit(rules,boosterId);}
    }
    private static long now(ServerPlayer p){return MissionLifeServer.now(p.getServer());}
    private static Crew crew(ServerPlayer p){return CREWS.get(p.level().dimension());}
    private static Member member(ServerPlayer p){
        var c=crew(p);
        return c==null?null:c.members.get(p.getUUID());
    }
    public static UUID attempt(ServerLevel level){
        var c=CREWS.get(level.dimension());
        return c==null?null:c.attempt;
    }
    public static int life(ServerPlayer p){
        var m=member(p);
        return m==null?0:m.kit.life();
    }
    static Endurance endurance(ServerPlayer p){
        var m=member(p);
        return m==null?null:m.kit.endurance();
    }
    /** True once per online visit, including when the layout arrived after transfer. */
    static boolean enter(ServerPlayer p,MissionWorldLayout layout){
        if(layout==null || MissionLifeServer.peek(p.serverLevel())==null)return false;
        MissionFreshStart.apply(p,layout);
        var key=p.level().dimension();
        var c=CREWS.get(key);
        if(c==null || !c.mission.equals(layout.missionId())) {
            if(c!=null)c.audio.detach(p.serverLevel());
            c=new Crew(layout.missionId(),UUID.randomUUID(),PlayerConfig.snapshot(),new HashMap<>(),new MissionAudio());
            CREWS.put(key,c);
        }
        var rules=c.rules;
        // Read the immutable Worker envelope only on first entry, never from a client or per hit.
        var m=c.members.computeIfAbsent(p.getUUID(),id->new Member(rules,LaunchManifest.teamBooster(
                StarDeckBridge.value(p.serverLevel(),StarDeckBridge.Field.MANIFEST),layout.missionId(),id)));
        if(!m.online){
            m.epoch=++serial;
            m.lastRequestTick=Long.MIN_VALUE;
            ensureWaitingState(p,m);
            m.online=true;
            m.music=null;
            resetDive(p,m);
            m.climb.reset();
            m.diveSeq=m.climbSeq=m.nextInput=0;
            m.block=null;
            m.brokenSent=m.bloodSent=m.staminaSent=-1;
            m.bloodLoaded=m.bloodDirty=m.bloodCleared=false;
            m.bloodEmptyPolls=0;
            m.climbSent=ClimbState.Phase.NONE;
            m.body.syncMaxHealth(p.getMaxHealth());
            syncBloodFromPdc(p,m);
            syncCombatModifiers(p,m);
            return true;
        }
        return false;
    }

    private static void ensureWaitingState(ServerPlayer p,Member m){
        var state=MissionLifeServer.peek(p.serverLevel()).playerLifeState(p.getUUID());
        if(state!=null && state.waitingForReinforcement())m.kit.died();
    }

    static void died(ServerPlayer p){
        var m=member(p);
        if(m==null)return;
        boolean interrupted=m.kit.busy();
        resetDive(p,m);
        m.climb.reset();
        m.body.reset(p.getMaxHealth());
        boolean hadBlood=m.blood.clear();
        if(hadBlood || !m.bloodLoaded || m.bloodDirty){
            m.bloodCleared=true;
            m.bloodLoaded=true;
            m.bloodDirty=true;
            saveBloodToPdc(p,0);
        }
        syncLegModifier(p,m);
        PlayerCombatModifiers.clearPlayer(p.getUUID());
        m.kit.died();
        publish(p,m,interrupted?Reply.INTERRUPTED:Reply.NONE,m.kit.action(),true);
    }
    static void reinforced(ServerPlayer p,UUID pod){
        var m=member(p);
        if(m!=null && m.kit.reinforced(pod)){
            resetDive(p,m);
            m.climb.reset();
            m.body.reset(p.getMaxHealth());
            boolean hadBlood=m.blood.clear();
            if(hadBlood || !m.bloodLoaded || m.bloodDirty){
                m.bloodDirty=true;
                saveBloodToPdc(p,0);
            }
            m.bloodLoaded=true;
            m.bloodCleared=false;
            syncLegModifier(p,m);
            m.diveSeq=m.climbSeq=m.nextInput=0;
            int restored=com.myhd2.hd2weapons.data.SupplyItems.refillOnRespawn(p.getInventory());
            if(restored>0){
                p.inventoryMenu.broadcastChanges();
                HD2Mission.logger().info("[Supply] respawn refill actor={} life={} units={}",
                        p.getUUID(),m.kit.life(),restored);
            }
            syncCombatModifiers(p,m);
            publish(p,m,Reply.NONE,0,true);
            MissionBannerServer.clearDeath(p);
        }
    }
    static void leave(ServerPlayer p,ResourceKey<Level> key,boolean logout){
        var c=CREWS.get(key);
        var m=c==null?null:c.members.get(p.getUUID());
        if(m==null || !m.online)return;
        DECK_BLOOD.remove(p.getUUID());
        m.online=false;
        m.kit.detach();
        m.climb.reset();
        resetDive(p,m);
        if(m.bloodDirty && (m.bloodLoaded || m.bloodCleared))saveBloodToPdc(p,m.blood.level());
        PlayerCombatModifiers.clearPlayer(p.getUUID());
        var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);
        if(speed!=null)speed.removeModifier(BROKEN_LEG_MOD);
        if(!logout && p.connection!=null && p.connection.isAcceptingMessages())
            PacketDistributor.sendToPlayer(p,snapshot(p,c,m,key,Block.LOCKED,Reply.NONE,0,true));
    }
    static void cleanup(ServerLevel level){
        var key=level.dimension();
        if(!CREWS.containsKey(key))return;
        for(var p:level.players())leave(p,key,false);
        CREWS.remove(key).audio.detach(level);
    }
    static void reset(){CREWS.clear();DECK_BLOOD.clear();}

    private static Block blocked(ServerPlayer p,Member m){
        var level=p.serverLevel();
        var runtime=MissionLifeServer.peek(level);
        if(runtime==null || !m.online || !MissionLifeServer.belongsToMission(p.getUUID(),level.dimension())
                || !p.isAlive() || p.isSpectator() || p.isPassenger() || p.getCamera()!=p
                || InitialMissionInsertion.locked(p) || runtime.missionLifeState()==MissionLifeState.CLEANUP
                || runtime.missionLifeState()==MissionLifeState.WIPE_CONFIRMED || ExtractionServer.result(level)!=null)
            return Block.LOCKED;
        var life=runtime.playerLifeState(p.getUUID());
        if(life==null || !life.countsLiving())return Block.LOCKED;
        if(p.containerMenu!=p.inventoryMenu || EvacPanelServer.operating(p) || p.isUsingItem()
                || net.neoforged.fml.ModList.get().isLoaded("hd2objectives") && RadarAccess.operating(p))
            return Block.INTERACTION;
        var state=StratagemRuntime.peek(p.getUUID());
        if(state!=null && (state.phase()==StratagemPhase.INPUTTING || state.phase()==StratagemPhase.READY_TO_THROW))
            return Block.STRATAGEM;
        return m.dive.active() && m.dive.phase()!=Dive.Phase.PRONE?Block.DIVING:Block.FREE;
    }
    private static void resetDive(ServerPlayer p,Member m){
        m.dive.reset();
        m.diveFallArmed=false;
        ((DivePose)p).hd2mission$low(false);
        PlayerCombatModifiers.setDiving(p.getUUID(),false,0,0,0);
    }
    static boolean stimulated(ServerPlayer p){
        var m=member(p);
        return m!=null && m.online && m.kit.protectedAt(now(p));
    }
    static float damage(ServerPlayer p,float amount){
        var m=member(p);
        return m!=null && m.online?m.kit.incoming(amount,now(p)):amount;
    }
    static boolean moving(ServerPlayer p){
        var m=member(p);
        return m!=null && m.dive.moving();
    }
    public static void dive(ServerPlayer p,DivePayload input){
        var c=crew(p);var m=member(p);
        if(m==null || !m.online || !c.attempt.equals(input.attempt()) || m.epoch!=input.epoch()
                || m.kit.life()!=input.life() || input.sequence()<=m.diveSeq
                || p.getServer().getPlayerList().getPlayer(p.getUUID())!=p)return;
        m.diveSeq=input.sequence();
        long t=now(p);
        if(t<m.nextInput)return;
        m.nextInput=t+4;
        if(!PlayerConfig.diveEnabled() || blocked(p,m)!=Block.FREE || wetOrFlying(p)
                || !m.dive.active() && p.getForcedPose()!=null)return;
        if(input.sprintRise()){
            var rise=m.dive.sprintRise(DiveMotion.contact(p),DiveMotion.room(p));
            if(rise==Dive.Result.STAND){
                ((DivePose)p).hd2mission$low(false);
                p.setPose(net.minecraft.world.entity.Pose.STANDING);
                publish(p,m,Reply.NONE,0,true);
            }
            return;
        }
        var result=m.dive.request(t,DiveMotion.contact(p),DiveMotion.room(p),m.kit.endurance(),
                Dive.direction(p.getYRot(),input.forward(),input.left()));
        switch(result){
            case START -> {
                m.diveStartY=p.getY();
                m.diveFallArmed=true;
                ((DivePose)p).hd2mission$low(true);
                if(m.kit.stage()==Stage.START && m.kit.rules().diveCancels() && m.kit.cancel())
                    publish(p,m,Reply.INTERRUPTED,m.kit.action(),true);
                else publish(p,m,Reply.NONE,0,true);
                DiveMotion.push(p,m.dive.heading(),true);
            }
            case STAND -> publish(p,m,Reply.NONE,0,true);
            case LOW -> p.displayClientMessage(Component.literal("上方空间不足，请先爬出"),true);
            case TIRED -> p.displayClientMessage(Component.literal("体力不足，飞扑需要 25%"),true);
            case BLOCKED -> { }
        }
    }
    private static boolean wetOrFlying(ServerPlayer p){
        return p.isInWaterOrBubble() || p.isInLava() || p.isFallFlying() || p.getAbilities().flying || p.onClimbable();
    }
    private static void advanceDive(ServerPlayer p,Member m,long t){
        if(!m.dive.active()){
            m.diveFallArmed=false;
            return;
        }
        boolean contact=DiveMotion.contact(p);
        boolean cancel=blocked(p,m)==Block.LOCKED || wetOrFlying(p) || !PlayerConfig.diveEnabled();
        if(!cancel && m.diveFallArmed){
            double drop=m.diveStartY-p.getY();
            if(drop>=DIVE_RAGDOLL_DROP_BLOCKS){
                Dive.Direction heading=m.dive.heading();
                double hx,hz;
                if(heading!=null){
                    hx=heading.x();
                    hz=heading.z();
                }else{
                    double yaw=Math.toRadians(p.getYRot());
                    hx=-Math.sin(yaw);
                    hz=Math.cos(yaw);
                }
                Vec3 dm=p.getDeltaMovement();
                double horiz=Math.clamp(Math.hypot(dm.x,dm.z)*20.0D,7.5D,14.5D);
                double vy=contact?2.6D:Math.clamp(dm.y*20.0D,-16.0D,-2.5D);
                Vec3 ragdollVel=new Vec3(hx*horiz,vy,hz*horiz);
                if(SableRagdollBridge.triggerDiveRagdoll(p,ragdollVel,drop)){
                    resetDive(p,m);
                    publish(p,m,Reply.NONE,0,true);
                    return;
                }
                m.diveFallArmed=false;
            }
        }
        boolean landed=m.dive.step(t,contact,m.dive.phase()!=Dive.Phase.RISE || DiveMotion.room(p),cancel);
        ((DivePose)p).hd2mission$low(m.dive.active());
        if(m.dive.phase()==Dive.Phase.PRONE && contact || !m.dive.active()){
            m.diveFallArmed=false;
        }
        if(landed){
            DiveMotion.push(p,m.dive.heading(),false);
            MissionAudio.dive(p);
        }
    }
    public static boolean canInteract(ServerPlayer p){
        var m=member(p);
        return m!=null && p.getServer()!=null && p.getServer().getPlayerList().getPlayer(p.getUUID())==p
                && !m.climb.active() && blocked(p,m)==Block.FREE && !m.kit.busy();
    }
    /** Q4: allow grenades in ALL dive phases (LAUNCH/AIR/SLIDE/PRONE), only blocked by UI/lock/stratagem/climb. */
    public static boolean canThrowGrenade(ServerPlayer p){
        var m=member(p);
        if(m==null || p.getServer()==null || p.getServer().getPlayerList().getPlayer(p.getUUID())!=p)return false;
        if(m.climb.active() || m.kit.busy())return false;
        Block b=blocked(p,m);
        return b==Block.FREE || b==Block.DIVING;
    }
    public static boolean isClimbing(ServerPlayer p){
        var m=member(p);
        return m!=null && m.climb.active();
    }
    public static int bloodLevel(ServerPlayer p){
        var m=member(p);
        if(m!=null)return m.blood.level();
        var d=DECK_BLOOD.get(p.getUUID());
        return d!=null && d.loaded ? d.level : 0;
    }
    public static void addBlood(ServerPlayer p,int amount){
        var m=member(p);
        if(m==null || !m.online || !p.isAlive() || amount<=0)return;
        if(!m.bloodLoaded && !m.bloodCleared)syncBloodFromPdc(p,m);
        if(m.blood.addCharge(amount)){
            int lvl=m.blood.level();
            m.bloodDirty=true;
            if(m.bloodLoaded || m.bloodCleared)saveBloodToPdc(p,lvl);
            publish(p,m,Reply.NONE,0,true);
        }
    }
    public static void onNearbyEnemyEvent(LivingEntity victim,boolean killed){
        if(!(victim.level() instanceof ServerLevel level))return;
        var key=BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType());
        if(key==null || !"hd2enemies".equals(key.getNamespace()))return;
        String path=key.getPath();
        boolean heavy=path.contains("charger") || path.contains("titan");
        double maxDistSq=heavy && killed?BloodStain.HEAVY_BLAST_RANGE_SQ:BloodStain.CLOSE_RANGE_SQ;
        var crew=CREWS.get(level.dimension());
        if(crew==null)return;
        for(var p:level.players()){
            var m=crew.members.get(p.getUUID());
            if(m==null || !m.online || !p.isAlive() || p.isSpectator())continue;
            double dSq=p.distanceToSqr(victim);
            if(dSq>maxDistSq)continue;
            int amount=BloodStain.splatterAmount(dSq,killed,heavy);
            if(amount>0)addBlood(p,amount);
        }
    }
    public static void onPlayerHit(ServerPlayer p,DamageSource source,float damage){
        if(Boolean.TRUE.equals(APPLYING_BLEED.get()))return;
        var m=member(p);
        if(m==null || !m.online || !p.isAlive() || damage<=0f)return;
        boolean explosion=source!=null && source.is(DamageTypeTags.IS_EXPLOSION);
        double relY=0.6D;
        double sideDot=0.0D;
        if(source!=null && source.getEntity()!=null && source.getEntity()!=p){
            var attacker=source.getEntity();
            double h=Math.max(0.5D,p.getBbHeight());
            double refY=attacker.getY()+attacker.getBbHeight()*0.55D;
            relY=Math.clamp((refY-p.getY())/h,0.0D,1.0D);
            Vec3 toAttacker=attacker.position().subtract(p.position());
            Vec3 look=p.getLookAngle();
            Vec3 right=new Vec3(-look.z,0,look.x);
            double rLen=right.length();
            if(rLen>1e-4 && toAttacker.horizontalDistanceSqr()>1e-4){
                sideDot=toAttacker.normalize().dot(right.scale(1.0D/rLen));
            }
        }
        var rng=p.getRandom();
        var part=PlayerBodyState.resolvePart(relY,sideDot,explosion,rng.nextDouble());
        boolean broke=m.body.applyDamage(part,damage,p.getMaxHealth());
        if(broke){
            String label=switch(part){
                case LEFT_ARM -> "左臂受损：后坐力上升、人机功效下降";
                case RIGHT_ARM -> "右臂受损：后坐力上升、人机功效下降";
                case LEFT_LEG -> "左腿受损：无法冲刺、移速降低";
                case RIGHT_LEG -> "右腿受损：无法冲刺、移速降低";
                case CHEST -> "胸部破裂：正在持续失血！请立即扎针";
            };
            p.displayClientMessage(Component.literal(label),true);
            syncLegModifier(p,m);
            syncCombatModifiers(p,m);
            publish(p,m,Reply.NONE,0,true);
        }
        // Hit flinch: Terminid, blast, projectile, or environmental hits perturb muzzle direction.
        boolean flinchSource = explosion
                || (source != null
                && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                && !source.is(DamageTypeTags.IS_DROWNING)
                && source.getEntity() != p);
        if(flinchSource){
            var kick=HitFlinch.compute(damage,p.getMaxHealth(),rng.nextDouble(),rng.nextDouble(),rng.nextDouble());
            if(kick.shakeStrength()>0f){
                PacketDistributor.sendToPlayer(p,new HitFlinchPayload(kick.pitchDelta(),kick.yawDelta(),kick.shakeStrength()));
            }
        }
    }
    public static void climb(ServerPlayer p,ClimbPayload input){
        var c=crew(p);var m=member(p);
        if(c==null || m==null || !m.online || !c.attempt.equals(input.attempt()) || m.epoch!=input.epoch()
                || m.kit.life()!=input.life() || input.sequence()<=m.climbSeq
                || p.getServer().getPlayerList().getPlayer(p.getUUID())!=p)return;
        m.climbSeq=input.sequence();
        if(m.climb.active() || m.dive.active() || wetOrFlying(p) || blocked(p,m)!=Block.FREE)return;
        if(!m.body.canClimb()){
            p.displayClientMessage(Component.literal("肢体受损，无法攀爬"),true);
            return;
        }
        var target=detectLedge(p);
        if(target==null)return;
        if(!m.kit.endurance().spendClimb()){
            p.displayClientMessage(Component.literal("体力不足，无法攀爬"),true);
            return;
        }
        if(m.kit.stage()==Stage.START && m.kit.cancel()){
            publish(p,m,Reply.INTERRUPTED,m.kit.action(),true);
        }
        m.climb.start(now(p),target);
        p.setSprinting(false);
        p.setDeltaMovement(Vec3.ZERO);
        p.hurtMarked=true;
        publish(p,m,Reply.NONE,0,true);
    }
    private static ClimbState.Target detectLedge(ServerPlayer p){
        var level=p.serverLevel();
        Vec3 look=p.getLookAngle();
        double hx=look.x,hz=look.z;
        double hlen=Math.hypot(hx,hz);
        if(hlen<1e-4)return null;
        hx/=hlen;hz/=hlen;
        double startX=p.getX(),startY=p.getY(),startZ=p.getZ();
        for(double dist=0.45D;dist<=ClimbState.MAX_WALL_DIST;dist+=0.20D){
            double wx=startX+hx*dist,wz=startZ+hz*dist;
            int bx=BlockPos.containing(wx,startY,wz).getX();
            int bz=BlockPos.containing(wx,startY,wz).getZ();
            double wallTop=Double.NEGATIVE_INFINITY;
            int minY=BlockPos.containing(wx,startY,wz).getY();
            int maxY=(int)Math.floor(startY+ClimbState.MAX_WALL_HEIGHT+0.05D);
            for(int y=minY;y<=maxY;y++){
                var pos=new BlockPos(bx,y,bz);
                var shape=level.getBlockState(pos).getCollisionShape(level,pos);
                if(!shape.isEmpty()){
                    double top=y+shape.max(net.minecraft.core.Direction.Axis.Y);
                    if(top>wallTop)wallTop=top;
                }
            }
            if(wallTop<=startY+ClimbState.MIN_WALL_HEIGHT)continue;
            // Measure vertical clearance above wall top for STAND vs PRONE.
            double clear=0.0D;
            var standing=p.getDimensions(net.minecraft.world.entity.Pose.STANDING);
            var prone=p.getDimensions(net.minecraft.world.entity.Pose.SWIMMING);
            double topX=startX+hx*(dist+0.42D);
            double topZ=startZ+hz*(dist+0.42D);
            if(level.noCollision(p,standing.makeBoundingBox(topX,wallTop+0.01D,topZ).deflate(1e-4))){
                clear=1.90D;
            }else if(level.noCollision(p,prone.makeBoundingBox(topX,wallTop+0.01D,topZ).deflate(1e-4))){
                clear=1.00D;
            }
            var finish=ClimbState.classifyLedge(startY,wallTop,clear);
            if(finish!=null){
                boolean right=(p.tickCount&1)==0;
                return new ClimbState.Target(startX,startY,startZ,topX,wallTop+0.02D,topZ,hx,hz,finish,right);
            }
        }
        return null;
    }
    private static void advanceClimb(ServerPlayer p,Member m,long t){
        if(!m.climb.active())return;
        if(blocked(p,m)==Block.LOCKED || wetOrFlying(p)){
            m.climb.reset();
            return;
        }
        double[] pos=m.climb.samplePosition(t);
        if(pos!=null){
            p.fallDistance=0f;
            p.setDeltaMovement(Vec3.ZERO);
            p.hurtMarked=true;
            p.connection.teleport(pos[0],pos[1],pos[2],p.getYRot(),p.getXRot());
        }
        if(m.climb.step(t)){
            var finish=m.climb.consumeFinish();
            if(finish==ClimbState.Finish.PRONE){
                // Enter PRONE directly into low gap.
                m.dive.request(t,true,false,m.kit.endurance(),Dive.direction(p.getYRot(),1,0));
                ((DivePose)p).hd2mission$low(true);
            }
            publish(p,m,Reply.NONE,0,true);
        }
    }
    private static void syncLegModifier(ServerPlayer p,Member m){
        var speed=p.getAttribute(Attributes.MOVEMENT_SPEED);
        if(speed==null)return;
        if(m.body.anyLegBroken()){
            if(!speed.hasModifier(BROKEN_LEG_MOD)){
                speed.addTransientModifier(new AttributeModifier(BROKEN_LEG_MOD,-0.15D,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
            if(p.isSprinting())p.setSprinting(false);
        }else if(speed.hasModifier(BROKEN_LEG_MOD)){
            speed.removeModifier(BROKEN_LEG_MOD);
        }
    }
    private static void syncCombatModifiers(ServerPlayer p,Member m){
        PlayerCombatModifiers.setServerLimbFactors(p.getUUID(),m.body.recoilMultiplier(),m.body.ergonomicsMultiplier());
        if(m.dive.moving()){
            var v=p.getDeltaMovement();
            PlayerCombatModifiers.setDiving(p.getUUID(),true,v.x,v.y,v.z);
        }else{
            PlayerCombatModifiers.setDiving(p.getUUID(),false,0,0,0);
        }
    }
    /** Brief join grace window (5 polls x 4 ticks = 0.8s) so async Proxy READ finishes before negative-caching. */
    static final int MAX_EMPTY_BLOOD_POLLS = 5;

    /** Pure decision helper for -PERF-2 empty-PDC negative cache. */
    static boolean shouldLatchEmptyBlood(boolean pdcAvailable, String raw, int emptyPolls) {
        if (!pdcAvailable) return true;
        if (raw != null && raw.isBlank()) return true;
        return emptyPolls >= MAX_EMPTY_BLOOD_POLLS;
    }

    private static boolean syncBloodFromPdc(ServerPlayer p,Member m){
        if(m.bloodLoaded || m.bloodCleared)return false;
        boolean pdcAvailable=StarDeckBridge.pdcAvailable();
        String raw=pdcAvailable ? StarDeckBridge.profile(p,"blood_level",null) : null;
        if(raw==null || raw.isBlank()){
            m.bloodEmptyPolls++;
            if(shouldLatchEmptyBlood(pdcAvailable,raw,m.bloodEmptyPolls)){
                m.bloodLoaded=true;
                if(m.bloodDirty && pdcAvailable){
                    saveBloodToPdc(p,m.blood.level());
                    m.bloodDirty=false;
                }
            }
            return false;
        }
        int persisted;
        try{
            persisted=Math.clamp(Integer.parseInt(raw.trim()),0,BloodStain.MAX_LEVEL);
        }catch(NumberFormatException ignored){
            m.bloodLoaded=true;
            return false;
        }
        m.bloodLoaded=true;
        int local=m.blood.level();
        if(persisted>local){
            m.blood.setLevel(persisted);
            m.bloodDirty=false;
            return true;
        }
        if(m.bloodDirty && local>persisted){
            saveBloodToPdc(p,local);
        }else if(m.bloodDirty){
            m.bloodDirty=false;
        }
        return false;
    }
    private static void saveBloodToPdc(ServerPlayer p,int level){
        String v=String.valueOf(Math.clamp(level,0,BloodStain.MAX_LEVEL));
        StarDeckBridge.profile(p,"blood_save",v);
    }
    // ------------------------------------------------------------------
    // Non-mission (Destroyer deck / non-mission world) blood ownership.
    // Single server blood owner: FieldMedic manages both mission Member.blood and non-mission DECK_BLOOD.
    // Mission worlds sync blood exclusively via FieldPayload.State.bloodLevel; non-mission worlds use the
    // lightweight BloodSyncPayload only (never both -> zero duplicate double-send).
    private static final Map<UUID,DeckBlood> DECK_BLOOD=new HashMap<>();

    private static final class DeckBlood{
        int level,sent=-1,emptyPolls,lastAnnounce;
        boolean loaded,announced;
        long lastSeen;
    }

    /** Non-mission blood broadcast: on first load, value change, or every 5s (100 ticks) self-healing heartbeat. */
    static boolean shouldAnnounceDeckBlood(boolean loaded, boolean announced, int level, int sent,
                                           int tickCount, int lastAnnounce) {
        if (!loaded) return false;
        return !announced || level != sent || (long) tickCount - lastAnnounce >= 100L;
    }

    static void deckBloodTick(ServerPlayer p){
        long gameTime=p.level().getGameTime();
        if((gameTime%100L)==0L){
            DECK_BLOOD.entrySet().removeIf(e->gameTime-e.getValue().lastSeen>2400L
                    && p.getServer().getPlayerList().getPlayer(e.getKey())==null);
        }
        if(p.connection==null || !p.connection.isAcceptingMessages())return;
        var db=DECK_BLOOD.computeIfAbsent(p.getUUID(),k->new DeckBlood());
        db.lastSeen=gameTime;
        // Initial 5-poll grace for async Proxy blood bootstrap; afterwards refresh once per second (20t)
        // to catch external PDC updates without the legacy 4t poll cost.
        boolean pollNow=!db.loaded ? (p.tickCount%4==0) : (p.tickCount%20==0);
        if(pollNow && StarDeckBridge.pdcAvailable()){
            String raw=StarDeckBridge.profile(p,"blood_level",null);
            Integer parsed=parseBloodPdc(raw);
            if(parsed!=null){
                db.level=parsed;db.loaded=true;db.emptyPolls=0;
            }else if(!db.loaded){
                db.emptyPolls++;
                if(db.emptyPolls>=5){db.loaded=true;db.level=0;}
            }
        }else if(!db.loaded && p.tickCount%4==0 && !StarDeckBridge.pdcAvailable()){
            db.loaded=true;
        }
        if(shouldAnnounceDeckBlood(db.loaded,db.announced,db.level,db.sent,p.tickCount,db.lastAnnounce)){
            db.sent=db.level;db.announced=true;db.lastAnnounce=p.tickCount;
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(p,new BloodSyncPayload(p.getUUID(),db.level));
        }
    }

    /** Pure parser for PDC blood_level string (0..3, null/blank/unparseable -> null). */
    static Integer parseBloodPdc(String raw){
        if(raw==null || raw.isBlank())return null;
        try{return Math.clamp(Integer.parseInt(raw.trim()),0,BloodStain.MAX_LEVEL);}
        catch(NumberFormatException ignored){return null;}
    }
    public static int missing(ServerPlayer p){
        return canInteract(p)?member(p).kit.missing():0;
    }
    public static int replenish(ServerPlayer p,int amount){
        if(!canInteract(p))return 0;
        var m=member(p);
        int got=m.kit.replenish(amount);
        if(got>0)publish(p,m,Reply.NONE,0,false);
        return got;
    }

    public static void handle(ServerPlayer p,FieldPayload input){
        var c=crew(p); var m=member(p);
        if(c==null || m==null || !m.online || p.getServer()==null ||
                p.getServer().getPlayerList().getPlayer(p.getUUID())!=p || !c.mission.equals(input.mission())
                || !c.attempt.equals(input.attempt()) || input.life()!=m.kit.life() || input.epoch()!=m.epoch)return;
        var kit=m.kit;
        if(input.cancel()){
            if(kit.action()==input.sequence() && kit.stage()==Stage.START && kit.cancel()){
                publish(p,m,Reply.INTERRUPTED,input.sequence(),true);
                log(p,m,input.sequence(),Reply.INTERRUPTED);
            }
            return;
        }
        long tick=now(p);
        // Retain the first acknowledgement on a burst. Same-tick duplicates
        // share that response and cannot create additional healing actions.
        if(tick==m.lastRequestTick)return;
        m.lastRequestTick=tick;
        var before=kit.stage();
        var reply=kit.request(input.life(),input.sequence(),tick,blocked(p,m));
        publish(p,m,reply,input.sequence(),before!=kit.stage());
        if(reply==Reply.ACCEPTED && before==Stage.IDLE && kit.stage()==Stage.START)
            log(p,m,input.sequence(),reply);
    }

    private static void applyPulse(ServerPlayer p,Member m,FieldKit.Change change){
        if(!p.isAlive())return;
        if(change.reply()==Reply.CONSUMED){
            p.getFoodData().setFoodLevel(20);
            m.body.healAll(p.getMaxHealth());
            syncLegModifier(p,m);
            syncCombatModifiers(p,m);
        }
        if(change.heal()>0)p.heal(change.heal());
    }

    static void tick(ServerPlayer p){
        var m=member(p);
        if(m==null){
            deckBloodTick(p);
            return;
        }
        if(!m.online || p.connection==null || !p.connection.isAcceptingMessages())return;
        long tick=now(p);
        if(!m.bloodLoaded && !m.bloodCleared && p.tickCount%4==0)syncBloodFromPdc(p,m);
        var kit=m.kit;
        advanceClimb(p,m,tick);
        advanceDive(p,m,tick);
        syncLegModifier(p,m);
        // Block sprinting when legs broken or health < 10%.
        if(p.isSprinting() && (!m.body.canSprint() || PlayerBodyState.isLowHealth(p.getHealth(),p.getMaxHealth()))){
            p.setSprinting(false);
        }
        // Lethal chest bleed: -1 HP every 40 ticks (2 seconds).
        if(m.body.tickBleed() && p.isAlive()){
            APPLYING_BLEED.set(Boolean.TRUE);
            try{
                p.hurt(p.level().damageSources().starve(),PlayerBodyState.BLEED_DAMAGE);
            }finally{
                APPLYING_BLEED.set(Boolean.FALSE);
            }
        }
        syncCombatModifiers(p,m);
        Block block=m.climb.active()?Block.LOCKED:blocked(p,m);
        var change=kit.tick(tick,block,p.getMaxHealth()-p.getHealth());
        applyPulse(p,m,change);
        m.music=crew(p).audio.tick(p,m.music,change.reply()==Reply.CONSUMED);
        boolean stageChanged=m.stage!=kit.stage();
        if(change.reply()!=Reply.NONE)log(p,m,kit.action(),change.reply());
        boolean stateChanged=m.brokenSent!=m.body.brokenMask() || m.bloodSent!=m.blood.level() || m.climbSent!=m.climb.phase();
        boolean action=stageChanged || m.sent!=m.dive.phase() || change.reply()!=Reply.NONE || stateChanged;
        boolean progress=kit.busy() && kit.elapsed(tick)%4==0;
        if(action || block!=m.block || m.slot!=p.getInventory().selected || m.pose!=p.getPose().ordinal()
                || m.staminaSent!=quantizeStamina(kit.endurance().percent()) || progress || p.tickCount%80==0)
            publish(p,m,change.reply(),kit.action(),action || progress);
    }
    static void tracking(ServerPlayer viewer,ServerPlayer target){
        var c=crew(target);var m=member(target);
        if(c!=null && m!=null && m.online && viewer.level()==target.level()){
            if(m.kit.busy() || m.dive.active() || m.climb.active() || m.blood.level()>0 || m.body.brokenMask()!=0){
                PacketDistributor.sendToPlayer(viewer,snapshot(target,c,m,target.level().dimension(),
                        blocked(target,m),Reply.NONE,0,false).observer());
            }
        }else if(c==null || m==null){
            var db=DECK_BLOOD.get(target.getUUID());
            if(db!=null && db.loaded && db.level>0 && viewer.level()==target.level()){
                PacketDistributor.sendToPlayer(viewer,new BloodSyncPayload(target.getUUID(),db.level));
            }
        }
    }
    private static State snapshot(ServerPlayer p,Crew c,Member m,ResourceKey<Level> key,
                                  Block block,Reply reply,long request,boolean clear){
        var kit=m.kit;var r=kit.rules();long t=now(p);
        return new State(p.getUUID(),key.location(),c.mission,c.attempt,m.epoch,kit.life(),++m.revision,
            request,reply,block,kit.stage(),kit.elapsed(t),r.windup(),r.duration(),r.recovery(),
            kit.cooldown(t),kit.count(),r.enabled()?r.capacity():0,kit.endurance().percent(),
            p.getInventory().selected,p.getPose().ordinal(),m.dive.phase(),
            m.body.brokenMask(),m.blood.level(),m.climb.phase(),clear);
    }
    private static int quantizeStamina(int pct){return pct==0||pct==100?pct:(pct/5)*5;}
    private static void publish(ServerPlayer p,Member m,Reply reply,long request,boolean observers){
        if(p.connection==null || !p.connection.isAcceptingMessages())return;
        var s=snapshot(p,crew(p),m,p.level().dimension(),blocked(p,m),reply,request,false);
        m.sent=s.dive();m.stage=s.stage();m.block=s.block();m.stamina=s.stamina();m.slot=s.slot();m.pose=s.pose();
        m.staminaSent=quantizeStamina(s.stamina());
        m.brokenSent=s.brokenMask();m.bloodSent=s.bloodLevel();m.climbSent=s.climb();
        PacketDistributor.sendToPlayer(p,s);
        if(observers || m.dive.active() && p.tickCount%80==0)PacketDistributor.sendToPlayersTrackingEntity(p,s.observer());
    }
    private static void log(ServerPlayer p,Member m,long seq,Reply result){
        var c=crew(p);
        HD2Mission.logger().info("[Field] mission={} attempt={} member={} life={} request={} result={} count={} stage={}",
                c.mission,c.attempt,p.getUUID(),m.kit.life(),seq,result,m.kit.count(),m.kit.stage());
    }
}
