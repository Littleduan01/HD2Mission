package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.EscortVehicle;
import com.myhd2.hd2mission.escort.EscortRoute;
import com.myhd2.hd2mission.server.EscortTask;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer;

/** No client movement inference. All moving parts are sampled from the tracked vehicle. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class EscortRenderer extends GeoEntityRenderer<EscortVehicle> {
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerEntityRenderer(EscortTask.TYPE.get(),EscortRenderer::new);
    }

    private EscortRenderer(EntityRendererProvider.Context context) {
        super(context,new Model());
        shadowRadius=1.5f;
        addRenderLayer(new AutoGlowingGeoLayer<>(this));
    }

    @Override protected void applyRotations(EscortVehicle v,PoseStack pose,float age,float bodyYaw,float partial,float scale) {
        float yaw=Mth.rotLerp(partial,v.yRotO,v.getYRot());
        float pitch=Mth.lerp(partial,v.xRotO,v.getXRot());
        pose.mulPose(Axis.YP.rotationDegrees(-yaw));
        pose.translate(0,EscortRoute.TIRE,0);
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.translate(0,-EscortRoute.TIRE-.01,0);
    }

    private static final class Model extends GeoModel<EscortVehicle> {
        private static final ResourceLocation GEOMETRY=asset("geo/escort_relay.geo.json");
        private static final ResourceLocation SKIN=asset("textures/entity/escort_relay.png");
        private static final ResourceLocation ANIM=asset("animations/escort_relay.animation.json");
        private static ResourceLocation asset(String s) {
            return ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,s);
        }

        @Override public ResourceLocation getModelResource(EscortVehicle v) { return GEOMETRY; }
        @Override public ResourceLocation getTextureResource(EscortVehicle v) { return SKIN; }
        @Override public ResourceLocation getAnimationResource(EscortVehicle v) { return ANIM; }

        @Override public void setCustomAnimations(EscortVehicle v,long id,AnimationState<EscortVehicle> state) {
            super.setCustomAnimations(v,id,state);
            float dt=state.getPartialTick();
            EscortRig.apply(getAnimationProcessor()::getBone,v.travel(dt),v.steering(dt),Mth.lerp(dt,v.xRotO,v.getXRot()),
                    v.suspension(true,dt),v.suspension(false,dt),v.stands(dt),
                    v.braking(),v.signal(true),v.signal(false),v.critical());
        }
    }
}
