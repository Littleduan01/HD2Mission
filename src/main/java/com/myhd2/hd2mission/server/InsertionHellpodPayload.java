package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.HellpodContext;
import com.myhd2.hd2mission.core.HellpodPayload;
import com.myhd2.hd2mission.core.HellpodPayloadDescriptor;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;

/** Uses the same physical capsule as reinforcement without touching the death queue or pool. */
final class InsertionHellpodPayload implements HellpodPayload {
    static final String TYPE = "hd2mission:initial_insertion";

    static HellpodPayloadDescriptor descriptor(UUID podId) {
        return new HellpodPayloadDescriptor(TYPE, podId, Map.of());
    }

    @Override public UUID occupantUuid(HellpodContext context) { return context.callerId(); }

    @Override public boolean validateBeforeLaunch(HellpodContext context) {
        ServerPlayer player = InitialMissionInsertion.occupant(context);
        return player != null && player.isSpectator();
    }

    @Override public void onImpact(HellpodContext context) {
        ServerPlayer player = InitialMissionInsertion.occupant(context);
        if (player == null) throw new IllegalStateException("initial drop claim expired");
        ReinforcementHellpodPayload.damageContacts(player.serverLevel(), context, player.getUUID());
        InitialMissionInsertion.signalFirstLanding(player.serverLevel());
    }

    @Override public boolean deploy(HellpodContext context) {
        ServerPlayer player = InitialMissionInsertion.occupant(context);
        if (player == null || !HellpodService.canReleasePlayer(player.serverLevel(), context, player)
                || !HellpodService.releasePlayer(player, context.target())) return false;
        InitialMissionInsertion.deployed(player, context);
        return true;
    }

    @Override public void abort(HellpodContext context) { InitialMissionInsertion.abort(context); }
}
