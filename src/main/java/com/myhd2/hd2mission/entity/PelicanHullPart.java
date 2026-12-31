package com.myhd2.hd2mission.entity;

import com.myhd2.hd2mission.registry.HD2MissionEntities;
import com.myhd2.hd2weapons.combat.ProjectileCoverHandler;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.UUID;

/** Transient solid panels on a landed Pelican. The cabin and tail opening remain walkable. */
public final class PelicanHullPart extends Entity {
    private static final List<AABB> PANELS = List.of(
            new AABB(-2.65, .9, -5.6, -2.03, 4.03, 2.3),
            new AABB(2.03, .9, -5.6, 2.65, 4.03, 2.3),
            new AABB(-2.65, 3.45, -5.6, 2.65, 4.70, 2.8),
            new AABB(-2.65, .45, -5.6, 2.65, 1.0, 1.65),
            new AABB(-2.55, 1.1, -8.8, 2.55, 3.95, -5.6),
            new AABB(-7.55, 3.60, -2.8, -2.65, 4.33, .25),
            new AABB(2.65, 3.60, -2.8, 7.55, 4.33, .25),
            // Low steps let feet climb the visible ramp up to the cargo-floor seam.
            new AABB(-1.44, .01, 3.90, 1.44, .17, 4.515),
            new AABB(-1.44, .01, 3.26, 1.44, .34, 3.90),
            new AABB(-1.44, .01, 2.62, 1.44, .53, 3.26),
            new AABB(-1.44, .01, 2.04, 1.44, .69, 2.62),
            new AABB(-1.44, .01, 1.52, 1.44, .815625, 2.04)
    );
    private static final EntityDataAccessor<Integer> PANEL = SynchedEntityData.defineId(
            PelicanHullPart.class, EntityDataSerializers.INT);
    private UUID owner;

    public PelicanHullPart(EntityType<? extends PelicanHullPart> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    public static int count() { return PANELS.size(); }

    public static PelicanHullPart create(ServerLevel level, PelicanEntity owner, int panel) {
        var part = new PelicanHullPart(HD2MissionEntities.PELICAN_HULL.get(), level);
        part.owner = owner.getUUID();
        part.addTag(ProjectileCoverHandler.COVER_TAG);
        part.entityData.set(PANEL, panel);
        part.setPos(owner.getX(), owner.getY(), owner.getZ());
        part.applyPanelBounds();
        return part;
    }

    private void applyPanelBounds() {
        int panel = entityData.get(PANEL);
        if (panel >= 0 && panel < PANELS.size()) setBoundingBox(PANELS.get(panel).move(position()));
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(PANEL, -1);
    }

    @Override public void tick() {
        super.tick();
        if (level() instanceof ServerLevel level && (owner == null || !(level.getEntity(owner) instanceof PelicanEntity ship)
                || !ship.isAlive() || ship.phase() != 1)) {
            discard();
        } else {
            applyPanelBounds();
        }
    }

    @Override public boolean canBeCollidedWith() { return isAlive(); }
    @Override public boolean isPickable() { return isAlive(); }
    @Override public boolean canBeHitByProjectile() { return isAlive(); }

    @Override public boolean hurt(DamageSource damageSource, float amount) {
        return isAlive();
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) { discard(); }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
}
