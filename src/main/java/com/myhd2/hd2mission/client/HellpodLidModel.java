package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.entity.HellpodLidEntity;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;

public final class HellpodLidModel extends GeoModel<HellpodLidEntity> {
    public static final ResourceLocation GEOMETRY =
            ResourceLocation.fromNamespaceAndPath("hd2mission", "geo/hellpod_lid.geo.json");
    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/entity/hellpod_phase3_r1.png");

    @Override public ResourceLocation getModelResource(HellpodLidEntity e) {
        return GEOMETRY;
    }
    @Override public ResourceLocation getTextureResource(HellpodLidEntity e) {
        return TEXTURE;
    }
    @Override public ResourceLocation getAnimationResource(HellpodLidEntity e) {
        return ResourceLocation.fromNamespaceAndPath("hd2mission", "animations/hellpod.animation.json");
    }
}
