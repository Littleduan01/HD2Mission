package com.myhd2.hd2mission.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.armory.ArmoryClient;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep the vanilla account cape for worlds with no armory. On the network,
 * "none" also means the account cape must not show through. */
@Mixin(CapeLayer.class)
abstract class ArmoryCapeMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/client/player/AbstractClientPlayer;FFFFFF)V",
            at = @At("HEAD"), cancellable = true)
    private void hd2mission$armoryCape(PoseStack poses, MultiBufferSource buffers, int light,
                                      AbstractClientPlayer player, float swing, float speed, float partial,
                                      float age, float yaw, float pitch, CallbackInfo callback) {
        if (ArmoryClient.outfit(player.getUUID()) != null) callback.cancel();
    }
}
