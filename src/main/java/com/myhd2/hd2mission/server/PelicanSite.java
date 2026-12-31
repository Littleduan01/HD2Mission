package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.PelicanFlight;
import com.myhd2.hd2mission.core.PelicanDive;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Minecraft world checks for the first, north-facing Pelican approach. */
record PelicanSite(BlockPos block, boolean quick, boolean allowNoPrimary, java.util.UUID testOwner) {
    static final double HOLD_RADIUS = 32;

    enum FlightSpace { CLEAR, UNLOADED, BLOCKED }
    private static final double HALF_WIDTH = 9;
    private static final double HALF_LENGTH = 10.5;
    private static final double HEIGHT = 8.5;
    private static final double[][] GEAR = {
        {0, -5.29}, {-2.16, 1.10}, {2.16, 1.10}, {-6.02, -1.10}, {6.02, -1.10}
    };

    Vec3 origin() { return Vec3.atBottomCenterOf(block); }

    BlockPos ramp() { return block.offset(0, 0, 5); }

    Vec3 exit() { return Vec3.atBottomCenterOf(ramp()); }

    boolean insideHold(Vec3 position) {
        Vec3 offset = position.subtract(origin());
        return offset.x * offset.x + offset.z * offset.z <= HOLD_RADIUS * HOLD_RADIUS;
    }

    boolean inBoardingMouth(Vec3 position) {
        Vec3 offset = position.subtract(origin());
        return Math.abs(offset.x) <= 1.16
                && offset.z >= PelicanFlight.HATCH_Z - .38 && offset.z <= PelicanFlight.HATCH_Z + .10
                && offset.y >= PelicanFlight.CABIN_FLOOR - .22 && offset.y <= PelicanFlight.CABIN_FLOOR + .52;
    }

    boolean safeLanding(ServerLevel level) {
        if (!clear(level, envelope(new PelicanFlight.Pose(0, 0, 0, 1, 0)))) return false;
        if (!safePlayerPosition(level, exit())) return false;
        for (double[] gear : GEAR) {
            BlockPos support = BlockPos.containing(origin().add(gear[0], -0.01, gear[1]));
            if (!level.getBlockState(support).isFaceSturdy(level, support, net.minecraft.core.Direction.UP))
                return false;
        }
        return routeClear(level, false);
    }

    /** Distinguishes an unloaded generated site from an actually blocked landing/departure corridor. */
    FlightSpace landingSpace(ServerLevel level) {
        AABB touchdown = envelope(new PelicanFlight.Pose(0, 0, 0, 1, 0));
        FlightSpace space = boxSpace(level, touchdown);
        if (space != FlightSpace.CLEAR) return space;
        FlightSpace landingRoute = routeSpace(level, false);
        if (landingRoute != FlightSpace.CLEAR) return landingRoute;
        FlightSpace departureRoute = routeSpace(level, true);
        if (departureRoute != FlightSpace.CLEAR) return departureRoute;
        return safeLanding(level) && routeClear(level, true) ? FlightSpace.CLEAR : FlightSpace.BLOCKED;
    }

    private FlightSpace routeSpace(ServerLevel level, boolean departing) {
        int duration = departing ? PelicanFlight.TAKEOFF_TICKS : PelicanFlight.LANDING_TICKS;
        AABB start = envelope(departing ? PelicanFlight.departure(0) : PelicanFlight.landing(0));
        for (int age = 4; age <= duration; age += 4) {
            AABB next = envelope(departing ? PelicanFlight.departure(age) : PelicanFlight.landing(age));
            FlightSpace space = boxSpace(level, start.minmax(next));
            if (space != FlightSpace.CLEAR) return space;
            start = next;
        }
        return FlightSpace.CLEAR;
    }

    private static FlightSpace boxSpace(ServerLevel level, AABB box) {
        if (box.minY < level.getMinBuildHeight() || box.maxY > level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(box)) {
            return FlightSpace.BLOCKED;
        }
        if (!MissionLandingSafety.loaded(level, box)) return FlightSpace.UNLOADED;
        return level.noBlockCollision(null, box) ? FlightSpace.CLEAR : FlightSpace.BLOCKED;
    }

    boolean routeClear(ServerLevel level, boolean departing) {
        return routeClear(level, departing, null);
    }

    PelicanFlight.Homeward homeward(ServerLevel level, Vec3 port) {
        Vec3 delta = port.subtract(origin());
        for (int reach : new int[]{52, 32, 16, 8}) {
            var route = PelicanFlight.Homeward.toward(delta.x, delta.y, delta.z, reach);
            if (routeClear(level, true, route)) return route;
        }
        return null;
    }

