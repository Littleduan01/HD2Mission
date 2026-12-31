package com.myhd2.hd2mission.mixin;

import com.myhd2.hd2mission.field.DivePose;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class DivePoseMixin implements DivePose {
    @Unique private boolean hd2mission$prone;
    @Override public void hd2mission$low(boolean active) {
        hd2mission$prone = active;
        if (active) ((Player)(Object)this).setPose(Pose.SWIMMING);
    }

    // TaCZ clears forcedPose every tick while airborne. Keep its crawl state independent.
    @Inject(method="updatePlayerPose", at=@At("HEAD"), cancellable=true)
    private void hd2mission$keepLow(CallbackInfo ci) {
        Player p = (Player)(Object)this;
        if (hd2mission$prone && p.isAlive() && !p.isPassenger() && !p.isSpectator() && !p.isInWaterOrBubble()) {
            p.setPose(Pose.SWIMMING);
            ci.cancel();
        }
    }
}
