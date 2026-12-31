package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.*;
import com.myhd2.hd2mission.entity.DroppedWeaponEntity;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.registry.HD2MissionEntities;
import com.myhd2.hd2weapons.data.HD2WeaponDefinition.WeaponSlot;
import com.myhd2.hd2weapons.data.HD2WeaponRegistry;
import com.myhd2.hd2weapons.data.MagazinePolicy;
import com.myhd2.hd2weapons.data.SupplyItems;
import com.myhd2.hd2weapons.stratagem.*;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.item.MagazineItem;
import com.tacz.guns.resource.pojo.data.gun.FeedType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.myhd2.hd2weapons.stratagem.StratagemRejectReason.NONE;
import static com.myhd2.hd2weapons.stratagem.StratagemRejectReason.NO_VALID_TARGET;

/**
 * Support weapon equipment transport pod (HELLPOD_EquipmentTransport.bbmodel).
 * Handles all hd2weapons:support_* utility stratagems -> drops one permanent pod carrying
 * the requested HD2 support weapon mounted vertically on its blue laminated panel.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class EquipmentPodPayload implements HellpodPayload {
    public static final String TYPE = "hd2mission:support_equipment";
    /** Fixed hotbar slot 3 (index 2) for the single carried support weapon. */
    public static final int SUPPORT_SLOT = 2;
    private static final int DROP_PICKUP_DELAY_TICKS = 40;
    private static final String SUPPORT_PREFIX = "support_";
    private static final ResourceLocation EAT411_ID = ResourceLocation.fromNamespaceAndPath("zeta", "eat411");
    private static final long EAT411_DROP_DELAY_TICKS = 10L;
    /** Pending disposable EAT-411 auto-drops (player UUID -> earliest drop gameTime). */
    private static final Map<UUID, Long> PENDING_EAT411_DROP = new ConcurrentHashMap<>();
    /** Lightweight map markers (no Entity/World refs): dim -> (podOrEntityUUID -> Equipment marker). */
    private static final Map<ResourceKey<Level>, Map<UUID, com.myhd2.hd2mission.field.TacticalMap.Equipment>> MARKERS =
            new ConcurrentHashMap<>();

    public static void trackMarker(ServerLevel level, UUID id, int x, int z, String label) {
        trackMarker(level, id, x, z, label, "");
    }

    public static void trackMarker(ServerLevel level, UUID id, int x, int z, String label, String icon) {
        if (level == null || id == null || !MissionLifeServer.isMissionWorld(level)) return;
        var map = MARKERS.computeIfAbsent(level.dimension(), k -> new ConcurrentHashMap<>());
        if (!map.containsKey(id) && map.size() >= com.myhd2.hd2mission.field.TacticalMap.EQUIPMENT_CAP) return;
        String safe = (label == null || label.isEmpty()) ? "支援武器"
                : label.substring(0, Math.min(32, label.length()));
        String safeIcon = icon == null ? "" : icon.substring(0, Math.min(48, icon.length()));
        map.put(id, new com.myhd2.hd2mission.field.TacticalMap.Equipment(x, z, safe, safeIcon));
    }

    public static void removeMarker(ResourceKey<Level> dim, UUID id) {
        if (dim == null || id == null) return;
        var map = MARKERS.get(dim);
        if (map != null) {
            map.remove(id);
            if (map.isEmpty()) MARKERS.remove(dim);
        }
    }

    public static void clearLevelMarkers(ResourceKey<Level> dim) {
        if (dim != null) MARKERS.remove(dim);
    }

    public static void clearAllMarkers() {
        MARKERS.clear();
    }

    public static java.util.List<com.myhd2.hd2mission.field.TacticalMap.Equipment> markers(ServerLevel level) {
        if (level == null) return java.util.List.of();
        var map = MARKERS.get(level.dimension());
        if (map == null || map.isEmpty()) return java.util.List.of();
        var out = new java.util.ArrayList<com.myhd2.hd2mission.field.TacticalMap.Equipment>(
                Math.min(map.size(), com.myhd2.hd2mission.field.TacticalMap.EQUIPMENT_CAP));
        for (var m : map.values()) {
            out.add(m);
            if (out.size() >= com.myhd2.hd2mission.field.TacticalMap.EQUIPMENT_CAP) break;
        }
        return out;
    }

    public static String displayLabel(String gunIdRaw) {
        if (SupplyPackServer.CARGO.equals(gunIdRaw)) return "BP-6「蜂巢」补给背包";
        ResourceLocation id = gunIdRaw == null ? null : ResourceLocation.tryParse(gunIdRaw);
        if (id == null) return "支援武器";
        return HD2WeaponRegistry.get(id).map(d -> d.displayName()).orElse(id.getPath());
    }

    public static final Map<String, String> SUPPORT_TO_GUN = Map.ofEntries(
            Map.entry("support_ac7",     "zeta:ac7"),
            Map.entry("support_apw1",    "zeta:apw1"),
            Map.entry("support_eat411",  "zeta:eat411"),
            Map.entry("support_gl21",    "zeta:gl21"),
            Map.entry("support_gr8",     "zeta:gr8"),
            Map.entry("support_las98",   "zeta:las98"),
            Map.entry("support_m1000",   "zeta:m1000"),
            Map.entry("support_m105",    "zeta:m105"),
            Map.entry("support_m206",    "zeta:m206"),
            Map.entry("support_mgx42",   "zeta:mgx42"),
            Map.entry("support_plas45",  "zeta:plas45"),
            Map.entry("support_quasar",  "zeta:quasar"),
            Map.entry("support_railgun", "zeta:railgun"),
            Map.entry("support_rl77",    "zeta:rl77"),
            Map.entry("support_s11",     "zeta:s11")
    );

    public static ResourceLocation gunForStratagem(ResourceLocation id) {
        if (id == null || !"hd2weapons".equals(id.getNamespace())) return null;
        String path = id.getPath();
        if ("bp6_hive".equals(path)) return ResourceLocation.parse(SupplyPackServer.CARGO);
        if (!path.startsWith(SUPPORT_PREFIX)) return null;
        String gun = SUPPORT_TO_GUN.get(path);
        return gun == null ? null : ResourceLocation.tryParse(gun);
    }

    private static ServerLevel resolveLevel(String key) {
        var server = ServerLifecycleHooks.getCurrentServer();
        var location = ResourceLocation.tryParse(key);
        return server == null || location == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, location));
    }

    private static boolean eligibleCaller(ServerLevel level, ServerPlayer p) {
        if (p == null || !p.isAlive() || p.isSpectator() || p.level() != level) return false;
        if (MissionLifeServer.isMissionWorld(level)) {
            return !InitialMissionInsertion.locked(p);
        }
        return true;
    }

    @SubscribeEvent
    public static void land(StratagemUtilityLandingEvent e) {
        ResourceLocation gunId = gunForStratagem(e.stratagemId());
        if (gunId == null || e.rejection() != NONE) return;
        var level = e.level();
        var caller = level.getServer().getPlayerList().getPlayer(e.callerId());
        if (!eligibleCaller(level, caller)) {
            e.reject(NO_VALID_TARGET);
        }
    }

    @SubscribeEvent
    public static void resolve(StratagemUtilityResolveEvent e) {
        ResourceLocation gunId = gunForStratagem(e.stratagemId());
        if (gunId == null) return;
        var level = resolveLevel(e.dimensionKey());
        UUID id = e.callInstanceId();
        if (level == null || id == null || e.rejection() != NONE) {
            HD2Mission.logger().warn("[Equipment] resolve rejected early: id={} gun={} level={} rej={}",
                    id, gunId, level != null, e.rejection());
            e.reject(NO_VALID_TARGET);
            return;
        }
        // Do NOT re-check FieldMedic.canInteract(caller) here: the beacon already passed land()
        // 7.75 s ago, and a mid-combat stim/dive/hurt must never silently cancel an inbound pod.
        var mission = MissionLifeServer.peek(level);
        double altitude = mission != null ? mission.config().podSpawnAltitude() : 64.0D;
        int attempts = mission != null ? mission.config().safeLandingAttempts() : 8;
        long timeout = mission != null ? mission.config().podTimeoutTicks() : 400L;
        try {
            var beacon = new LandingPoint(e.x(), e.y(), e.z());
            LandingPoint landing = null;
            try {
                // Land right on the thrown beacon when that spot passes safety; otherwise pick the
                // nearest verified safe column instead of launching onto an edge slab and aborting on impact.
                var direct = MissionLandingSafety.directSurface(level, beacon);
                if (MissionLandingSafety.isSafe(level, direct, 0)) {
                    landing = direct;
                }
            } catch (RuntimeException ignored) {
                // Fall back to spiral search below.
            }
            if (landing == null) {
                landing = MissionLandingSafety.insertionColumn(level, beacon, attempts, altitude)
                        .orElse(beacon);
            }
            var descriptor = new HellpodPayloadDescriptor(TYPE, id, Map.of("gunId", gunId.toString()));
            HellpodService.launch(level, id, e.callerId(), landing, altitude, attempts, timeout, descriptor);
            trackMarker(level, id, (int) Math.floor(landing.x()), (int) Math.floor(landing.z()),
                    displayLabel(gunId.toString()), gunId.toString());
            HD2Mission.logger().info("[Equipment] request={} gun={} phase=inbound at={} beacon={}", id, gunId, landing, beacon);
        } catch (RuntimeException ex) {
            e.reject(NO_VALID_TARGET);
            HD2Mission.logger().warn("[Equipment] request={} gun={} denied: {}", id, gunId, ex.toString());
        }
    }

    @Override
    public boolean validateBeforeLaunch(HellpodContext ctx) {
        var level = resolveLevel(ctx.missionKey());
        return level != null && TYPE.equals(ctx.descriptor().typeId())
                && ctx.descriptor().data().containsKey("gunId");
    }

    @Override
    public boolean deploy(HellpodContext ctx) {
        var level = resolveLevel(ctx.missionKey());
        if (level == null) return false;
        var pod = HellpodService.findPod(level, ctx.podInstanceId());
        if (pod == null) return false;
        pod.restoreSupport(level);
        String gunId = ctx.descriptor().data().get("gunId");
        trackMarker(level, ctx.podInstanceId(), pod.getBlockX(), pod.getBlockZ(),
                displayLabel(gunId), gunId);
        // Never abort and delete an already-landed pod due to a minor edge/slab mismatch on impact.
        HD2Mission.logger().info("[Equipment] request={} gun={} phase=deployed",
                ctx.podInstanceId(), ctx.descriptor().data().get("gunId"));
        return true;
    }

    @Override
    public void abort(HellpodContext ctx) {
        var level = resolveLevel(ctx.missionKey());
        if (level != null) removeMarker(level.dimension(), ctx.podInstanceId());
        HD2Mission.logger().info("[Equipment] request={} gun={} phase=aborted",
                ctx.podInstanceId(), ctx.descriptor().data().get("gunId"));
    }

    /** Interact (E) to pick up the support weapon and its starting reserve ammo. */
    public static void take(ServerPlayer p, HellpodEntity pod, HellpodContext ctx) {
        var level = p.serverLevel();
        if (ctx == null || pod.level() != level || !pod.isPickable() || pod.isRemoved()
                || pod.equipmentTaken()
                || HellpodService.findPod(level, ctx.podInstanceId()) != pod
                || !eligibleCaller(level, p)) return;
        var eye = p.getEyePosition();
        var look = p.getLookAngle();
        var hit = pod.getBoundingBox().clip(eye, eye.add(look.scale(Math.min(4.0D, p.entityInteractionRange()))));
        if (hit.isEmpty()) return;
        // Front (-Z) face only: weapon is mounted solely on the -Z face of the blue panel.
        if (p.getZ() > pod.getZ() + 0.05D || hit.get().z > pod.getZ() + 0.15D) return;
        if (level.clip(new ClipContext(eye, hit.get(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType()
                != HitResult.Type.MISS) return;

        if (SupplyPackServer.CARGO.equals(pod.equipmentGunId())) {
            if (!SupplyPackServer.equip(p)) return;
            finishPickup(pod, ctx, level);
            return;
        }
        ResourceLocation gunId = ResourceLocation.tryParse(pod.equipmentGunId());
        if (gunId == null) return;
        var indexOpt = TimelessAPI.getCommonGunIndex(gunId);
        if (indexOpt.isEmpty()) {
            p.displayClientMessage(Component.literal("武器数据缺失: " + gunId), true);
            return;
        }
        var data = indexOpt.get().getGunData();
        var modes = data.getFireModeSet();
        if (modes == null || modes.isEmpty()) {
            p.displayClientMessage(Component.literal("武器无可用开火模式: " + gunId), true);
            return;
        }
        boolean disposable = EAT411_ID.equals(gunId);
        ItemStack gun = GunItemBuilder.create()
                .setId(gunId)
                .setAmmoCount(disposable ? 1 : Math.max(0, data.getAmmoAmount()))
                .setFireMode(modes.get(0))
                .build(level.registryAccess());
        Inventory inv = p.getInventory();
        int droppedCount = equipSupportWeapon(p, gun);
        int reserveAdded = disposable ? 0 : grantStartingReserve(inv, gunId, data);
        inv.setChanged();
        p.inventoryMenu.broadcastChanges();
        finishPickup(pod, ctx, level);
        String name = HD2WeaponRegistry.get(gunId).map(d -> d.displayName()).orElse(gunId.toString());
        String msg = "已拾取 " + name
                + (disposable ? "  (次抛·1发)" : reserveAdded > 0 ? "  备弹 +" + reserveAdded : "")
                + (droppedCount > 0 ? "  (已放下原支援武器)" : "");
        p.displayClientMessage(Component.literal(msg), true);
        HD2Mission.logger().info("[Equipment] request={} actor={} gun={} slot={} reserve={} dropped={}",
                ctx.podInstanceId(), p.getUUID(), gunId, SUPPORT_SLOT, reserveAdded, droppedCount);
    }

    private static void finishPickup(HellpodEntity pod, HellpodContext ctx, ServerLevel level) {
        pod.markEquipmentTaken();
        removeMarker(level.dimension(), ctx.podInstanceId());
        EnemyMarkServer.removeMark(level, pod.getUUID());
        level.playSound(null, pod.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.PLAYERS, 1.0F, 1.1F);
        MissionAudio.supply(level, pod.position(), true);
    }

    /** True if the ItemStack is a registered HD2 support weapon. */
    public static boolean isSupportWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun iGun)) return false;
        ResourceLocation id = iGun.getGunId(stack);
        if (id == null) return false;
        return HD2WeaponRegistry.get(id).map(d -> d.weaponSlot() == WeaponSlot.SUPPORT).orElse(false);
    }

    /**
     * Enforce single-carry support weapon in fixed slot 2 (hotbar 3).
     * Drops any existing support weapons on the ground with a brief pickup delay
     * so the player never immediately re-swaps them. Returns how many were dropped.
     */
    private static int equipSupportWeapon(ServerPlayer p, ItemStack incoming) {
        Inventory inv = p.getInventory();
        int dropped = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack existing = inv.getItem(i);
            if (!isSupportWeapon(existing)) continue;
            inv.setItem(i, ItemStack.EMPTY);
            dropWithDelay(p, existing);
            dropped++;
        }
        ItemStack occupant = inv.getItem(SUPPORT_SLOT);
        if (!occupant.isEmpty()) {
            int free = findFreeReserveSlot(inv);
            if (free >= 0) {
                inv.setItem(free, occupant);
            } else {
                dropWithDelay(p, occupant);
            }
            inv.setItem(SUPPORT_SLOT, ItemStack.EMPTY);
        }
        inv.setItem(SUPPORT_SLOT, incoming);
        // Automatically switch active hotbar slot to slot 3 (index 2) when picking up a support weapon.
        inv.selected = SUPPORT_SLOT;
        if (p.connection != null && p.connection.isAcceptingMessages()) {
            p.connection.send(new ClientboundSetCarriedItemPacket(SUPPORT_SLOT));
        }
        return dropped;
    }

    private static void dropWithDelay(ServerPlayer p, ItemStack stack) {
        if (isSupportWeapon(stack)) {
            spawnDroppedWeapon(p, stack);
            return;
        }
        ItemEntity entity = p.drop(stack, false);
        if (entity != null) {
            entity.setPickUpDelay(DROP_PICKUP_DELAY_TICKS);
        }
    }

    /** Spawn a physical DroppedWeaponEntity tossed gently forward, lying flat on the ground for E pickup. */
    private static void spawnDroppedWeapon(ServerPlayer p, ItemStack stack) {
        spawnDroppedWeapon(p, stack, false);
    }

    private static void spawnDroppedWeapon(ServerPlayer p, ItemStack stack, boolean spent) {
        ServerLevel level = p.serverLevel();
        DroppedWeaponEntity entity = new DroppedWeaponEntity(HD2MissionEntities.DROPPED_WEAPON.get(), level);
        Vec3 look = p.getLookAngle();
        Vec3 horiz = new Vec3(look.x, 0.0D, look.z);
        if (horiz.lengthSqr() < 1.0E-4D) horiz = new Vec3(0.0D, 0.0D, 1.0D);
        else horiz = horiz.normalize();
        Vec3 pos = p.position().add(horiz.scale(0.55D)).add(0.0D, 0.95D, 0.0D);
        entity.setPos(pos.x, pos.y, pos.z);
        float restYaw = p.getYRot() + 90.0F;
        Vec3 vel = horiz.scale(0.24D).add(0.0D, 0.16D, 0.0D);
        entity.init(stack, restYaw, vel, spent);
        level.addFreshEntity(entity);
        if (!spent) {
            trackMarker(level, entity.getUUID(), entity.getBlockX(), entity.getBlockZ(),
                    displayLabel(entity.gunId()), entity.gunId());
        }
    }

    /** Spawn a physical dropped supply pack tossed gently forward, pickable with E while preserving stock. */
    static void spawnDroppedSupplyPack(ServerPlayer p, int boxes) {
        ServerLevel level = p.serverLevel();
        DroppedWeaponEntity entity = new DroppedWeaponEntity(HD2MissionEntities.DROPPED_WEAPON.get(), level);
        Vec3 look = p.getLookAngle();
        Vec3 horiz = new Vec3(look.x, 0.0D, look.z);
        if (horiz.lengthSqr() < 1.0E-4D) horiz = new Vec3(0.0D, 0.0D, 1.0D);
        else horiz = horiz.normalize();
        Vec3 pos = p.position().add(horiz.scale(0.55D)).add(0.0D, 0.90D, 0.0D);
        entity.setPos(pos.x, pos.y, pos.z);
        Vec3 vel = horiz.scale(0.22D).add(0.0D, 0.14D, 0.0D);
        entity.initSupplyPack(boxes, p.getYRot(), vel);
        level.addFreshEntity(entity);
        trackMarker(level, entity.getUUID(), entity.getBlockX(), entity.getBlockZ(),
                displayLabel(SupplyPackServer.CARGO), SupplyPackServer.CARGO);
    }

    /** Authoritative drop of the player's carried support weapon from the Hold-X radial wheel. */
    public static boolean dropCarriedSupportWeapon(ServerPlayer p) {
        if (p == null) return false;
        ServerLevel level = p.serverLevel();
        if (!eligibleCaller(level, p) || p.isPassenger()) return false;
        Inventory inv = p.getInventory();
        int targetSlot = -1;
        if (isSupportWeapon(inv.getItem(SUPPORT_SLOT))) {
            targetSlot = SUPPORT_SLOT;
        } else {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                if (isSupportWeapon(inv.getItem(i))) {
                    targetSlot = i;
                    break;
                }
            }
        }
        if (targetSlot < 0) return false;
        ItemStack stack = inv.getItem(targetSlot);
        inv.setItem(targetSlot, ItemStack.EMPTY);
        boolean spent = false;
        if (stack.getItem() instanceof IGun ig && EAT411_ID.equals(ig.getGunId(stack))) {
            Long pending = PENDING_EAT411_DROP.remove(p.getUUID());
            spent = pending != null;
        }
        spawnDroppedWeapon(p, stack, spent);
        inv.setChanged();
        p.inventoryMenu.broadcastChanges();
        level.playSound(null, p.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(),
                SoundSource.PLAYERS, 0.80F, 0.85F);
        String name = stack.getItem() instanceof IGun ig && ig.getGunId(stack) != null
                ? HD2WeaponRegistry.get(ig.getGunId(stack)).map(d -> d.displayName()).orElse(ig.getGunId(stack).getPath())
                : stack.getHoverName().getString();
        p.displayClientMessage(Component.literal("已丢弃 " + name), true);
        return true;
    }

    /**
     * Drop the player's slot-3 support weapon (and any stray support weapon slot) on death.
     * Mission worlds run with keepInventory=true, so vanilla death will not drop it otherwise.
     */
    public static void dropSupportOnDeath(ServerPlayer p) {
        if (p == null) return;
        Long pendingEat = PENDING_EAT411_DROP.remove(p.getUUID());
        Inventory inv = p.getInventory();
        int dropped = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!isSupportWeapon(s)) continue;
            inv.setItem(i, ItemStack.EMPTY);
            boolean spent = pendingEat != null && s.getItem() instanceof IGun ig
                    && EAT411_ID.equals(ig.getGunId(s));
            spawnDroppedWeapon(p, s, spent);
            dropped++;
        }
        if (dropped > 0) {
            inv.setChanged();
            p.inventoryMenu.broadcastChanges();
            HD2Mission.logger().info("[Equipment] death drop player={} count={}", p.getUUID(), dropped);
        }
    }

    /** EAT-411 is disposable: after firing its single shot, schedule auto-drop once player stops aiming. */
    @SubscribeEvent
    public static void onEat411Shoot(GunShootEvent e) {
        if (!(e.getShooter() instanceof ServerPlayer p)) return;
        ItemStack stack = e.getGunItemStack();
        if (stack == null || !(stack.getItem() instanceof IGun ig)) return;
        if (!EAT411_ID.equals(ig.getGunId(stack))) return;
        PENDING_EAT411_DROP.put(p.getUUID(), p.level().getGameTime() + EAT411_DROP_DELAY_TICKS);
    }

    @SubscribeEvent
    public static void onEat411Tick(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        Long due = PENDING_EAT411_DROP.get(p.getUUID());
        if (due == null || p.level().getGameTime() < due) return;
        // Wait while the player is still holding right-click ADS / scope.
        try {
            if (IGunOperator.fromLivingEntity(p).getSynIsAiming()) return;
        } catch (Throwable ignored) {
            // Fall through if operator unavailable.
        }
        PENDING_EAT411_DROP.remove(p.getUUID());
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.getItem() instanceof IGun ig && EAT411_ID.equals(ig.getGunId(s))) {
                inv.setItem(i, ItemStack.EMPTY);
                spawnDroppedWeapon(p, s, true);
                inv.setChanged();
                p.inventoryMenu.broadcastChanges();
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(),
                        SoundSource.PLAYERS, 0.75F, 0.80F);
                break;
            }
        }
    }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        PENDING_EAT411_DROP.remove(e.getEntity().getUUID());
    }

    @SubscribeEvent public static void onStop(ServerStoppedEvent e) {
        PENDING_EAT411_DROP.clear();
        MARKERS.clear();
    }

    /** Pressing Q to toss a support weapon spawns a physical DroppedWeaponEntity instead of a floating ItemEntity. */
    @SubscribeEvent
    public static void onToss(ItemTossEvent e) {
        if (!(e.getPlayer() instanceof ServerPlayer p)) return;
        ItemStack stack = e.getEntity().getItem();
        if (!isSupportWeapon(stack)) return;
        e.setCanceled(true);
        spawnDroppedWeapon(p, stack);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(),
                SoundSource.PLAYERS, 0.75F, 0.85F);
    }

    /** Interact (E) to pick up a physical dropped support weapon or supply pack. */
    public static void takeDropped(ServerPlayer p, DroppedWeaponEntity dropped) {
        var level = p.serverLevel();
        if (dropped == null || dropped.level() != level || !dropped.isPickable() || dropped.isRemoved()
                || !eligibleCaller(level, p)) return;
        if (p.distanceToSqr(dropped) > 25.0D) return;
        if (dropped.isSupplyPack()) {
            int boxes = dropped.packBoxes();
            if (!SupplyPackServer.equipDropped(p, boxes)) return;
            dropped.takeSupplyPack();
            level.playSound(null, dropped.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(),
                    SoundSource.PLAYERS, 0.95F, 1.1F);
            MissionAudio.supply(level, dropped.position(), true);
            return;
        }
        ItemStack incoming = dropped.takeStack();
        if (incoming.isEmpty()) return;
        int swapped = equipSupportWeapon(p, incoming);
        p.getInventory().setChanged();
        p.inventoryMenu.broadcastChanges();
        level.playSound(null, dropped.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(),
                SoundSource.PLAYERS, 0.95F, 1.1F);
        String name = incoming.getItem() instanceof IGun ig && ig.getGunId(incoming) != null
                ? HD2WeaponRegistry.get(ig.getGunId(incoming)).map(d -> d.displayName()).orElse(ig.getGunId(incoming).toString())
                : dropped.gunId();
        p.displayClientMessage(Component.literal("已拾取 " + name
                + (swapped > 0 ? "  (已放下原支援武器)" : "")), true);
    }

    /** Find an empty reserve slot, protecting all five equipment slots. */
    private static int findFreeReserveSlot(Inventory inv) {
        for (int i = SupplyItems.FIRST_FREE; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) return i;
        }
        return -1;
    }

    /** Picking up a dropped support weapon from the ground also enforces slot 2 + single carry. */
    @SubscribeEvent
    public static void onPickup(ItemEntityPickupEvent.Pre e) {
        if (!(e.getPlayer() instanceof ServerPlayer p)) return;
        ItemEntity entity = e.getItemEntity();
        ItemStack stack = entity.getItem();
        if (!isSupportWeapon(stack)) return;
        e.setCanPickup(TriState.FALSE);
        if (entity.hasPickUpDelay()) return;
        int dropped = equipSupportWeapon(p, stack.copy());
        entity.discard();
        p.getInventory().setChanged();
        p.inventoryMenu.broadcastChanges();
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.PLAYERS, 0.9F, 1.1F);
        if (dropped > 0) {
            p.displayClientMessage(Component.literal("已切换支援武器 (已放下原支援武器)"), true);
        }
    }

    private static int grantStartingReserve(Inventory inv, ResourceLocation gunId,
                                            com.tacz.guns.resource.pojo.data.gun.GunData data) {
        if (data.getReloadData().isInfinite()) return 0;
        ItemStack sample;
        int amount;
        if (data.getReloadData().getType() == FeedType.MAGAZINE_ITEM) {
            int limit = MagazinePolicy.reserve(gunId.getNamespace(), gunId.getPath());
            amount = Math.max(1, MagazinePolicy.start(limit));
            sample = MagazineItem.create(gunId, 1);
        } else {
            var ammoId = data.getAmmoId();
            if (ammoId == null || data.getAmmoAmount() <= 0 || TimelessAPI.getCommonAmmoIndex(ammoId).isEmpty()) {
                return 0;
            }
            amount = Math.min(64, Math.max(data.getAmmoAmount() * 2, 1));
            sample = AmmoItemBuilder.create().setId(ammoId).setCount(1).build();
        }
        int need = amount;
        for (int pass = 0; pass < 2 && need > 0; pass++) {
            for (int i = SupplyItems.FIRST_FREE; i < 36 && need > 0; i++) {
                ItemStack s = inv.getItem(i);
                if (pass == 0 ? !ItemStack.isSameItemSameComponents(s, sample) : !s.isEmpty()) continue;
                int add = Math.min(need, Math.min(64, sample.getMaxStackSize()) - s.getCount());
                if (add <= 0) continue;
                inv.setItem(i, sample.copyWithCount(s.getCount() + add));
                need -= add;
            }
        }
        return amount - need;
    }
}
