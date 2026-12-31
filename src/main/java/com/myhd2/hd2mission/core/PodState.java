package com.myhd2.hd2mission.core;

public enum PodState {
    REQUESTED,
    INBOUND,
    DESCENDING,
    IMPACT,
    OPENING,
    DEPLOYED,
    CLEANUP,
    ABORTED;

    public boolean descending() { return this == INBOUND || this == DESCENDING; }
    public boolean terminal() { return this == CLEANUP || this == ABORTED; }
}
