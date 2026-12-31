package com.myhd2.hd2mission.field;

/**
 * Terminid green-yellow ichor stain accumulator for one Helldiver.
 * Persists across extractions and armor/cape swaps; resets only when the
 * Helldiver dies and a new clone is deployed.
 */
public final class BloodStain {
    public static final int MAX_LEVEL = 3;
    public static final int MAX_CHARGE = 100;
    public static final double CLOSE_RANGE_SQ = 5.0D * 5.0D;
    public static final double HEAVY_BLAST_RANGE_SQ = 10.0D * 10.0D;

    private int charge;

    public BloodStain() {}

    public BloodStain(int level) {
        setLevel(level);
    }

    public int charge() {
        return charge;
    }

    public int level() {
        if (charge >= 80) return 3;
        if (charge >= 45) return 2;
        if (charge >= 15) return 1;
        return 0;
    }

    public void setLevel(int level) {
        this.charge = switch (Math.clamp(level, 0, MAX_LEVEL)) {
            case 1 -> 20;
            case 2 -> 50;
            case 3 -> 85;
            default -> 0;
        };
    }

    /** Adds blood charge; returns true if the discrete stain tier (0..3) changed. */
    public boolean addCharge(int amount) {
        if (amount <= 0) return false;
        int before = level();
        charge = Math.min(MAX_CHARGE, charge + amount);
        return level() != before;
    }

    /** Returns true if the level reset to 0. */
    public boolean clear() {
        boolean had = charge > 0;
        charge = 0;
        return had;
    }

    /**
     * Evaluates splatter amount for a Terminid hit/kill at the given squared distance.
     */
    public static int splatterAmount(double distanceSq, boolean killed, boolean heavy) {
        if (heavy && killed && distanceSq <= HEAVY_BLAST_RANGE_SQ) {
            return distanceSq <= CLOSE_RANGE_SQ ? 40 : 22;
        }
        if (distanceSq <= CLOSE_RANGE_SQ) {
            return killed ? (heavy ? 35 : 22) : 8;
        }
        return 0;
    }
}
