package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.server.level.ServerPlayer;

/**
 * One reset per mission id, applied on the first entry of that mission.
 * A reconnect into the same mission keeps the damage, hunger and effects of the current attempt.
 * The inventory itself is rebuilt by {@link LaunchEquipment}, which already replaces the whole
 * mission bag with a freshly issued kit.
 */
final class MissionFreshStart {
    private static final String MISSION = "hd2mission:fresh_mission";

    private MissionFreshStart() {}

    static void apply(ServerPlayer player, MissionWorldLayout layout) {
        if (layout == null || !player.isAlive()) return;
        var data = InitialMissionInsertion.persisted(player);
        String mission = layout.missionId().toString();
        if (mission.equals(data.getString(MISSION))) return;
        data.putString(MISSION, mission);

        player.setAbsorptionAmount(0);
        MissionLifeEvents.syncHelldiverHealth(player);
        player.setHealth(player.getMaxHealth());
        var food = player.getFoodData();
        food.setFoodLevel(20);
        food.setSaturation(20.0F);
        food.setExhaustion(0.0F);
        player.setAirSupply(player.getMaxAirSupply());
        player.clearFire();
        player.setRemainingFireTicks(0);
        player.setTicksFrozen(0);
        player.fallDistance = 0.0F;
        player.removeAllEffects();
        HD2Mission.logger().info("[Mission] fresh start mission={} player={}", mission, player.getUUID());
    }
}
