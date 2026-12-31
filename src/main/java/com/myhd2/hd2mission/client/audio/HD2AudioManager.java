package com.myhd2.hd2mission.client.audio;

import com.myhd2.hd2mission.client.MissionScore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/**
 * Unified client cue entry point. Cues never sit on MASTER:
 * they use a non-positional SoundInstance on the requested source with optional music ducking.
 */
public final class HD2AudioManager {
    private HD2AudioManager() {}

    /** Builds a non-positional (relative, Attenuation.NONE) instance off MASTER, without playing it. */
    public static SimpleSoundInstance createNonPositionalSource(SoundEvent event, SoundSource source,
                                                                 float volume, float pitch) {
        SoundSource channel = source == null || source == SoundSource.MASTER ? SoundSource.AMBIENT : source;
        return new SimpleSoundInstance(
                event.getLocation(), channel, volume, pitch, SoundInstance.createUnseededRandom(),
                false, 0, SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true);
    }

    /** Plays a non-positional cue and optionally ducks background music for 18 ticks. */
    public static SimpleSoundInstance playCue(SoundEvent event, SoundSource source,
                                              float volume, float pitch, boolean duck) {
        SimpleSoundInstance sound = createNonPositionalSource(event, source, volume, pitch);
        if (duck) MissionScore.duck(18);
        Minecraft.getInstance().getSoundManager().play(sound);
        return sound;
    }
}
