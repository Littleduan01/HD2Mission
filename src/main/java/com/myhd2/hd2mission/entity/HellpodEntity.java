package com.myhd2.hd2mission.entity;

import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2mission.server.EquipmentPodPayload;
import com.myhd2.hd2mission.server.HellpodService;
import com.myhd2.hd2weapons.stratagem.entity.StratagemBeaconEntity;
import com.myhd2.hd2mission.server.MissionLandingSafety;
import com.myhd2.hd2mission.server.MissionLifeServer;
import com.myhd2.hd2mission.server.ReinforcementHellpodPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.TickTask;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import java.util.UUID;
import java.lang.ref.WeakReference;

/** Generic server-authoritative shell. Payload business is invoked only by HellpodLifecycle. */
public final class HellpodEntity extends Entity implements software.bernie.geckolib.animatable.GeoEntity {
    // The capsule slows near the surface to leave time for steering.
    private static final double DESCENT_PER_TICK = 1.15D; // POC
    private static final double TERMINAL_DESCENT_PER_TICK = 0.70D;
    // A utility drop accepts no passenger input. Only a verified attachment can bend its descent.
    private static final double SUPPLY_DESCENT_PER_TICK = 3.2D;
    private static final double SUPPLY_TERMINAL_PER_TICK = 1.6D;
    private static final double SUPPLY_TERMINAL_HEIGHT = 8.0D;
    private static final double HORIZONTAL_ACCEL = 0.025D; // POC
    private static final double MAX_HORIZONTAL = 0.30D; // POC
    private static final double GUIDANCE_ACCEL = 0.075D;
    private static final double MAX_GUIDANCE_STEP = 0.75D;
    private static final EntityDataAccessor<Integer> STATE = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> PHASE_AGE = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> BOXES = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.INT);
    // 2026-12-19: supply pod health / broken flag (see SupplyDamage + breakSupply).
    private static final EntityDataAccessor<Float> SUPPLY_HEALTH = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> SUPPLY_BROKEN = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.INT);
    // Support weapon equipment pod (HELLPOD_EquipmentTransport.bbmodel).
    private static final EntityDataAccessor<String> EQUIP_GUN_ID = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> EQUIP_TAKEN = SynchedEntityData.defineId(
            HellpodEntity.class, EntityDataSerializers.BOOLEAN);
    private SupplyBoxes stock;
    private boolean equipmentPod;
    // equipment_module_rise runs for 2.4 s from OPENING. Never allow pickup while still rising.
    public static final int RECORDER_RISE_REMAINING=48-HellpodLifecycle.OPEN_TICKS;
    public boolean modulePod(){return recorderPod() || "hd2mission:field_stabilizer".equals(equipmentGunId())
            || "hd2mission:cave_seal".equals(equipmentGunId());}
    public boolean recorderPod(){return "hd2mission:echo_recorder".equals(equipmentGunId());}
    private UUID guideBeacon;
    private UtilityPodGuide utilityGuide;
    private HellpodContext context;
    private HellpodLifecycle lifecycle;
    private boolean removalQueued;
    private LandingPoint movingTarget;
    private double horizontalX, horizontalZ;
    private double guidanceRemainingX, guidanceRemainingZ, guidanceSpeed;
    private int steeringMask;
    private float steeringYaw;
    private int lastSteerAt = -999;
    private boolean elevatorStarted;
    private boolean lidEjected;
    private static final EntityDataAccessor<Integer> VISUAL_STEER =
            SynchedEntityData.defineId(HellpodEntity.class, EntityDataSerializers.INT);
    // 2026-11-28 实机反馈：平移无倾斜感。服务端按水平速度方向算俯仰角并同步，客户端绕 root 骨骼渲染。
    private static final EntityDataAccessor<Float> TILT_DEG =
            SynchedEntityData.defineId(HellpodEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> TILT_YAW =
            SynchedEntityData.defineId(HellpodEntity.class, EntityDataSerializers.FLOAT);
    private float tiltCurrent;
    private double guideLeanX, guideLeanZ;
    private static final double EQUIPMENT_TILT_LIMIT = 10.0D;
    private float clientTiltPrev;
    private float clientTiltCur;
    // 2026-11-28 实机反馈：玩家没有从地里升起来。竖井现全清（含中心柱），柱子的方块由实体记录并在
    // occupant 升到地面时回填，避免旧逻辑里柱子挡住升出路径。
    private BlockPos supportPos;
    private net.minecraft.world.level.block.state.BlockState supportState;
    private BlockPos supportPosLower;
    private net.minecraft.world.level.block.state.BlockState supportStateLower;
    private boolean supportRestored;
    private final software.bernie.geckolib.animatable.instance.AnimatableInstanceCache geoCache =
            software.bernie.geckolib.util.GeckoLibUtil.createInstanceCache(this);

    @SuppressWarnings("this-escape")
    public HellpodEntity(EntityType<? extends HellpodEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    public static HellpodEntity create(ServerLevel level, HellpodContext context,
                                       HellpodLifecycle lifecycle, double spawnY) {
        LandingPoint target = context.target();
        return create(level, context, lifecycle, new LandingPoint(target.x(), spawnY, target.z()));
    }

    public static HellpodEntity create(ServerLevel level, HellpodContext context,
                                       HellpodLifecycle lifecycle, LandingPoint spawn) {
        boolean supply = com.myhd2.hd2mission.server.SupplyPayload.TYPE.equals(context.descriptor().typeId());
        boolean equip = com.myhd2.hd2mission.server.EquipmentPodPayload.TYPE.equals(context.descriptor().typeId())
                || com.myhd2.hd2mission.server.EchoDelivery.TYPE.equals(context.descriptor().typeId())
                || com.myhd2.hd2mission.server.FieldOrders.TYPE.equals(context.descriptor().typeId());
        HellpodEntity pod = new HellpodEntity(supply
                ? com.myhd2.hd2mission.registry.HD2MissionEntities.SUPPLY.get()
                : equip ? com.myhd2.hd2mission.registry.HD2MissionEntities.EQUIPMENT.get()
                : com.myhd2.hd2mission.registry.HD2MissionEntities.HELLPOD.get(), level);
        if (supply) {
            pod.stock = new SupplyBoxes();
            pod.entityData.set(SUPPLY_HEALTH,
                    com.myhd2.hd2mission.SupplyConfig.POD_HEALTH.get().floatValue());
        } else if (equip) {
            pod.equipmentPod = true;
            pod.entityData.set(EQUIP_GUN_ID, context.descriptor().data().getOrDefault("gunId", ""));
            pod.entityData.set(EQUIP_TAKEN, false);
        }
        pod.context = context;
        pod.lifecycle = lifecycle;
        LandingPoint beacon = context.target();
        pod.guidanceRemainingX = beacon.x() - spawn.x();
        pod.guidanceRemainingZ = beacon.z() - spawn.z();
        pod.movingTarget = pod.guidanceRemainingX == 0.0D && pod.guidanceRemainingZ == 0.0D
                ? beacon : MissionLandingSafety.directSurface(level, spawn);
        pod.setPos(spawn.x(), spawn.y(), spawn.z());
        if (supply || equip && !pod.modulePod()) pod.acquireGuide(level, spawn.y());
        return pod;
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide()) {
            clientTiltPrev = clientTiltCur;
            clientTiltCur = entityData.get(TILT_DEG);
            return;
        }
        if (!(level() instanceof ServerLevel level) || lifecycle == null || context == null) {
            discard(); // Persisted pods from an older build are never resumed without runtime.
            return;
        }
        long now = MissionLifeServer.now(level.getServer());
        if (stock != null || equipmentPod) {
            tickSupply(level, now);
            return;
        }
        PodState previous = lifecycle.state();
        if (previous.descending()) {
            LandingPoint target = movingTarget;
            // Only the occupant may steer, only before impact, only with fresh bounded input.
            int input = tickCount - lastSteerAt <= 6 ? steeringMask : 0;
            double yaw = Math.toRadians(steeringYaw);
            double forward = ((input & 1) != 0 ? 1.0D : 0.0D)
                    - ((input & 2) != 0 ? 1.0D : 0.0D);
            double right = ((input & 8) != 0 ? 1.0D : 0.0D)
                    - ((input & 4) != 0 ? 1.0D : 0.0D);
            double len = Math.hypot(forward, right);
            if (len > 1) { forward /= len; right /= len; }
            // Minecraft horizontal frame: forward = (-sin(yaw), cos(yaw)), right = (-cos(yaw), -sin(yaw)).
            horizontalX = net.minecraft.util.Mth.clamp(horizontalX * 0.94D
                    + (-Math.sin(yaw) * forward - Math.cos(yaw) * right) * HORIZONTAL_ACCEL,
                    -MAX_HORIZONTAL, MAX_HORIZONTAL);
            horizontalZ = net.minecraft.util.Mth.clamp(horizontalZ * 0.94D
                    + (Math.cos(yaw) * forward - Math.sin(yaw) * right) * HORIZONTAL_ACCEL,
                    -MAX_HORIZONTAL, MAX_HORIZONTAL);
            LandingPoint candidate = guideAndSteer(level, target);
            movingTarget = candidate;
            lifecycle.updateImpactTarget(candidate);
            entityData.set(VISUAL_STEER, (input & 1) != 0 ? 1 : (input & 2) != 0 ? 2
                    : (input & 4) != 0 ? 3 : (input & 8) != 0 ? 4 : 0);
            // 俯仰倾斜朝向水平速度方向；无输入时角度保持、幅值渐回零。上限 18°（POC）。
            double speedLen = Math.hypot(horizontalX, horizontalZ);
            float tiltTarget = (float) (Math.min(1.0D, speedLen / MAX_HORIZONTAL) * 18.0D);
            tiltCurrent += (tiltTarget - tiltCurrent) * 0.22D;
            if (speedLen > 0.01D) {
                entityData.set(TILT_YAW, (float) Math.toDegrees(Math.atan2(-horizontalX, horizontalZ)));
            }
            entityData.set(TILT_DEG, tiltCurrent);
            double baseY = HellpodGeometry.plantedBaseY(candidate.y());
            // 接近地面时记录中心柱方块（penetrate 全清，升出后由本实体回填）。
            if (getY() - baseY <= 5.0D) rememberSupport(level, candidate);
            double height = getY() - baseY;
            double speed = height > 25 ? DESCENT_PER_TICK : height > 10 ? 0.80D : TERMINAL_DESCENT_PER_TICK;
            double nextY = Math.max(baseY, getY() - speed);
            AABB corridor = MissionLandingSafety.envelope(candidate.x(), nextY, candidate.z())
                    .expandTowards(0.0D, getY() - nextY, 0.0D);
            if (!MissionLandingSafety.loaded(level, corridor)) {
                abort();
                return;
            }
            setPos(candidate.x(), nextY, candidate.z());
            if (tickCount % 2 == 0) {
                double thrustX = -Math.sin(yaw) * forward - Math.cos(yaw) * right;
                double thrustZ = Math.cos(yaw) * forward - Math.sin(yaw) * right;
                for (int jet = 0; jet < 3; jet++) {
                    double a = jet * Math.PI * 2.0D / 3.0D;
                    double nozzleX = getX() + Math.sin(a) * 0.68D;
                    double nozzleZ = getZ() + Math.cos(a) * 0.68D;
                    for (int plume = 0; plume < 3; plume++) {
                        level.sendParticles(ParticleTypes.FLAME, nozzleX, getY() + 1.20D, nozzleZ,
                                0, -thrustX * 0.12D + Math.sin(a) * 0.025D,
                                -0.21D - plume * 0.035D,
                                -thrustZ * 0.12D + Math.cos(a) * 0.025D, 0.12D);
                    }
                    level.sendParticles(ParticleTypes.SMOKE, nozzleX, getY() + 0.95D, nozzleZ,
                            2, 0.20D, 0.12D, 0.20D, 0.04D);
                }
            }
            if (getY() <= baseY + 0.001D
                    && !MissionLandingSafety.penetrate(level, candidate)) {
                com.myhd2.hd2mission.HD2Mission.logger().warn(
                        "[HD2Mission] passenger pod {} penetrate failed at {} (baseY={}) - aborting",
                        context == null ? "?" : context.podInstanceId(), candidate, baseY);
                abort();
                return;
            }
        }
        // OPENING: actual occupant follows the elevator, camera returns from the pod.
        if (previous == PodState.OPENING && context != null) liftOccupant(level);
        LandingPoint actual = movingTarget == null ? context.target() : movingTarget;
        lifecycle.tick(now, getY() <= HellpodGeometry.plantedBaseY(actual.y()) + 0.001D);
        PodState next = lifecycle.state();
        if (previous != next) {
            if (next == PodState.IMPACT) {
                level.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 0.15D, getZ(),
                        28, 0.8D, 0.12D, 0.8D, 0.08D);
                level.sendParticles(ParticleTypes.CRIT, getX(), getY() + 0.2D, getZ(),
                        12, 0.6D, 0.25D, 0.6D, 0.15D);
                level.playSound(null, blockPosition(), SoundEvents.ANVIL_LAND,
                        SoundSource.BLOCKS, 1.6F, 0.6F);
            } else if (next == PodState.OPENING) {
                startElevator(level);
                ejectLid(level);
                level.playSound(null, blockPosition(), SoundEvents.IRON_DOOR_OPEN,
                        SoundSource.BLOCKS, 1.0F, 0.7F);
            } else if (next == PodState.DEPLOYED) {
                // The empty shell remains for a minute; it no longer owns the player's movement.
                elevatorStarted = false;
            }
        }
        syncLifecycle();
        if (next.terminal()) discard();
    }

    /** Retain only a UUID. A lost attachment never gets replaced by another beacon. */
    private void acquireGuide(ServerLevel level, double spawnY) {
        if (context.callerId() == null || !context.podInstanceId().equals(context.descriptor().claimId()))
            return;
        int ticks = UtilityPodGuide.lifetime(spawnY, context.target().y(), SUPPLY_DESCENT_PER_TICK);
        UUID id = StratagemBeaconEntity.acquirePodGuide(level, context.podInstanceId(), context.callerId(), ticks);
        if (id == null) return;
        guideBeacon = id;
        utilityGuide = new UtilityPodGuide(context.target(), ticks);
        com.myhd2.hd2mission.HD2Mission.logger().info(
                "[PodGuide] start call={} type={} floor={} ticks={}",
                context.podInstanceId(), context.descriptor().typeId(), context.target(), ticks);
    }

    private void finishGuide(ServerLevel level, String event) {
        if (utilityGuide == null) return;
        UUID id = guideBeacon;
        var guide = utilityGuide;
        guideBeacon = null;
        utilityGuide = null;
        com.myhd2.hd2mission.HD2Mission.logger().info(
                "[PodGuide] {} call={} lock={} changes={} refused={} floor={}",
                event, context.podInstanceId(), guide.reason(), guide.corrections(), guide.refused(), context.target());
        if (id == null || !(level.getEntity(id) instanceof StratagemBeaconEntity beacon)) return;
        UUID call = context.podInstanceId();
        if ("impact".equals(event)) {
            beacon.finishPodGuide(call);
        } else {
            // Removal may run inside EntitySection's iteration. Do not recursively discard
            // a second tracked entity until that callback has unwound.
            WeakReference<StratagemBeaconEntity> pending = new WeakReference<>(beacon);
            level.getServer().tell(new TickTask(level.getServer().getTickCount(), () -> {
                var tracked = pending.get();
                if (tracked != null && !tracked.isRemoved()) tracked.finishPodGuide(call);
            }));
        }
    }

    // A block's neighbours may participate in its collision shape. Do not force
    // any of those chunks just to chase a moving target near a load boundary.
    private static boolean loadedGuideArea(ServerLevel level, AABB box) {
        if (!level.getWorldBorder().isWithinBounds(box)) return false;
        int x0 = (int) Math.floor(box.minX - 1.01) >> 4, x1 = (int) Math.floor(box.maxX + 1.01) >> 4;
        int z0 = (int) Math.floor(box.minZ - 1.01) >> 4, z1 = (int) Math.floor(box.maxZ + 1.01) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (level.getChunkSource().getChunkNow(x, z) == null) return false;
        return true;
    }

    private boolean safeGuideFloor(ServerLevel level, LandingPoint ground) {
        if (!loadedGuideArea(level, MissionLandingSafety.envelope(ground.x(), ground.y(), ground.z()))
                || !MissionLandingSafety.hasSteeringClearance(level, ground, this)
                || !MissionLandingSafety.isSafe(level, ground, 0)) return false;
        BlockPos top = BlockPos.containing(ground.x(), ground.y() - 1, ground.z());
        for (int i = 0; i < 2; i++) {
            var pos = top.below(i);
            var state = level.getBlockState(pos);
            if (state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0
                    || !state.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    private LandingPoint guidanceColumn(ServerLevel level, LandingPoint point) {
        AABB envelope = MissionLandingSafety.envelope(point.x(), point.y(), point.z());
        if (!loadedGuideArea(level, envelope)) return null;
        LandingPoint ground;
        try {
            ground = MissionLandingSafety.directSurface(level, point);
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            return null;
        }
        if (!safeGuideFloor(level, ground)) return null;
        AABB sweep = MissionLandingSafety.envelope(getX(), getY(), getZ())
                .expandTowards(point.x() - getX(), -SUPPLY_DESCENT_PER_TICK, point.z() - getZ());
        if (!loadedGuideArea(level, sweep) || !level.noBlockCollision(null, sweep)) return null;
        return ground;
    }

    private void guideSupply(ServerLevel level) {
        if (utilityGuide.locked()) return;
        var entity = level.getEntity(guideBeacon);
        var point = entity instanceof StratagemBeaconEntity beacon && !beacon.isRemoved()
                ? beacon.podGuidePoint(context.podInstanceId()) : null;
        LandingPoint target = utilityGuide.advance(getY(),
                point == null ? null : new LandingPoint(point.x, point.y, point.z),
                aim -> guidanceColumn(level, aim));
        if (target.equals(context.target())) return;
        LandingPoint previous = context.target();
        movingTarget = target;
        context = utilityGuide.retarget(context);
        lifecycle.updateImpactTarget(target);
        if ((equipmentPod || stock != null) && (Math.floor(target.x()) != Math.floor(previous.x())
                || Math.floor(target.z()) != Math.floor(previous.z()))) {
            if (equipmentPod) {
                EquipmentPodPayload.trackMarker(level, context.podInstanceId(), (int) Math.floor(target.x()),
                        (int) Math.floor(target.z()), EquipmentPodPayload.displayLabel(equipmentGunId()), equipmentGunId());
            } else {
                EquipmentPodPayload.trackMarker(level, context.podInstanceId(), (int) Math.floor(target.x()),
                        (int) Math.floor(target.z()), "补给舱", com.myhd2.hd2mission.field.TacticalMap.RESUPPLY_ICON);
            }
        }
    }

    private boolean guidedDescentClear(ServerLevel level, LandingPoint target, double next) {
        // Only test the part of the descent above the surface. The approved
        // central two-block shaft is cut once, by penetrate() on the impact tick.
        double y = Math.max(target.y(), next);
        AABB sweep = MissionLandingSafety.envelope(target.x(), y, target.z())
                .expandTowards(0, Math.max(0, getY() - y), 0);
        return loadedGuideArea(level, sweep) && level.noBlockCollision(null, sweep)
                && MissionLandingSafety.hasSteeringClearance(level, target, this);
    }


    /** Same world-space direction convention as passenger steering. Filter the vector
     * before taking its yaw so small corrections and reversals do not snap the model. */
    private void updateEquipmentTilt(double dx, double dz, double height) {
        boolean braking = utilityGuide == null || utilityGuide.locked() || height <= UtilityPodGuide.LOCK_HEIGHT;
        double gain = braking ? .58 : .36;
        guideLeanX += ((braking ? 0 : dx) - guideLeanX) * gain;
        guideLeanZ += ((braking ? 0 : dz) - guideLeanZ) * gain;
        double speed = Math.hypot(guideLeanX, guideLeanZ);
        double fade = Math.clamp((height - 1.6D) / 10.0D, 0.0D, 1.0D);
        float angle = (float) (EQUIPMENT_TILT_LIMIT * Math.min(1.0D, speed / .40D) * fade);
        if (angle >= .05F)
            entityData.set(TILT_YAW, (float) Math.toDegrees(Math.atan2(-guideLeanX, guideLeanZ)));
        entityData.set(TILT_DEG, angle >= .05F ? angle : 0.0F);
    }

    /** Utility shells never accept passenger input or eject a passenger lid. */
    private void tickSupply(ServerLevel level,long now) {
        PodState before = lifecycle.state();
        if (before.descending() && utilityGuide != null) guideSupply(level);
        var target = context.target();
        //  planting: the shell ends buried EMBED_DEPTH below the surface, only the hatch rim shows.
        double baseY=HellpodGeometry.plantedBaseY(target.y());
        if (before.descending()) {
            double height=getY()-baseY;
            double next=Math.max(baseY,getY()-(height>SUPPLY_TERMINAL_HEIGHT
                    ? SUPPLY_DESCENT_PER_TICK : SUPPLY_TERMINAL_PER_TICK));
            var corridor=MissionLandingSafety.envelope(target.x(),next,target.z()).expandTowards(0,getY()-next,0);
            if (!MissionLandingSafety.loaded(level,corridor)) {
                com.myhd2.hd2mission.HD2Mission.logger().warn(
                        "[Supply] abort: corridor not loaded next={} y={} target={}",next,getY(),target);
                abort();
                return;
            }
            if (utilityGuide != null || modulePod()) {
                boolean contact = next <= baseY + .001D;
                if (!guidedDescentClear(level, target, next) || (contact && !safeGuideFloor(level, target))) {
                    abort();
                    return;
                }
                if (contact) rememberSupport(level, target);
            } else if (getY()-baseY<=5.0D) rememberSupport(level,target);
            if (equipmentPod && utilityGuide != null)
                updateEquipmentTilt(target.x() - getX(), target.z() - getZ(), next - baseY);
            setPos(target.x(),next,target.z());
            if (tickCount % 2 == 0)
                level.sendParticles(ParticleTypes.CLOUD,getX(),next+1.8,getZ(),3,.25,.1,.25,.02);
            if (getY()<=baseY+.001D && !MissionLandingSafety.penetrate(level,target)) {
                var support=BlockPos.containing(target.x(),target.y()-1.0D,target.z());
                var state=level.getBlockState(support);
                com.myhd2.hd2mission.HD2Mission.logger().warn(
                        "[Supply] abort: penetrate refused target={} support={} block={} speed={} be={} y={} base={}",
                        target,support,state,state.getDestroySpeed(level,support),state.hasBlockEntity(),getY(),baseY);
                abort();
                return;
            }
        }
        lifecycle.tick(now,getY()<=baseY+.001D);
        PodState after=lifecycle.state();
        if (before!=after && after==PodState.IMPACT) {
            if (equipmentPod) entityData.set(TILT_DEG, 0.0F);
            finishGuide(level, "impact");
            level.sendParticles(ParticleTypes.CLOUD,getX(),getY()+.15,getZ(),20,.7,.08,.7,.05);
            com.myhd2.hd2mission.server.MissionAudio.supply(level,position(),false);
            com.myhd2.hd2mission.server.SupplyPayload.impactContacts(level,context);
        } else if (before!=after && after==PodState.OPENING) {
            level.playSound(null,blockPosition(),SoundEvents.IRON_DOOR_OPEN,SoundSource.BLOCKS,.9f,1.2f);
        }
        syncLifecycle();
        if (after.terminal()) discard();
    }

    public int supplyMask() { return entityData.get(BOXES); }
    public float supplyHealth() { return entityData.get(SUPPLY_HEALTH); }
    public boolean supplyBroken() { return entityData.get(SUPPLY_BROKEN) != 0; }
    public boolean isEquipmentPod() { return getType() == com.myhd2.hd2mission.registry.HD2MissionEntities.EQUIPMENT.get(); }
    public String equipmentGunId() { return entityData.get(EQUIP_GUN_ID); }
    public boolean equipmentTaken() { return entityData.get(EQUIP_TAKEN); }
    public void markEquipmentTaken() { entityData.set(EQUIP_TAKEN, true); }
    public boolean takeEquipment(net.minecraft.server.level.ServerPlayer sender) {
        if (!equipmentPod || context == null || sender == null) return false;
        if (recorderPod())return com.myhd2.hd2mission.server.EchoDelivery.take(sender,this,context);
        if(modulePod())return com.myhd2.hd2mission.server.FieldOrders.take(sender,this,context);
        com.myhd2.hd2mission.server.EquipmentPodPayload.take(sender, this, context);
        return true;
    }

    /**
     * 2026-12-19: apply one hit to a deployed supply pod. Armour absorbs POD_ARMOR of the raw
     * damage (minimum 1). At zero health the upper carriage blows off and the crates eject.
     * @return true when this hit destroyed the pod
     */
    public boolean hurtSupply(ServerLevel level, float rawDamage, net.minecraft.world.entity.Entity attacker) {
        if (stock == null || supplyBroken() || podState() != PodState.DEPLOYED || !Float.isFinite(rawDamage)) return false;
        float armor = (float) Math.clamp(com.myhd2.hd2mission.SupplyConfig.POD_ARMOR.get(), 0.0D, 0.9D);
        float dmg = Math.max(1.0F, rawDamage * (1.0F - armor));
        float hp = Math.max(0.0F, supplyHealth() - dmg);
        entityData.set(SUPPLY_HEALTH, hp);
        level.sendParticles(ParticleTypes.CRIT, getX(), getY() + 3.9D, getZ(), 8, 0.35D, 0.3D, 0.35D, 0.05D);
        level.playSound(null, blockPosition(), SoundEvents.ANVIL_HIT, SoundSource.BLOCKS, 1.0F, 0.7F);
        if (hp <= 0.0F) {
            breakSupply(level, attacker);
            return true;
        }
        return false;
    }

    private void breakSupply(ServerLevel level, net.minecraft.world.entity.Entity attacker) {
        if (supplyBroken()) return;
        int mask = supplyMask();
        entityData.set(SUPPLY_BROKEN, 1);
        entityData.set(BOXES, 0);
        if (context != null) {
            EquipmentPodPayload.removeMarker(level.dimension(), context.podInstanceId());
        }
        com.myhd2.hd2mission.server.EnemyMarkServer.removeMark(level, getUUID());
        // Eject only the crates still on the pod (front/rear x lower/upper); taken ones stay gone.
        for (int i = 0; i < 4; i++) {
            if ((mask & (1 << i)) == 0) continue;
            var crate = new com.myhd2.hd2mission.entity.SupplyCrateEntity(
                    com.myhd2.hd2mission.registry.HD2MissionEntities.SUPPLY_CRATE.get(), level);
            double y = 3.95D + ((i & 1) == 1 ? 0.30D : 0.0D);
            double z = i >= 2 ? 0.19D : -0.19D;
            crate.setPos(getX(), getY() + y, getZ() + z);
            double vx = (level.random.nextDouble() - 0.5D) * 0.30D;
            double vz = (i >= 2 ? 1.0D : -1.0D) * (0.18D + level.random.nextDouble() * 0.14D);
            double vy = 0.30D + level.random.nextDouble() * 0.22D;
            crate.launch(i, vx, vy, vz);
            crate.trackOnMap();
            level.addFreshEntity(crate);
        }
        level.sendParticles(ParticleTypes.EXPLOSION, getX(), getY() + 3.7D, getZ(), 1, 0.0D, 0.0D, 0.0D, 0.0D);
        level.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 3.7D, getZ(), 24, 0.5D, 0.4D, 0.5D, 0.08D);
        level.playSound(null, blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.4F, 0.9F);
        com.myhd2.hd2mission.HD2Mission.logger().info("[Supply] pod broken at {} by {}",
                blockPosition(), attacker == null ? "?" : attacker.getName().getString());
    }

    /** Boxes are taken with the interact key, never by the vanilla use button. */
    @Override public net.minecraft.world.InteractionResult interactAt(net.minecraft.world.entity.player.Player player,
            net.minecraft.world.phys.Vec3 relative,net.minecraft.world.InteractionHand hand) {
        return net.minecraft.world.InteractionResult.PASS;
    }

    /** Server-side entry for one interact request. The payload rules live in SupplyPayload. */
    public boolean takeSupply(net.minecraft.server.level.ServerPlayer sender,net.minecraft.world.phys.Vec3 relative) {
        if (stock==null || context==null || sender==null) return false;
        com.myhd2.hd2mission.server.SupplyPayload.take(sender,this,context,stock,relative);
        entityData.set(BOXES, stock.mask());
        return true;
    }

    private LandingPoint guideAndSteer(ServerLevel level, LandingPoint target) {
        // Spend only the original spawn-to-beacon displacement. Player steering is additive
        // and is never pulled back toward the beacon after it changes the flight path.
        double remaining = Math.hypot(guidanceRemainingX, guidanceRemainingZ);
        double step = Math.min(remaining, Math.min(Math.min(guidanceSpeed + GUIDANCE_ACCEL, MAX_GUIDANCE_STEP),
                Math.max(GUIDANCE_ACCEL, remaining * 0.18D)));
        double scale = remaining == 0.0D ? 0.0D : step / remaining;
        double autoX = guidanceRemainingX * scale;
        double autoZ = guidanceRemainingZ * scale;
        LandingPoint candidate = horizontalTarget(level, target, horizontalX + autoX, horizontalZ + autoZ);
        if (candidate != null) {
            guidanceRemainingX -= autoX;
            guidanceRemainingZ -= autoZ;
            guidanceSpeed = step;
            return candidate;
        }

        guidanceSpeed = 0.0D;
        // An occupied approach lane still allows the pilot to steer out of it.
        if (step > 0.0D && (horizontalX != 0.0D || horizontalZ != 0.0D)) {
            candidate = horizontalTarget(level, target, horizontalX, horizontalZ);
            if (candidate != null) return candidate;
        }
        horizontalX = horizontalZ = 0.0D;
        return target;
    }

    private LandingPoint horizontalTarget(ServerLevel level, LandingPoint target, double dx, double dz) {
        LandingPoint candidate;
        try {
            candidate = MissionLandingSafety.directSurface(level,
                    new LandingPoint(target.x() + dx, target.y(), target.z() + dz));
        } catch (IllegalArgumentException | IllegalStateException unsafeColumn) {
            return null;
        }
        boolean changingColumn = candidate.x() != target.x() || candidate.z() != target.z();
        if (HellpodGeometry.plantedBaseY(candidate.y()) > getY()
                || (changingColumn && !MissionLandingSafety.hasSteeringClearance(level, candidate, this))) {
            return null;
        }
        return candidate;
    }

    public UUID occupantUuid() {
        if (lifecycle == null) return null;
        try { return lifecycle.occupantUuid(); }
        catch (RuntimeException ex) { return null; }
    }
    private net.minecraft.server.level.ServerPlayer occupant(ServerLevel level) {
        UUID id = occupantUuid();
        return id == null ? null : level.getServer().getPlayerList().getPlayer(id);
    }
    public void acceptSteering(net.minecraft.server.level.ServerPlayer player, int mask, float yaw) {
        if (!level().isClientSide() && player.getUUID().equals(occupantUuid())
                && lifecycle != null && lifecycle.state().descending()
                && player.isSpectator() && mask >= 0 && mask <= 15 && Float.isFinite(yaw)) {
            steeringMask = mask;
            steeringYaw = yaw;
            lastSteerAt = tickCount;
        }
    }
    public int visualSteering() { return entityData.get(VISUAL_STEER); }
    /** 渲染插值：partialTick 平滑当前俯仰角（度）。 */
    public float visualTiltDeg(float partialTick) {
        return net.minecraft.util.Mth.lerp(partialTick, clientTiltPrev, clientTiltCur);
    }
    /** 倾斜方向（MC yaw 角度，世界系）。 */
    public float visualTiltYaw() { return entityData.get(TILT_YAW); }

    private void startElevator(ServerLevel level) {
        if (elevatorStarted) return;
        elevatorStarted = true;
        var player = occupant(level);
        if (player == null || !player.isSpectator() || player.level() != level) return;
        player.setCamera(player);
        // Visible to squadmates while ascending. Locked to the platform every server tick.
        player.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
        player.setNoGravity(true);
        player.setInvulnerable(true);
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        // 2026-11-28 实机反馈：原实现把玩家放在地面表面（+0.01）再"升" 0.24 格，等于没进过舱。
        // 改为从舱体内（插地舱的腰部）沿升降机升到地面，观感 = 从地里/舱里升出。
        player.teleportTo(getX(), cabinY(), getZ());
        player.fallDistance = 0;
    }
    /** 舱内起点：竖井内、地面以下（坑 = 1x1、深 2 格，井底 = surface-2）。 */
    private double cabinY() {
        double surfaceY = (movingTarget == null ? context.target() : movingTarget).y();
        return surfaceY - 1.9D;
    }
    private void liftOccupant(ServerLevel level) {
        if (!elevatorStarted) return;
        var player = occupant(level);
        if (player == null || player.level() != level
                || player.gameMode.getGameModeForPlayer() != net.minecraft.world.level.GameType.ADVENTURE) return;
        float t = net.minecraft.util.Mth.clamp(phaseAge(0) / HellpodLifecycle.OPEN_TICKS, 0, 1);
        // 1.0 s/20 ticks of physical ascension; terminal deployment remains server-authoritative.
        double surfaceY = (movingTarget == null ? context.target() : movingTarget).y();
        double base = cabinY();
        double top = surfaceY + 0.25D;
        player.teleportTo(getX(), base + (top - base) * t, getZ());
        player.fallDistance = 0;
        // 支撑柱回填已移至 ReinforcementHellpodPayload.deploy() 开头（时序必中）；
        // 此处不再回填 —— entityData 相位滞后 1 tick 导致 t>=1 永远差一拍的 2026-11-29 缺陷。
    }
    private void rememberSupport(ServerLevel level, LandingPoint surface) {
        // 坑 = 1x1、深 2 格：记录这两格的原方块，deploy 前回填。
        BlockPos top = new BlockPos((int) Math.floor(surface.x()),
                (int) Math.floor(surface.y()) - 1, (int) Math.floor(surface.z()));
        BlockPos low = new BlockPos(top.getX(), top.getY() - 1, top.getZ());
        if (supportPos == null || !supportPos.equals(top)) {
            supportPos = top; supportPosLower = low;
            supportState = null; supportStateLower = null; supportRestored = false;
        }
        if (!supportRestored) {
            var sTop = level.getBlockState(top);
            var sLow = level.getBlockState(low);
            if (!sTop.isAir()) supportState = sTop;
            if (!sLow.isAir()) supportStateLower = sLow;
        }
    }
    /** 回填竖井的两格原方块。deploy 开头必须调用（canRelease 依赖 sturdy 落脚）。 */
    public void restoreSupport(ServerLevel level) {
        if (supportRestored || supportPos == null) return;
        if (supportState != null && !supportState.isAir()) level.setBlock(supportPos, supportState, 3);
        if (supportStateLower != null && !supportStateLower.isAir() && supportPosLower != null)
            level.setBlock(supportPosLower, supportStateLower, 3);
        supportRestored = true;
    }
    private void ejectLid(ServerLevel level) {
        if (lidEjected) return;
        lidEjected = true;
        com.myhd2.hd2mission.entity.HellpodLidEntity lid =
                new com.myhd2.hd2mission.entity.HellpodLidEntity(
                        com.myhd2.hd2mission.registry.HD2MissionEntities.HELLPOD_LID.get(), level);
        lid.setPos(getX(), getY() + HellpodGeometry.PHASE3_MODEL_HEIGHT, getZ());
        double a = level.random.nextDouble() * Math.PI * 2;
        double v = 0.19 + level.random.nextDouble() * 0.15;
        lid.launch(Math.cos(a) * v, 0.58D, Math.sin(a) * v);
        level.addFreshEntity(lid);
    }

    public void syncLifecycle() {
        if (lifecycle == null || !(level() instanceof ServerLevel level)) return;
        entityData.set(STATE, lifecycle.state().ordinal());
        entityData.set(PHASE_AGE, (int) Math.min(Integer.MAX_VALUE,
                Math.max(0L, MissionLifeServer.now(level.getServer()) - lifecycle.stateSince())));
    }

    public void abort() {
        if (stock != null && lifecycle != null)
            com.myhd2.hd2mission.HD2Mission.logger().warn("[Supply] entity abort state={} failure={} y={} target={}",
                    lifecycle.state(), lifecycle.failure(), getY(), context == null ? null : context.target());
        if (lifecycle != null && level() instanceof ServerLevel level) {
            lifecycle.abort(MissionLifeServer.now(level.getServer()));
            syncLifecycle();
        }
        discard();
    }

    @Override public void remove(RemovalReason reason) {
        onRemovedFromWorld();
        super.remove(reason);
    }

    /** Chunk unload calls final setRemoved directly; EntityLeaveLevelEvent also enters this funnel. */
    public void onRemovedFromWorld() {
        if (!level().isClientSide()) {
            if (utilityGuide != null && level() instanceof ServerLevel level) finishGuide(level, "abort");
            if (lifecycle != null && level() instanceof ServerLevel level) {
                lifecycle.abort(MissionLifeServer.now(level.getServer()));
            }
            if (level() instanceof ServerLevel serverLevel) {
                if ((equipmentPod || stock != null) && context != null) {
                    EquipmentPodPayload.removeMarker(serverLevel.dimension(), context.podInstanceId());
                }
                com.myhd2.hd2mission.server.EnemyMarkServer.removeMark(serverLevel, getUUID());
                // 中断兜底：竖井挖开而 occupant 未升出时，把支撑柱放回，避免留下无支撑的洞。
                restoreSupport(serverLevel);
                var p = occupant(serverLevel);
                if (p != null) {
                    if (p.getCamera() == this) p.setCamera(p);
                    if (elevatorStarted) {
                        p.setNoGravity(false);
                        p.setInvulnerable(false);
                        if (p.gameMode.getGameModeForPlayer() == net.minecraft.world.level.GameType.ADVENTURE
                                && context != null && ReinforcementHellpodPayload.TYPE.equals(context.descriptor().typeId())) {
                            MissionLifeServer.applyWaitingPresentation(p);
                        }
                    }
                }
            }
            if (context != null) HellpodService.removed(context.podInstanceId(), getUUID());
        }
    }

    public UUID podInstanceId() { return context == null ? null : context.podInstanceId(); }
    public void onTrackingEnded() {
        onRemovedFromWorld();
        // Tracking-end can run inside EntitySection's stream iteration. tell() always enqueues;
        // execute() can run immediately on this thread. The queued task retains only a weak reference.
        if (level() instanceof ServerLevel level && !isRemoved() && !removalQueued) {
            removalQueued = true;
            WeakReference<HellpodEntity> reference = new WeakReference<>(this);
            level.getServer().tell(new TickTask(level.getServer().getTickCount(), () -> {
                HellpodEntity pod = reference.get();
                if (pod != null && !pod.isRemoved()) pod.discard();
            }));
        }
    }
    public String missionKey() { return context == null ? "" : context.missionKey(); }
    public PodState podState() {
        int ordinal = entityData.get(STATE);
        return ordinal >= 0 && ordinal < PodState.values().length ? PodState.values()[ordinal] : PodState.ABORTED;
    }
    public float phaseAge(float partialTick) { return entityData.get(PHASE_AGE) + partialTick; }
    @Override public void registerControllers(software.bernie.geckolib.animation.AnimatableManager.ControllerRegistrar controllers) {
        if (getType()==com.myhd2.hd2mission.registry.HD2MissionEntities.EQUIPMENT.get()) {
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "equip_brakes", 0, state -> {
                if (podState().descending() || podState()==PodState.IMPACT
                        || podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("airbrake_deploy"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "equip_retro_hatch", 0, state -> {
                if (podState().descending())
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_hatch_open"));
                if (podState()==PodState.IMPACT || podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_hatch_close"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "equip_retro_burn", 0, state -> {
                if (podState().descending())
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenLoop("retro_burn_loop"));
                if (podState()==PodState.IMPACT || podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_burn_off"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "equip_impact", 0, state -> {
                if (podState()==PodState.IMPACT)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlay("landing_impact"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "equip_rise", 0, state -> {
                if (podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("equipment_module_rise"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            return;
        }
        if (getType()==com.myhd2.hd2mission.registry.HD2MissionEntities.SUPPLY.get()) {
            // Double-sided supply pod: the authored clips drive brakes, retro burn, landing and the
            // top-hatch carriage rise (supply_module_rise, 2.4 s, holds the risen carriage).
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "supply_brakes", 0, state -> {
                if (podState().descending() || podState()==PodState.IMPACT
                        || podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("airbrake_deploy"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "supply_retro_hatch", 0, state -> {
                if (podState().descending())
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_hatch_open"));
                if (podState()==PodState.IMPACT || podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_hatch_close"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "supply_retro_burn", 0, state -> {
                if (podState().descending())
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenLoop("retro_burn_loop"));
                if (podState()==PodState.IMPACT || podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_burn_off"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "supply_impact", 0, state -> {
                if (podState()==PodState.IMPACT)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlay("landing_impact"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "supply_rise", 0, state -> {
                if (podState()==PodState.OPENING || podState()==PodState.DEPLOYED)
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("supply_module_rise"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            // 2026-12-19: the carriage blows off when the pod is destroyed (supply_break, 0.8 s).
            controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "supply_break", 0, state -> {
                if (supplyBroken())
                    return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("supply_break"));
                return software.bernie.geckolib.animation.PlayState.STOP;
            }));
            return;
        }
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "brakes", 0, state -> {
            // 2026-11-29 用户要求：落地后减速板保持张开（此前 IMPACT/OPENING/DEPLOYED 会播 retract 收回）。
            if (podState().descending() || podState() == PodState.IMPACT
                    || podState() == PodState.OPENING || podState() == PodState.DEPLOYED) {
                return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("airbrake_deploy"));
            }
            return software.bernie.geckolib.animation.PlayState.STOP;
        }));
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "retro_hatch", 0, state -> {
            if (podState().descending()) return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_hatch_open"));
            if ((podState() == PodState.IMPACT || podState() == PodState.OPENING || podState() == PodState.DEPLOYED)) return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("retro_hatch_close"));
            return software.bernie.geckolib.animation.PlayState.STOP;
        }));
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "retro_burn", 0, state -> {
            if (podState().descending()) return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenLoop("retro_burn_loop"));
            return software.bernie.geckolib.animation.PlayState.STOP;
        }));
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "retro_steering", 0, state -> {
            if (!podState().descending()) return software.bernie.geckolib.animation.PlayState.STOP;
            String clip = switch (visualSteering()) {
                case 1 -> "retro_steer_forward";
                case 2 -> "retro_steer_backward";
                case 3 -> "retro_steer_left";
                case 4 -> "retro_steer_right";
                default -> "retro_steer_neutral";
            };
            return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold(clip));
        }));
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "impact", 0, state -> {
            if (podState() == PodState.IMPACT) return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlay("landing_impact"));
            return software.bernie.geckolib.animation.PlayState.STOP;
        }));
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "hatch", 0, state -> {
            if ((podState() == PodState.OPENING || podState() == PodState.DEPLOYED)) return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("top_hatch_disc_eject"));
            return software.bernie.geckolib.animation.PlayState.STOP;
        }));
        controllers.add(new software.bernie.geckolib.animation.AnimationController<>(this, "elevator", 0, state -> {
            if ((podState() == PodState.OPENING || podState() == PodState.DEPLOYED)) return state.setAndContinue(software.bernie.geckolib.animation.RawAnimation.begin().thenPlayAndHold("occupant_rise"));
            return software.bernie.geckolib.animation.PlayState.STOP;
        }));
    }
    @Override public software.bernie.geckolib.animatable.instance.AnimatableInstanceCache getAnimatableInstanceCache() {
        return geoCache;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(STATE, PodState.REQUESTED.ordinal());
        builder.define(PHASE_AGE, 0);
        builder.define(BOXES, SupplyBoxes.FULL);
        builder.define(VISUAL_STEER, 0);
        builder.define(TILT_DEG, 0.0F);
        builder.define(TILT_YAW, 0.0F);
        builder.define(SUPPLY_HEALTH, 300.0F);
        builder.define(SUPPLY_BROKEN, 0);
        builder.define(EQUIP_GUN_ID, "");
        builder.define(EQUIP_TAKEN, false);
    }
    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        // Current entity type is noSave. Old saved entities fail closed on their first server tick.
        entityData.set(STATE, PodState.ABORTED.ordinal());
    }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    @Override public boolean isPickable() {
        if (getType()==com.myhd2.hd2mission.registry.HD2MissionEntities.EQUIPMENT.get()) {
            return podState()==PodState.DEPLOYED && !equipmentTaken() && (!modulePod() || phaseAge(0)>=RECORDER_RISE_REMAINING && !"hd2mission:field_stabilizer".equals(equipmentGunId()));
        }
        return getType()==com.myhd2.hd2mission.registry.HD2MissionEntities.SUPPLY.get()
                && podState()==PodState.DEPLOYED && supplyMask()!=0;
    }
    @Override public boolean isPushable() { return false; }
    @Override public boolean shouldRenderAtSqrDistance(double distanceSqr) { return distanceSqr < 512.0D * 512.0D; }
}
