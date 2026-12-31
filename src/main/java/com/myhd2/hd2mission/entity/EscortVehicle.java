package com.myhd2.hd2mission.entity;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.escort.EscortArmor;
import com.myhd2.hd2mission.escort.EscortRoute;
import com.myhd2.hd2mission.escort.EscortRun;
import com.myhd2.hd2weapons.combat.BlastEntity;
import com.myhd2.hd2weapons.combat.DirectImpactDamageSource;
import com.myhd2.hd2weapons.combat.GunMeleeDamageSource;
import com.myhd2.hd2weapons.combat.HD2ExternalTarget;
import com.myhd2.hd2weapons.combat.ShrapnelEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.List;
import java.util.UUID;

import static com.myhd2.hd2mission.escort.EscortArmor.Kind;

/**
 * The sealed relay uses LivingEntity so the existing BlastEntity victim pass
 * supplies the actual blast, inner radius and falloff. It has no rider slots,
 * vanilla locomotion, AI, loot, inventory, save record or second damage path.
 */
public final class EscortVehicle extends LivingEntity implements GeoEntity, HD2ExternalTarget {
    private static final EntityDataAccessor<Integer> LIGHTS =
            SynchedEntityData.defineId(EscortVehicle.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DISTANCE = number(), STEERING = number(),
            FRONT = number(), REAR = number();
    private static final int STOP=1, STANDS=2, WEST=4, EAST=8, CRITICAL=16;
    private final AnimatableInstanceCache cache=GeckoLibUtil.createInstanceCache(this);
    private EscortRun run;
    private EscortRoute.Pose pose;
    private long lastUpdate;
    private int lastLabel=-1;
    private float beforeDistance, distance, beforeSteering, steering, stands=1, beforeStands=1;
    private float front, beforeFront, rear, beforeRear;

    private static EntityDataAccessor<Float> number() {
        return SynchedEntityData.defineId(EscortVehicle.class,EntityDataSerializers.FLOAT);
    }

    public EscortVehicle(EntityType<? extends EscortVehicle> type, Level level) {
        super(type,level);
        noPhysics=true;
        setNoGravity(true);
        setCustomNameVisible(true);
    }

    public static AttributeSupplier attributes() {
        return createLivingAttributes().add(Attributes.MAX_HEALTH,EscortArmor.MAX_HP)
                .add(Attributes.KNOCKBACK_RESISTANCE,1).build();
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder data) {
        super.defineSynchedData(data);
        data.define(LIGHTS,STOP|STANDS).define(DISTANCE,0f).define(STEERING,0f)
                .define(FRONT,0f).define(REAR,0f);
    }

    public boolean belongsTo(EscortRun attempt) {
        return run==attempt && run!=null && run.linked(getUUID()) && !isRemoved();
    }

    public void bind(EscortRun attempt) {
        if (level().isClientSide || run!=null || !attempt.linked(getUUID())) throw new IllegalStateException("M04 binding");
        run=attempt;
        sync(attempt.pose());
        setOldPosAndRot();
    }

    public void sync(EscortRoute.Pose current) {
        if (!belongsTo(run)) return;
        lastUpdate=level().getGameTime();
        pose=current;
        setRot(current.heading(),current.pitch());
        setPos(current.x(),current.y(),current.z());
        setBoundingBox(bounds(current));
        setDeltaMovement(Vec3.ZERO);
        entityData.set(DISTANCE,(float)run.distance());
        entityData.set(STEERING,current.steering());
        entityData.set(FRONT,current.frontTravel());
        entityData.set(REAR,current.rearTravel());
        status();
    }

    public static AABB bounds(EscortRoute.Pose p) {
        return new AABB(p.x()-p.extentX(),p.low(),p.z()-p.extentZ(),p.x()+p.extentX(),p.roof(),p.z()+p.extentZ());
    }

    private void status() {
        var hull=run.armor();
        if (getHealth()!=hull.health()) setHealth(hull.health());
        int lights=(run.motion()!=EscortRun.Motion.MOVING?STOP:0)
                | (run.motion()==EscortRun.Motion.PARKED?STANDS:0)
                | (run.branch().equals("B")?WEST:run.branch().equals("C")?EAST:0)
                | (hull.health()<=EscortArmor.MAX_HP*.3?CRITICAL:0);
        entityData.set(LIGHTS,lights);
        int hp=(int)Math.ceil(hull.health());
        int tag=hp+1024*run.motion().ordinal()+8192*lights;
        if (lastLabel==tag) return;
        lastLabel=tag;
        String action=switch(run.motion()) {
            case PARKED -> "驻车";
            case MOVING -> "行驶";
            case WAITING -> "等待护送";
            case BLOCKED -> "前方受阻";
            case RECOVERY -> "恢复中";
        };
        setCustomName(Component.literal("中继车  "+hp+"/"+(int)EscortArmor.MAX_HP+"  ·  "+action));
    }

    @Override public void tick() {
        super.tick();
        if (!level().isClientSide) {
            if (!belongsTo(run) || level().getGameTime()-lastUpdate>100) discard();
            return;
        }
        float travel=entityData.get(DISTANCE);
        beforeDistance=tickCount<=1 || Math.abs(travel-distance)>2?travel:distance;
        distance=travel;
        beforeSteering=steering;
        steering=entityData.get(STEERING);
        beforeFront=front;
        beforeRear=rear;
        front=entityData.get(FRONT);
        rear=entityData.get(REAR);
        float target=(entityData.get(LIGHTS)&STANDS)!=0 ? 1 : 0;
        beforeStands=tickCount<=1 ? target : stands;
        stands=Mth.approach(beforeStands,target,.125f);
        setBoundingBox(bounds(new EscortRoute.Pose(getX(),getY(),getZ(),getYRot(),getXRot(),steering,front,rear)));
    }

    public boolean braking() { return (entityData.get(LIGHTS)&STOP)!=0; }
    public boolean signal(boolean west) { return (entityData.get(LIGHTS)&(west?WEST:EAST))!=0; }
    public boolean critical() { return (entityData.get(LIGHTS)&CRITICAL)!=0; }
    public float travel(float partial) { return Mth.lerp(partial,beforeDistance,distance); }
    public float steering(float partial) { return Mth.lerp(partial,beforeSteering,steering); }
    public float stands(float partial) { return Mth.lerp(partial,beforeStands,stands); }
    public float suspension(boolean nose,float partial) {
        return nose ? Mth.lerp(partial,beforeFront,front) : Mth.lerp(partial,beforeRear,rear);
    }

    /** Native and optional integrations both enter here. Contact is a server-computed point. */
    public boolean impact(UUID eventId,Kind kind,Vec3 contact,int ap,float standard,float durable,UUID shooter) {
        if (!(level() instanceof ServerLevel server) || !belongsTo(run) || pose==null || contact==null
                || !Double.isFinite(contact.x) || !Double.isFinite(contact.y) || !Double.isFinite(contact.z)) return false;
        var zone=EscortArmor.zone(pose,contact.x,contact.y,contact.z);
        var hit=run.armor().apply(server.getGameTime(),eventId,kind,zone,ap,standard,durable);
        if (hit==null) return false;
        status();
        HD2Mission.logger().info("[M04] attempt={} vehicle={} component={} attack={} attacker={} zone={} AP={} AV={} standard={} durable={} hp={} -> {} plate={} break={}",
                run.attempt(),getUUID(),kind,eventId,shooter,zone,ap,hit.armor(),standard,durable,hit.before(),hit.after(),hit.plate(),hit.broke());
        if (hit.dealt()>0) {
            server.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT,
                    Mth.clamp(contact.x,getX()-1.5,getX()+1.5),Mth.clamp(contact.y,getY()+.3,getY()+2.3),
                    Mth.clamp(contact.z,getZ()-1.5,getZ()+1.5),hit.broke()?13:4,.18,.12,.18,.08);
        }
        return hit.dealt()>0;
    }

