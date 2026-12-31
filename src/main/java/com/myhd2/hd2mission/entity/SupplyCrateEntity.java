package com.myhd2.hd2mission.entity;

import com.myhd2.hd2mission.core.SupplyCrateVariant;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * One ejected supply crate after the pod's upper carriage is destroyed.
 * Server-authoritative physics: gravity, collision, floor friction and a small wall bounce.
 * Picked up with the interact key (see SupplyPayload.takeCrate).
 */
public final class SupplyCrateEntity extends Entity implements software.bernie.geckolib.animatable.GeoEntity {
    /** 10 minutes: the crate still disappears with the mission world, but not before. */
    private static final int LIFETIME_TICKS = 20 * 60 * 10;
    private static final EntityDataAccessor<Integer> VARIANT =
            SynchedEntityData.defineId(SupplyCrateEntity.class, EntityDataSerializers.INT);
    private final software.bernie.geckolib.animatable.instance.AnimatableInstanceCache geoCache =
            software.bernie.geckolib.util.GeckoLibUtil.createInstanceCache(this);
    private int boxIndex;
    private boolean picked;
    private boolean persistentPoi;
    private boolean mapTracked;
    private int lastMarkerX = Integer.MIN_VALUE;
    private int lastMarkerZ = Integer.MIN_VALUE;
    private int age;

    @SuppressWarnings("this-escape")
    public SupplyCrateEntity(EntityType<? extends SupplyCrateEntity> type, Level level) {
        super(type, level);
        this.noPhysics = false;
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(VARIANT, SupplyCrateVariant.STANDARD.id);
    }
    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.contains("variant")) setVariant(SupplyCrateVariant.fromId(tag.getInt("variant")));
        persistentPoi = tag.getBoolean("poi");
    }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("variant", variant().id);
        tag.putBoolean("poi", persistentPoi);
    }

    public SupplyCrateVariant variant() {
        return SupplyCrateVariant.fromId(entityData.get(VARIANT));
    }

    public void setVariant(SupplyCrateVariant variant) {
        entityData.set(VARIANT, (variant == null ? SupplyCrateVariant.STANDARD : variant).id);
    }

    public void markPoiCrate() {
        this.persistentPoi = true;
    }

    public void trackOnMap() {
        this.mapTracked = true;
    }

    public void launch(int index, double vx, double vy, double vz) {
        this.boxIndex = index;
        this.setDeltaMovement(vx, vy, vz);
        this.setNoGravity(true);
    }

    public int boxIndex() { return boxIndex; }
    public boolean picked() { return picked; }

    public void pick() {
        picked = true;
        discard();
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide()) return;
        if (picked || (!persistentPoi && ++age > LIFETIME_TICKS)) {
            discard();
            return;
        }
        if (mapTracked && !persistentPoi && level() instanceof net.minecraft.server.level.ServerLevel sl) {
            int bx = getBlockX(), bz = getBlockZ();
            if (bx != lastMarkerX || bz != lastMarkerZ) {
                lastMarkerX = bx;
                lastMarkerZ = bz;
                com.myhd2.hd2mission.server.EquipmentPodPayload.trackMarker(
                        sl, getUUID(), bx, bz, "补给盒", com.myhd2.hd2mission.field.TacticalMap.RESUPPLY_ICON);
            }
        }
        Vec3 motion = getDeltaMovement();
        if (motion.lengthSqr() < 1e-6 && onGround()) return;
        Vec3 step = motion.add(0.0D, -0.04D, 0.0D).scale(0.98D);
        setDeltaMovement(step);
        move(MoverType.SELF, step);
        if (onGround()) {
            Vec3 after = getDeltaMovement();
            setDeltaMovement(after.x * 0.55D, 0.0D, after.z * 0.55D);
            if (getDeltaMovement().lengthSqr() < 0.002D) setDeltaMovement(Vec3.ZERO);
        } else if (horizontalCollision) {
            Vec3 after = getDeltaMovement();
            setDeltaMovement(-after.x * 0.3D, after.y, -after.z * 0.3D);
        }
    }

    @Override public void remove(RemovalReason reason) {
        if (!level().isClientSide() && level() instanceof net.minecraft.server.level.ServerLevel sl) {
            if (mapTracked) {
                com.myhd2.hd2mission.server.EquipmentPodPayload.removeMarker(sl.dimension(), getUUID());
            }
            com.myhd2.hd2mission.server.EnemyMarkServer.removeMark(sl, getUUID());
        }
        super.remove(reason);
    }

    @Override public boolean isPickable() { return !picked; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean shouldRenderAtSqrDistance(double distanceSqr) { return distanceSqr < 256.0D * 256.0D; }

    @Override public void registerControllers(software.bernie.geckolib.animation.AnimatableManager.ControllerRegistrar controllers) {}
    @Override public software.bernie.geckolib.animatable.instance.AnimatableInstanceCache getAnimatableInstanceCache() {
        return geoCache;
    }
}
