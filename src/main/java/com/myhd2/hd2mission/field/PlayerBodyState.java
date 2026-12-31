package com.myhd2.hd2mission.field;

/**
 * Pure server-side limb injury state for one Helldiver life.
 * Tracks independent HP pools for arms (35% max HP each), legs (35% each),
 * and chest (50% max HP). Chest breach inflicts lethal bleeding (-1 HP every 40 ticks).
 * A stim entering Stage.HEAL clears every broken limb and stops bleeding.
 */
public final class PlayerBodyState {

    public enum Part {
        LEFT_ARM(0, "L", 0.35F),
        RIGHT_ARM(1, "R", 0.35F),
        LEFT_LEG(2, "L", 0.35F),
        RIGHT_LEG(3, "R", 0.35F),
        CHEST(4, "", 0.50F);

        public final int bit;
        public final String sideLabel;
        public final float maxFraction;

        Part(int bit, String sideLabel, float maxFraction) {
            this.bit = bit;
            this.sideLabel = sideLabel;
            this.maxFraction = maxFraction;
        }

        public int mask() {
            return 1 << bit;
        }

        public boolean isArm() {
            return this == LEFT_ARM || this == RIGHT_ARM;
        }

        public boolean isLeg() {
            return this == LEFT_LEG || this == RIGHT_LEG;
        }
    }

    public static final int BLEED_INTERVAL_TICKS = 40; // 2 seconds
    public static final float BLEED_DAMAGE = 1.0F;

    private final float[] hp = new float[Part.values().length];
    private int brokenMask;
    private float lastMaxHp = 200.0F;
    private int bleedTicks;

    public PlayerBodyState() {
        reset(200.0F);
    }

    public void reset(float maxHealth) {
        float m = Math.max(1.0F, maxHealth);
        lastMaxHp = m;
        for (Part p : Part.values()) {
            hp[p.bit] = m * p.maxFraction;
        }
        brokenMask = 0;
        bleedTicks = 0;
    }

    /** Clears all injuries and stops chest bleed (called when stim enters HEAL). */
    public void healAll(float maxHealth) {
        reset(maxHealth);
    }

    /** Syncs pool scaling if maxHealth changed (e.g. entering/leaving mission 200 HP). */
    public void syncMaxHealth(float maxHealth) {
        float m = Math.max(1.0F, maxHealth);
        if (Math.abs(m - lastMaxHp) < 0.01F) return;
        float ratio = m / lastMaxHp;
        lastMaxHp = m;
        for (Part p : Part.values()) {
            hp[p.bit] = isBroken(p) ? 0.0F : Math.min(m * p.maxFraction, hp[p.bit] * ratio);
        }
    }

    /**
     * Resolves which limb receives an incoming hit.
     *
     * @param relY        hit/attacker vertical fraction relative to player height (0 = feet, 1 = top of head)
     * @param sideDot     dot product with player's RIGHT vector (+ = right side, - = left side)
     * @param isExplosion true for AoE/blast damage
     * @param roll01      uniform random in [0, 1)
     */
    public static Part resolvePart(double relY, double sideDot, boolean isExplosion, double roll01) {
        double r = Math.max(0.0D, Math.min(0.999999D, roll01));
        if (isExplosion) {
            if (r < 0.30D) return Part.CHEST;
            if (r < 0.475D) return Part.LEFT_ARM;
            if (r < 0.65D) return Part.RIGHT_ARM;
            if (r < 0.825D) return Part.LEFT_LEG;
            return Part.RIGHT_LEG;
        }
        boolean right = sideDot > 0.15D || (Math.abs(sideDot) <= 0.15D && r >= 0.5D);
        if (relY < 0.45D) {
            return right ? Part.RIGHT_LEG : Part.LEFT_LEG;
        }
        if (relY < 0.80D) {
            if (r < 0.55D) return Part.CHEST;
            return right ? Part.RIGHT_ARM : Part.LEFT_ARM;
        }
        return r < 0.60D ? Part.CHEST : (right ? Part.RIGHT_ARM : Part.LEFT_ARM);
    }

