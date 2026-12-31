package com.myhd2.hd2mission.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The physical player can be behind the camera. The passenger is drawn at the
 * animated position AFTER_ENTITIES without a second body or a shadow at the rail. */
@Mixin(EntityRenderDispatcher.class)
abstract class BoardPlayerMixin {
    @Inject(method = "render(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"), cancellable = true)
    private void hd2mission$physicalPlayer(Entity entity, double x, double y, double z, float yaw, float partial,
                                            PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo ci) {
        if (com.myhd2.hd2mission.client.pose.ClientPoseArbiter.suppressPlayerRender(entity)) ci.cancel();
    }
}
