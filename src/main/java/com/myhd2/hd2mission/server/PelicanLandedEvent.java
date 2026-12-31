package com.myhd2.hd2mission.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;

/** Allows deployed mission pods to begin stowing when a Pelican touches down nearby. */
public final class PelicanLandedEvent extends Event {
    private final ServerLevel level;
    private final Vec3 landingPoint;
    private final long tick;
    private final double radius;

    PelicanLandedEvent(ServerLevel level, Vec3 landingPoint, long tick, double radius) {
        this.level = level;
        this.landingPoint = landingPoint;
        this.tick = tick;
        this.radius = radius;
    }

    public ServerLevel level() { return level; }

    public Vec3 landingPoint() { return landingPoint; }

    public long tick() { return tick; }

    public boolean covers(Vec3 position) {
        Vec3 delta = position.subtract(landingPoint);
        return delta.x * delta.x + delta.z * delta.z <= radius * radius;
    }
}
