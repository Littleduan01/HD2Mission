package com.myhd2.hd2mission.client.launch;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;

/** Duck interface on {@link net.minecraft.client.renderer.LevelRenderer} for bounded chunk compilation during fullscreen launch cinema. */
public interface ChunkWarmupAccess {
    void hd2mission$pumpMissionChunks(Camera camera, DeltaTracker timer);
}
