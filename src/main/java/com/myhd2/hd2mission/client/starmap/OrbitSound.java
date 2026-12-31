package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.audio.HD2AudioManager;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.starmap.OrbitNav;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/**
 * Client-side audio coordinator for interplanetary FTL warp cutscenes and
 * same-planet Super Destroyer orbital cruise maneuvers.
 * All instances are explicitly tracked and stopped on arrival, warp cut, dimension exit, or logout.
 */
final class OrbitSound {
    private static SimpleSoundInstance warpDepart;
    private static SimpleSoundInstance warpArrive;
    private static SimpleSoundInstance cruiseEngage;
    private static SimpleSoundInstance cruiseArrive;
    private static CruiseLoopSound cruiseLoop;

    private OrbitSound() {}

    private static SoundEvent event(String key) {
        return SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, key));
    }

    private static SimpleSoundInstance playUi(String key, float pitch, float volume) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) return null;
        return HD2AudioManager.playCue(event(key), SoundSource.AMBIENT, volume, pitch, true);
    }

    private static void stopOne(SoundInstance sound) {
        if (sound == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().stop(sound);
        }
    }

    static void playWarpDepart() {
        stopCruise();
        stopWarp();
        warpDepart = playUi("orbit_warp_depart", 1.0f, 0.90f);
    }

    static void playWarpArrive() {
        stopOne(warpDepart);
        warpDepart = null;
        stopOne(warpArrive);
        warpArrive = playUi("orbit_warp_arrive", 1.0f, 0.92f);
    }

    static void stopWarp() {
        stopOne(warpDepart);
        stopOne(warpArrive);
        warpDepart = null;
        warpArrive = null;
    }

    static void startCruise() {
        stopCruise();
        cruiseEngage = playUi("orbit_cruise_engage", 1.0f, 0.80f);
        ensureCruiseLoop();
    }

    static void ensureCruiseLoop() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) return;
        if (cruiseLoop != null && !cruiseLoop.isStopped()) return;
        cruiseLoop = new CruiseLoopSound();
        mc.getSoundManager().play(cruiseLoop);
    }

    static void playCruiseArrive(boolean nearby) {
        stopCruise();
        cruiseArrive = playUi("orbit_cruise_arrive", nearby ? 1.06f : 1.0f, nearby ? 0.68f : 0.82f);
    }

    static void stopCruise() {
        stopOne(cruiseEngage);
        stopOne(cruiseArrive);
        if (cruiseLoop != null) {
            cruiseLoop.halt();
            stopOne(cruiseLoop);
        }
        cruiseEngage = null;
        cruiseArrive = null;
        cruiseLoop = null;
    }

    static void stopAll() {
        stopWarp();
        stopCruise();
    }

    /** Seamless dynamic thruster bed driven live by the Super Destroyer's orbital cruise speed. */
    private static final class CruiseLoopSound extends AbstractTickableSoundInstance {
        private boolean halted;

        CruiseLoopSound() {
            super(event("orbit_cruise_loop"), SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
            this.attenuation = Attenuation.NONE;
            this.relative = true;
            this.looping = true;
            this.volume = 0.08f;
            this.pitch = 0.90f;
        }

        void halt() {
            this.halted = true;
            stop();
        }

        @Override
        public void tick() {
            if (halted || this != cruiseLoop || !OrbitClient.inDeckWorld()
                    || !OrbitClient.isCruising() || WarpCinema.active() || LaunchClient.departing()) {
                stop();
                if (this == cruiseLoop) cruiseLoop = null;
                return;
            }
            OrbitNav.CruiseSample sample = OrbitClient.currentCruiseSample();
            float speed = (float) Math.clamp(sample.speedNorm(), 0.0, 1.0);
            double progress = sample.arcProgress();
            // Gentle taper near orbital brake so arrival cutoff thump lands cleanly.
            float endFade = progress > 0.86 ? (float) Math.clamp((1.0 - progress) / 0.14, 0.22, 1.0) : 1.0f;
            float targetVol = (0.30f + 0.44f * speed) * endFade;
            float targetPitch = 0.88f + 0.22f * speed;
            this.volume += Math.clamp(targetVol - this.volume, -0.06f, 0.05f);
            this.pitch += Math.clamp(targetPitch - this.pitch, -0.03f, 0.03f);
        }
    }
}
