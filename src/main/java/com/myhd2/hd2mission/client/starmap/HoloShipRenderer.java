package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.launch.CinemaModel;
import com.myhd2.hd2mission.client.launch.LaunchCinema;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.io.IOException;

/**
 * Miniature translucent holographic SS Liberty rendered above the table globe.
 * Uses the real closed-hull SS Liberty mesh (liberty.bin groups 0..9, excluding hellpod_flight
 * & flames) rendered into an off-screen depth/normal G-buffer, then edge-extracted so only
 * crisp outer silhouettes and key armor creases glow while interior faces stay transparent
 * and hidden back-side edges are completely culled.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class HoloShipRenderer {
    public static final float SHIP_SCALE = 0.00245f; // 252 units * 0.00245 ~= 0.62 blocks long
    private static final float ORTHO_HALF = 152f;
    private static final float ORTHO_DEPTH = 220f;
    private static final Matrix4f ORTHO = new Matrix4f().ortho(
            -ORTHO_HALF, ORTHO_HALF, -ORTHO_HALF, ORTHO_HALF, -ORTHO_DEPTH, ORTHO_DEPTH);

    private static ShaderInstance gbufferShader;
    private static ShaderInstance edgeShader;
    private static TextureTarget gbuffer;
    private static int gbufferSize;
    private static int allocations;
    private static boolean disabled;
    private static boolean preparedThisFrame;
    private static Vec3 cachedLocalPos = Vec3.ZERO;
    private static Vector3f cachedRight = new Vector3f(1, 0, 0);
    private static Vector3f cachedUp = new Vector3f(0, 1, 0);
    private static float cachedOpacity;
    private static float cachedScale = 1.0f;
    private static float cachedTimeSec;
    private static boolean cachedScanActive;
    // Throttle G-buffer redraw to pose/scan change or 30 Hz.
    private static long lastGbufferMs;
    private static float lastScanReveal = -1f;
    private static final Matrix4f lastMiniModelView = new Matrix4f();
    private static boolean hasLastGbuffer;

    private HoloShipRenderer() {}

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        release();
        disabled = false;
        gbufferShader = edgeShader = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "holo_ship_gbuffer"),
                    DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL), s -> gbufferShader = s);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "holo_ship_edge"),
                    DefaultVertexFormat.POSITION_TEX), s -> edgeShader = s);
        } catch (IOException | RuntimeException ex) {
            disabled = true;
            HD2Mission.logger().warn("[Orbit] HoloShip shaders unavailable", ex);
            release();
        }
    }

    public static int allocations() { return allocations; }
    public static boolean ready() { return !disabled && gbufferShader != null && edgeShader != null; }
    public static boolean isPrepared() { return preparedThisFrame; }

    public static void release() {
        preparedThisFrame = false;
        hasLastGbuffer = false;
        if (gbuffer != null) {
            gbuffer.destroyBuffers();
            gbuffer = null;
            gbufferSize = 0;
            if (Minecraft.getInstance().getMainRenderTarget() != null) {
                Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
            }
        }
    }

    private static void ensureBuffer(int size) {
        if (gbuffer != null && gbufferSize == size) return;
        release();
        gbuffer = new TextureTarget(size, size, true, Minecraft.ON_OSX);
        gbuffer.setClearColor(0f, 0f, 0f, 0f);
        gbuffer.setFilterMode(GL11.GL_NEAREST);
        gbufferSize = size;
        allocations++;
    }

    public static void clearFrame() {
        preparedThisFrame = false;
    }

    public static void prepare(Camera camera, Vec3 shipWorldPos,
                               Vector3f bowWorld, Vector3f upWorld, Vector3f rightWorld,
                               float scanReveal, float opacity, float timeSec, boolean low) {
        prepare(camera, shipWorldPos, bowWorld, upWorld, rightWorld, scanReveal, opacity, timeSec, low, 1.0f);
    }

    /**
     * Step 1: Renders the closed-hull SS Liberty mesh into the off-screen normal+depth G-buffer
     * from the exact camera angle looking at shipWorldPos.
     */
    public static void prepare(Camera camera, Vec3 shipWorldPos,
                               Vector3f bowWorld, Vector3f upWorld, Vector3f rightWorld,
                               float scanReveal, float opacity, float timeSec, boolean low,
                               float scaleMultiplier) {
        preparedThisFrame = false;
        if (disabled || gbufferShader == null || edgeShader == null || opacity <= 0.01f) return;
        CinemaModel model = LaunchCinema.hullModel();
        if (model == null) return;

        Vec3 local = shipWorldPos.subtract(camera.getPosition());
        double dist = local.length();
        if (dist < 0.25) return;

        Vector3f toShip = new Vector3f((float) (local.x / dist), (float) (local.y / dist), (float) (local.z / dist));
        Vector3f billBack = new Vector3f(toShip).negate();
        Vector3f camUp = new Vector3f(camera.getUpVector());
        Vector3f billRight = new Vector3f(camUp).cross(billBack);
        if (billRight.lengthSquared() < 1e-6f) billRight.set(1, 0, 0);
        else billRight.normalize();
        Vector3f billUp = new Vector3f(billBack).cross(billRight).normalize();

        // Mini-camera view matrix: rows are billRight, billUp, billBack.
        Matrix4f miniView = new Matrix4f(
                billRight.x, billUp.x, billBack.x, 0f,
                billRight.y, billUp.y, billBack.y, 0f,
                billRight.z, billUp.z, billBack.z, 0f,
                0f,          0f,       0f,         1f
        );
        // Ship orientation in world space: +X = bow, +Y = dorsal up, +Z = starboard right.
        Matrix4f shipToWorld = new Matrix4f(
                bowWorld.x,   bowWorld.y,   bowWorld.z,   0f,
                upWorld.x,    upWorld.y,    upWorld.z,    0f,
                rightWorld.x, rightWorld.y, rightWorld.z, 0f,
                0f,           0f,           0f,           1f
        );
        Matrix4f miniModelView = new Matrix4f(miniView).mul(shipToWorld);
        int size = low ? 128 : 256;
        float clampedReveal = Math.clamp(scanReveal, 0f, 1.05f);
        long nowMs = net.minecraft.Util.getMillis();
        boolean dirty = !hasLastGbuffer || gbuffer == null || gbufferSize != size
                || Math.abs(clampedReveal - lastScanReveal) > 0.004f
                || !matrixClose(miniModelView, lastMiniModelView);
        if (!dirty || (hasLastGbuffer && gbuffer != null && gbufferSize == size && nowMs - lastGbufferMs < 33L)) {
            cachedLocalPos = local;
            cachedRight = billRight;
            cachedUp = billUp;
            cachedOpacity = opacity;
            cachedScale = Math.clamp(scaleMultiplier, 0.35f, 1.6f);
            cachedTimeSec = timeSec;
            cachedScanActive = scanReveal < 0.99f;
            preparedThisFrame = true;
            return;
        }

        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        var prevShader = RenderSystem.getShader();

        try {
            ensureBuffer(size);
            gbuffer.clear(Minecraft.ON_OSX);
            gbuffer.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            gbufferShader.safeGetUniform("ScanReveal").set(clampedReveal);
            model.drawClosedHull(miniModelView, ORTHO, gbufferShader);

            lastMiniModelView.set(miniModelView);
            lastScanReveal = clampedReveal;
            lastGbufferMs = nowMs;
            hasLastGbuffer = true;
            cachedLocalPos = local;
            cachedRight = billRight;
            cachedUp = billUp;
            cachedOpacity = opacity;
            cachedScale = Math.clamp(scaleMultiplier, 0.35f, 1.6f);
            cachedTimeSec = timeSec;
            cachedScanActive = scanReveal < 0.99f;
            preparedThisFrame = true;
        } catch (RuntimeException ex) {
            disabled = true;
            HD2Mission.logger().warn("[Orbit] HoloShip G-buffer render failed", ex);
            release();
        } finally {
            com.mojang.blaze3d.vertex.VertexBuffer.unbind();
            main.bindWrite(true);
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static boolean matrixClose(Matrix4f a, Matrix4f b) {
        return Math.abs(a.m00() - b.m00()) < 1e-3f && Math.abs(a.m01() - b.m01()) < 1e-3f && Math.abs(a.m02() - b.m02()) < 1e-3f
                && Math.abs(a.m10() - b.m10()) < 1e-3f && Math.abs(a.m11() - b.m11()) < 1e-3f && Math.abs(a.m12() - b.m12()) < 1e-3f
                && Math.abs(a.m20() - b.m20()) < 1e-3f && Math.abs(a.m21() - b.m21()) < 1e-3f && Math.abs(a.m22() - b.m22()) < 1e-3f;
    }

    /**
     * Step 2: Draws the edge-extracted transparent holographic miniature SS Liberty quad
     * into the active render target (main scene or SelectiveBloom mask) with depth testing.
     */
    public static void drawBillboard(boolean emissivePass) {
        if (!preparedThisFrame || gbuffer == null || edgeShader == null) return;
        int prevTex0 = RenderSystem.getShaderTexture(0);
        var prevShader = RenderSystem.getShader();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(() -> edgeShader);
            RenderSystem.setShaderTexture(0, gbuffer.getColorTextureId());
            float texel = 1.0f / Math.max(1, gbufferSize);
            edgeShader.safeGetUniform("TexelSize").set(texel, texel);
            edgeShader.safeGetUniform("HoloParams").set(
                    cachedTimeSec, cachedOpacity, emissivePass ? 1f : 0f, cachedScanActive ? 1f : 0f);

            float half = ORTHO_HALF * SHIP_SCALE * cachedScale;
            float cx = (float) cachedLocalPos.x, cy = (float) cachedLocalPos.y, cz = (float) cachedLocalPos.z;
            float rx = cachedRight.x * half, ry = cachedRight.y * half, rz = cachedRight.z * half;
            float ux = cachedUp.x * half,    uy = cachedUp.y * half,    uz = cachedUp.z * half;

            var q = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            q.addVertex(cx - rx - ux, cy - ry - uy, cz - rz - uz).setUv(0f, 0f);
            q.addVertex(cx + rx - ux, cy + ry - uy, cz + rz - uz).setUv(1f, 0f);
            q.addVertex(cx + rx + ux, cy + ry + uy, cz + rz + uz).setUv(1f, 1f);
            q.addVertex(cx - rx + ux, cy - ry + uy, cz - rz + uz).setUv(0f, 1f);
            BufferUploader.drawWithShader(q.buildOrThrow());
        } finally {
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.setShaderTexture(0, prevTex0);
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
