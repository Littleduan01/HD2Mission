package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.pose.ClientPoseArbiter;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Single merged PlayerModel.setupAnim TAIL mixin replacing BoardPoseMixin,
 * EvacPanelPlayerModelMixin and WristPoseMixin. Ordered pose chain lives in ClientPoseArbiter.
 */
@Mixin(PlayerModel.class)
abstract class PlayerPoseArbiterMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void hd2mission$poseArbiter(LivingEntity actor, float swing, float amount, float age,
                                       float yaw, float pitch, CallbackInfo ci) {
        ClientPoseArbiter.applyModelPose(actor, (PlayerModel<?>) (Object) this, age);
    }
}