    /**
     * Applies damage to the specified part and returns true if this hit newly broke it.
     */
    public boolean applyDamage(Part part, float amount, float maxHealth) {
        if (part == null || amount <= 0.0F || Float.isNaN(amount)) return false;
        syncMaxHealth(maxHealth);
        if (isBroken(part)) return false;
        hp[part.bit] = Math.max(0.0F, hp[part.bit] - amount);
        if (hp[part.bit] <= 0.0F) {
            brokenMask |= part.mask();
            if (part == Part.CHEST) bleedTicks = 0;
            return true;
        }
        return false;
    }

    /** Advances chest bleed by one server tick. Returns true when BLEED_DAMAGE should be dealt. */
    public boolean tickBleed() {
        if (!chestBleeding()) {
            bleedTicks = 0;
            return false;
        }
        bleedTicks++;
        if (bleedTicks >= BLEED_INTERVAL_TICKS) {
            bleedTicks = 0;
            return true;
        }
        return false;
    }

    public int brokenMask() {
        return brokenMask;
    }

    public void setBrokenMaskForClient(int mask) {
        this.brokenMask = mask & 0x1F;
    }

    public float partHp(Part part) {
        return hp[part.bit];
    }

    public boolean isBroken(Part part) {
        return (brokenMask & part.mask()) != 0;
    }

    public int brokenArmCount() {
        int c = 0;
        if (isBroken(Part.LEFT_ARM)) c++;
        if (isBroken(Part.RIGHT_ARM)) c++;
        return c;
    }

    public boolean anyLegBroken() {
        return isBroken(Part.LEFT_LEG) || isBroken(Part.RIGHT_LEG);
    }

    public boolean chestBleeding() {
        return isBroken(Part.CHEST);
    }

    /** Any broken arm or leg disables climbing per Q3b. */
    public boolean anyLimbBroken() {
        return brokenArmCount() > 0 || anyLegBroken();
    }

    public float recoilMultiplier() {
        return switch (brokenArmCount()) {
            case 0 -> 1.0F;
            case 1 -> 1.35F;
            default -> 1.60F;
        };
    }

    public float ergonomicsMultiplier() {
        return switch (brokenArmCount()) {
            case 0 -> 1.0F;
            case 1 -> 0.70F;
            default -> 0.50F;
        };
    }

    public float moveSpeedMultiplier() {
        return anyLegBroken() ? 0.85F : 1.0F;
    }

    public boolean canSprint() {
        return !anyLegBroken();
    }

    public boolean canClimb() {
        return !anyLimbBroken();
    }

    public static float recoilMultiplierForMask(int mask) {
        int arms = (((mask & Part.LEFT_ARM.mask()) != 0) ? 1 : 0)
                + (((mask & Part.RIGHT_ARM.mask()) != 0) ? 1 : 0);
        return switch (arms) {
            case 0 -> 1.0F;
            case 1 -> 1.35F;
            default -> 1.60F;
        };
    }

    public static float ergonomicsMultiplierForMask(int mask) {
        int arms = (((mask & Part.LEFT_ARM.mask()) != 0) ? 1 : 0)
                + (((mask & Part.RIGHT_ARM.mask()) != 0) ? 1 : 0);
        return switch (arms) {
            case 0 -> 1.0F;
            case 1 -> 0.70F;
            default -> 0.50F;
        };
    }

    public static boolean anyLegBrokenInMask(int mask) {
        return (mask & (Part.LEFT_LEG.mask() | Part.RIGHT_LEG.mask())) != 0;
    }

    public static boolean anyLimbBrokenInMask(int mask) {
        return (mask & (Part.LEFT_ARM.mask() | Part.RIGHT_ARM.mask()
                | Part.LEFT_LEG.mask() | Part.RIGHT_LEG.mask())) != 0;
    }

    public static boolean chestBleedingInMask(int mask) {
        return (mask & Part.CHEST.mask()) != 0;
    }

    public static boolean isLowHealth(float hp, float maxHp) {
        return hp > 0.0F && maxHp > 0.0F && hp < maxHp * 0.10F;
    }
}
