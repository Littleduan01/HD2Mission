package com.myhd2.hd2mission.entity;

import com.tacz.guns.api.item.IGun;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Physical dropped support weapon entity that arcs under gravity, bounces off walls,
 * settles lying flat on the ground, and is picked up with E (preserving ammo & fire mode).
 */
public final class DroppedWeaponEntity extends Entity {
    private static final int LIFETIME_TICKS = 20 * 60 * 10;
    private static final int SPENT_LIFETIME_TICKS = 20 * 45;

    private static final EntityDataAccessor<String> GUN_ID = SynchedEntityData.defineId(
            DroppedWeaponEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Float> REST_YAW = SynchedEntityData.defineId(
            DroppedWeaponEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> PICKED = SynchedEntityData.defineId(
            DroppedWeaponEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> SPENT = SynchedEntityData.defineId(
            DroppedWeaponEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> PACK_BOXES = SynchedEntityData.defineId(
            DroppedWeaponEntity.class, EntityDataSerializers.INT);

    private ItemStack storedStack = ItemStack.EMPTY;
    private int age;
    private int lastMarkerX = Integer.MIN_VALUE;
    private int lastMarkerZ = Integer.MIN_VALUE;

    @SuppressWarnings("this-escape")
    public DroppedWeaponEntity(EntityType<? extends DroppedWeaponEntity> type, Level level) {
        super(type, level);
        this.noPhysics = false;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(GUN_ID, "");
        builder.define(REST_YAW, 0.0F);
        builder.define(PICKED, false);
        builder.define(SPENT, false);
        builder.define(PACK_BOXES, -1);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {}

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {}

    public void init(ItemStack stack, float yaw, Vec3 velocity) {
        init(stack, yaw, velocity, false);
    }

    public void init(ItemStack stack, float yaw, Vec3 velocity, boolean spent) {
        this.storedStack = stack.copy();
        if (stack.getItem() instanceof IGun iGun) {
            ResourceLocation id = iGun.getGunId(stack);
            entityData.set(GUN_ID, id == null ? "" : id.toString());
        }
        entityData.set(REST_YAW, yaw);
        entityData.set(SPENT, spent);
        entityData.set(PACK_BOXES, -1);
        this.setDeltaMovement(velocity);
    }

    public void initSupplyPack(int boxes, float yaw, Vec3 velocity) {
        this.storedStack = ItemStack.EMPTY;
        entityData.set(GUN_ID, com.myhd2.hd2mission.server.SupplyPackServer.CARGO);
        entityData.set(REST_YAW, yaw);
        entityData.set(SPENT, false);
        entityData.set(PACK_BOXES, Math.clamp(boxes, 0, com.myhd2.hd2mission.core.SupplyPack.CAPACITY));
        this.setDeltaMovement(velocity);
    }

    public String gunId() { return entityData.get(GUN_ID); }
    public float restYaw() { return entityData.get(REST_YAW); }
    public boolean picked() { return entityData.get(PICKED); }
    public boolean spent() { return entityData.get(SPENT); }
    public int packBoxes() { return entityData.get(PACK_BOXES); }
    public boolean isSupplyPack() {
        return packBoxes() >= 0 && com.myhd2.hd2mission.server.SupplyPackServer.CARGO.equals(gunId());
    }
    public ItemStack storedStack() { return storedStack; }

    public int takeSupplyPack() {
        if (picked() || !isSupplyPack()) return -1;
        int boxes = packBoxes();
        entityData.set(PICKED, true);
        discard();
        return boxes;
    }

    public ItemStack takeStack() {
        if (picked() || spent()) return ItemStack.EMPTY;
        entityData.set(PICKED, true);
        ItemStack out = storedStack.copy();
        storedStack = ItemStack.EMPTY;
        discard();
        return out;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide()) {
            // Mirror server physics on the client for smooth toss/landing motion (avoids 1-tick teleport stutter).
            Vec3 motion = getDeltaMovement();
            if (motion.lengthSqr() >= 1.0E-6D || !onGround()) {
                Vec3 step = motion.add(0.0D, -0.055D, 0.0D).scale(0.98D);
                setDeltaMovement(step);
                move(MoverType.SELF, step);
                if (onGround()) {
                    Vec3 after = getDeltaMovement();
                    setDeltaMovement(after.x * 0.50D, 0.0D, after.z * 0.50D);
                    if (getDeltaMovement().lengthSqr() < 0.0015D) {
                        setDeltaMovement(Vec3.ZERO);
                    }
                }
            }
            return;
        }
        int maxAge = spent() ? SPENT_LIFETIME_TICKS : LIFETIME_TICKS;
        if (picked() || (!spent() && !isSupplyPack() && storedStack.isEmpty()) || ++age > maxAge) {
            discard();
            return;
        }
        if (!spent() && level() instanceof net.minecraft.server.level.ServerLevel sl) {
            int bx = getBlockX(), bz = getBlockZ();
            if (bx != lastMarkerX || bz != lastMarkerZ) {
                lastMarkerX = bx;
                lastMarkerZ = bz;
                com.myhd2.hd2mission.server.EquipmentPodPayload.trackMarker(
                        sl, getUUID(), bx, bz,
                        com.myhd2.hd2mission.server.EquipmentPodPayload.displayLabel(gunId()),
                        gunId());
            }
        }
        Vec3 motion = getDeltaMovement();
        if (motion.lengthSqr() < 1.0E-6D && onGround()) return;
        Vec3 step = motion.add(0.0D, -0.055D, 0.0D).scale(0.98D);
        setDeltaMovement(step);
        move(MoverType.SELF, step);
        if (onGround()) {
            Vec3 after = getDeltaMovement();
            setDeltaMovement(after.x * 0.50D, 0.0D, after.z * 0.50D);
            if (getDeltaMovement().lengthSqr() < 0.0015D) {
                setDeltaMovement(Vec3.ZERO);
            }
        } else if (horizontalCollision) {
            Vec3 after = getDeltaMovement();
            setDeltaMovement(-after.x * 0.30D, after.y, -after.z * 0.30D);
        }
    }

    @Override
    public void remove(RemovalReason reason) {
        if (!level().isClientSide() && level() instanceof net.minecraft.server.level.ServerLevel sl) {
            com.myhd2.hd2mission.server.EquipmentPodPayload.removeMarker(sl.dimension(), getUUID());
            com.myhd2.hd2mission.server.EnemyMarkServer.removeMark(sl, getUUID());
        }
        super.remove(reason);
    }

    @Override public boolean isPickable() { return !picked() && !spent(); }
    @Override public boolean isPushable() { return false; }
    @Override public boolean shouldRenderAtSqrDistance(double distanceSqr) { return distanceSqr < 192.0D * 192.0D; }
}
