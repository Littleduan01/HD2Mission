package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.client.audio.HD2AudioManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** One non-looping local cue, independent of how many frames the client renders. */
final class DeckSound {
    private static SimpleSoundInstance cue;
    static void start() {
        stop();
        var event=SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath("hd2mission","deck_release"));
        cue=HD2AudioManager.playCue(event, SoundSource.BLOCKS, .83f, 1f, true);
    }
    static void stop() {
        if (cue!=null) Minecraft.getInstance().getSoundManager().stop(cue);
        cue=null;
    }
    private DeckSound() {}
}