    @Override public boolean hurt(DamageSource source,float amount) {
        if (!(level() instanceof ServerLevel level) || !belongsTo(run) || amount<=0 || !Float.isFinite(amount)) return false;
        Entity direct=source.getDirectEntity();
        if (direct==null) return false;
        UUID shooter=source.getEntity()==null ? null : source.getEntity().getUUID();
        Vec3 at=source.getSourcePosition();
        if (at==null) at=direct.position();
        if (direct instanceof BlastEntity blast) {
            double distance=Math.sqrt(getBoundingBox().distanceToSqr(blast.position()));
            int ap=distance<=blast.innerRadius()?blast.penetration():Math.max(2,blast.penetration()-1);
            return impact(direct.getUUID(),Kind.BLAST,blast.position(),ap,amount,amount,shooter);
        }
        if (source instanceof DirectImpactDamageSource hit)
            return impact(direct.getUUID(),Kind.DIRECT,at,hit.penetration(),amount,hit.durableDamage(amount),shooter);
        if (direct instanceof ShrapnelEntity)
            return impact(direct.getUUID(),Kind.FRAGMENT,at,4,amount,amount*.2f,shooter);
        if (source instanceof GunMeleeDamageSource)
            return impact(contactId(direct.getUUID(),level.getGameTime()),Kind.MELEE,at,
                    GunMeleeDamageSource.PENETRATION,GunMeleeDamageSource.STANDARD,GunMeleeDamageSource.DURABLE,shooter);
        if (hostile(direct))
            return impact(contactId(direct.getUUID(),level.getGameTime()),Kind.CONTACT,at,3,amount,amount,shooter);
        // TaCZ's vanilla hit and GunPack explosion must not be charged again.
        return false;
    }

    public static boolean hostile(Entity other) {
        return "hd2enemies".equals(BuiltInRegistries.ENTITY_TYPE.getKey(other.getType()).getNamespace());
    }

    public static UUID contactId(UUID attacker,long now) {
        return new UUID(attacker.getMostSignificantBits(),attacker.getLeastSignificantBits()^(now/20));
    }

    @Override public void aiStep() { if (level().isClientSide) super.aiStep(); }
    @Override public void travel(Vec3 movement) {}
    @Override public void push(double x,double y,double z) {}
    @Override public boolean isPushable() { return false; }
    @Override public boolean isPickable() { return isAlive(); }
    @Override public boolean canBeCollidedWith() { return isAlive(); }
    @Override protected boolean canAddPassenger(Entity passenger) { return false; }
    @Override public boolean canBeAffected(MobEffectInstance effect) { return false; }
    @Override public Iterable<ItemStack> getArmorSlots() { return List.of(); }
    @Override public ItemStack getItemBySlot(EquipmentSlot slot) { return ItemStack.EMPTY; }
    @Override public void setItemSlot(EquipmentSlot slot,ItemStack item) {}
    @Override public HumanoidArm getMainArm() { return HumanoidArm.RIGHT; }
    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {}
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
}
