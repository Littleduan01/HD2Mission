package com.myhd2.hd2mission.field;

/** Transient, per-entity flag. Never persisted, never changes another mod's forced pose. */
public interface DivePose {
    void hd2mission$low(boolean active);
}
