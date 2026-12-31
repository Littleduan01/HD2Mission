package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2weapons.combat.HD2ExternalTarget;
import com.myhd2.hd2weapons.stratagem.StratagemCompletedEvent;
import com.myhd2.hd2weapons.stratagem.StratagemSelfCallEvent;
import com.tacz.guns.api.event.common.EntityHurtByGunEvent;
import com.tacz.guns.api.event.common.EntityKillByGunEvent;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.entity.EntityKineticBullet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Display-only mission statistics. Member and dimension lifetimes follow MissionLifeServer. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class MissionStats {
    public record Row(UUID id, String name, int meters, int kills, int stratagems,
                      int reinforcements, int deaths, int shots, int hits) {}

    private static final Map<ResourceKey<Level>, Map<UUID, MissionTally>> SQUADS = new HashMap<>();
    private static final String SHOT = "hd2mission:shot";
    private static final String CREDITED = "hd2mission:kill_credited";

    private MissionStats() {}

    public static List<Row> snapshot(ServerLevel level) {
        var squad = SQUADS.get(level.dimension());
        if (squad == null) return List.of();
        return squad.entrySet().stream().map(entry -> {
            var t = entry.getValue();
            return new Row(entry.getKey(), t.name, t.meters(), t.kills, t.stratagems,
                    t.reinforcements, t.deaths, t.shots(), t.hits());
        }).toList();
    }

    static void enter(ServerPlayer player) {
        SQUADS.computeIfAbsent(player.level().dimension(), key -> new LinkedHashMap<>())
                .computeIfAbsent(player.getUUID(), id -> new MissionTally(player.getGameProfile().getName()));
    }

    private static MissionTally member(ResourceKey<Level> key, UUID player) {
        var squad = SQUADS.get(key);
        return squad == null ? null : squad.get(player);
    }

    static void leave(ResourceKey<Level> key, UUID player) {
        var t = member(key, player);
        if (t != null) t.detach(); // reconnecting retains the player's totals
    }

    static void cleanup(ResourceKey<Level> key) { SQUADS.remove(key); }
    static void reset() { SQUADS.clear(); }

    static void died(ServerPlayer player) {
        var t = member(player.level().dimension(), player.getUUID());
        if (t != null) {
            t.deaths++;
            t.detach();
        }
    }

    /** One teammate successfully released. Auto-reinforcement has no caller. */
    static void reinforced(ServerLevel level, UUID caller) {
        if (caller == null) return;
        var t = member(level.dimension(), caller);
        if (t != null) t.reinforcements++;
    }

    @SubscribeEvent
    public static void onTravel(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var level = player.serverLevel();
        var t = member(level.dimension(), player.getUUID());
        if (t == null) return;
        var runtime = MissionLifeServer.peek(level);
        var life = runtime == null ? null : runtime.playerLifeState(player.getUUID());
        t.move(level.getGameTime(), player.getX(), player.getZ(),
                life != null && life.countsLiving() && player.isAlive() && !player.isSpectator()
                && !player.isPassenger() && !player.getAbilities().flying && player.getCamera() == player
                && !InitialMissionInsertion.locked(player));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onFire(GunFireEvent event) {
        if (!(event.getShooter() instanceof ServerPlayer player)) return;
        var t = member(player.level().dimension(), player.getUUID());
        if (t == null) return;
        var stack = event.getGunItemStack();
        var gun = IGun.getIGunOrNull(stack);
        var gunId = gun == null ? null : gun.getGunId(stack);
        if (gunId != null) t.fire(player.level().getGameTime(), gunId.toString());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onProjectile(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || event.loadedFromDisk()
                || !(event.getEntity() instanceof EntityKineticBullet bullet)
                || !(bullet.getOwner() instanceof ServerPlayer player)) return;
        var t = member(level.dimension(), player.getUUID());
        if (t == null || bullet.getGunId() == null) return;
        int shot = t.projectile(level.getGameTime(), bullet.getGunId().toString());
        if (shot > 0) bullet.getPersistentData().putInt(SHOT, shot);
    }

    // TaCZ posts either Post or Kill after an accepted hit. Both use the multipart parent.
    @SubscribeEvent
    public static void onHit(EntityHurtByGunEvent.Post event) {
        contact(event.getAttacker(), event.getHurtEntity(), event.getBullet(), false);
    }

    @SubscribeEvent
    public static void onKill(EntityKillByGunEvent event) {
        // The existing KillFeed also emits this event for F melee, explosives and stratagems.
        contact(event.getAttacker(), event.getKilledEntity(), event.getBullet(), true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        contact(event.getSource().getEntity(), event.getEntity(), null, true);
    }

    private static void contact(Entity attacker, Entity victim, Entity bullet, boolean killed) {
        if (!(attacker instanceof ServerPlayer player) || !(victim instanceof HD2ExternalTarget)) return;
        var t = member(victim.level().dimension(), player.getUUID());
        if (t == null) return;
        if (bullet != null) t.hit(bullet.getPersistentData().getInt(SHOT));
        // A credited kill can also be visible as vanilla death. Keep one bit on its corpse,
        // rather than a growing history of all enemy UUIDs in the mission.
        if (killed && !victim.getPersistentData().getBoolean(CREDITED)) {
            victim.getPersistentData().putBoolean(CREDITED, true);
            t.kills++;
        }
    }

    @SubscribeEvent
    public static void onCompleted(StratagemCompletedEvent event) {
        var t = member(event.dimension(), event.caller());
        if (t != null) t.stratagems++;
    }

    @SubscribeEvent
    public static void onSelfCall(StratagemSelfCallEvent event) {
        // SELF bypasses the beacon table. Its input was accepted and charged before this event.
        var player = event.player();
        if (player == null) return;
        var t = member(player.level().dimension(), player.getUUID());
        if (t != null) t.stratagems++;
    }
}
