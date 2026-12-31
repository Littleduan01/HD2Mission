package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.SupplyCrateVariant;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Spawns 1..5 random supply crate variants (GRENADE / STIM / AMMO) once per POI
 * landmark in each mission attempt, as soon as the POI's chunk is loaded.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class PoiSupplySpawner {

    private static final class Tracker {
        final UUID missionId;
        final Set<String> spawned = new HashSet<>();
        Tracker(UUID missionId) { this.missionId = missionId; }
    }

    private static final Map<ResourceKey<Level>, Tracker> TRACKERS = new HashMap<>();

    private PoiSupplySpawner() {}

    public static void tick(ServerLevel level, MissionWorldLayout layout) {
        if (level == null || layout == null || layout.landmarks().isEmpty()) return;
        var key = level.dimension();
        Tracker tracker = TRACKERS.get(key);
        if (tracker == null || !tracker.missionId.equals(layout.missionId())) {
            tracker = new Tracker(layout.missionId());
            TRACKERS.put(key, tracker);
        }
        var rng = level.random;
        for (var poi : layout.landmarks()) {
            String uniqueKey = poi.id() + "@" + poi.anchor().getX() + "," + poi.anchor().getZ();
            if (tracker.spawned.contains(uniqueKey)) continue;
            if (!level.hasChunkAt(poi.anchor())) continue;
            tracker.spawned.add(uniqueKey);

            int count = 1 + rng.nextInt(5); // 1..5 random crates per POI (Q8)
            int placed = 0;
            for (int i = 0; i < count; i++) {
                double angle = rng.nextDouble() * Math.PI * 2.0D;
                double dist = 1.8D + rng.nextDouble() * 4.2D;
                int x = (int) Math.floor(poi.anchor().getX() + Math.cos(angle) * dist);
                int z = (int) Math.floor(poi.anchor().getZ() + Math.sin(angle) * dist);
                BlockPos col = new BlockPos(x, poi.anchor().getY(), z);
                if (!level.hasChunkAt(col)) continue;
                BlockPos surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col);
                SupplyCrateVariant variant = SupplyCrateVariant.POI_VARIANTS[
                        rng.nextInt(SupplyCrateVariant.POI_VARIANTS.length)];
                var crate = new SupplyCrateEntity(HD2MissionEntities.SUPPLY_CRATE.get(), level);
                crate.setVariant(variant);
                crate.markPoiCrate();
                crate.setPos(surface.getX() + 0.5D, surface.getY() + 0.05D, surface.getZ() + 0.5D);
                crate.setYRot(rng.nextFloat() * 360.0F);
                if (level.addFreshEntity(crate)) placed++;
            }
            HD2Mission.logger().info("[POI] mission={} poi={} crates={}/{}",
                    layout.missionId(), poi.id(), placed, count);
        }
    }

    @SubscribeEvent
    public static void onUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            TRACKERS.remove(level.dimension());
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        TRACKERS.clear();
    }
}
