package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.PodState;
import com.myhd2.hd2mission.core.SupplyCrateVariant;
import com.myhd2.hd2mission.entity.DroppedWeaponEntity;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.entity.SupplyCrateEntity;
import com.myhd2.hd2mission.network.EnemyMarkPayload;
import com.myhd2.hd2mission.network.EnemyMarkPayload.Entry;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Authoritative server state for Q-key enemy tags and teammate confirmations.
 * Never retains Entity or Level strong references; expires every mark cleanly after 25 seconds.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class EnemyMarkServer {
    public static final long DURATION_TICKS = 25L * 20L;
    private static final double MAX_MARK_RANGE_SQ = 240.0D * 240.0D;
    private static final long RATE_LIMIT_TICKS = 4L;

    private static final class ActiveMark {
        final UUID enemyId;
        int entityId;
        final String name;
        final UUID markerId;
        final String markerTag;
        final boolean friendly;
        final long expiresAt;
        double x, y, z;
        final Map<UUID, String> confirmedBy = new LinkedHashMap<>();

        ActiveMark(UUID enemyId, int entityId, String name, UUID markerId, String markerTag,
                   boolean friendly, long expiresAt, double x, double y, double z) {
            this.enemyId = enemyId;
            this.entityId = entityId;
            this.name = name;
            this.markerId = markerId;
            this.markerTag = markerTag;
            this.friendly = friendly;
            this.expiresAt = expiresAt;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        Entry toEntry() {
            return new Entry(enemyId, entityId, x, y, z, name, markerId, markerTag,
                    List.copyOf(confirmedBy.values()), friendly);
        }
    }

    private static final Map<ResourceKey<Level>, Map<UUID, ActiveMark>> BY_LEVEL = new HashMap<>();
    private static final Map<ResourceKey<Level>, Map<UUID, Entry>> LAST_BROADCAST = new HashMap<>();
    private static final Map<UUID, Long> LAST_ACTION = new HashMap<>();
    private static final double MOVE_BROADCAST_THRESHOLD = 0.05D;

    private EnemyMarkServer() {}

    public static void handle(ServerPlayer sender, EnemyMarkPayload.Request req) {
        if (sender == null || !sender.isAlive() || sender.isSpectator()) return;
        ServerLevel level = sender.serverLevel();
        long now = level.getGameTime();
        Long prev = LAST_ACTION.get(sender.getUUID());
        if (prev != null && now - prev < RATE_LIMIT_TICKS) return;
        LAST_ACTION.put(sender.getUUID(), now);

        Entity raw = level.getEntity(req.entityId());
        if (raw instanceof PartEntity<?> part) raw = part.getParent();
        if (!isMarkableTarget(raw)) return;
        Entity target = raw;

        var marks = BY_LEVEL.computeIfAbsent(level.dimension(), ignored -> new LinkedHashMap<>());
        ActiveMark existing = marks.get(target.getUUID());
        String tag = resolvePlayerTag(level, sender);

        if (existing != null && now < existing.expiresAt) {
            // Already marked: teammates can confirm; self re-press is a no-op until expiry.
            if (!existing.markerId.equals(sender.getUUID())
                    && existing.confirmedBy.size() < EnemyMarkPayload.MAX_CONFIRMERS
                    && existing.confirmedBy.putIfAbsent(sender.getUUID(), tag) == null) {
                updatePosition(existing, target);
                broadcast(level, marks);
                playConfirmSound(level);
            }
            return;
        }

        // Creating a fresh mark requires target within range.
        if (sender.distanceToSqr(target) > MAX_MARK_RANGE_SQ) return;

        // Safety cap against unbounded allocation while keeping practical marks unlimited.
        if (marks.size() >= EnemyMarkPayload.MAX_SYNC_MARKS) {
            var it = marks.entrySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }

        double hy = markAnchorY(target);
        String name = targetDisplayName(target);
        if (name.length() > 48) name = name.substring(0, 48);
        boolean friendly = !(target instanceof LivingEntity);
        ActiveMark created = new ActiveMark(
                target.getUUID(), target.getId(), name,
                sender.getUUID(), tag, friendly, now + DURATION_TICKS,
                target.getX(), hy, target.getZ());
        marks.put(target.getUUID(), created);
        broadcast(level, marks);
        playMarkSound(level);
    }

    public static void removeMark(ServerLevel level, UUID entityUuid) {
        if (level == null || entityUuid == null) return;
        var marks = BY_LEVEL.get(level.dimension());
        if (marks == null || marks.isEmpty()) return;
        if (marks.remove(entityUuid) != null) {
            if (marks.isEmpty()) BY_LEVEL.remove(level.dimension());
            broadcast(level, marks);
        }
    }

    public static boolean isMarkableTarget(Entity entity) {
        if (entity == null || entity.isRemoved()) return false;
        if (entity instanceof LivingEntity le) return isMarkableEnemy(le);
        if (entity instanceof HellpodEntity pod) {
            PodState st = pod.podState();
            if (st != PodState.OPENING && st != PodState.DEPLOYED) return false;
            if (pod.isEquipmentPod()) return !pod.equipmentTaken();
            if (pod.getType() == HD2MissionEntities.SUPPLY.get()) {
                return !pod.supplyBroken() && pod.supplyMask() != 0;
            }
            return false;
        }
        if (entity instanceof DroppedWeaponEntity weapon) {
            return !weapon.picked() && !weapon.spent();
        }
        if (entity instanceof SupplyCrateEntity crate) {
            return !crate.picked();
        }
        return false;
    }

    public static double markAnchorY(Entity entity) {
        if (entity instanceof LivingEntity le) return headTopY(le) + 0.65D;
        if (entity instanceof HellpodEntity) return entity.getBoundingBox().maxY + 0.35D;
        return entity.getBoundingBox().maxY + 0.55D;
    }

    public static String targetDisplayName(Entity entity) {
        if (entity instanceof LivingEntity le) return enemyDisplayName(le);
        if (entity instanceof HellpodEntity pod) {
            if (pod.isEquipmentPod()) return EquipmentPodPayload.displayLabel(pod.equipmentGunId());
            return "补给舱";
        }
        if (entity instanceof DroppedWeaponEntity weapon) {
            return EquipmentPodPayload.displayLabel(weapon.gunId());
        }
        if (entity instanceof SupplyCrateEntity crate) {
            return crate.variant() == SupplyCrateVariant.STANDARD ? "补给盒" : crate.variant().displayName;
        }
        return entity.getDisplayName().getString();
    }

    public static boolean isMarkableEnemy(LivingEntity e) {
        if (e == null || !e.isAlive() || e.isRemoved() || e.isSpectator() || e instanceof Player) return false;
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        return (key != null && "hd2enemies".equals(key.getNamespace())) || e instanceof Enemy;
    }

    public static double headTopY(LivingEntity entity) {
        double maxY = entity.getBoundingBox().maxY;
        if (entity.isMultipartEntity()) {
            PartEntity<?>[] parts = entity.getParts();
            if (parts != null) {
                for (PartEntity<?> part : parts) {
                    if (part != null) maxY = Math.max(maxY, part.getBoundingBox().maxY);
                }
            }
        }
        return maxY;
    }

    public static String enemyDisplayName(LivingEntity entity) {
        var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (key != null && "hd2enemies".equals(key.getNamespace())) {
            return switch (key.getPath()) {
                case "scavenger" -> "清道夫";
                case "warrior" -> "武士虫";
                case "hive_guard" -> "虫巢卫士";
                case "behemoth_charger" -> "巨兽冲锋虫";
                case "bile_titan" -> "吐酸泰坦";
                default -> entity.getDisplayName().getString();
            };
        }
        return entity.getDisplayName().getString();
    }

    private static String resolvePlayerTag(ServerLevel level, ServerPlayer player) {
        String squadTag = TacticalServer.badgeTag(level, player.getUUID());
        if (squadTag != null && !squadTag.isEmpty()) return squadTag;
        // Fallback outside active mission roster: deterministic P1..P4 order in current dimension.
        List<ServerPlayer> sorted = new ArrayList<>(level.players());
        sorted.sort(Comparator.comparing(p -> p.getUUID().toString()));
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i).getUUID().equals(player.getUUID())) {
                return "P" + Math.min(i + 1, 4);
            }
        }
        return "P1";
    }

    private static void updatePosition(ActiveMark mark, Entity target) {
        mark.entityId = target.getId();
        mark.x = target.getX();
        mark.y = markAnchorY(target);
        mark.z = target.getZ();
    }

    private static void playMarkSound(ServerLevel level) {
        for (ServerPlayer p : level.players()) {
            p.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.45F, 1.75F);
        }
    }

    private static void playConfirmSound(ServerLevel level) {
        for (ServerPlayer p : level.players()) {
            p.playNotifySound(SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 0.55F, 1.45F);
        }
    }

    private static void broadcast(ServerLevel level, Map<UUID, ActiveMark> marks) {
        Map<UUID, Entry> snapshot = new LinkedHashMap<>();
        List<Entry> entries = new ArrayList<>(marks.size());
        for (var e : marks.entrySet()) {
            Entry entry = e.getValue().toEntry();
            snapshot.put(e.getKey(), entry);
            entries.add(entry);
        }
        LAST_BROADCAST.put(level.dimension(), snapshot);
        var pkt = new EnemyMarkPayload.Sync(entries);
        for (ServerPlayer p : level.players()) {
            if (p.connection != null && p.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(p, pkt);
            }
        }
    }

    private static void broadcastIfChanged(ServerLevel level, Map<UUID, ActiveMark> marks) {
        Map<UUID, Entry> previous = LAST_BROADCAST.get(level.dimension());
        if (previous == null || marksDiffer(previous, marks)) broadcast(level, marks);
    }

    /** Compares value snapshots only; never retains Entity references. */
    private static boolean marksDiffer(Map<UUID, Entry> previous, Map<UUID, ActiveMark> current) {
        if (previous.size() != current.size()) return true;
        for (var e : current.entrySet()) {
            Entry before = previous.get(e.getKey());
            if (before == null) return true;
            ActiveMark m = e.getValue();
            if (before.entityId() != m.entityId || before.friendly() != m.friendly
                    || !before.name().equals(m.name) || !before.markerId().equals(m.markerId)
                    || !before.markerTag().equals(m.markerTag)
                    || !before.confirmTags().equals(List.copyOf(m.confirmedBy.values()))
                    || Math.abs(before.x() - m.x) + Math.abs(before.y() - m.y) + Math.abs(before.z() - m.z) > MOVE_BROADCAST_THRESHOLD) {
                return true;
            }
        }
        return false;
    }

    private static void syncToPlayer(ServerPlayer player) {
        if (player.connection == null || !player.connection.isAcceptingMessages()) return;
        var marks = BY_LEVEL.get(player.serverLevel().dimension());
        List<Entry> entries = new ArrayList<>();
        if (marks != null) {
            for (ActiveMark m : marks.values()) entries.add(m.toEntry());
        }
        PacketDistributor.sendToPlayer(player, new EnemyMarkPayload.Sync(entries));
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var marks = BY_LEVEL.get(level.dimension());
        if (marks == null || marks.isEmpty()) {
            if (LAST_BROADCAST.containsKey(level.dimension()) && !LAST_BROADCAST.get(level.dimension()).isEmpty())
                broadcast(level, Map.of());
            return;
        }
        long now = level.getGameTime();
        if (now % 5 != 0) return;

        boolean removed = false;
        var it = marks.entrySet().iterator();
        while (it.hasNext()) {
            ActiveMark m = it.next().getValue();
            Entity e = level.getEntity(m.enemyId);
            if (now >= m.expiresAt || !isMarkableTarget(e)) {
                it.remove();
                removed = true;
            } else {
                updatePosition(m, e);
            }
        }
        if (marks.isEmpty()) {
            BY_LEVEL.remove(level.dimension());
            if (removed) broadcast(level, Map.of());
            return;
        }
        broadcastIfChanged(level, marks);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        removeMark(level, event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) syncToPlayer(p);
    }

    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) syncToPlayer(p);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_ACTION.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            BY_LEVEL.remove(level.dimension());
            LAST_BROADCAST.remove(level.dimension());
        }
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        BY_LEVEL.clear();
        LAST_BROADCAST.clear();
        LAST_ACTION.clear();
    }
}
