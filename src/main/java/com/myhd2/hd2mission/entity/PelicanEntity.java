package com.myhd2.hd2mission.entity;

import com.myhd2.hd2mission.core.PelicanFlight;
import com.myhd2.hd2mission.core.PelicanHoverMotion;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A transient ship. The extraction service owns the attempt, movement and passenger eligibility. */
public final class PelicanEntity extends Entity implements GeoEntity {
    private static final EntityDataAccessor<Float> HOME_HEADING = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Long> PHASE_START = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> APPROACH_AGE = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> FLIGHT_PITCH = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> FLIGHT_ROLL = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> ENGINE_PITCH = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> ENGINE_ROLL = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> GUN_YAW = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> GUN_PITCH = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> DEPARTURE_LOCKED = SynchedEntityData.defineId(
            PelicanEntity.class, EntityDataSerializers.BOOLEAN);
    private static final List<EntityDataAccessor<Optional<UUID>>> SEATS = List.of(
            seatAccessor(), seatAccessor(), seatAccessor(), seatAccessor());
    private static final List<EntityDataAccessor<Long>> BOARDED_AT = List.of(
            boardingAccessor(), boardingAccessor(), boardingAccessor(), boardingAccessor());
    private static final List<EntityDataAccessor<Float>> BOARDING_X = List.of(
            boardingXAccessor(), boardingXAccessor(), boardingXAccessor(), boardingXAccessor());
    private static final int BOARDING_WALK_TICKS = 18;
    private static final int POSITION_LERP_TICKS = 2;
    private static final double POSITION_SNAP_DISTANCE_SQUARED = 8 * 8;
    private static final int APPROACH_CLIP_TICKS = 40;
    private static final RawAnimation LANDING =
            RawAnimation.begin().thenPlayAndHold("animation.transport.landing");
    private static final RawAnimation BOARD =
            RawAnimation.begin().thenLoop("animation.transport.board");
    private static final RawAnimation TAKEOFF =
            RawAnimation.begin().thenPlayAndHold("animation.transport.takeoff");
    private static final RawAnimation CRUISE =
            RawAnimation.begin().thenLoop("animation.transport.cruise");

    private static final RawAnimation HOVER =
            RawAnimation.begin().thenLoop("animation.transport.hover");
    private static final RawAnimation APPROACH =
            RawAnimation.begin().thenPlayAndHold("animation.transport.approach");

    private final AnimatableInstanceCache animationCache = GeckoLibUtil.createInstanceCache(this);
    private Vec3 recovery;
    private boolean releasing;

    private Vec3 networkPosition;
    private float networkYaw;
    private float networkPitch;
    private int networkSteps;
    private VisualPose previousVisualPose;
    private VisualPose currentVisualPose;

    private record VisualPose(int phase, float pitch, float roll, float enginePitch,
                              float engineRoll, int approachAge) {}

