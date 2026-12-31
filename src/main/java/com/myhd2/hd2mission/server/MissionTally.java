package com.myhd2.hd2mission.server;

/** Per-member, per-attempt counters. No world, player, item or projectile references. */
final class MissionTally {
    final String name;
    int kills, stratagems, reinforcements, deaths;
    private double meters;
    private double x, z;
    private long positionTick = Long.MIN_VALUE;
    private long fireTick = Long.MIN_VALUE;
    private String gun;
    private int shots, hits, volley;
    // A fixed window shared by pellets, penetrations and late impacts. Old shots expire
    // rather than aliasing a new one when this ring wraps.
    private final int[] hitShots = new int[512];

    MissionTally(String name) {
        this.name = name;
    }

    int meters() { return (int) meters; }
    int shots() { return shots; }
    int hits() { return hits; }

    void detach() {
        positionTick = fireTick = Long.MIN_VALUE;
        gun = null;
        volley = 0;
    }

    void move(long tick, double nextX, double nextZ, boolean walking) {
        if (!walking || !Double.isFinite(nextX) || !Double.isFinite(nextZ)) {
            positionTick = Long.MIN_VALUE;
            return;
        }
        // Count horizontal travel, never connect a respawn, teleport or missed sample.
        if (positionTick == tick - 1) {
            double dx = nextX - x, dz = nextZ - z;
            double distanceSq = dx * dx + dz * dz;
            if (distanceSq <= 2.25) meters += Math.sqrt(distanceSq);
        }
        x = nextX;
        z = nextZ;
        positionTick = tick;
    }

    void fire(long tick, String gun) {
        fireTick = tick;
        this.gun = gun;
        volley = 0;
    }

    int projectile(long tick, String weapon) {
        if (tick != fireTick || gun == null || !gun.equals(weapon)) return 0;
        // TaCZ emits GunFireEvent before its ammo check, then spawns all pellets inline.
        if (volley == 0) volley = ++shots;
        return volley;
    }

    void hit(int shot) {
        if (shot <= 0 || shot > shots || shots - shot >= hitShots.length) return;
        int slot = shot % hitShots.length;
        if (hitShots[slot] != shot) {
            hitShots[slot] = shot;
            hits++;
        }
    }
}
