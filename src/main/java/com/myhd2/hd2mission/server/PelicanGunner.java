package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.PelicanBurst;
import com.myhd2.hd2mission.entity.PelicanEntity;
import com.myhd2.hd2weapons.combat.BlastEntity;
import com.myhd2.hd2weapons.combat.DirectImpactDamageSource;
import com.myhd2.hd2weapons.combat.KillCredit;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;

import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;

/** One server-owned gun per active Pelican. Client pose and particles only present the shot. */
public final class PelicanGunner {
    private static final double RANGE = 56;
    private static final int MAX_ENEMY_PROBES = 8;
    private static final int MAX_PART_PROBES = 8;
    private static final float DIRECT_DAMAGE = 500;
    private static final float DIRECT_DURABLE_FRACTION = 450 / DIRECT_DAMAGE;
    private static final int DIRECT_AP = 5;
    private static final float BLAST_DAMAGE = 100;
    private static final int BLAST_AP = 3;
    private static final float BLAST_RADIUS = 0.5F;
    private static final KillCredit CANNON = KillCredit.of(
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "pelican_cannon"), null);

    // Bone pivots from the supplied transport geo. The renderer uses -Z as forward.
    private static final Vec3 AIRFRAME_PIVOT = new Vec3(0, 54 / 16.0, -15 / 16.0);
    private static final Vec3 GUN_PIVOT = new Vec3(0, 8.65 / 16.0, -127.5 / 16.0);
    private static final double BARREL_LENGTH = (148.21 - 127.5) / 16.0;

    private final PelicanBurst burst = new PelicanBurst();
    private UUID target;
    private Vec3 lastAim;

    public void tick(ServerLevel level, PelicanEntity ship, boolean repeating, long now) {
        if (burst.pollSearch(repeating, now)) {
            Lock lock = acquire(level, ship);
            if (lock != null) {
                target = lock.id();
                lastAim = lock.point();
                burst.begin(now);
            }
        }
        if (!burst.pollShot(now)) return;

        Vec3 pivot = gunPivot(ship);
        Entity tracked = level.getEntity(target);
        if (tracked instanceof LivingEntity living && eligible(living)) {
            Vec3 adjusted = aimPoint(level, ship, pivot, living);
            if (adjusted != null) lastAim = adjusted;
        }
        shoot(level, ship, pivot, lastAim);
        if (!burst.inProgress()) {
            target = null;
            lastAim = null;
        }
    }

    public void stop() {
        burst.reset();
        target = null;
        lastAim = null;
    }

    private static Lock acquire(ServerLevel level, PelicanEntity ship) {
        Vec3 pivot = gunPivot(ship);
        AABB range = new AABB(pivot, pivot).inflate(RANGE);
        var nearby = level.getEntitiesOfClass(LivingEntity.class, range,
                living -> eligible(living) && living.getBoundingBox().distanceToSqr(pivot) <= RANGE * RANGE);
        nearby.sort(Comparator.comparingDouble(living -> living.getBoundingBox().distanceToSqr(pivot)));
        for (int i = 0; i < Math.min(nearby.size(), MAX_ENEMY_PROBES); i++) {
            LivingEntity candidate = nearby.get(i);
            Vec3 point = aimPoint(level, ship, pivot, candidate);
            if (point != null) return new Lock(candidate.getUUID(), point);
        }
        return null;
    }

    private static boolean eligible(LivingEntity entity) {
        return entity instanceof Enemy && entity.isAlive() && !entity.isSpectator();
    }

    private static Vec3 aimPoint(ServerLevel level, PelicanEntity ship, Vec3 pivot, LivingEntity target) {
        PartEntity<?>[] parts = target.getParts();
        if (!target.isMultipartEntity() || parts == null || parts.length == 0) {
            Vec3 point = target.getBoundingBox().getCenter();
            return clearLine(level, ship, pivot, point) ? point : null;
        }
        return Arrays.stream(parts)
                .filter(Entity::isPickable)
                .map(part -> part.getBoundingBox().getCenter())
                .sorted(Comparator.comparingDouble(pivot::distanceToSqr))
                .limit(MAX_PART_PROBES)
                .filter(point -> clearLine(level, ship, pivot, point))
                .findFirst().orElse(null);
    }

    private static boolean clearLine(ServerLevel level, PelicanEntity ship, Vec3 pivot, Vec3 point) {
        double distance = pivot.distanceToSqr(point);
        return distance > BARREL_LENGTH * BARREL_LENGTH && distance <= RANGE * RANGE
                && loaded(level, pivot, point)
                && blockHit(level, ship, pivot, point).getType() == HitResult.Type.MISS;
    }

    private static void shoot(ServerLevel level, PelicanEntity ship, Vec3 pivot, Vec3 point) {
        Vec3 aim = point.subtract(pivot);
        double distance = aim.length();
        if (distance <= BARREL_LENGTH) return;
        Vec3 direction = aim.scale(1 / distance);
        Vec3 muzzle = pivot.add(direction.scale(BARREL_LENGTH));
        Vec3 end = pivot.add(direction.scale(Math.min(RANGE, distance + 0.12)));
        if (!loaded(level, pivot, end)) return;

        Vec3 local = rotatePitch(rotateRoll(rotateYaw(direction, ship.getYRot()), -ship.flightRoll()), -ship.flightPitch());
        ship.aimGun((float) Math.toDegrees(Math.atan2(-local.x, -local.z)),
                (float) Math.toDegrees(Math.atan2(local.y, local.horizontalDistance())));
        var block = blockHit(level, ship, pivot, end);
        // If terrain moved into the barrel's short segment, it still stops the round.
        boolean hitBlock = block.getType() != HitResult.Type.MISS;
        Vec3 stop = hitBlock ? block.getLocation() : end;
        Contact contact = pivot.distanceToSqr(stop) > BARREL_LENGTH * BARREL_LENGTH
                ? firstContact(level, ship, muzzle, stop) : null;
        if (contact != null) {
            var source = new DirectImpactDamageSource(ship, ship, contact.hitbox(), contact.point(),
                    DIRECT_AP, DIRECT_DURABLE_FRACTION, CANNON);
            // Same per-round immunity policy as BlastEntity. NeoForge, player armour and game
            // mode still determine whether/how much damage the contact can receive.
            if (!contact.owner().isInvulnerableTo(source)) {
                contact.owner().invulnerableTime = 0;
                contact.hitbox().hurt(source, DIRECT_DAMAGE);
            }
            BlastEntity.armCredited(level, contact.point(), BLAST_DAMAGE, BLAST_RADIUS,
                    BLAST_RADIUS, BLAST_AP, 0, ship, CANNON);
            stop = contact.point();
        } else if (hitBlock) {
            // Keep a surface impact on the side the shot actually reached.
            Vec3 surface = stop.subtract(direction.scale(0.01));
            BlastEntity.armCredited(level, surface, BLAST_DAMAGE, BLAST_RADIUS,
                    BLAST_RADIUS, BLAST_AP, 0, ship, CANNON);
        }

        level.playSound(null, muzzle.x, muzzle.y, muzzle.z, SoundEvents.FIREWORK_ROCKET_BLAST,
                SoundSource.HOSTILE, 2.3F, 0.75F);
        Vec3 trace = pivot.distanceToSqr(stop) > BARREL_LENGTH * BARREL_LENGTH ? muzzle : pivot;
        level.sendParticles(ParticleTypes.SMOKE, trace.x, trace.y, trace.z, 4, 0.08, 0.08, 0.08, 0.02);
        for (int i = 1; i <= 5; i++) {
            Vec3 sample = trace.lerp(stop, i / 6.0);
            level.sendParticles(ParticleTypes.CRIT, sample.x, sample.y, sample.z,
                    1, 0, 0, 0, 0);
        }
    }

    private static Contact firstContact(ServerLevel level, PelicanEntity ship, Vec3 from, Vec3 to) {
        Contact nearest = null;
        double nearestDistance = from.distanceToSqr(to);
        for (Entity hitbox : level.getEntities(ship, new AABB(from, to).inflate(0.02), Entity::isPickable)) {
            LivingEntity owner = hitbox instanceof LivingEntity living ? living
                    : hitbox instanceof PartEntity<?> part && part.getParent() instanceof LivingEntity living
                            ? living : null;
            if (owner == null || !owner.isAlive() || owner.isSpectator()) continue;
            AABB box = hitbox.getBoundingBox();
            Vec3 point = box.contains(from) ? from : box.clip(from, to).orElse(null);
            if (point == null) continue;
            double distance = from.distanceToSqr(point);
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = new Contact(hitbox, owner, point);
            }
        }
        return nearest;
    }

    private static boolean loaded(ServerLevel level, Vec3 from, Vec3 to) {
        AABB path = new AABB(from, to).inflate(BLAST_RADIUS);
        return level.getWorldBorder().isWithinBounds(path) && MissionLandingSafety.loaded(level, path);
    }

    private static HitResult blockHit(ServerLevel level, PelicanEntity ship, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, ship));
    }

    private static Vec3 gunPivot(PelicanEntity ship) {
        Vec3 local = AIRFRAME_PIVOT.add(rotateRoll(
                rotatePitch(GUN_PIVOT.subtract(AIRFRAME_PIVOT), ship.flightPitch()), ship.flightRoll()));
        return ship.position().add(rotateYaw(local, -ship.getYRot()));
    }

    private static Vec3 rotatePitch(Vec3 vector, float degrees) {
        double angle = Math.toRadians(degrees);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return new Vec3(vector.x, vector.y * cos - vector.z * sin, vector.y * sin + vector.z * cos);
    }

    private static Vec3 rotateRoll(Vec3 vector, float degrees) {
        double angle = Math.toRadians(degrees);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return new Vec3(vector.x * cos - vector.y * sin, vector.x * sin + vector.y * cos, vector.z);
    }

    private static Vec3 rotateYaw(Vec3 vector, float degrees) {
        double angle = Math.toRadians(degrees);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return new Vec3(vector.x * cos + vector.z * sin, vector.y, -vector.x * sin + vector.z * cos);
    }

    private record Lock(UUID id, Vec3 point) {}
    private record Contact(Entity hitbox, LivingEntity owner, Vec3 point) {}
}
