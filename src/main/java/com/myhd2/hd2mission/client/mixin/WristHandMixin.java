package com.myhd2.hd2mission.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myhd2.hd2mission.client.TacticalClient;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla fallback. Suited players have their own articulated arm renderer. */
@Mixin(value=ItemInHandRenderer.class, priority=1230)
abstract class WristHandMixin {
    @Shadow private void renderPlayerArm(PoseStack pose, MultiBufferSource buffers,int light,float equip,
                                         float swing,HumanoidArm arm){throw new AssertionError();}
    @Inject(method="renderHandsWithItems",at=@At("HEAD"),cancellable=true)
    private void hd2mission$mapArm(float partial,PoseStack pose,MultiBufferSource.BufferSource buffers,
                                   LocalPlayer player,int light,CallbackInfo info){
        if(com.myhd2.hd2mission.client.pose.ClientPoseArbiter.handOwner(player,partial)
                !=com.myhd2.hd2mission.client.pose.ClientPoseArbiter.HandOwner.WRIST)return;
        float t=TacticalClient.wrist(player.getUUID(),partial);
        if(ArmoryClient.self()!=null){
            com.myhd2.hd2mission.client.armory.WristActor.drawHand(pose,buffers,light,t);
            buffers.endBatch();
            info.cancel();
            return;
        }
        pose.pushPose();
        try {
            pose.translate(.27*t,.29*t,.03*t);
            pose.mulPose(Axis.ZP.rotationDegrees(-13*t));
            renderPlayerArm(pose,buffers,light,.4f*(1-t),0,HumanoidArm.LEFT);
        }finally{pose.popPose();}
        buffers.endBatch();
        info.cancel();
    }
}
