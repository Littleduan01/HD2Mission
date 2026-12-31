package com.myhd2.hd2mission.server;

import com.myhd2.hd2objectives.server.MissionRadar;
import net.minecraft.server.level.ServerPlayer;

/** Optional bridge. Keep mission membership and life-state authority in HD2Mission. */
public final class RadarAccess {
    private RadarAccess() {}

    public static void connect() {
        MissionRadar.install(RadarAccess::eligible, FieldMedic::canInteract);
        EchoDelivery.connect();
        FieldOperations.connect(MainTask::new,EscortTask::new,SideTask::new);
    }

    static boolean eligible(ServerPlayer player) {
        var level = player.serverLevel();
        var runtime = MissionLifeServer.peek(level);
        var life = runtime == null ? null : runtime.playerLifeState(player.getUUID());
        return life != null && life.countsLiving()
                && MissionLifeServer.belongsToMission(player.getUUID(), level.dimension())
                && !InitialMissionInsertion.locked(player) && !FieldMedic.moving(player)
                && ExtractionServer.result(level) == null;
    }

    static boolean operating(ServerPlayer player) {
        return MissionRadar.operating(player);
    }
}
