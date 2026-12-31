package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.PelicanEntity;
import com.myhd2.hd2mission.core.PelicanFlight;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.model.GeoModel;

public final class PelicanGeoModel extends GeoModel<PelicanEntity> {
    private static final ResourceLocation MODEL = asset("geo/pelican.geo.json");
    private static final ResourceLocation TEXTURE = asset("textures/entity/pelican.png");
    private static final ResourceLocation ANIMATION = asset("animations/pelican.animation.json");

    @Override
    public ResourceLocation getModelResource(PelicanEntity entity) {
        return MODEL;
    }

    @Override
    public ResourceLocation getTextureResource(PelicanEntity entity) {
        return TEXTURE;
    }

    @Override
    public ResourceLocation getAnimationResource(PelicanEntity entity) {
        return ANIMATION;
    }

    @Override
    public void setCustomAnimations(PelicanEntity entity, long instanceId,
            AnimationState<PelicanEntity> animationState) {
        super.setCustomAnimations(entity, instanceId, animationState);
        float partialTick = animationState.getPartialTick();
        var airframe = getAnimationProcessor().getBone("airframe");
        if (airframe != null) {
            airframe.setRotX((float) Math.toRadians(entity.visualFlightPitch(partialTick)));
            airframe.setRotZ((float) Math.toRadians(entity.visualFlightRoll(partialTick)));
        }
        boolean hover = entity.phase() == PelicanFlight.VISUAL_HOVER;
        steerLift("l", entity, hover, partialTick);
        steerLift("r", entity, hover, partialTick);
        var yaw = getAnimationProcessor().getBone("chin_turret_yaw");
        var pitch = getAnimationProcessor().getBone("chin_turret_pitch");
        if (yaw != null) yaw.setRotY((float) Math.toRadians(entity.gunYaw()));
        if (pitch != null) pitch.setRotX((float) Math.toRadians(entity.gunPitch()));
    }

    private void steerLift(String side, PelicanEntity entity, boolean hover, float partialTick) {
        var pitch = getAnimationProcessor().getBone("lift_pitch_" + side);
        var nacelle = getAnimationProcessor().getBone("lift_nacelle_" + side);
        if (hover && pitch != null) pitch.setRotX((float) Math.toRadians(entity.visualEnginePitch(partialTick)));
        if (nacelle != null) nacelle.setRotZ(hover ? (float) Math.toRadians(entity.visualEngineRoll(partialTick)) : 0F);
    }

    private static ResourceLocation asset(String path) {
        return ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, path);
    }
}
