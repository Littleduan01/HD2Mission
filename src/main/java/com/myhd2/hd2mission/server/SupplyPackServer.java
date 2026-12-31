package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.SupplyConfig;
import com.myhd2.hd2mission.core.SupplyPack;
import com.myhd2.hd2mission.network.SupplyPackPayload.State;
import com.myhd2.hd2weapons.data.SupplyItems;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Independent back slot. A reconnect in the same life retains stock, never a pending grant. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class SupplyPackServer {
    public static final String CARGO = "hd2mission:supply_pack";
    private static final Map<ResourceKey<Level>, Map<UUID, Worn>> PACKS = new HashMap<>();
    private record Worn(UUID attempt, int life, long visit, SupplyPack pack) {}
    private SupplyPackServer() {}

    static boolean equip(ServerPlayer p) {
        UUID attempt = FieldMedic.attempt(p.serverLevel());
        if (attempt == null || !FieldMedic.canInteract(p)) return false;
        var team = PACKS.computeIfAbsent(p.level().dimension(), ignored -> new HashMap<>());
        Worn old = team.get(p.getUUID());
        if (old != null && attempt.equals(old.attempt) && old.life == FieldMedic.life(p)
                && (old.pack.drawing() || old.pack.boxes() == SupplyPack.CAPACITY)) {
            p.displayClientMessage(Component.literal(old.pack.drawing() ? "正在取用补给" : "补给背包已满"), true);
            return false;
        }
        SupplyPack pack = new SupplyPack();
        team.put(p.getUUID(), new Worn(attempt, FieldMedic.life(p), FieldMedic.audioVisit(p), pack));
        publish(p, pack);
        p.displayClientMessage(Component.literal("已装备 BP-6「蜂巢」补给背包  ·  [5] 取用  6/6"), true);
        return true;
    }

    /** Equip a dropped supply pack with its exact remaining box count (swapping any currently worn pack onto the ground). */
    static boolean equipDropped(ServerPlayer p, int boxes) {
        if (p == null || !p.isAlive() || p.isSpectator() || p.isPassenger() || InitialMissionInsertion.locked(p)) return false;
        UUID attempt = FieldMedic.attempt(p.serverLevel());
        if (attempt == null) return false;
        int life = FieldMedic.life(p);
        var team = PACKS.computeIfAbsent(p.level().dimension(), ignored -> new HashMap<>());
        Worn old = team.get(p.getUUID());
        boolean swapped = false;
        if (old != null && attempt.equals(old.attempt) && old.life == life) {
            old.pack.cancel(p.level().getGameTime());
            EquipmentPodPayload.spawnDroppedSupplyPack(p, old.pack.boxes());
            swapped = true;
        }
        int clamped = Math.clamp(boxes, 0, SupplyPack.CAPACITY);
        SupplyPack pack = new SupplyPack(clamped);
        team.put(p.getUUID(), new Worn(attempt, life, FieldMedic.audioVisit(p), pack));
        publish(p, pack);
        p.displayClientMessage(Component.literal("已拾取 BP-6「蜂巢」补给背包  ·  [5] 取用  " + clamped + "/" + SupplyPack.CAPACITY
                + (swapped ? "  (已放下原背包)" : "")), true);
        return true;
    }

    /** Authoritative drop from the Hold-X radial wheel: unequips worn backpack and tosses it onto the ground. */
    public static boolean dropCarriedPack(ServerPlayer p) {
        if (p == null || !p.isAlive() || p.isSpectator() || p.isPassenger() || InitialMissionInsertion.locked(p)) return false;
        var level = p.serverLevel();
        var team = PACKS.get(level.dimension());
        if (team == null) return false;
        Worn w = team.get(p.getUUID());
        UUID attempt = FieldMedic.attempt(level);
        if (w == null || (attempt != null && !attempt.equals(w.attempt))
                || (FieldMedic.audioVisit(p) > 0 && w.life != FieldMedic.life(p))) {
            return false;
        }
        int remaining = w.pack.boxes();
        w.pack.cancel(level.getGameTime());
        team.remove(p.getUUID());
        if (team.isEmpty()) PACKS.remove(level.dimension());
        publish(p, null);
        EquipmentPodPayload.spawnDroppedSupplyPack(p, remaining);
        level.playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.ARMOR_EQUIP_IRON.value(),
                net.minecraft.sounds.SoundSource.PLAYERS, 0.80F, 0.88F);
        p.displayClientMessage(Component.literal("已丢弃 BP-6「蜂巢」补给背包  (" + remaining + "/" + SupplyPack.CAPACITY + ")"), true);
        return true;
    }

    private static Worn worn(ServerPlayer p) {
        var team = PACKS.get(p.level().dimension());
        return team == null ? null : team.get(p.getUUID());
    }

    public static void request(ServerPlayer p, UUID ticket) {
        Worn w = worn(p);
        if (w == null || !w.pack.ticket().equals(ticket) || w.pack.drawing()
                || !w.attempt.equals(FieldMedic.attempt(p.serverLevel())) || w.life != FieldMedic.life(p)
                || w.visit != FieldMedic.audioVisit(p) || !FieldMedic.canInteract(p)) return;
        long now = p.level().getGameTime();
        if (!w.pack.begin(ticket, now)) return;
        if (medicine(p) == 0 && FieldGrenades.missing(p) == 0 && SupplyItems.backpack(p.getInventory()).units() == 0) {
            w.pack.cancel(now);
            p.displayClientMessage(Component.literal("物资已满或背包空间不足"), true);
        }
        publish(p, w.pack);
    }

    private static int medicine(ServerPlayer p) {
        return Math.min(FieldMedic.missing(p), Math.min(1, SupplyConfig.MEDICINE.get() / 2));
    }

    private static boolean grant(ServerPlayer p) {
        // Recompute at the end: the player may have picked up other supplies during the reach.
        int stims = medicine(p);
        if (stims > 0) stims = FieldMedic.replenish(p, stims);
        int grenades = FieldGrenades.replenish(p, 1);
        var ammo = SupplyItems.backpack(p.getInventory());
        if (stims + grenades + ammo.units() == 0) return false;
        ammo.apply(p.getInventory());
        p.getInventory().setChanged();
        p.inventoryMenu.broadcastChanges();
        p.displayClientMessage(Component.literal("背包补给  ·  治疗针 +" + stims + "  手雷 +" + grenades + "  备弹 +" + ammo.units()), true);
        MissionAudio.supply(p.serverLevel(), p.position(), true);
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        Worn w = worn(p);
        if (w == null || p.connection == null || !p.connection.isAcceptingMessages()) return;
        var level = p.serverLevel();
        long now = level.getGameTime();
        if (!w.attempt.equals(FieldMedic.attempt(level)) || ExtractionServer.result(level) != null
                || !p.isAlive() || p.isSpectator() || (FieldMedic.audioVisit(p) > 0 && w.life != FieldMedic.life(p))) {
            PACKS.get(level.dimension()).remove(p.getUUID());
            publish(p, null);
            return;
        }
        long visit = FieldMedic.audioVisit(p);
        if (visit <= 0) return;
        if (visit != w.visit) {
            w.pack.cancel(now);
            PACKS.get(level.dimension()).put(p.getUUID(), new Worn(w.attempt, w.life, visit, w.pack));
            publish(p, w.pack);
            return;
        }
        if (w.pack.drawing()) {
            var outcome = w.pack.tick(now, FieldMedic.canInteract(p), () -> grant(p));
            if (outcome != SupplyPack.Outcome.WAIT) {
                if (outcome == SupplyPack.Outcome.FULL) p.displayClientMessage(Component.literal("物资已满或背包空间不足"), true);
                publish(p, w.pack);
            }
        } else if (p.tickCount % 80 == 0) publish(p, w.pack);
    }

    private static State snapshot(ServerPlayer p, SupplyPack pack) {
        return new State(p.level().dimension().location(), p.getUUID(), pack == null ? new UUID(0, 0) : pack.ticket(),
                pack == null ? -1 : pack.boxes(), pack == null ? -1 : pack.elapsed(p.level().getGameTime()));
    }
    private static void publish(ServerPlayer p, SupplyPack pack) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(p, snapshot(p, pack));
    }
    @SubscribeEvent public static void tracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer owner) {
            Worn w = worn(owner);
            if (w != null) PacketDistributor.sendToPlayer(viewer, snapshot(owner, w.pack));
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            var w = worn(p);
            if (w != null) w.pack.cancel(p.level().getGameTime());
        }
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload e) {
        if (e.getLevel() instanceof ServerLevel level) PACKS.remove(level.dimension());
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) { PACKS.clear(); }
}
