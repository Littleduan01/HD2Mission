package com.myhd2.hd2mission.client.medic;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.joml.Matrix4f;

/**
 * Full-screen blue stim feedback with fine inward-pointing spikes around all four edges.
 * Runs independently of TacticalClient / Stratagem HUD hide checks so the effect always reads
 * while healing is active.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class StimOverlay {
    private static final int SPIKES_H = 18;
    private static final int SPIKES_V = 11;

    private StimOverlay() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float intensity = MedicClient.effectIntensity(partial);
        if (intensity <= 0.005F) return;

        var g = event.getGuiGraphics();
        int w = g.guiWidth();
        int h = g.guiHeight();
        if (w <= 0 || h <= 0) return;

        float time = (mc.player.tickCount + partial) * 0.45F;
        float pulse = 0.88F + 0.12F * Mth.sin(time * 2.2F);
        float k = Mth.clamp(intensity * pulse, 0.0F, 1.0F);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        Matrix4f mat = g.pose().last().pose();
        Tesselator tess = Tesselator.getInstance();

        // 1. Full-screen cool blue tint so the entire viewport visibly turns blue.
        int washA = (int) (k * 66.0F);
        drawFullWash(tess, mat, w, h, 0x38, 0xB8, 0xFF, washA);

        // 2. Soft four-edge inward blue glow / vignette bands.
        float bandX = Math.max(24.0F, w * 0.16F);
        float bandY = Math.max(20.0F, h * 0.18F);
        drawEdgeGlow(tess, mat, w, h, bandX, bandY, 0x2C, 0xBE, 0xFF, (int) (k * 135.0F));

        // 3. Fine inward-pointing spikes anchored along all four screen borders.
        drawSpikes(tess, mat, w, h, k, time);

        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static void drawFullWash(Tesselator tess, Matrix4f mat, int w, int h,
                                     int r, int g, int b, int a) {
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawWashQuad(tess, mat, 0, 0, w, h, r, g, b, a);
    }

    private static void drawEdgeGlow(Tesselator tess, Matrix4f mat, int w, int h,
                                     float bx, float by, int r, int g, int b, int a) {
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawEdgeVignette(tess, mat, w, h, bx, by, r, g, b, a);
    }

    private static void drawSpikes(Tesselator tess, Matrix4f mat, int w, int h,
                                   float k, float time) {
        BufferBuilder buf = tess.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        float cx = w * 0.5F;
        float cy = h * 0.5F;
        int baseA = (int) (k * 205.0F);

        // Top & bottom borders
        for (int i = 0; i < SPIKES_H; i++) {
            float frac = (i + 0.5F) / SPIKES_H;
            float seed = hash(i * 17 + 3);
            float jitter = (seed - 0.5F) * (w / (float) SPIKES_H) * 0.55F;
            float x = frac * w + jitter;
            float len = spikeLength(seed, time, i, Math.min(w, h)) * k;
            float halfW = (1.1F + seed * 1.4F);
            emitSpike(buf, mat, x, 0.0F, cx, cy, len, halfW, baseA, true);

            float seedB = hash(i * 23 + 11);
            float xB = frac * w + (seedB - 0.5F) * (w / (float) SPIKES_H) * 0.55F;
            float lenB = spikeLength(seedB, time, i + 40, Math.min(w, h)) * k;
            float halfWB = (1.1F + seedB * 1.4F);
            emitSpike(buf, mat, xB, h, cx, cy, lenB, halfWB, baseA, true);
        }

        // Left & right borders
        for (int i = 0; i < SPIKES_V; i++) {
            float frac = (i + 0.5F) / SPIKES_V;
            float seed = hash(i * 31 + 7);
            float jitter = (seed - 0.5F) * (h / (float) SPIKES_V) * 0.55F;
            float y = frac * h + jitter;
            float len = spikeLength(seed, time, i + 80, Math.min(w, h)) * k;
            float halfW = (1.1F + seed * 1.4F);
            emitSpike(buf, mat, 0.0F, y, cx, cy, len, halfW, baseA, false);

            float seedR = hash(i * 37 + 19);
            float yR = frac * h + (seedR - 0.5F) * (h / (float) SPIKES_V) * 0.55F;
            float lenR = spikeLength(seedR, time, i + 120, Math.min(w, h)) * k;
            float halfWR = (1.1F + seedR * 1.4F);
            emitSpike(buf, mat, w, yR, cx, cy, lenR, halfWR, baseA, false);
        }

        BufferUploader.drawWithShader(buf.buildOrThrow());
    }

    private static float spikeLength(float seed, float time, int idx, float refDim) {
        float base = refDim * (seed > 0.72F ? (0.095F + seed * 0.075F) : (0.040F + seed * 0.055F));
        float wave = 0.85F + 0.15F * Mth.sin(time * 3.1F + idx * 1.37F);
        return base * wave;
    }

    /** Emit one slender inward-pointing triangle from border point (bx, by) toward centre (cx, cy). */
    private static void emitSpike(BufferBuilder buf, Matrix4f mat,
                                  float bx, float by, float cx, float cy,
                                  float len, float halfW, int baseA, boolean horizontalEdge) {
        float dx = cx - bx;
        float dy = cy - by;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < 1.0F) return;
        float nx = dx / dist;
        float ny = dy / dist;
        float tx = bx + nx * len;
        float ty = by + ny * len;
        // Base spans along the edge.
        float px = horizontalEdge ? halfW : 0.0F;
        float py = horizontalEdge ? 0.0F : halfW;

        // Base: bright saturated cyan-blue; tip: razor-thin glowing ice-white fading to 0 alpha.
        buf.addVertex(mat, bx - px, by - py, 0).setColor(0x45, 0xCC, 0xFF, baseA);
        buf.addVertex(mat, bx + px, by + py, 0).setColor(0x45, 0xCC, 0xFF, baseA);
        buf.addVertex(mat, tx, ty, 0).setColor(0xD8, 0xFA, 0xFF, 0);
    }

    private static float hash(int n) {
        n = (n << 13) ^ n;
        int m = (n * (n * n * 15731 + 789221) + 1376312589) & 0x7FFFFFFF;
        return (m % 1000) / 1000.0F;
    }
}
