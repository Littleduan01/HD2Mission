package com.myhd2.hd2mission.client.mixin;

import com.google.common.collect.Multimap;
import com.mojang.blaze3d.audio.Channel;
import com.myhd2.hd2mission.client.MissionScore;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Prevents vanilla's level-switch {@code SoundManager.stop() -> SoundEngine.stopAll()}
 * (invoked by {@code Minecraft.clearClientLevel} and {@code Minecraft.setLevel} during
 * Velocity server reconfiguration/login) from killing active cross-server score tracks
 * (orbital drop 05 and Pelican extraction 08).
 * <p>
 * Full audio shutdowns ({@link SoundEngine#destroy()}, resource reloads, device switches,
 * and returns to TitleScreen/DisconnectedScreen) still execute the unmodified vanilla path.
 */
@Mixin(SoundEngine.class)
abstract class PersistentScoreSoundMixin {
    @Shadow private boolean loaded;
    @Shadow @Final private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;
    @Shadow @Final private Multimap<SoundSource, SoundInstance> instanceBySource;
    @Shadow @Final private List<TickableSoundInstance> tickingSounds;
    @Shadow @Final private Map<SoundInstance, Integer> queuedSounds;
    @Shadow @Final private Map<SoundInstance, Integer> soundDeleteTime;
    @Shadow @Final private List<TickableSoundInstance> queuedTickableSounds;

    @Unique private boolean hd2mission$destroying;

    @Inject(method = "destroy()V", at = @At("HEAD"))
    private void hd2mission$beginDestroy(CallbackInfo ci) {
        this.hd2mission$destroying = true;
    }

    @Inject(method = "destroy()V", at = @At("RETURN"))
    private void hd2mission$endDestroy(CallbackInfo ci) {
        this.hd2mission$destroying = false;
    }

    @Inject(method = "stopAll()V", at = @At("HEAD"), cancellable = true)
    private void hd2mission$preserveTransferMusic(CallbackInfo ci) {
        if (!this.loaded || this.hd2mission$destroying || !MissionScore.hasSurvivingSound()) {
            return;
        }
        Iterator<Map.Entry<SoundInstance, ChannelAccess.ChannelHandle>> it =
                this.instanceToChannel.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<SoundInstance, ChannelAccess.ChannelHandle> entry = it.next();
            if (!MissionScore.isProtectedSound(entry.getKey())) {
                entry.getValue().execute(Channel::stop);
                it.remove();
            }
        }
        this.queuedSounds.keySet().removeIf(sound -> !MissionScore.isProtectedSound(sound));
        this.tickingSounds.removeIf(sound -> !MissionScore.isProtectedSound(sound));
        this.queuedTickableSounds.removeIf(sound -> !MissionScore.isProtectedSound(sound));
        this.soundDeleteTime.keySet().removeIf(sound -> !MissionScore.isProtectedSound(sound));
        this.instanceBySource.entries().removeIf(entry -> !MissionScore.isProtectedSound(entry.getValue()));
        ci.cancel();
    }
}
