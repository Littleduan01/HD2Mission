package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.entity.HellpodEntity;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;

/** Phase3 R1 Blockbench model. All asset files are project-original. */
public final class HellpodGeoModel extends GeoModel<HellpodEntity> {
    /** 倾角符号：实机若发现倾斜方向反了，改 -1.0F。 */
    private static final float TILT_SIGN = 1.0F;
    @Override public ResourceLocation getModelResource(HellpodEntity entity) {
        return ResourceLocation.fromNamespaceAndPath("hd2mission", "geo/hellpod.geo.json");
    }
    @Override public ResourceLocation getTextureResource(HellpodEntity entity) {
        return HellpodLidModel.TEXTURE;
    }
    @Override public ResourceLocation getAnimationResource(HellpodEntity entity) {
        return ResourceLocation.fromNamespaceAndPath("hd2mission", "animations/hellpod.animation.json");
    }
    @Override public void setCustomAnimations(HellpodEntity animatable, long instanceId,
            software.bernie.geckolib.animation.AnimationState<HellpodEntity> animationState) {
        super.setCustomAnimations(animatable, instanceId, animationState);
        // 2026-11-28 实机反馈：模型自带的 retro_steer_* 幅度太小，观感是"直接平移"。
        // 在 root 骨骼上叠加 18° 级别的实体倾斜，方向跟随水平速度（小角度分解 rotX/rotZ）。
        applyTilt(getAnimationProcessor().getBone("root"), animatable, animationState.getPartialTick());
    }

    static void applyTilt(software.bernie.geckolib.cache.object.GeoBone bone, HellpodEntity animatable,
                          float partialTick) {
        if (bone == null) return;
        float tiltDeg = animatable.visualTiltDeg(partialTick);
        if (Math.abs(tiltDeg) < 0.05F) {
            bone.setRotX(0.0F);
            bone.setRotZ(0.0F);
            return;
        }
        double phi = Math.toRadians(TILT_SIGN * tiltDeg);
        double theta = Math.toRadians(animatable.visualTiltYaw());
        // 绕水平轴 (cosθ, 0, sinθ) 俯仰 φ ≈ rotX(φ·cosθ) + rotZ(φ·sinθ)（小角合成）。
        bone.setRotX((float) (phi * Math.cos(theta)));
        bone.setRotZ((float) (phi * Math.sin(theta)));
    }
}
