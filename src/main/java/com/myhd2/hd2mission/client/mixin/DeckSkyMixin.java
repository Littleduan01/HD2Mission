package com.myhd2.hd2mission.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.starmap.OrbitClient;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppress vanilla Overworld clouds outside the private Super Destroyer deck windows. */
@Mixin(LevelRenderer.class)
abstract class DeckSkyMixin {
    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void hd2mission$hideDeckClouds(PoseStack pose, Matrix4f frustum, Matrix4f projection,
                                           float partial, double x, double y, double z, CallbackInfo ci) {
        if (OrbitClient.inDeckWorld()) ci.cancel();
    }
}
