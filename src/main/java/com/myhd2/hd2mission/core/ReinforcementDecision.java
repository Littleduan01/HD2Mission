package com.myhd2.hd2mission.core;

import java.util.UUID;

/** Pure result of a reinforcement attempt. */
public record ReinforcementDecision(Status status, UUID occupantUuid, int remaining) {
    public enum Status {
        ACCEPTED,
        NO_WAITING_PLAYER,
        NO_REINFORCEMENTS,
        MAX_PENDING,
        INVALID_STATE,
        DUPLICATE
    }

    public boolean accepted() { return status == Status.ACCEPTED; }
}