    private boolean routeClear(ServerLevel level, boolean departing, PelicanFlight.Homeward route) {
        int duration = departing ? PelicanFlight.TAKEOFF_TICKS + (route == null ? 0 : PelicanFlight.EXIT_TICKS)
                : PelicanFlight.LANDING_TICKS;
        AABB start = envelope(departing ? PelicanFlight.departure(0) : PelicanFlight.landing(0));
        for (int age = 4; age <= duration; age += 4) {
            AABB next = envelope(route != null ? route.at(age)
                    : departing ? PelicanFlight.departure(age) : PelicanFlight.landing(age));
            if (!clear(level, start.minmax(next))) return false;
            start = next;
        }
        return true;
    }

    static FlightSpace diveSpace(ServerLevel level, PelicanDive.Frame from, PelicanDive.Frame to) {
        AABB sweep = diveEnvelope(from).minmax(diveEnvelope(to)).inflate(.06, 0, .06);
        if (sweep.minY < level.getMinBuildHeight() || sweep.maxY > level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(sweep)) return FlightSpace.BLOCKED;
        var at = to.position();
        if (!MissionLandingSafety.loaded(level, sweep)
                || !level.isPositionEntityTicking(BlockPos.containing(at.x(), at.y(), at.z())))
            return FlightSpace.UNLOADED;
        return level.noBlockCollision(null, sweep) ? FlightSpace.CLEAR : FlightSpace.BLOCKED;
    }

    private static AABB diveEnvelope(PelicanDive.Frame frame) {
        var at = frame.position();
        double yaw = Math.toRadians(frame.yaw());
        double cos = Math.abs(Math.cos(yaw));
        double sin = Math.abs(Math.sin(yaw));
        double width = HALF_WIDTH * cos + HALF_LENGTH * sin;
        double length = HALF_WIDTH * sin + HALF_LENGTH * cos;
        double lift = Math.sin(Math.toRadians(Math.abs(frame.pitch()))) * HALF_LENGTH
                + Math.sin(Math.toRadians(Math.abs(frame.roll()))) * HALF_WIDTH;
        return new AABB(at.x() - width, at.y() - .05 - lift, at.z() - length,
                at.x() + width, at.y() + HEIGHT + lift, at.z() + length);
    }

    boolean stepClear(ServerLevel level, PelicanFlight.Pose previous, PelicanFlight.Pose next) {
        return clear(level, envelope(previous).minmax(envelope(next)));
    }

    private AABB envelope(PelicanFlight.Pose pose) {
        Vec3 center = origin().add(pose.x(), pose.y(), pose.z());
        if (pose.yaw()==0 && pose.roll()==0) return envelope(center, pose.pitch());
        double yaw = Math.toRadians(pose.yaw());
        double c = Math.abs(Math.cos(yaw)), s = Math.abs(Math.sin(yaw));
        double w = HALF_WIDTH*c + HALF_LENGTH*s, l = HALF_WIDTH*s + HALF_LENGTH*c;
        double tilt = Math.sin(Math.toRadians(Math.abs(pose.roll())))*HALF_WIDTH
                + Math.sin(Math.toRadians(Math.abs(pose.pitch())))*HALF_LENGTH;
        return new AABB(center.x-w, center.y-.04-tilt, center.z-l,
                center.x+w, center.y+HEIGHT+tilt, center.z+l);
    }

    boolean stepClear(ServerLevel level, Vec3 from, Vec3 to) {
        return clear(level, envelope(from, 0).minmax(envelope(to, 0)));
    }

    boolean hoverStepClear(ServerLevel level, Vec3 from, Vec3 to) {
        AABB sweep = envelope(from, 0).minmax(envelope(to, 0));
        return clear(level, sweep.inflate(.22, .65, .25));
    }

    private AABB envelope(Vec3 center, float pitch) {
        double nose = Math.abs(pitch) < 20 ? 0 : Math.sin(Math.toRadians(Math.abs(pitch))) * HALF_LENGTH;
        // The aft feet briefly reach 0.031 blocks below the moving entity origin.
        // Keep the resting contact plane slightly above the support blocks.
        double low = Math.max(origin().y + 0.02, center.y - 0.04 - nose);
        return new AABB(center.x - HALF_WIDTH, low, center.z - HALF_LENGTH,
                center.x + HALF_WIDTH, center.y + HEIGHT + nose, center.z + HALF_LENGTH);
    }

    static boolean safePlayerPosition(ServerLevel level, Vec3 pos) {
        AABB box = new AABB(pos.x - 0.31, pos.y, pos.z - 0.31,
                pos.x + 0.31, pos.y + 1.85, pos.z + 0.31);
        BlockPos support = BlockPos.containing(pos).below();
        return clear(level, box)
                && level.getFluidState(BlockPos.containing(pos)).isEmpty()
                && level.getBlockState(support).isFaceSturdy(level, support, net.minecraft.core.Direction.UP);
    }

    private static boolean clear(ServerLevel level, AABB box) {
        return box.minY >= level.getMinBuildHeight() && box.maxY <= level.getMaxBuildHeight()
                && level.getWorldBorder().isWithinBounds(box)
                && MissionLandingSafety.loaded(level, box) && level.noBlockCollision(null, box);
    }
}
