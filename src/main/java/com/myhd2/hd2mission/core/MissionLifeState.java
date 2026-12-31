package com.myhd2.hd2mission.core;

/** Single authoritative mission-life state. */
public enum MissionLifeState {
    ACTIVE,
    ALL_DIVERS_DOWN,
    WIPE_PENDING,
    WIPE_CONFIRMED,
    CLEANUP
}
