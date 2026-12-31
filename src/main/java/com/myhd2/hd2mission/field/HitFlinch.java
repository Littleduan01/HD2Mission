package com.myhd2.hd2mission.field;

/**
 * Pure calculation of hit-flinch view/muzzle kick when a Terminid or hostile hit strikes a player.
 * Applies real pitch/yaw perturbation (slightly biased downward so launcher shots fired while
 * hit can strike the ground, mirroring Helldivers 2 flinch).
 */
public final class HitFlinch {

    public record Kick(float pitchDelta, float yawDelta, float shakeStrength) {
        public static final Kick NONE = new Kick(0.0F, 0.0F, 0.0F);
    }

    private HitFlinch() {}

    /**
     * Computes camera/muzzle kick in degrees from incoming hit damage.
     *
     * @param damage    raw damage dealt (> 0)
     * @param maxHealth player max health (typically 200 in missions)
     * @param rPitch    uniform in [0, 1) controlling vertical direction bias
     * @param rYaw      uniform in [0, 1) controlling horizontal sign
     * @param rMag      uniform in [0, 1) controlling magnitude jitter
     */
    public static Kick compute(float damage, float maxHealth, double rPitch, double rYaw, double rMag) {
        if (damage <= 0.0F || Float.isNaN(damage) || maxHealth <= 0.0F) return Kick.NONE;
        float ratio = Math.clamp(damage / maxHealth, 0.0F, 1.0F);
        // Scale: light swipe (~5% HP) -> ~5.5-6.5 deg; medium hit (~20% HP) -> ~9-10 deg; heavy hit (>=40%) -> up to 14 deg
        float baseDeg = 4.8F + ratio * 22.0F;
        float mag = Math.clamp(baseDeg * (0.85F + 0.35F * (float) rMag), 4.0F, 14.0F);
        // 55% bias downward (+pitch in Minecraft rotates camera down toward the ground)
        float pitchSign = rPitch < 0.55D ? 1.0F : -1.0F;
        float pitch = pitchSign * mag;
        float yawSign = rYaw < 0.5D ? -1.0F : 1.0F;
        float yaw = yawSign * mag * (0.45F + 0.35F * (float) rMag);
        float shake = Math.clamp(0.62F + ratio * 1.10F, 0.62F, 1.0F);
        return new Kick(pitch, yaw, shake);
    }
}
