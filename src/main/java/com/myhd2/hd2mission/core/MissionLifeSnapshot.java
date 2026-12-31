package com.myhd2.hd2mission.core;

import java.util.List;
import java.util.UUID;

public record MissionLifeSnapshot(
        String missionKey,
        int reinforcementRemaining,
        int livingCount,
        int waitingCount,
        int podInboundCount,
        boolean wiped,
        MissionLifeState missionLifeState,
        List<Player> players) {

    public MissionLifeSnapshot {
        players = List.copyOf(players);
    }

    public record Player(UUID playerId, PlayerLifeState state, long spawnProtectionUntilTick) {}
}
