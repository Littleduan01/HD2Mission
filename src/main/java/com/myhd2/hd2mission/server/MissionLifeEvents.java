package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerRespawnPositionEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import com.myhd2.hd2mission.entity.HellpodEntity;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class MissionLifeEvents {
    private MissionLifeEvents() {}

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncHelldiverHealth(player);
            if (!MissionLifeServer.isMissionWorld(player.serverLevel())) {
                InitialMissionInsertion.recoverOutsideMission(player);
            }
            MissionLifeServer.onPlayerEntered(player);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MissionBannerServer.sendDeath(player, event.getSource());
            MissionLifeServer.onDeath(player);
        } else {
            FieldMedic.onNearbyEnemyEvent(event.getEntity(), true);
        }
    }

    @SubscribeEvent
    public static void onRespawnPosition(PlayerRespawnPositionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var transition = MissionLifeServer.waitingRespawnTransition(
                player, event.getDimensionTransition());
        if (transition != null) {
            event.setDimensionTransition(transition);
        }
    }

    /** HD2 Helldiver max HP (tuned to 200 per player request). Added on top of vanilla 20 HP while in mission worlds. */
    private static final net.minecraft.resources.ResourceLocation HELLDIVER_HP_MOD =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "helldiver_health");
    private static final double HELLDIVER_HP_BONUS = 180.0D;
    /** Tracks last synced dimension per player so onPlayerTick only re-syncs after hybrid world transfers. */
    private static final java.util.Map<java.util.UUID, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>>
            LAST_HEALTH_DIM = new java.util.concurrent.ConcurrentHashMap<>();

    static void syncHelldiverHealth(ServerPlayer player) {
        LAST_HEALTH_DIM.put(player.getUUID(), player.serverLevel().dimension());
        var attr = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
        if (attr == null) return;
        boolean inMission = MissionLifeServer.isMissionWorld(player.serverLevel());
        var existing = attr.getModifier(HELLDIVER_HP_MOD);
        if (inMission) {
            if (existing == null || existing.amount() != HELLDIVER_HP_BONUS) {
                float prevMax = player.getMaxHealth();
                float ratio = prevMax > 0.0F ? player.getHealth() / prevMax : 1.0F;
                if (existing != null) attr.removeModifier(HELLDIVER_HP_MOD);
                attr.addPermanentModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                        HELLDIVER_HP_MOD, HELLDIVER_HP_BONUS,
                        net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
                player.setHealth(Math.max(1.0F, Math.min(player.getMaxHealth(), player.getMaxHealth() * ratio)));
            }
        } else if (existing != null) {
            attr.removeModifier(HELLDIVER_HP_MOD);
            player.setHealth(Math.min(player.getHealth(), player.getMaxHealth()));
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncHelldiverHealth(player);
            if (MissionLifeServer.isMissionWorld(player.serverLevel())) {
                player.setHealth(player.getMaxHealth());
            }
            MissionLifeServer.onRespawn(player);
        }
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof HellpodEntity pod)
            InitialMissionInsertion.tracked(viewer,pod);
        if (event.getEntity() instanceof ServerPlayer viewer
                && event.getTarget() instanceof ServerPlayer teammate) {
            FieldMedic.tracking(viewer, teammate);
            MissionLifeServer.onTeammateTracked(viewer, teammate);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            LAST_HEALTH_DIM.remove(player.getUUID());
            MissionLifeServer.onLogout(player);
        }
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncHelldiverHealth(player);
            MissionLifeServer.onChangedDimension(player, event.getFrom(), event.getTo());
        }
    }

    @SubscribeEvent
    public static void onStimDamage(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Pre event){
        if(event.getEntity() instanceof ServerPlayer p && event.getNewDamage()>0)
            event.setNewDamage(FieldMedic.damage(p,event.getNewDamage()));
    }

    @SubscribeEvent
    public static void onAfterDamage(net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0) return;
        if (event.getEntity() instanceof ServerPlayer p) {
            FieldMedic.onPlayerHit(p, event.getSource(), event.getNewDamage());
        } else {
            FieldMedic.onNearbyEnemyEvent(event.getEntity(), false);
        }
    }

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && MissionLifeServer.hasSpawnProtection(player.getUUID())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        MissionLifeServer.tick(event.getServer());
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var currentDim = player.serverLevel().dimension();
        if (LAST_HEALTH_DIM.get(player.getUUID()) != currentDim) {
            syncHelldiverHealth(player);
        }
        if (!MissionLifeServer.isMissionWorld(player.serverLevel())) {
            //  Phase 4 regression fix: deckBloodTick lived inside FieldMedic.tick's m==null branch,
            // behind this mission-only return, so non-mission players never synced DECK_BLOOD to teammates.
            FieldMedic.deckBloodTick(player);
            return;
        }
        if (player.tickCount % 20 == 0) {
            var level = player.serverLevel();
            var layout = MissionWorldLayout.get(level);
            if (layout != null) {
                // Some hybrid world transfers omit the NeoForge dimension event.
                if (!MissionLifeServer.belongsToMission(player.getUUID(), level.dimension())) {
                    MissionLifeServer.onPlayerEntered(player);
                } else {
                    // Layout data may arrive after the first hybrid transfer event.
                    if (FieldMedic.enter(player, layout)) LaunchServer.applyManifest(player, layout);
                    InitialMissionInsertion.request(player, layout);
                }
                ExtractionServer.considerGeneratedSite(player, layout.extractionSite());
                PoiSupplySpawner.tick(level, layout);
            }
        }
        InitialMissionInsertion.tick(player);
        FieldMedic.tick(player);
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof HellpodEntity pod) pod.onTrackingEnded();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            MissionLifeServer.cleanupLevel(level);
        }
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        LAST_HEALTH_DIM.clear();
        MissionLifeServer.clearAll(event.getServer());
    }
}