    public PelicanEntity(EntityType<? extends PelicanEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    private static EntityDataAccessor<Optional<UUID>> seatAccessor() {
        return SynchedEntityData.defineId(PelicanEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    }

    private static EntityDataAccessor<Float> boardingXAccessor() {
        return SynchedEntityData.defineId(PelicanEntity.class, EntityDataSerializers.FLOAT);
    }

    private static EntityDataAccessor<Long> boardingAccessor() {
        return SynchedEntityData.defineId(PelicanEntity.class, EntityDataSerializers.LONG);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(PHASE, 3).define(PHASE_START, 0L).define(APPROACH_AGE, 0)
                .define(FLIGHT_PITCH, 0F).define(DEPARTURE_LOCKED, false).define(HOME_HEADING, 0F)
                .define(FLIGHT_ROLL, 0F).define(ENGINE_PITCH, 0F).define(ENGINE_ROLL, 0F)
                .define(GUN_YAW, 0F).define(GUN_PITCH, 0F);
        for (var seat : SEATS) builder.define(seat, Optional.empty());
        for (var time : BOARDED_AT) builder.define(time, 0L);
        for (var x : BOARDING_X) builder.define(x, 0F);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide()) {
            tickClientInterpolation();
        } else if (recovery == null) {
            discard();
        }
    }

    @Override
    public void recreateFromPacket(ClientboundAddEntityPacket packet) {
        super.recreateFromPacket(packet);
        if (level().isClientSide()) {
            networkPosition = position();
            networkYaw = getYRot();
            networkPitch = getXRot();
            networkSteps = 0;
            currentVisualPose = null;
            setOldPosAndRot();
        }
    }

    @Override
    public void lerpTo(double x, double y, double z, float yaw, float pitch, int steps) {
        if (!level().isClientSide()) {
            super.lerpTo(x, y, z, yaw, pitch, steps);
            return;
        }

        Vec3 destination = new Vec3(x, y, z);
        // Compare network samples so ordinary fast motion is independent of the rendered lag.
        boolean snap = networkPosition == null || steps <= 0
                || destination.distanceToSqr(networkPosition) > POSITION_SNAP_DISTANCE_SQUARED;
        networkPosition = destination;
        networkYaw = yaw;
        networkPitch = pitch;
        if (snap) {
            super.lerpTo(x, y, z, yaw, pitch, steps);
            setOldPosAndRot();
            networkSteps = 0;
            currentVisualPose = null;
        } else {
            networkSteps = Math.min(steps, POSITION_LERP_TICKS);
        }
    }

    // Rotation-only packets reuse the destination of the current position update.
    @Override public double lerpTargetX() { return networkSteps > 0 ? networkPosition.x : super.lerpTargetX(); }
    @Override public double lerpTargetY() { return networkSteps > 0 ? networkPosition.y : super.lerpTargetY(); }
    @Override public double lerpTargetZ() { return networkSteps > 0 ? networkPosition.z : super.lerpTargetZ(); }
    @Override public float lerpTargetYRot() { return networkSteps > 0 ? networkYaw : super.lerpTargetYRot(); }
    @Override public float lerpTargetXRot() { return networkSteps > 0 ? networkPitch : super.lerpTargetXRot(); }

    private void tickClientInterpolation() {
        if (networkSteps > 0) {
            float weight = 1F / networkSteps--;
            setPos(position().lerp(networkPosition, weight));
            setRot(Mth.rotLerp(weight, getYRot(), networkYaw), Mth.lerp(weight, getXRot(), networkPitch));
        }

        VisualPose received = new VisualPose(phase(), flightPitch(), flightRoll(), enginePitch(), engineRoll(),
                entityData.get(APPROACH_AGE));
        previousVisualPose = currentVisualPose != null && currentVisualPose.phase() == received.phase()
                ? currentVisualPose : received;
        currentVisualPose = received;
    }

    public int phase() { return entityData.get(PHASE); }

    public int phaseAge() {
        return Math.clamp(level().getGameTime() - entityData.get(PHASE_START), 0, Integer.MAX_VALUE);
    }

    public void aimGun(float yawDegrees, float pitchDegrees) {
        entityData.set(GUN_YAW, yawDegrees);
        entityData.set(GUN_PITCH, pitchDegrees);
    }

    public float gunYaw() { return entityData.get(GUN_YAW); }

    public float gunPitch() { return entityData.get(GUN_PITCH); }

    public float flightPitch() { return entityData.get(FLIGHT_PITCH); }

    public float flightRoll() { return entityData.get(FLIGHT_ROLL); }
    public float enginePitch() { return entityData.get(ENGINE_PITCH); }
    public float engineRoll() { return entityData.get(ENGINE_ROLL); }

    private boolean hasVisualPose() {
        return currentVisualPose != null && currentVisualPose.phase() == phase();
    }

    public float visualFlightPitch(float partialTick) {
        return hasVisualPose() ? Mth.lerp(partialTick, previousVisualPose.pitch(), currentVisualPose.pitch()) : flightPitch();
    }

    public float visualFlightRoll(float partialTick) {
        return hasVisualPose() ? Mth.lerp(partialTick, previousVisualPose.roll(), currentVisualPose.roll()) : flightRoll();
    }

    public float visualEnginePitch(float partialTick) {
        return hasVisualPose() ? Mth.lerp(partialTick, previousVisualPose.enginePitch(), currentVisualPose.enginePitch())
                : enginePitch();
    }

    public float visualEngineRoll(float partialTick) {
        return hasVisualPose() ? Mth.lerp(partialTick, previousVisualPose.engineRoll(), currentVisualPose.engineRoll())
                : engineRoll();
    }

    private float visualApproachAge(float partialTick) {
        return hasVisualPose() ? Mth.lerp(partialTick, previousVisualPose.approachAge(), currentVisualPose.approachAge())
                : entityData.get(APPROACH_AGE);
    }

    public void pose(Vec3 origin, PelicanFlight.Pose pose, Vec3 exit) {
        applyPose(origin, pose, exit, PelicanHoverMotion.NEUTRAL);
    }

    public void hover(Vec3 origin, int age, Vec3 exit, PelicanHoverMotion.Sample motion) {
        applyPose(origin, PelicanFlight.hover(age), exit, motion);
    }

    private void applyPose(Vec3 origin, PelicanFlight.Pose pose, Vec3 exit, PelicanHoverMotion.Sample motion) {
        recovery = exit;
        if (phase() != pose.visualPhase() || pose.visualAge() == 0) {
            entityData.set(PHASE_START, level().getGameTime() - pose.visualAge());
            entityData.set(PHASE, pose.visualPhase());
        }
        if (pose.visualPhase() == PelicanFlight.VISUAL_APPROACH) {
            // This clip is authored at 40 ticks even when the world-space approach lasts longer.
            entityData.set(APPROACH_AGE, Mth.clamp(pose.visualAge(), 0, APPROACH_CLIP_TICKS));
        }
        entityData.set(FLIGHT_PITCH, pose.pitch() + motion.pitch());
        setYRot(pose.yaw());
        entityData.set(FLIGHT_ROLL, pose.roll() + motion.roll());
        entityData.set(ENGINE_PITCH, motion.enginePitch());
        entityData.set(ENGINE_ROLL, motion.engineRoll());
        setPos(origin.x + pose.x() + motion.x(), origin.y + pose.y() + motion.y(), origin.z + pose.z() + motion.z());
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return getPassengers().size() < SEATS.size();
    }

    public boolean board(ServerPlayer player) {
        return boardSeat(player) >= 0;
    }

    /** Assigns the next free jumpseat in strict boarding order (0=左前, 1=右前, 2=左后, 3=右后). */
    public int boardSeat(ServerPlayer player) {
        if (phase() != 1 || player.isPassenger()) return -1;
        // Prune any stale seat metadata whose passenger is no longer riding this ship.
        for (var slot : SEATS) {
            var occupant = entityData.get(slot);
            if (occupant.isPresent() && getPassengers().stream().noneMatch(e -> occupant.get().equals(e.getUUID()))) {
                entityData.set(slot, Optional.empty());
            }
        }
        for (int i = 0; i < SEATS.size(); i++) {
            var slot = SEATS.get(i);
            if (entityData.get(slot).isPresent()) continue;
            entityData.set(slot, Optional.of(player.getUUID()));
            entityData.set(BOARDED_AT.get(i), level().getGameTime());
            entityData.set(BOARDING_X.get(i), (float) Math.clamp(player.getX() - getX(), -1.1, 1.1));
            if (player.startRiding(this, true)) {
                player.setYRot(180);
                player.setYHeadRot(180);
                return i;
            }
            entityData.set(slot, Optional.empty());
            return -1;
        }
        return -1;
    }

    public float boardingProgress(Entity passenger, float partialTick) {
        int index = seatIndex(passenger);
        if (index < 0) return 1;
        return Math.clamp((level().getGameTime() - entityData.get(BOARDED_AT.get(index)) + partialTick)
                / BOARDING_WALK_TICKS, 0F, 1F);
    }

    public boolean seated(ServerPlayer player) { return boardingProgress(player, 0) >= 1; }

    private int seatIndex(Entity passenger) {
        for (int i = 0; i < SEATS.size(); i++) {
            if (entityData.get(SEATS.get(i)).filter(passenger.getUUID()::equals).isPresent()) return i;
        }
        // Client fallback before SetEntityData catches up with SetPassengers, preserving boarding order.
        int fallback = getPassengers().indexOf(passenger);
        return fallback >= 0 && fallback < SEATS.size() ? fallback : -1;
    }

    public void lockPassengers(float heading) {
        entityData.set(HOME_HEADING, heading);
        entityData.set(DEPARTURE_LOCKED, true);
    }

    public float homeHeading() { return entityData.get(HOME_HEADING); }

    public boolean isDepartureLocked() { return entityData.get(DEPARTURE_LOCKED); }

    public boolean blockDismount() { return isDepartureLocked() && !releasing && isAlive(); }

    @Override
    public net.minecraft.world.phys.AABB getBoundingBoxForCulling() {
        return new net.minecraft.world.phys.AABB(getX() - 10, getY() - 1, getZ() - 11,
                getX() + 10, getY() + 9, getZ() + 12);
    }

    public void release(ServerPlayer player) {
        releasing = true;
        try {
            if (player.getVehicle() == this) player.stopRiding();
        } finally {
            releasing = false;
        }
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        // Vanilla client resync ejects and re-mounts the entire passenger list. Seat IDs are
        // independent server metadata and must survive that temporary client-side dismount.
        if (level().isClientSide()) return;
        for (var slot : SEATS) {
            if (entityData.get(slot).filter(passenger.getUUID()::equals).isPresent()) {
                entityData.set(slot, Optional.empty());
                break;
            }
        }
    }

    @Override
    protected void positionRider(Entity passenger, MoveFunction move) {
        int i = seatIndex(passenger);
        if (i >= 0) {
            PelicanFlight.Seat seat = PelicanFlight.seat(i);
            double seatX = seat.x();
            double seatY = seat.y();
            double seatZ = seat.z();
            double walk = boardingProgress(passenger, 0);
            if (walk < 1) {
                double towardSeat = Math.clamp((walk - .65) / .35, 0, 1);
                double entryX = entityData.get(BOARDING_X.get(i));
                double entryY = PelicanFlight.CABIN_FLOOR;
                double entryZ = PelicanFlight.HATCH_Z;
                move.accept(passenger, getX() + entryX + (seatX - entryX) * towardSeat,
                        getY() + entryY + (seatY - entryY) * walk,
                        getZ() + entryZ + (seatZ - entryZ) * walk);
                float turnYaw = Mth.rotLerp((float) towardSeat, 180.0F, seat.facingYaw() + getYRot());
                passenger.setYBodyRot(turnYaw);
                return;
            }
            double pitch = Math.toRadians(flightPitch());
            double pivotY = 54 / 16.0;
            double pivotZ = -15 / 16.0;
            double dy = seatY - pivotY;
            double dz = seatZ - pivotZ;
            double roll = Math.toRadians(flightRoll()), yaw = Math.toRadians(getYRot());
            double rx = seatX*Math.cos(roll) - dy*Math.sin(roll);
            double ry = seatX*Math.sin(roll) + dy*Math.cos(roll);
            double rz = pivotZ + ry*Math.sin(pitch) + dz*Math.cos(pitch);
            move.accept(passenger, getX() + rx*Math.cos(yaw) - rz*Math.sin(yaw),
                    getY() + pivotY + ry*Math.cos(pitch) - dz*Math.sin(pitch),
                    getZ() + rx*Math.sin(yaw) + rz*Math.cos(yaw));
            clampSeatRotation(passenger, seat.facingYaw() + getYRot());
            return;
        }
        super.positionRider(passenger, move);
    }

    @Override
    public void onPassengerTurned(Entity passenger) {
        int i = seatIndex(passenger);
        if (i >= 0 && boardingProgress(passenger, 0) >= 1) {
            clampSeatRotation(passenger, PelicanFlight.seat(i).facingYaw() + getYRot());
        }
    }

    private static void clampSeatRotation(Entity passenger, float seatYaw) {
        passenger.setYBodyRot(seatYaw);
        float delta = Mth.wrapDegrees(passenger.getYRot() - seatYaw);
        float clamped = Mth.clamp(delta, -80.0F, 80.0F);
        passenger.yRotO += clamped - delta;
        passenger.setYRot(passenger.getYRot() + clamped - delta);
        passenger.setYHeadRot(passenger.getYRot());
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        if (passenger.level() != level()) return passenger.position();
        return recovery == null ? super.getDismountLocationForPassenger(passenger) : recovery;
    }

    @Override public boolean isAttackable() { return false; }
    @Override protected void readAdditionalSaveData(CompoundTag tag) { discard(); }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "flight", 0, state -> state.setAndContinue(
                switch (phase()) {
                    case 0 -> LANDING;
                    case 1 -> BOARD;
                    case 2 -> TAKEOFF;
                    case PelicanFlight.VISUAL_HOVER -> HOVER;
                    case PelicanFlight.VISUAL_APPROACH -> APPROACH;
                    default -> CRUISE;
                })) {
            @Override
            protected double adjustTick(double tick) {
                double localTick = super.adjustTick(tick);
                if (getAnimationState() != State.RUNNING) return localTick;
                float partialTick = (float) (tick - Math.floor(tick));
                double sharedTick = phaseAge() + (double) partialTick;
                return switch (phase()) {
                    case 0, 2 -> Math.min(Math.nextDown(80.0), sharedTick);
                    case 1 -> 0;
                    case PelicanFlight.VISUAL_HOVER -> sharedTick % 20;
                    case PelicanFlight.VISUAL_APPROACH -> Math.min(Math.nextDown((double) APPROACH_CLIP_TICKS),
                            visualApproachAge(partialTick));
                    default -> sharedTick % 40;
                };
            }
        });
    }

    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animationCache; }
}
