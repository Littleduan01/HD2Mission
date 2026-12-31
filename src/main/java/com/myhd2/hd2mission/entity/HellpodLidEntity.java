package com.myhd2.hd2mission.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.util.GeckoLibUtil;
import software.bernie.geckolib.animation.AnimatableManager;

/** Server-authoritative solid-block collision, gravitational arc, bounce and cleanup. */
public final class HellpodLidEntity extends Entity implements GeoEntity {
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private int age;
    private int impacts;

    public HellpodLidEntity(EntityType<? extends HellpodLidEntity> type, Level level) {
        super(type, level);
        setNoGravity(true); // custom gravity below, avoid Entity base double integration
    }
    public void launch(double vx, double vy, double vz) {
        setDeltaMovement(vx, vy, vz);
        setYRot(random.nextFloat() * 360F);
    }
    @Override public void tick() {
        super.tick();
        age++;
        if (age >= 600) { discard(); return; }
        Vec3 previous = getDeltaMovement();
        if (!level().isClientSide()) {
            Vec3 motion = previous.add(0.0, -0.04, 0.0).scale(0.985);
            move(MoverType.SELF, motion);
            if (horizontalCollision) {
                motion = new Vec3(-motion.x * 0.2, motion.y * 0.65, -motion.z * 0.2);
                impacts++;
            }
            if (verticalCollision && motion.y < 0.0) {
                motion = new Vec3(motion.x * 0.72, -motion.y * 0.20, motion.z * 0.72);
                impacts++;
            }
            if (onGround() && motion.length() < 0.035 || impacts > 12) {
                motion = Vec3.ZERO;
            }
            setDeltaMovement(motion);
            if (!motion.equals(Vec3.ZERO)) {
                setYRot(getYRot() + 5);
                setXRot(getXRot() + 7);
            }
        }
    }
    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {}
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
}
