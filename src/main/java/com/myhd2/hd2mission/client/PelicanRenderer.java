package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.entity.PelicanEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.util.Mth;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class PelicanRenderer extends GeoEntityRenderer<PelicanEntity> {
    public PelicanRenderer(EntityRendererProvider.Context context) {
        super(context, new PelicanGeoModel());
        shadowRadius = 0.0F;
    }

    @Override
    protected void applyRotations(PelicanEntity entity, PoseStack pose, float age, float bodyYaw,
            float partialTick, float scale) {
        // GeckoLib's baked frame mirrors geo X, retains Y/Z, and already has the nose along -Z.
        // Match the entity's seat/boarding frame without GeckoLib's default half-turn.
        float yaw = Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
        pose.mulPose(Axis.YP.rotationDegrees(-yaw));
        // GeckoLib 4.9.2 adds +0.01 after applying rotations. Keep model y=0 at entity feet.
        pose.translate(0.0F, -0.01F, 0.0F);
    }
}
