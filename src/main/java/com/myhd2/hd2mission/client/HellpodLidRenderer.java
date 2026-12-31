package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.entity.HellpodLidEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public final class HellpodLidRenderer extends GeoEntityRenderer<HellpodLidEntity> {
    public HellpodLidRenderer(EntityRendererProvider.Context context) {
        super(context, new HellpodLidModel());
        shadowRadius = 0.25F;
    }
}
