package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.network.MissionBannerPayload;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Locale;
import java.util.UUID;

/**
 * Server-side resolvers and senders for the Helldivers 2 Death ("阵亡") and
 * Objective/Mission Completion ("目标达成") HUD banners.
 */
public final class MissionBannerServer {
    private static final int PRIMARY_REQ = 400;
    private static final int PRIMARY_XP = 100;
    private static final int STEP_REQ = 150;
    private static final int STEP_XP = 40;
    private static final int SECONDARY_REQ = 200;
    private static final int SECONDARY_XP = 50;
    private static final int EXTRACTION_REQ = 500;
    private static final int EXTRACTION_XP = 150;

    private record ObjectiveBannerInfo(String subtitleKey, int requisition, int xp) {}

    private MissionBannerServer() {}

    public static void sendDeath(ServerPlayer player, DamageSource source) {
        if (player == null || player.connection == null || !player.connection.isAcceptingMessages()) return;
        String cause = resolveDeathCause(player, source);
        PacketDistributor.sendToPlayer(player,
                MissionBannerPayload.death(player.serverLevel().dimension().location(), cause));
    }

    public static void clearDeath(ServerPlayer player) {
        if (player == null || player.connection == null || !player.connection.isAcceptingMessages()) return;
        PacketDistributor.sendToPlayer(player,
                MissionBannerPayload.clearDeath(player.serverLevel().dimension().location()));
    }

    public static void broadcastObjectiveCompleted(ServerLevel level, UUID instanceId, String definitionId) {
        if (level == null) return;
        ObjectiveBannerInfo info = ModList.get().isLoaded("hd2objectives")
                ? ObjectivesBridge.resolve(level, instanceId, definitionId)
                : fallbackObjectiveInfo(definitionId);
        broadcast(level, MissionBannerPayload.objective(
                level.dimension().location(), "目标达成", info.subtitleKey(), info.requisition(), info.xp()));
    }

    private static ObjectiveBannerInfo fallbackObjectiveInfo(String definitionId) {
        String subtitleKey = "";
        if (definitionId != null && !definitionId.isBlank()) {
            int colon = definitionId.indexOf(':');
            String path = colon >= 0 ? definitionId.substring(colon + 1) : definitionId;
            subtitleKey = "lang:hd2objectives.objective." + path;
        }
        return new ObjectiveBannerInfo(subtitleKey, SECONDARY_REQ, SECONDARY_XP);
    }

    /** Optional integration: keeps HD2Objectives class references isolated behind ModList guard. */
    private static final class ObjectivesBridge {
        static ObjectiveBannerInfo resolve(ServerLevel level, UUID instanceId, String definitionId) {
            String subtitleKey = "";
            int req = SECONDARY_REQ;
            int xp = SECONDARY_XP;

            var director = com.myhd2.hd2objectives.server.ObjectiveDirectors.peek(level);
            var inst = director == null ? null : director.registry().get(instanceId);
            MissionWorldLayout layout = MissionWorldLayout.get(level);

            if (inst != null) {
                boolean primary = inst.definition().category()
                        == com.myhd2.hd2objectives.core.ObjectiveCategory.PRIMARY;
                String slotId = inst.runtimeText("layout.slotId");
                if (layout != null && layout.operation() != null && slotId != null && !slotId.isEmpty()) {
                    if (!primary && slotId.startsWith("S")) {
                        subtitleKey = "lang:hd2mission.mission." + slotId.toLowerCase(Locale.ROOT) + ".title";
                        req = SECONDARY_REQ;
                        xp = SECONDARY_XP;
                    } else if (primary) {
                        boolean allPrimaryDone = director.resultSnapshot(false).arePrimaryObjectivesComplete();
                        String templateKey = layout.operation().template().toLowerCase(Locale.ROOT);
                        if (allPrimaryDone) {
                            subtitleKey = "lang:hd2mission.mission." + templateKey + ".title";
                            req = PRIMARY_REQ;
                            xp = PRIMARY_XP;
                        } else if ("A".equals(slotId) || "B".equals(slotId) || "C".equals(slotId)) {
                            subtitleKey = "M01".equals(layout.operation().template())
                                    ? "侦测站 " + slotId
                                    : "lang:hd2mission.mission." + templateKey + ".title";
                            req = STEP_REQ;
                            xp = STEP_XP;
                        } else {
                            subtitleKey = "lang:hd2mission.mission." + templateKey + ".title";
                            req = PRIMARY_REQ;
                            xp = PRIMARY_XP;
                        }
                    }
                }
                if (subtitleKey.isEmpty()) {
                    String debugName = inst.definition().debugName();
                    if (debugName != null && !debugName.isBlank()) {
                        subtitleKey = "lang:hd2objectives.objective." + debugName;
                    }
                    req = primary ? PRIMARY_REQ : SECONDARY_REQ;
                    xp = primary ? PRIMARY_XP : SECONDARY_XP;
                }
            } else {
                return fallbackObjectiveInfo(definitionId);
            }
            return new ObjectiveBannerInfo(subtitleKey, req, xp);
        }
    }

