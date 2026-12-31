package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.medic.CrouchClient;
import com.tacz.guns.client.input.CrawlKey;
import net.neoforged.neoforge.client.event.InputEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents TaCZ's default {@code C} crawl key from forcing prone when it collides
 * with MyHD2's {@code C} crouch-toggle keybinding. Rebinding either key cleanly
 * restores independent control.
 */
@Mixin(value = CrawlKey.class, remap = false)
abstract class CrawlKeyConflictMixin {
    @Inject(method = "onCrawlPress", at = @At("HEAD"), cancellable = true, remap = false)
    private static void hd2mission$yieldToCrouchKey(InputEvent.Key event, CallbackInfo ci) {
        if (CrawlKey.CRAWL_KEY.getKey().equals(CrouchClient.KEY.getKey())) {
            ci.cancel();
        }
    }
}
