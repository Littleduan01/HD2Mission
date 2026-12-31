package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.launch.LaunchClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.joml.Matrix4f;
import com.myhd2.hd2mission.client.launch.BoardingScene;

/** The final GUI pass also runs while Velocity replaces the level and the HUD is absent. */
@Mixin(GameRenderer.class)
abstract class LaunchFrameMixin {
    @Inject(method="getProjectionMatrix(D)Lorg/joml/Matrix4f;",at=@At("RETURN"))
    private void hd2mission$deckLens(double fov, CallbackInfoReturnable<Matrix4f> response) {
        float shift=BoardingScene.projectionShift();
        if (shift!=0) {
            var projection=response.getReturnValue();
            projection.m20(projection.m20()-shift);
        }
    }

    /** Skip the expensive hidden 3D world/bloom pass when fullscreen opaque LaunchCinema or WarpCinema covers the frame. */
    @ModifyVariable(method="render(Lnet/minecraft/client/DeltaTracker;Z)V", at=@At("HEAD"), argsOnly=true)
    private boolean hd2mission$skipHiddenWorld(boolean renderLevel, DeltaTracker timer) {
        if (renderLevel && LaunchClient.suppressWorldRender()) {
            LaunchClient.pumpMissionChunks(timer);
            return false;
        }
        return renderLevel
                && !com.myhd2.hd2mission.client.starmap.WarpCinema.suppressWorldRender();
    }

    @Inject(method="render(Lnet/minecraft/client/DeltaTracker;Z)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/GuiGraphics;flush()V",shift=At.Shift.AFTER))
    private void hd2mission$transferFrame(DeltaTracker timer, boolean renderLevel, CallbackInfo ci) {
        com.myhd2.hd2mission.client.starmap.WarpCinema.frame();
        LaunchClient.frame();
        com.myhd2.hd2mission.client.HomecomingClient.transferFrame();
    }
}
