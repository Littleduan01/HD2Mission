package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.input.ClientInputRouter;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class EvacPanelKeyboardMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void hd2mission$panelKeys(long window, int key, int scan, int action, int modifiers, CallbackInfo info) {
        if (window == Minecraft.getInstance().getWindow().getWindow()
                && ClientInputRouter.onKey(key, scan, action)) {
            info.cancel();
        }
    }
}
