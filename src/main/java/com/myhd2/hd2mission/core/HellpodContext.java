package com.myhd2.hd2mission.core;

import java.util.Objects;
import java.util.UUID;

/** No live player, level or entity is retained by a payload. */
public record HellpodContext(UUID podInstanceId, UUID callerId, String missionKey,
                             LandingPoint target, long spawnTick, long gameTick,
                             HellpodPayloadDescriptor descriptor) {
    public HellpodContext {
        Objects.requireNonNull(podInstanceId);
        Objects.requireNonNull(target);
        Objects.requireNonNull(descriptor);
        if (missionKey == null || missionKey.isBlank()) throw new IllegalArgumentException("missionKey");
    }

    public HellpodContext at(long tick) {
        return new HellpodContext(podInstanceId, callerId, missionKey, target, spawnTick, tick, descriptor);
    }
}
