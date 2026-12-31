package com.myhd2.hd2mission.server;

import com.myhd2.hd2weapons.stratagem.MissionDestroyerPresence;
import com.myhd2.hd2weapons.stratagem.entity.SuperDestroyerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;

/** Resolves a loaded launch port in the mission's own resident fleet. */
final class ExtractionLaunchOrigin {
    private static final UUID UNASSIGNED = new UUID(0, 0);
    private static final double PELICAN_PORT_FORWARD = 10;
    private static final double PELICAN_PORT_BELOW = 25;
    // The flight envelope is 18 by 21 blocks. Use its horizontal half-diagonal
    // rounded outwards so that the launch site has clearance at any heading.
    private static final double PELICAN_LAUNCH_RADIUS = 14;
    private static final double PELICAN_LAUNCH_BELOW = 10.55;
    private static final double PELICAN_LAUNCH_ABOVE = 19;

    private ExtractionLaunchOrigin() {}

    static Vec3 launchPoint(ServerLevel level) {
        return launchPoint(level, null);
    }

    /** Explicit owner is for isolated tests without an authenticated creator. */
    static Vec3 launchPoint(ServerLevel level, UUID explicitTestOwner) {
        return resolve(level, explicitTestOwner, ExtractionLaunchOrigin::cannonPort);
    }

    static Vec3 pelicanLaunchPoint(ServerLevel level, UUID explicitTestOwner) {
        return resolve(level, explicitTestOwner, ExtractionLaunchOrigin::pelicanPort);
    }

    private static Vec3 resolve(ServerLevel level, UUID explicitTestOwner,
                                BiFunction<ServerLevel, SuperDestroyerEntity, Vec3> selectPort) {
        if (!MissionLifeServer.isMissionWorld(level)) return null;
        String encoded = ExtractionWorldData.identity(level);
        UUID creator = encoded == null ? explicitTestOwner : parseCreator(level, encoded);
        if (UNASSIGNED.equals(creator)) creator = explicitTestOwner;
        UUID dynamicHost = readMissionHost(level);
        UUID primaryHost = dynamicHost != null ? dynamicHost : creator;
        if (primaryHost == null || UNASSIGNED.equals(primaryHost)) return null;

        ServerPlayer host = level.getServer().getPlayerList().getPlayer(primaryHost);
        if (host != null && host.serverLevel() == level && belongsToMission(level, host)) {
            Vec3 port = loadedPort(level, primaryHost, selectPort);
            if (port != null) return port;
        }
        UUID hostId = primaryHost;
        return level.players().stream().filter(player -> belongsToMission(level, player))
                .map(ServerPlayer::getUUID)
                .filter(owner -> !owner.equals(hostId))
                .sorted(Comparator.naturalOrder())
                .map(owner -> loadedPort(level, owner, selectPort))
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    private static UUID readMissionHost(ServerLevel level) {
        String raw = StarDeckBridge.rawWorld(level, "hd2game:mission_host");
        if (raw == null || raw.length() != 36) return null;
        try {
            UUID id = UUID.fromString(raw);
            return UNASSIGNED.equals(id) ? null : id;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static boolean belongsToMission(ServerLevel level, ServerPlayer player) {
        return MissionLifeServer.belongsToMission(player.getUUID(), level.dimension());
    }

    private static Vec3 loadedPort(ServerLevel level, UUID owner,
                                   BiFunction<ServerLevel, SuperDestroyerEntity, Vec3> selectPort) {
        var ship = MissionDestroyerPresence.residentShip(level, owner);
        return ship == null ? null : selectPort.apply(level, ship);
    }

    private static Vec3 cannonPort(ServerLevel level, SuperDestroyerEntity ship) {
        Vec3 point = ship.cannonPosition();
        return canSpawn(level, point) ? point : null;
    }

    private static Vec3 pelicanPort(ServerLevel level, SuperDestroyerEntity ship) {
        // At render scale the Destroyer hull bottom is y=-4.1851. A Pelican's
        // fully tilted clearance still ends below that at this launch origin.
        Vec3 forward = Vec3.directionFromRotation(0, ship.getYRot()).scale(PELICAN_PORT_FORWARD);
        Vec3 point = ship.position().add(forward).add(0, -PELICAN_PORT_BELOW, 0);
        AABB clearance = new AABB(point.x - PELICAN_LAUNCH_RADIUS, point.y - PELICAN_LAUNCH_BELOW,
                point.z - PELICAN_LAUNCH_RADIUS, point.x + PELICAN_LAUNCH_RADIUS,
                point.y + PELICAN_LAUNCH_ABOVE, point.z + PELICAN_LAUNCH_RADIUS);
        if (!canSpawn(level, point) || clearance.minY < level.getMinBuildHeight()
                || clearance.maxY > level.getMaxBuildHeight() || !level.getWorldBorder().isWithinBounds(clearance)
                || !MissionLandingSafety.loaded(level, clearance) || !level.noBlockCollision(null, clearance)) {
            return null;
        }
        return point;
    }

    private static boolean canSpawn(ServerLevel level, Vec3 point) {
        BlockPos block = BlockPos.containing(point);
        return level.areEntitiesLoaded(ChunkPos.asLong(block)) && level.isPositionEntityTicking(block);
    }

    static UUID parseCreator(ServerLevel level, String encoded) {
        // Worker publishes two canonical UUIDs separated by one slash.
        if (encoded.length() != 73 || encoded.charAt(36) != '/') return null;
        String mission = encoded.substring(0, 36);
        if (!level.dimension().location().getPath().equals("mission_" + mission.substring(0, 8))) return null;
        try {
            UUID missionId = UUID.fromString(mission);
            UUID creator = UUID.fromString(encoded.substring(37));
            return encoded.equals(missionId + "/" + creator) ? creator : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
