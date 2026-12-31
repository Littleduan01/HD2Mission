package com.myhd2.hd2mission.server;

import com.mojang.authlib.GameProfile;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.armory.Outfit;
import com.myhd2.hd2weapons.combat.HD2BlastEvent;
import com.myhd2.hd2weapons.stratagem.StratagemService;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Soft optional integration with Sable: Ragdolls (mod id: {@code sable_player_ragdoll}, Apache-2.0).
 *
 * <p>Uses a per-player impact buildup gauge (0..100). Every non-silent HD2 explosion shockwave
 * (380mm, OPS, EAT-411, Ultimatum, grenades, GL-21, GP-31, AC-7, plasma, etc.) and Terminid
 * hit adds buildup scaled by strength & proximity. Reaching 100 resets the gauge and launches
 * the player with real Sable velocity units (m/s) so they fly back and roll across the ground.
 *
 * <p>Blast impulses are deferred 1 tick to {@link PlayerTickEvent.Post} so lethal blasts kill the
 * player cleanly instead of spawning a ragdoll first.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class SableRagdollBridge {

    private static final String MOD_ID = "sable_player_ragdoll";
    private static final String TERMINID_NAMESPACE = "hd2enemies";

    /** Impact buildup required to trigger a ragdoll. */
    public static final double RAGDOLL_THRESHOLD = 100.0D;
    /** Delay after the last hit before buildup begins to decay. */
    private static final long DECAY_GRACE_TICKS = 30L;
    /** Buildup decay rate once grace expires (points per tick = 15/sec). */
    private static final double DECAY_PER_TICK = 0.75D;

    private static final long COOLDOWN_TICKS = 30L;
    /** Sable despawn rules: stay in ragdoll long enough to fly, bounce, and roll. */
    private static final int MIN_SETTLE_TICKS = 35;
    private static final int MAX_RAGDOLL_TICKS = 90;
    private static final double SETTLE_SPEED_MPS = 0.90D;

    private static final class Gauge {
        double value;
        long lastHitTick;
    }

    private record PendingImpulse(double buildup, Vec3 velocity, long tick, String reason) {}
    private static final class PendingArmor {
        final Object snapshot;
        int triesLeft;
        PendingArmor(Object snapshot, int triesLeft) { this.snapshot = snapshot; this.triesLeft = triesLeft; }
    }
    private static final class PendingCorpse {
        final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim;
        final UUID corpseId;
        final Object snapshot;
        int delayTicks;
        PendingCorpse(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim,
                      UUID corpseId, Object snapshot, int delayTicks) {
            this.dim = dim; this.corpseId = corpseId; this.snapshot = snapshot; this.delayTicks = delayTicks;
        }
    }

    private static final Map<UUID, Gauge> GAUGES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_TRIGGER = new ConcurrentHashMap<>();
    private static final Map<UUID, PendingImpulse> PENDING_BLAST = new ConcurrentHashMap<>();
    private static final Map<UUID, PendingArmor> PENDING_ARMOR = new ConcurrentHashMap<>();
    private static final List<PendingCorpse> PENDING_CORPSES = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static volatile boolean initialized;
    private static volatile boolean available;
    private static Method apiLaunch;
    private static Method apiIsRagdolled;
    private static Method apiActiveSession;
    private static Method apiTorsoId;
    private static Method apiApplySnapshot;
    private static Method apiSpawnPlayerless;
    private static Method apiDetachActive;
    private static Method apiSetCorpse;
    private static Object corpseRule;
    private static Constructor<?> snapshotCtor;
    private static Object cachedOptions;
    private static final int CORPSE_LIFETIME_TICKS = 20 * 60 * 5; // 5 minutes

    private SableRagdollBridge() {}

    private static boolean ensureInit() {
        if (initialized) {
            return available;
        }
        synchronized (SableRagdollBridge.class) {
            if (initialized) {
                return available;
            }
            if (!ModList.get().isLoaded(MOD_ID)) {
                initialized = true;
                available = false;
                return false;
            }
            try {
                Class<?> apiClass = Class.forName("dev.leo.sableplayerragdoll.api.RagdollAPI");
                Class<?> optsClass = Class.forName("dev.leo.sableplayerragdoll.api.RagdollLaunchOptions");
                Class<?> builderClass = Class.forName("dev.leo.sableplayerragdoll.api.RagdollLaunchOptions$Builder");
                Class<?> condClass = Class.forName("dev.leo.sableplayerragdoll.api.DespawnCondition");

                apiLaunch = apiClass.getMethod("launch", ServerPlayer.class, Vec3.class, optsClass);
                apiIsRagdolled = apiClass.getMethod("isRagdolled", ServerPlayer.class);
                apiActiveSession = apiClass.getMethod("activeSession", ServerPlayer.class);
                apiTorsoId = apiClass.getMethod("torsoSubLevelId", UUID.class);
                Class<?> snapshotClass = Class.forName("dev.leo.sableplayerragdoll.api.RagdollEquipmentSnapshot");
                apiApplySnapshot = apiClass.getMethod("applyEquipmentSnapshot",
                        ServerLevel.class, UUID.class, snapshotClass);
                snapshotCtor = snapshotClass.getConstructor(Map.class, Map.class, Map.class);
                Class<?> ruleClass = Class.forName("dev.leo.sableplayerragdoll.api.PlayerlessDespawnRule");
                corpseRule = ruleClass.getMethod("afterTicks", int.class).invoke(null, CORPSE_LIFETIME_TICKS);
                apiSpawnPlayerless = apiClass.getMethod("spawnPlayerless",
                        ServerLevel.class, Vec3.class, double.class, GameProfile.class, Vec3.class, ruleClass);
                apiDetachActive = apiClass.getMethod("detachActive", ServerPlayer.class, ruleClass);
                apiSetCorpse = apiClass.getMethod("setCorpse", ServerLevel.class, UUID.class, boolean.class);

                Method afterTicks = condClass.getMethod("afterTicks", int.class);
                Method belowSpeedAfterTicks = condClass.getMethod("belowSpeedAfterTicks", double.class, int.class);
                Method any = condClass.getMethod("any", java.lang.reflect.Array.newInstance(condClass, 0).getClass());

                Object maxCond = afterTicks.invoke(null, MAX_RAGDOLL_TICKS);
                Object settleCond = belowSpeedAfterTicks.invoke(null, SETTLE_SPEED_MPS, MIN_SETTLE_TICKS);
                Object arr = java.lang.reflect.Array.newInstance(condClass, 2);
                java.lang.reflect.Array.set(arr, 0, maxCond);
                java.lang.reflect.Array.set(arr, 1, settleCond);
                Object despawnCond = any.invoke(null, arr);

                Object builder = optsClass.getMethod("builder").invoke(null);
                builderClass.getMethod("autoSeat", boolean.class).invoke(builder, true);
                builderClass.getMethod("lockDismount", boolean.class).invoke(builder, true);
                builderClass.getMethod("despawnConditions", List.class).invoke(builder, List.of(despawnCond));
                cachedOptions = builderClass.getMethod("build").invoke(builder);

                available = true;
                HD2Mission.logger().info(
                        "[HD2Mission] Sable Ragdolls bridge active (threshold={}, max={}t, settle={}t@{} m/s)",
                        RAGDOLL_THRESHOLD, MAX_RAGDOLL_TICKS, MIN_SETTLE_TICKS, SETTLE_SPEED_MPS);
            } catch (Throwable t) {
                available = false;
                HD2Mission.logger().warn("[HD2Mission] Sable Ragdolls bridge failed to bind: {}", t.toString());
            }
            initialized = true;
            return available;
        }
    }

    private static double decayedValue(Gauge gauge, long now) {
        long elapsed = now - gauge.lastHitTick;
        if (elapsed <= DECAY_GRACE_TICKS) {
            return gauge.value;
        }
        return Math.max(0.0D, gauge.value - (elapsed - DECAY_GRACE_TICKS) * DECAY_PER_TICK);
    }

    /** Add impact buildup; triggers ragdoll and resets gauge once it reaches RAGDOLL_THRESHOLD. */
    private static boolean addImpact(ServerPlayer player, double amount, Vec3 velocityMps, String reason) {
        if (amount <= 0.0D || player == null || player.isDeadOrDying() || player.isSpectator()
                || player.isCreative() || InitialMissionInsertion.locked(player)
                || MissionLifeServer.hasSpawnProtection(player.getUUID())) {
            return false;
        }
        if (!ensureInit()) {
            return false;
        }
        long now = player.level().getGameTime();
        Long last = LAST_TRIGGER.get(player.getUUID());
        if (last != null && now - last < COOLDOWN_TICKS) {
            return false;
        }
        try {
            if (Boolean.TRUE.equals(apiIsRagdolled.invoke(null, player))) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }

        Gauge gauge = GAUGES.computeIfAbsent(player.getUUID(), k -> new Gauge());
        double current = decayedValue(gauge, now);
        double next = current + amount;
        gauge.lastHitTick = now;

        if (next < RAGDOLL_THRESHOLD) {
            gauge.value = next;
            if (next >= 20.0D) {
                player.displayClientMessage(
                        Component.literal(String.format("失衡值 %d/100", (int) Math.round(next))), true);
            }
            return false;
        }

        gauge.value = 0.0D;
        LAST_TRIGGER.put(player.getUUID(), now);
        try {
            apiLaunch.invoke(null, player, velocityMps, cachedOptions);
            // Drop any held stratagem ball live right where the player was hit (classic HD2!).
            StratagemService.dropHeldBeacon(player);
            // Sync Helldiver outfit + blood metadata onto the ragdoll parts for client YSM rendering.
            scheduleArmorSync(player, FieldMedic.bloodLevel(player));
            HD2Mission.logger().info(
                    "[HD2Mission] ragdoll triggered player={} buildup={}/{} reason={} vel=({}, {}, {}) m/s",
                    player.getGameProfile().getName(),
                    String.format("%.1f", next), (int) RAGDOLL_THRESHOLD, reason,
                    String.format("%.1f", velocityMps.x),
                    String.format("%.1f", velocityMps.y),
                    String.format("%.1f", velocityMps.z));
            return true;
        } catch (Throwable t) {
            HD2Mission.logger().warn("[HD2Mission] ragdoll launch failed for {}: {}", reason, t.toString());
            return false;
        }
    }

    /**
     * Immediately launch the player into a Sable ragdoll when diving from a height of >= 2 blocks.
     * Resets any accumulated impact buildup and drops any held live stratagem beacon.
     */
    public static boolean triggerDiveRagdoll(ServerPlayer player, Vec3 velocityMps, double dropBlocks) {
        if (player == null || player.isDeadOrDying() || player.isSpectator()
                || player.getAbilities().flying || InitialMissionInsertion.locked(player)
                || MissionLifeServer.hasSpawnProtection(player.getUUID())) {
            return false;
        }
        if (!ensureInit()) {
            return false;
        }
        long now = player.level().getGameTime();
        Long last = LAST_TRIGGER.get(player.getUUID());
        if (last != null && now - last < COOLDOWN_TICKS) {
            return false;
        }
        try {
            if (Boolean.TRUE.equals(apiIsRagdolled.invoke(null, player))) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }

        Gauge gauge = GAUGES.computeIfAbsent(player.getUUID(), k -> new Gauge());
        gauge.value = 0.0D;
        gauge.lastHitTick = now;
        LAST_TRIGGER.put(player.getUUID(), now);
        try {
            apiLaunch.invoke(null, player, velocityMps, cachedOptions);
            StratagemService.dropHeldBeacon(player);
            scheduleArmorSync(player, FieldMedic.bloodLevel(player));
            HD2Mission.logger().info(
                    "[HD2Mission] dive ragdoll triggered player={} drop={}m vel=({}, {}, {}) m/s",
                    player.getGameProfile().getName(),
                    String.format("%.2f", dropBlocks),
                    String.format("%.1f", velocityMps.x),
                    String.format("%.1f", velocityMps.y),
                    String.format("%.1f", velocityMps.z));
            return true;
        } catch (Throwable t) {
            HD2Mission.logger().warn("[HD2Mission] dive ragdoll launch failed: {}", t.toString());
            return false;
        }
    }

    public static void spawnCorpse(ServerPlayer player) {
        spawnCorpse(player, FieldMedic.bloodLevel(player));
    }

    /**
     * Leave a physical ragdoll corpse where a Helldiver dies (with their synchronized Helldiver
     * YSM outfit & frozen death-time blood metadata). If already ragdolled, detaches seamlessly.
     */
    public static void spawnCorpse(ServerPlayer player, int deathBlood) {
        if (player == null || !ensureInit() || apiSpawnPlayerless == null || corpseRule == null) {
            return;
        }
        try {
            ServerLevel level = player.serverLevel();
            Object session = null;
            if (Boolean.TRUE.equals(apiIsRagdolled.invoke(null, player)) && apiDetachActive != null) {
                session = apiDetachActive.invoke(null, player, corpseRule);
            }
            if (session == null) {
                // Give a small backward/horizontal collapse impulse so the corpse actually tips over
                // and lies flat on the ground instead of spawning upright with (0, -0.07, 0).
                Vec3 dm = player.getDeltaMovement();
                Vec3 look = player.getLookAngle();
                Vec3 back = new Vec3(-look.x, 0.0D, -look.z);
                if (back.lengthSqr() < 1.0E-4D) back = new Vec3(0.0D, 0.0D, 1.0D);
                else back = back.normalize();
                double vx = Math.clamp(dm.x * 20.0D, -18.0D, 18.0D) + back.x * 4.5D;
                double vz = Math.clamp(dm.z * 20.0D, -18.0D, 18.0D) + back.z * 4.5D;
                double vy = Math.clamp(dm.y * 20.0D, -2.0D, 6.0D) + 2.2D;
                Vec3 vel = new Vec3(vx, vy, vz);
                session = apiSpawnPlayerless.invoke(null, level, player.position(),
                        (double) player.getYRot(), player.getGameProfile(), vel, corpseRule);
            }
            if (session == null) {
                return;
            }
            Method idMethod = session.getClass().getDeclaredMethod("id");
            idMethod.setAccessible(true);
            UUID corpseId = (UUID) idMethod.invoke(session);
            if (corpseId == null) {
                return;
            }
            Object snapshot = buildArmorSnapshot(player, deathBlood);
            // spawnPlayerless assembles parts asynchronously (log showed parts=1 on spawn tick).
            // Defer setCorpse + applyEquipmentSnapshot 4 ticks so all 6 body parts exist first.
            PENDING_CORPSES.add(new PendingCorpse(level.dimension(), corpseId, snapshot, 4));
            HD2Mission.logger().info("[HD2Mission] corpse queued player={} id={} blood={}",
                    player.getGameProfile().getName(), corpseId, deathBlood);
        } catch (Throwable t) {
            HD2Mission.logger().warn("[HD2Mission] corpse spawn failed: {}", t.toString());
        }
    }

    /**
     * Build a visual-only armor snapshot matching the player's HD2 Outfit (never mutates inventory),
     * tagged with hd2_helmet / hd2_armor / hd2_cape outfit IDs on CHEST for client YSM rendering.
     */
    private static Object buildArmorSnapshot(ServerPlayer player, int bloodLevel) {
        if (snapshotCtor == null) {
            return null;
        }
        try {
            Outfit outfit = Outfit.read(StarDeckBridge.profile(player, "armory", null));
            if (outfit == null) outfit = Outfit.DEFAULT;
            int bodyRgb = outfit.scout() ? 0x4E5B3E : 0x202328;
            int accentRgb = outfit.scout() ? 0xC8B44B : 0xE7B924;

            ItemStack chest = armorOrDyed(player, EquipmentSlot.CHEST, Items.LEATHER_CHESTPLATE, accentRgb);
            final String h = outfit.helmet(), a = outfit.armor(), c = outfit.cape();
            // do not smuggle hd2_blood in chest NBT; client looks up FieldBodyClient blood map.
            CustomData.update(DataComponents.CUSTOM_DATA, chest, tag -> {
                tag.putString("hd2_helmet", h);
                tag.putString("hd2_armor", a);
                tag.putString("hd2_cape", c);
            });

            Map<EquipmentSlot, ItemStack> items = new EnumMap<>(EquipmentSlot.class);
            items.put(EquipmentSlot.HEAD, armorOrDyed(player, EquipmentSlot.HEAD, Items.LEATHER_HELMET, bodyRgb));
            items.put(EquipmentSlot.CHEST, chest);
            items.put(EquipmentSlot.LEGS, armorOrDyed(player, EquipmentSlot.LEGS, Items.LEATHER_LEGGINGS, bodyRgb));
            items.put(EquipmentSlot.FEET, armorOrDyed(player, EquipmentSlot.FEET, Items.LEATHER_BOOTS, 0x16181C));

            return snapshotCtor.newInstance(items, Map.of(), Map.of());
        } catch (Throwable t) {
            HD2Mission.logger().warn("[HD2Mission] ragdoll armor snapshot skipped: {}", t.toString());
            return null;
        }
    }

    private static void scheduleArmorSync(ServerPlayer player, int bloodLevel) {
        if (apiApplySnapshot == null || apiActiveSession == null) {
            return;
        }
        Object snapshot = buildArmorSnapshot(player, bloodLevel);
        if (snapshot != null && !tryApplyArmor(player, snapshot)) {
            PENDING_ARMOR.put(player.getUUID(), new PendingArmor(snapshot, 12));
        }
    }

    private static ItemStack armorOrDyed(ServerPlayer player, EquipmentSlot slot,
                                         net.minecraft.world.item.Item fallback, int rgb) {
        ItemStack worn = player.getItemBySlot(slot);
        if (!worn.isEmpty()) {
            return worn.copy();
        }
        ItemStack stack = new ItemStack(fallback);
        stack.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb, false));
        return stack;
    }

    private static boolean tryApplyArmor(ServerPlayer player, Object snapshot) {
        try {
            Object session = apiActiveSession.invoke(null, player);
            if (session == null) {
                return false;
            }
            // MUST use session.subLevel().getUniqueId() (the ragdoll's real root id, e.g. 62ad9004).
            // Earlier we called torsoSubLevelId(player.getUUID()) which returned the player UUID instead!
            Method subLevelMethod = session.getClass().getDeclaredMethod("subLevel");
            subLevelMethod.setAccessible(true);
            Object subLevel = subLevelMethod.invoke(session);
            if (subLevel == null) {
                return false;
            }
            UUID rootId = (UUID) subLevel.getClass().getMethod("getUniqueId").invoke(subLevel);
            if (rootId == null) {
                return false;
            }
            apiApplySnapshot.invoke(null, player.serverLevel(), rootId, snapshot);
            HD2Mission.logger().info("[HD2Mission] ragdoll armor snapshot applied player={} root={}",
                    player.getGameProfile().getName(), rootId);
            return true;
        } catch (Throwable t) {
            HD2Mission.logger().warn("[HD2Mission] applyEquipmentSnapshot retry/skip: {}", t.toString());
            return false;
        }
    }

    @SubscribeEvent
    public static void onBlast(HD2BlastEvent event) {
        if (event.silent() || !ModList.get().isLoaded(MOD_ID)) {
            return;
        }
        ServerLevel level = event.level();
        if (level == null || event.radius() <= 0.0F || event.damage() <= 0.0F) {
            return;
        }
        boolean heavy = event.damage() >= 1000.0F || event.radius() >= 10.0F || event.demolitionForce() >= 40;
        boolean medium = !heavy && (event.damage() >= 150.0F || event.radius() >= 3.5F || event.demolitionForce() >= 30);

        double reach = Math.min(28.0D, Math.max(event.radius() * 1.25D, 4.5D));
        double baseBuildup = heavy ? 145.0D : (medium ? 115.0D : 50.0D);

        Vec3 centre = event.centre();
        AABB box = new AABB(centre, centre).inflate(reach);
        long now = level.getGameTime();

        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class, box)) {
            double dist = Math.sqrt(player.getBoundingBox().distanceToSqr(centre));
            if (dist > reach) {
                continue;
            }
            double falloff = Math.clamp(1.0D - dist / reach, 0.15D, 1.0D);
            double added = baseBuildup * falloff;

            Vec3 diff = player.position().subtract(centre);
            Vec3 flat = new Vec3(diff.x, 0.0D, diff.z);
            if (flat.lengthSqr() < 1.0E-4D) {
                flat = new Vec3(level.random.nextDouble() - 0.5D, 0.0D, level.random.nextDouble() - 0.5D);
            }
            // Sable Ragdolls launch velocity is in meters per second (m/s), NOT blocks/tick.
            double horiz = heavy ? (16.0D + 12.0D * falloff)
                    : (medium ? (11.0D + 9.0D * falloff) : (8.0D + 5.0D * falloff));
            double up = heavy ? (7.0D + 5.0D * falloff)
                    : (medium ? (5.0D + 3.5D * falloff) : (4.0D + 2.0D * falloff));
            Vec3 vel = flat.normalize().scale(horiz).add(0.0D, up, 0.0D);

            String reason = "blast:r=" + String.format("%.1f", event.radius());
            PENDING_BLAST.merge(player.getUUID(), new PendingImpulse(added, vel, now, reason),
                    (a, b) -> new PendingImpulse(
                            a.buildup() + b.buildup(),
                            b.velocity().lengthSqr() >= a.velocity().lengthSqr() ? b.velocity() : a.velocity(),
                            b.tick(), b.reason()));
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        PendingArmor armor = PENDING_ARMOR.get(player.getUUID());
        if (armor != null) {
            if (player.isDeadOrDying() || tryApplyArmor(player, armor.snapshot) || --armor.triesLeft <= 0) {
                PENDING_ARMOR.remove(player.getUUID());
            }
        }
        PendingImpulse pending = PENDING_BLAST.remove(player.getUUID());
        if (pending == null || player.isDeadOrDying()) {
            return;
        }
        if (player.level().getGameTime() - pending.tick() <= 2L) {
            addImpact(player, pending.buildup(), pending.velocity(), pending.reason());
        }
    }

    @SubscribeEvent
    public static void onDamage(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !ModList.get().isLoaded(MOD_ID)) {
            return;
        }
        Entity attacker = event.getSource().getEntity();
        if (attacker == null) {
            return;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(attacker.getType());
        if (id == null || !TERMINID_NAMESPACE.equals(id.getNamespace())) {
            return;
        }
        String path = id.getPath();
        double buildup;
        double horiz;
        double up;
        if (path.contains("charger")) {
            buildup = 120.0D;
            horiz = 20.0D;
            up = 8.0D;
        } else if (path.contains("titan")) {
            buildup = 120.0D;
            horiz = 18.0D;
            up = 8.5D;
        } else if (path.contains("warrior") || path.contains("hive_guard")) {
            buildup = 30.0D;
            horiz = 10.5D;
            up = 4.8D;
        } else {
            buildup = 14.0D;
            horiz = 8.5D;
            up = 4.0D;
        }

        Vec3 diff = player.position().subtract(attacker.position());
        Vec3 flat = new Vec3(diff.x, 0.0D, diff.z);
        if (flat.lengthSqr() < 1.0E-4D) {
            Vec3 look = attacker.getLookAngle();
            flat = new Vec3(look.x, 0.0D, look.z);
        }
        if (flat.lengthSqr() < 1.0E-4D) {
            flat = new Vec3(0.0D, 0.0D, 1.0D);
        }
        Vec3 vel = flat.normalize().scale(horiz).add(0.0D, up, 0.0D);
        addImpact(player, buildup, vel, "enemy:" + path);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        GAUGES.remove(id);
        LAST_TRIGGER.remove(id);
        PENDING_BLAST.remove(id);
        PENDING_ARMOR.remove(id);
    }

    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (PENDING_CORPSES.isEmpty()) {
            return;
        }
        var server = event.getServer();
        for (PendingCorpse pc : List.copyOf(PENDING_CORPSES)) {
            if (--pc.delayTicks > 0) {
                continue;
            }
            PENDING_CORPSES.remove(pc);
            ServerLevel level = server.getLevel(pc.dim);
            if (level == null) {
                continue;
            }
            try {
                if (apiSetCorpse != null) {
                    apiSetCorpse.invoke(null, level, pc.corpseId, true);
                }
                if (pc.snapshot != null && apiApplySnapshot != null) {
                    apiApplySnapshot.invoke(null, level, pc.corpseId, pc.snapshot);
                }
                HD2Mission.logger().info("[HD2Mission] corpse finalized (flag+armor) id={}", pc.corpseId);
            } catch (Throwable t) {
                HD2Mission.logger().warn("[HD2Mission] corpse finalize failed id={}: {}", pc.corpseId, t.toString());
            }
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppedEvent event) {
        GAUGES.clear();
        LAST_TRIGGER.clear();
        PENDING_BLAST.clear();
        PENDING_ARMOR.clear();
        PENDING_CORPSES.clear();
    }
}
