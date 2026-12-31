package com.myhd2.hd2mission.registry;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.HellpodGeometry;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.entity.PelicanHullPart;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class HD2MissionEntities {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, HD2Mission.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<HellpodEntity>> HELLPOD =
            ENTITY_TYPES.register("hellpod", () -> EntityType.Builder
                    .<HellpodEntity>of(HellpodEntity::new, MobCategory.MISC)
                    .sized(HellpodGeometry.WIDTH, HellpodGeometry.HEIGHT)
                    .noSave()
                    .fireImmune()
                    .clientTrackingRange(16)
                    .updateInterval(1)
                    .build(ResourceLocation.fromNamespaceAndPath(
                            HD2Mission.MOD_ID, "hellpod").toString()));

    public static final DeferredHolder<EntityType<?>, EntityType<com.myhd2.hd2mission.entity.HellpodLidEntity>>
            HELLPOD_LID = ENTITY_TYPES.register("hellpod_lid", () -> EntityType.Builder
            .<com.myhd2.hd2mission.entity.HellpodLidEntity>of(
                    com.myhd2.hd2mission.entity.HellpodLidEntity::new, MobCategory.MISC)
            .sized(0.82F, 0.19F).noSave().fireImmune().clientTrackingRange(12)
            .updateInterval(1)
            .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "hellpod_lid").toString()));

    public static final DeferredHolder<EntityType<?>, EntityType<com.myhd2.hd2mission.entity.PelicanEntity>>
            PELICAN = ENTITY_TYPES.register("pelican", () -> EntityType.Builder
            .<com.myhd2.hd2mission.entity.PelicanEntity>of(
                    com.myhd2.hd2mission.entity.PelicanEntity::new, MobCategory.MISC)
            .sized(1.2F, 1.0F).noSave().fireImmune().clientTrackingRange(16).updateInterval(1)
            .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "pelican").toString()));

    public static final DeferredHolder<EntityType<?>, EntityType<PelicanHullPart>> PELICAN_HULL =
            ENTITY_TYPES.register("pelican_hull", () -> EntityType.Builder
                    .<PelicanHullPart>of(PelicanHullPart::new, MobCategory.MISC)
                    .sized(0.1F, 0.1F).noSave().fireImmune().clientTrackingRange(12)
                    .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "pelican_hull").toString()));

    public static final DeferredHolder<EntityType<?>, EntityType<HellpodEntity>> SUPPLY =
            ENTITY_TYPES.register("supply", () -> EntityType.Builder
                    .<HellpodEntity>of(HellpodEntity::new, MobCategory.MISC)
                    .sized(1.5F,4.6F).noSave().fireImmune().clientTrackingRange(16).updateInterval(1)
                    .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"supply").toString()));

    /** Support weapon equipment transport pod (HELLPOD_EquipmentTransport.bbmodel). */
    public static final DeferredHolder<EntityType<?>, EntityType<HellpodEntity>> EQUIPMENT =
            ENTITY_TYPES.register("equipment", () -> EntityType.Builder
                    .<HellpodEntity>of(HellpodEntity::new, MobCategory.MISC)
                    .sized(1.5F, 4.6F).noSave().fireImmune().clientTrackingRange(16).updateInterval(1)
                    .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "equipment").toString()));

    /** Ejected supply crate (2026-12-19): pickable physics entity after the pod's carriage is blown off. */
    public static final DeferredHolder<EntityType<?>, EntityType<com.myhd2.hd2mission.entity.SupplyCrateEntity>> SUPPLY_CRATE =
            ENTITY_TYPES.register("supply_crate", () -> EntityType.Builder
                    .<com.myhd2.hd2mission.entity.SupplyCrateEntity>of(
                            com.myhd2.hd2mission.entity.SupplyCrateEntity::new, MobCategory.MISC)
                    .sized(0.4F,0.35F).noSave().fireImmune().clientTrackingRange(12).updateInterval(1)
                    .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"supply_crate").toString()));

    /** Physical dropped support weapon lying flat on the ground, pickable with E. */
    public static final DeferredHolder<EntityType<?>, EntityType<com.myhd2.hd2mission.entity.DroppedWeaponEntity>> DROPPED_WEAPON =
            ENTITY_TYPES.register("dropped_weapon", () -> EntityType.Builder
                    .<com.myhd2.hd2mission.entity.DroppedWeaponEntity>of(
                            com.myhd2.hd2mission.entity.DroppedWeaponEntity::new, MobCategory.MISC)
                    .sized(0.75F, 0.30F).noSave().fireImmune().clientTrackingRange(12).updateInterval(1)
                    .build(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "dropped_weapon").toString()));

    private HD2MissionEntities() {}

    public static void register(IEventBus modBus) {
        ENTITY_TYPES.register(modBus);
    }
}
