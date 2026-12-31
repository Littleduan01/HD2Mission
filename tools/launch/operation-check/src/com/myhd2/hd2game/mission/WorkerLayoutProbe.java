package com.myhd2.hd2game.mission;

import java.util.UUID;

/** Reach the same package-private plan serialization that the Worker publishes. */
public final class WorkerLayoutProbe {
    private WorkerLayoutProbe() {}

    public static String json(UUID mission, UUID layoutId) {
        return BasaltMissionLayout.echo(mission,layoutId).json();
    }
}
