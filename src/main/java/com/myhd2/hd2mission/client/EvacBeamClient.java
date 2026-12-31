package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.EvacBeam;
import com.myhd2.hd2mission.network.EvacBeamPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Visual guide independent of the server's display-entity tracking radius and client chunk mesh. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class EvacBeamClient {
    private static EvacBeamPayload signal;
    private static int lifetime;

    private EvacBeamClient() {}

    public static void accept(EvacBeamPayload packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(packet.world())) return;
        signal = packet.visible() ? packet : null;
        lifetime = 50; // One update per second. Expire on lost contact or mission cleanup.
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { signal = null; }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (signal == null) return;
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(signal.world()) || --lifetime <= 0) signal = null;
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (signal == null || event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(signal.world())
                || mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()) return;
        Vec3 relative = Vec3.atBottomCenterOf(signal.pad()).add(0, EvacBeam.BASE, 0)
                .subtract(event.getCamera().getPosition());
        double distance = relative.horizontalDistance();
        double alpha = EvacBeam.opacity(distance);
        if (alpha <= 0) return;
        var projection = event.getProjectionMatrix();
        double focal = Math.abs(projection.m11()) * mc.getWindow().getHeight() * .5;
        // View bobbing modifies the projection, so read the actual far plane from the renderer.
        double scale = EvacBeam.scale(distance, relative.y, mc.gameRenderer.getDepthFar());
        var view = new Matrix4f(event.getModelViewMatrix())
                .translate((float)(relative.x * scale), (float)(relative.y * scale), (float)(relative.z * scale))
                .rotateY((float)Math.atan2(relative.x, relative.z)).scale((float)scale);

        // Vanilla position/color shader, translucent and depth-tested with no depth writes.
        // A single camera-facing strip shades from a bright core to blue to transparent.
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.debugStructureQuads();
        var vertices = buffers.getBuffer(type);
        float w = (float)EvacBeam.halfWidth(distance, focal);
        int core = ((int)(235 * alpha) << 24) | 0x86edff;
        int blue = ((int)(158 * alpha) << 24) | 0x168bff;
        strip(vertices, view, -w, w, core, core);
        for (int side = -1; side <= 1; side += 2) {
            strip(vertices, view, side * w, side * 2 * w, core, blue);
            strip(vertices, view, side * 2 * w, side * 5 * w, blue, 0x003aff);
        }
        buffers.endBatch(type);
    }

    private static void strip(VertexConsumer v, Matrix4f m, float x0, float x1, int left, int right) {
        float fade = EvacBeam.HEIGHT * .72F;
        v.addVertex(m, x0, 0, 0).setColor(left);
        v.addVertex(m, x1, 0, 0).setColor(right);
        v.addVertex(m, x1, fade, 0).setColor(right);
        v.addVertex(m, x0, fade, 0).setColor(left);
        v.addVertex(m, x0, fade, 0).setColor(left);
        v.addVertex(m, x1, fade, 0).setColor(right);
        v.addVertex(m, x1, EvacBeam.HEIGHT, 0).setColor(right & 0xffffff);
        v.addVertex(m, x0, EvacBeam.HEIGHT, 0).setColor(left & 0xffffff);
    }
}
