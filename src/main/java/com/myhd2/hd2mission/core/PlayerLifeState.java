package com.myhd2.hd2mission.core;

import java.util.EnumSet;

/** Explicit mission-local player life state. */
public enum PlayerLifeState {
    ALIVE,
    DEAD_WAITING,
    REINFORCE_QUEUED,
    POD_INBOUND,
    DEPLOYING,
    ALIVE_GRACE,
    LEFT_MISSION;

    /** The canonical forward path. Exceptional cleanup/rejoin paths are handled explicitly by runtime. */
    public boolean canTransitionTo(PlayerLifeState next) {
        if (next == null || next == this) return false;
        return switch (this) {
            case ALIVE -> next == DEAD_WAITING || next == LEFT_MISSION;
            case DEAD_WAITING -> EnumSet.of(REINFORCE_QUEUED, POD_INBOUND, LEFT_MISSION).contains(next);
            case REINFORCE_QUEUED -> EnumSet.of(POD_INBOUND, DEAD_WAITING, LEFT_MISSION).contains(next);
            case POD_INBOUND -> EnumSet.of(DEPLOYING, DEAD_WAITING, LEFT_MISSION).contains(next);
            case DEPLOYING -> EnumSet.of(ALIVE_GRACE, DEAD_WAITING, LEFT_MISSION).contains(next);
            case ALIVE_GRACE -> next == ALIVE || next == DEAD_WAITING || next == LEFT_MISSION;
            case LEFT_MISSION -> EnumSet.of(ALIVE, DEAD_WAITING, REINFORCE_QUEUED).contains(next);
        };
    }

    public boolean countsLiving() {
        return this == ALIVE || this == ALIVE_GRACE;
    }

    public boolean canSpectateTeammates() {
        return this == DEAD_WAITING || this == REINFORCE_QUEUED;
    }

    public boolean waitingForReinforcement() {
        return canSpectateTeammates() || this == POD_INBOUND || this == DEPLOYING;
    }
}