    public static void broadcastMissionComplete(ServerLevel level) {
        if (level == null) return;
        MissionWorldLayout layout = MissionWorldLayout.get(level);
        String subtitle = "任务完成 · 撤离成功";
        if (layout != null && layout.operation() != null) {
            subtitle = "lang:hd2mission.mission."
                    + layout.operation().template().toLowerCase(Locale.ROOT) + ".title";
        }
        broadcast(level, MissionBannerPayload.objective(
                level.dimension().location(), "目标达成", subtitle, EXTRACTION_REQ, EXTRACTION_XP));
    }

    private static void broadcast(ServerLevel level, MissionBannerPayload packet) {
        for (ServerPlayer player : level.players()) {
            if (player.connection != null && player.connection.isAcceptingMessages()) {
                PacketDistributor.sendToPlayer(player, packet);
            }
        }
    }

    public static String resolveDeathCause(ServerPlayer victim, DamageSource source) {
        if (source == null) return "敌方火力";

        Entity attacker = source.getEntity();
        Entity direct = source.getDirectEntity();

        if (attacker instanceof LivingEntity living && attacker != victim) {
            if (living instanceof Player other) {
                return other.getGameProfile().getName();
            }
            return EnemyMarkServer.enemyDisplayName(living);
        }

        if (direct != null && direct != victim) {
            String directName = describeSpecialEntity(direct);
            if (directName != null) return directName;
            if (direct instanceof LivingEntity living) {
                return EnemyMarkServer.enemyDisplayName(living);
            }
        }

        if (source.is(DamageTypeTags.IS_EXPLOSION)) return "爆炸";
        if (source.is(DamageTypeTags.IS_FALL)) return "坠落";
        if (source.is(DamageTypeTags.IS_FIRE)) return "火焰";
        if (source.is(DamageTypeTags.IS_DROWNING)) return "溺水";
        if (source.is(DamageTypeTags.IS_FREEZING)) return "严寒";

        String msgId = source.getMsgId();
        if (msgId != null) {
            return switch (msgId) {
                case "starve" -> "失血";
                case "lava" -> "熔岩";
                case "inWall", "cramming" -> "挤压";
                case "outOfWorld", "fellOutOfWorld" -> "深渊";
                case "cactus", "sweetBerryBush", "thorns" -> "环境伤害";
                case "lightningBolt" -> "雷击";
                case "magic", "indirectMagic", "wither" -> "酸液腐蚀";
                case "flyIntoWall" -> "高速撞击";
                case "genericKill", "outOfBorder" -> "轨道处决";
                default -> attacker == victim ? "自伤" : "敌方火力";
            };
        }
        return attacker == victim ? "自伤" : "敌方火力";
    }

    private static String describeSpecialEntity(Entity entity) {
        ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (key == null) return null;
        if ("hd2weapons".equals(key.getNamespace())) {
            return switch (key.getPath()) {
                case "orbital_shell" -> "轨道炮击";
                case "blast" -> "爆炸冲击";
                case "shrapnel" -> "破片";
                default -> null;
            };
        }
        if ("hd2mission".equals(key.getNamespace())) {
            return switch (key.getPath()) {
                case "hellpod", "supply", "equipment" -> "地狱火空投舱";
                case "grenade" -> "手雷爆炸";
                default -> null;
            };
        }
        return null;
    }
}
