package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.HellpodGeometry;
import com.myhd2.hd2mission.core.LandingPoint;
import com.myhd2.hd2mission.core.SafeLandingPlanner;
import com.myhd2.hd2mission.entity.HellpodEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import java.util.Optional;

/** Generic pod footprint/descent checks. All candidates, including fallback, share this validator. */
public final class MissionLandingSafety {
    private static final double GOLDEN_ANGLE = 2.39996322972865332D;
    private static final double DROP_SPACING = 4.0D;
    private static final double STEERING_CLEARANCE = 2.5D;
    private MissionLandingSafety() {}

    public static SafeLandingPlanner.Result find(ServerLevel level, LandingPoint anchor,
                                                 int attempts, double altitude) {
        BlockPos spawn = level.getSharedSpawnPos();
        LandingPoint fallback = new LandingPoint(spawn.getX() + 0.5D, spawn.getY(), spawn.getZ() + 0.5D);
        return SafeLandingPlanner.findChecked(attempts,
                attempt -> probe(level, anchor, attempt, altitude),
                ignored -> probe(level, fallback, 0, altitude));
    }

    static Optional<LandingPoint> insertionColumn(ServerLevel level, LandingPoint anchor,
                                                  int attempts, double altitude) {
        for (int attempt = 0; attempt < attempts; attempt++) {
            Optional<LandingPoint> candidate = probe(level, anchor, attempt, altitude);
            if (candidate.isPresent() && hasPodClearance(level, candidate.get(), DROP_SPACING, null)) {
                return candidate;
            }
        }
        return Optional.empty();
    }

    /** Selected first drop uses the same single-column shaft as manual steering.
     * Adjacent slopes need not form a flat 3x3 pad. Never drill through protected devices. */
    static Optional<LandingPoint> selectedColumn(ServerLevel level, LandingPoint target, double altitude,
                                                  boolean wing) {
        if (!loaded(level,envelope(target.x(),target.y(),target.z()))) return Optional.empty();
        if (!wing) {
            var direct=shaft(level,target,altitude);
            if (direct.isPresent()) return direct;
        }
        // Reserve the center for the leader even if another player finished loading first.
        // Eight spokes, up to twelve blocks. Clip candidates to the half-open mission boundary.
        for (int radius=wing?4:1;radius<=12;radius+=radius<4?1:4) {
            for (int i=0;i<8;i++) {
                double angle=i*Math.PI/4;
                double x=target.x()+Math.round(radius*Math.cos(angle));
                double z=target.z()+Math.round(radius*Math.sin(angle));
                if (!com.myhd2.hd2mission.launch.LaunchManifest.Drop.inside(
                        (int)Math.floor(x),(int)Math.floor(z))) continue;
                var nearby=shaft(level,new LandingPoint(x,target.y(),z),altitude);
                if (nearby.isPresent()) return nearby;
            }
        }
        return Optional.empty();
    }

