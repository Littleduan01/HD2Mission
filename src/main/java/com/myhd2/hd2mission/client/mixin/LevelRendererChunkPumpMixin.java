package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.launch.ChunkWarmupAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import javax.annotation.Nullable;

/**
 * Advances vanilla section graph compilation and GPU upload queues while fullscreen opaque
 * LaunchCinema suppresses 3D world rendering, preventing chunk-mesh backlog explosions on cut.
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererChunkPumpMixin implements ChunkWarmupAccess {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Nullable private ClientLevel level;
    @Shadow @Nullable private SectionRenderDispatcher sectionRenderDispatcher;
    @Shadow private Frustum cullingFrustum;

    @Shadow public abstract void prepareCullFrustum(net.minecraft.world.phys.Vec3 pos, Matrix4f frustumMatrix, Matrix4f projectionMatrix);
    @Shadow protected abstract void setupRender(Camera camera, Frustum frustum, boolean hasCapturedFrustum, boolean isSpectator);
    @Shadow protected abstract void compileSections(Camera camera);

    @Unique private static final Matrix4f HD2_LOOK_DOWN_VIEW = new Matrix4f().rotationX((float) (Math.PI * 0.5));
    @Unique private static final Matrix4f HD2_WIDE_PROJ = new Matrix4f().setPerspective((float) Math.toRadians(120.0), 1.0F, 0.05F, 512.0F);

    @Override
    public void hd2mission$pumpMissionChunks(Camera camera, DeltaTracker timer) {
        if (this.level == null || this.sectionRenderDispatcher == null || this.minecraft.player == null) {
            return;
        }
        Entity focus = this.minecraft.getCameraEntity();
        if (focus == null) focus = this.minecraft.player;
        camera.setup(this.level, focus, false, false, timer.getGameTimeDeltaPartialTick(true));
        this.prepareCullFrustum(camera.getPosition(), HD2_LOOK_DOWN_VIEW, HD2_WIDE_PROJ);
        if (this.cullingFrustum == null) return;
        this.setupRender(camera, this.cullingFrustum, false, this.minecraft.player.isSpectator());
        this.compileSections(camera);
    }
}
