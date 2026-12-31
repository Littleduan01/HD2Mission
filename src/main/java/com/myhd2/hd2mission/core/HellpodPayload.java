package com.myhd2.hd2mission.core;

import java.util.UUID;

/** A payload owns deployment business only, never movement, animation or pod deletion. */
public interface HellpodPayload {
    boolean validateBeforeLaunch(HellpodContext context);
    default UUID occupantUuid(HellpodContext context) { return null; }
    default void onPodSpawned(HellpodContext context) {}
    default void onImpact(HellpodContext context) {}
    boolean deploy(HellpodContext context);
    default void abort(HellpodContext context) {}
    default void cleanup(HellpodContext context) {}
}
