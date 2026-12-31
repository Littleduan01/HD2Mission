package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.TacticalClient;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep the mouse captured, consuming its deltas without altering the view angles.
 * The surrounding vanilla method resets both accumulators and updates timing. */
@Mixin(value=MouseHandler.class,priority=1200)
abstract class WristMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

    @Inject(method="turnPlayer",at=@At("HEAD"),cancellable=true)
    private void hd2mission$mapPointer(double dt,CallbackInfo ci){
        if(com.myhd2.hd2mission.client.DropWheelClient.point(accumulatedDX,accumulatedDY)
                || TacticalClient.point(accumulatedDX,accumulatedDY))ci.cancel();
    }
    @Inject(method="onPress",at=@At("HEAD"),cancellable=true)
    private void hd2mission$mapClick(long window,int button,int action,int modifiers,CallbackInfo ci){
        if(com.myhd2.hd2mission.client.DropWheelClient.click(window,button,action)
                || TacticalClient.click(window,button,action))ci.cancel();
    }
    @Inject(method="onScroll",at=@At("HEAD"),cancellable=true)
    private void hd2mission$mapZoom(long window,double horizontal,double vertical,CallbackInfo ci){
        if(TacticalClient.scroll(window,vertical))ci.cancel();
    }
}
