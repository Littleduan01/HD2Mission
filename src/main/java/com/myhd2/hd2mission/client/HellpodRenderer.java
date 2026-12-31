package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.entity.HellpodEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer;

/** Actual Phase3 R1 geo/texture/animation renderer, replacing the old 15-cube placeholder. */
public final class HellpodRenderer extends GeoEntityRenderer<HellpodEntity> {
    @Override
    public void render(HellpodEntity entity, float entityYaw, float partialTick,
            com.mojang.blaze3d.vertex.PoseStack poseStack,
            net.minecraft.client.renderer.MultiBufferSource bufferSource, int packedLight) {
        // 2026-11-28 实机反馈：舱体插地后，GeckoLib 采样实体所在竖井位置的光照（≈0）→ 整舱变黑。
        // 舱体自带喷焰与 glowmask 自发光语义，渲染强制 fullbright。
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource,
                net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
    }

    @Override
    public void renderRecursively(com.mojang.blaze3d.vertex.PoseStack poseStack, HellpodEntity entity,
            software.bernie.geckolib.cache.object.GeoBone bone,
            net.minecraft.client.renderer.RenderType renderType,
            net.minecraft.client.renderer.MultiBufferSource bufferSource,
            com.mojang.blaze3d.vertex.VertexConsumer buffer, boolean reRender,
            float partialTick, int packedLight, int packedOverlay, int colour) {
        if ("top_hatch_disc".equals(bone.getName()) && (entity.podState() ==
                com.myhd2.hd2mission.core.PodState.OPENING || entity.podState() ==
                com.myhd2.hd2mission.core.PodState.DEPLOYED)) return;
        super.renderRecursively(poseStack,entity,bone,renderType,bufferSource,buffer,
                reRender,partialTick,packedLight,packedOverlay,colour);
    }

    public HellpodRenderer(EntityRendererProvider.Context context) {
        super(context, new HellpodGeoModel());
        this.shadowRadius = 0.0F;
        addRenderLayer(new AutoGlowingGeoLayer<>(this));
    }
}