    private static Optional<LandingPoint> shaft(ServerLevel level,LandingPoint target,double altitude) {
        LandingPoint point;
        try { point=directSurface(level,target); }
        catch (IllegalStateException unloaded) { return Optional.empty(); }
        var shaft=envelope(point.x(),point.y(),point.z()).expandTowards(0,altitude,0);
        if (!loaded(level,shaft) || !hasPodClearance(level,point,DROP_SPACING,null)) return Optional.empty();
        var floor=BlockPos.containing(point.x(),point.y()-1,point.z());
        var state=level.getBlockState(floor);
        if (!state.isFaceSturdy(level,floor,Direction.UP) || !state.getFluidState().isEmpty()
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS) || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)) return Optional.empty();
        for (int i=0; i<2; i++) {
            var pos=floor.below(i);
            var block=level.getBlockState(pos);
            if (block.hasBlockEntity() || block.getDestroySpeed(level,pos)<0) return Optional.empty();
        }
        return Optional.of(point);
    }

    private static Optional<LandingPoint> probe(ServerLevel level, LandingPoint anchor,
                                                int attempt, double altitude) {
        if (!Double.isFinite(anchor.x()) || !Double.isFinite(anchor.z())) return Optional.empty();
        double radius = attempt == 0 ? 0.0D : 2.0D * Math.ceil(Math.sqrt(attempt));
        double angle = attempt * GOLDEN_ANGLE;
        BlockPos column = BlockPos.containing(anchor.x() + Math.cos(angle) * radius,
                level.getMinBuildHeight(), anchor.z() + Math.sin(angle) * radius);
        if (!level.getChunkSource().hasChunk(column.getX() >> 4, column.getZ() >> 4)) return Optional.empty();
        BlockPos feet = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        LandingPoint point = new LandingPoint(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);
        return isSafe(level, point, altitude) ? Optional.of(point) : Optional.empty();
    }

    /**
     * Phase3: choose the surface exactly under the server-provided beacon X/Z.
     * Never spiral-search or silently send a pod to world spawn.
     */
    public static LandingPoint directSurface(ServerLevel level, LandingPoint anchor) {
        if (!Double.isFinite(anchor.x()) || !Double.isFinite(anchor.z())
                || !Double.isFinite(anchor.y())) {
            throw new IllegalArgumentException("invalid beacon position");
        }
        BlockPos column = BlockPos.containing(anchor.x(), level.getMinBuildHeight(), anchor.z());
        if (!level.getWorldBorder().isWithinBounds(column)
                || !level.getChunkSource().hasChunk(column.getX() >> 4, column.getZ() >> 4)) {
            throw new IllegalStateException("beacon column outside world border or not loaded");
        }
        BlockPos surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        if (surface.getY() <= level.getMinBuildHeight() + 5
                || surface.getY() + 3 >= level.getMaxBuildHeight()) {
            throw new IllegalStateException("beacon column exceeds pod insertion height");
        }
        return new LandingPoint(anchor.x(), surface.getY(), anchor.z());
    }

    /** Choose a high launch position near the caller without changing the beacon's landing target. */
    public static Optional<LandingPoint> findSeparatedPodLaunch(ServerLevel level, LandingPoint origin,
                                                                LandingPoint beacon, double altitude,
                                                                int attempts) {
        if (attempts < 1 || attempts > 128) throw new IllegalArgumentException("unbounded landing attempts");
        Optional<LandingPoint> center = separatedLaunch(level, origin, beacon, altitude);
        if (center.isPresent()) return center;

        int tried = 1;
        for (int ring = 1; tried < attempts; ring++) {
            int sideLength = ring * 2;
            for (int step = 0; step < sideLength * 4 && tried < attempts; step++, tried++) {
                // Start each ring at its east cardinal point and walk the perimeter once.
                int perimeter = (step + ring) % (sideLength * 4);
                int side = perimeter / sideLength;
                int along = perimeter % sideLength - ring;
                int dx = switch (side) {
                    case 0 -> ring;
                    case 1 -> -along;
                    case 2 -> -ring;
                    default -> along;
                };
                int dz = switch (side) {
                    case 0 -> along;
                    case 1 -> ring;
                    case 2 -> -along;
                    default -> -ring;
                };
                Optional<LandingPoint> candidate = separatedLaunch(level, new LandingPoint(
                        origin.x() + dx * DROP_SPACING, origin.y(), origin.z() + dz * DROP_SPACING),
                        beacon, altitude);
                if (candidate.isPresent()) return candidate;
            }
        }
        return Optional.empty();
    }

    private static Optional<LandingPoint> separatedLaunch(ServerLevel level, LandingPoint origin,
                                                          LandingPoint beacon, double altitude) {
        LandingPoint surface;
        try {
            surface = directSurface(level, origin);
        } catch (IllegalArgumentException | IllegalStateException unsafeColumn) {
            return Optional.empty();
        }
        double baseY = Math.max(Math.max(origin.y(), surface.y()), beacon.y());
        double horizontalDistance = Math.hypot(origin.x() - beacon.x(), origin.z() - beacon.z());
        // Long throws need more altitude to keep the glide gentle.
        double rise = Math.max(altitude, horizontalDistance * 1.6D);
        double skyY = Math.min(baseY + rise, level.getMaxBuildHeight() - HellpodGeometry.HEIGHT - 0.01D);
        LandingPoint launch = new LandingPoint(origin.x(), skyY, origin.z());
        AABB body = envelope(launch.x(), launch.y(), launch.z());
        if (skyY <= surface.y() || skyY <= beacon.y() || !loaded(level, body)
                || !level.getWorldBorder().isWithinBounds(body)
                || level.getBlockCollisions(null, body).iterator().hasNext()
                || !hasPodClearance(level, launch, DROP_SPACING, null)) {
            return Optional.empty();
        }
        return Optional.of(launch);
    }

    public static boolean hasSteeringClearance(ServerLevel level, LandingPoint target, HellpodEntity pod) {
        return hasPodClearance(level, target, STEERING_CLEARANCE, pod);
    }

    private static boolean hasPodClearance(ServerLevel level, LandingPoint point,
                                           double distance, HellpodEntity ignored) {
        double x = point.x();
        double z = point.z();
        // Columns stay separate even when one pod descends faster or has already opened below.
        AABB neighborhood = new AABB(x - distance, level.getMinBuildHeight(), z - distance,
                x + distance, level.getMaxBuildHeight(), z + distance);
        double minDistanceSquared = distance * distance - 1.0E-8D;
        return level.getEntitiesOfClass(HellpodEntity.class, neighborhood, pod -> {
            if (pod == ignored || pod.isRemoved()) return false;
            double dx = pod.getX() - x;
            double dz = pod.getZ() - z;
            return dx * dx + dz * dz < minDistanceSquared;
        }).isEmpty();
    }

    /** Only prepares the immediate impact cylinder, not a safe landing-point search. */
    public static boolean penetrate(ServerLevel level, LandingPoint surface) {
        if (!MissionLifeServer.isMissionWorld(level)) return false;
        // 2026-11-29 用户定稿：坑只砸 1x1、深 2 格（两块方块，舱体正下方），
        // 兼作 occupant 升出竖井。原先 3x3、深 5.65 格的坑舱体盖不住。
        BlockPos support = BlockPos.containing(surface.x(), surface.y() - 1.0D, surface.z());
        AABB cut = new AABB(support).expandTowards(0.0D, -1.0D, 0.0D);
        if (!loaded(level, cut) || !level.getWorldBorder().isWithinBounds(cut)) return false;
        // Preflight both blocks so a protected block cannot leave a half-carved shaft.
        for (int depth = 0; depth <= 1; depth++) {
            BlockPos pos = support.below(depth);
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            if (state.getDestroySpeed(level, pos) < 0.0F || state.hasBlockEntity()) return false;
        }
        // 两格全清（不再原地保留支撑柱 —— 它挡在升出竖井里）。
        // 方块由 HellpodEntity.rememberSupport 记录，deploy 开头原样回填。
        for (int depth = 1; depth >= 0; depth--) {
            BlockPos pos = support.below(depth);
            if (!level.getBlockState(pos).isAir()) {
                if (!level.destroyBlock(pos, false)) return false;
            }
        }
        return true;
    }

    /** Protect the real player's AABB after the capsule has carved out its exit. */
    public static boolean canRelease(ServerLevel level, net.minecraft.server.level.ServerPlayer player,
                                     LandingPoint surface) {
        double y = surface.y() + 0.25D;
        AABB playerBox = player.getBoundingBox().move(
                surface.x() - player.getX(), y - player.getY(), surface.z() - player.getZ());
        BlockPos support = new BlockPos((int) Math.floor(surface.x()),
                (int) Math.floor(surface.y()) - 1, (int) Math.floor(surface.z()));
        return loaded(level, playerBox)
                && level.getBlockState(support).isFaceSturdy(level, support, Direction.UP)
                && level.noCollision(player, playerBox)
                && level.getWorldBorder().isWithinBounds(playerBox);
    }

    public static double spawnY(ServerLevel level, LandingPoint point, double altitude) {
        return Math.min(point.y() + altitude, level.getMaxBuildHeight() - HellpodGeometry.HEIGHT - 0.01D);
    }
    public static AABB envelope(double x, double y, double z) {
        double half = HellpodGeometry.WIDTH / 2.0D;
        return new AABB(x - half, y, z - half, x + half, y + HellpodGeometry.HEIGHT, z + half);
    }
    public static boolean loaded(ServerLevel level, AABB box) {
        int minX = ((int) Math.floor(box.minX)) >> 4;
        int maxX = ((int) Math.floor(box.maxX - 0.001D)) >> 4;
        int minZ = ((int) Math.floor(box.minZ)) >> 4;
        int maxZ = ((int) Math.floor(box.maxZ - 0.001D)) >> 4;
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            if (!level.getChunkSource().hasChunk(x, z)) return false;
        }
        return true;
    }
    public static boolean isSafe(ServerLevel level, LandingPoint point, double altitude) {
        if (!Double.isFinite(point.x()) || !Double.isFinite(point.y()) || !Double.isFinite(point.z())
                || !Double.isFinite(altitude) || altitude < 0.0D || altitude > 512.0D) return false;
        double spawnY = spawnY(level, point, altitude);
        if (point.y() <= level.getMinBuildHeight() + 1 || spawnY < point.y()
                || point.y() + HellpodGeometry.HEIGHT >= level.getMaxBuildHeight()) return false;
        AABB corridor = envelope(point.x(), point.y(), point.z()).expandTowards(0.0D, spawnY - point.y(), 0.0D);
        if (!level.getWorldBorder().isWithinBounds(corridor) || !loaded(level, corridor)
                || !level.noCollision(null, corridor)) return false;
        int minX = (int) Math.floor(corridor.minX);
        int maxX = (int) Math.floor(corridor.maxX - 0.001D);
        int minZ = (int) Math.floor(corridor.minZ);
        int maxZ = (int) Math.floor(corridor.maxZ - 0.001D);
        int groundY = (int) Math.floor(point.y()) - 1;
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            BlockPos ground = new BlockPos(x, groundY, z);
            var block = level.getBlockState(ground);
            if (!block.isFaceSturdy(level, ground, Direction.UP) || !block.getFluidState().isEmpty()
                    || block.is(Blocks.MAGMA_BLOCK) || block.is(Blocks.CACTUS)
                    || block.is(Blocks.CAMPFIRE) || block.is(Blocks.SOUL_CAMPFIRE)) return false;
            for (int y = groundY + 1; y <= (int) Math.floor(corridor.maxY); y++) {
                BlockPos pos = new BlockPos(x, y, z);
                var state = level.getBlockState(pos);
                if (!state.getFluidState().isEmpty() || state.is(Blocks.FIRE)
                        || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.POWDER_SNOW)) return false;
            }
        }
        return true;
    }

}
