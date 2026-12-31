package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.core.SupplyCrateVariant;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

/** Ejected or POI supply crate (single-crate geo with variant textures). */
public final class SupplyCrateRenderer extends GeoEntityRenderer<SupplyCrateEntity> {
    private static final ResourceLocation[] TEXTURES = {
            ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/entity/" + SupplyCrateVariant.STANDARD.textureName + ".png"),
            ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/entity/" + SupplyCrateVariant.GRENADE.textureName + ".png"),
            ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/entity/" + SupplyCrateVariant.STIM.textureName + ".png"),
            ResourceLocation.fromNamespaceAndPath("hd2mission", "textures/entity/" + SupplyCrateVariant.AMMO.textureName + ".png")
    };
    private static final class Model extends GeoModel<SupplyCrateEntity> {
        @Override public ResourceLocation getModelResource(SupplyCrateEntity entity) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission", "geo/supply_crate.geo.json");
        }
        @Override public ResourceLocation getTextureResource(SupplyCrateEntity entity) {
            return TEXTURES[entity.variant().id];
        }
        @Override public ResourceLocation getAnimationResource(SupplyCrateEntity entity) {
            return ResourceLocation.fromNamespaceAndPath("hd2mission", "animations/supply.animation.json");
        }
    }

    public SupplyCrateRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new Model());
        shadowRadius = 0.2F;
    }
}
