package com.myhd2.hd2mission.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.EvacPanelClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ItemInHandRenderer.class, priority = 1100)
abstract class EvacPanelFirstPersonMixin {
    @Shadow
    private void renderPlayerArm(PoseStack pose, MultiBufferSource buffers, int light, float equipProgress,
                                 float swingProgress, HumanoidArm arm) {
        throw new AssertionError();
    }

    @Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void hd2mission$reachingHand(float partialTick, PoseStack pose, MultiBufferSource.BufferSource buffers,
                                        LocalPlayer player, int light, CallbackInfo info) {
        if (com.myhd2.hd2mission.client.pose.ClientPoseArbiter.handOwner(player, partialTick)
                != com.myhd2.hd2mission.client.pose.ClientPoseArbiter.HandOwner.EVAC_REACH) return;
        Vec3 offset = EvacPanelClient.handOffset(player, partialTick);

        HumanoidArm arm = player.getMainArm();
        double side = arm == HumanoidArm.RIGHT ? -1 : 1;
        pose.pushPose();
        pose.translate(side * 0.36 + offset.x, 0.40 + offset.y, offset.z);
        renderPlayerArm(pose, buffers, light, 0, 0, arm);
        pose.popPose();
        buffers.endBatch();
        info.cancel();
    }
}
