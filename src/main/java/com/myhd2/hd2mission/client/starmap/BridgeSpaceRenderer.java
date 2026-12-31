package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.starmap.OrbitNav;
import com.myhd2.hd2mission.starmap.StarCatalog;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.io.IOException;
import java.util.Map;

/**
 * Persistent orbital space, layered starfield, curved planet surface, dual-layer clouds,
 * optical-path atmosphere, and selective rim/magma bloom outside the Super Destroyer windows.
 *
 * Runs in Stage.AFTER_SKY (before solid deck geometry and translucent viewport glass)
 * so bridge walls, pillars, equipment, players, and glass naturally occlude/composite it
 * without touching the main depth buffer.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class BridgeSpaceRenderer {
    // Low-orbit framing calibrated to Eclipse R3.1 wrap-around windows (bow Z=0, side X=20/64,
    // glass Y=74..80, 1.5x DeckScale eye height = 2.43 blocks):
    //   REST_BOW_PITCH_RAD = 16 deg -> gentle bow-down orbital pitch so the curved planet and
    //                                  glowing atmosphere appear cleanly through the front viewport
    //                                  from the starmap table without diving vertically.
    //   ORBIT_RADIUS = 1.020        -> low orbital altitude (~127 km on Earth): horizon sits at
    //                                  +4.63 deg ahead (above front consoles) and slopes smoothly
    //                                  down across the wrap-around side windows.
    public static final float ORBIT_RADIUS = OrbitNav.BRIDGE_ORBIT_RADIUS;
    public static final double REST_BOW_PITCH_RAD = OrbitNav.BRIDGE_REST_BOW_PITCH_RAD;

    private static final ResourceLocation CLOUD_TEX =
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "launch/atmosphere.png");
    private static final Map<String, ResourceLocation> HI_RES_SURFACES = Map.of(
            "earth", ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/starmap/earth.png"),
            "basalt", ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "launch/basalt.png"),
            "ember", ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "launch/ember.png"),
            "ice", ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/starmap/ice.png"),
            "desert", ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/starmap/desert.png"),
            "gas", ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/starmap/gas.png")
    );

    public record PlanetStyle(String appearance, ResourceLocation surface,
                              Vector3f sunDir,
                              float atmoR, float atmoG, float atmoB, float atmoDensity,
                              float twiR, float twiG, float twiB, float atmoRadius,
                              float cloudR, float cloudG, float cloudB, float cloudOpacity,
                              float lavaEmissive, float oceanSpec, float cloudRadius, float detailAmp) {}

    private static ShaderInstance spaceShader;
    private static boolean shaderFailed;
    private static String shaderFailureReason = "";

    private BridgeSpaceRenderer() {}

    public static boolean shaderReady() { return spaceShader != null && !shaderFailed; }
    public static String shaderFailureReason() { return shaderFailureReason; }

    public static PlanetStyle styleFor(String appearance) {
        String skin = appearance == null ? "earth" : appearance;
        ResourceLocation tex = HI_RES_SURFACES.getOrDefault(skin, HI_RES_SURFACES.get("basalt"));
        return switch (skin) {
            case "basalt" -> new PlanetStyle(
                    "basalt", tex,
                    // Cinder: upper-right side-lit sun -> dramatic volcanic ridges + twilight fissure glow on left/night
                    new Vector3f(0.46f, 0.60f, 0.65f).normalize(),
                    0.46f, 0.74f, 0.96f, 1.16f,
                    0.98f, 0.50f, 0.24f, 1.070f,
                    0.82f, 0.88f, 0.94f, 0.58f,
                    1.05f, 0.0f, 1.016f, 1.22f);
            case "ember" -> new PlanetStyle(
                    "ember", tex,
                    // Flare: left-low dramatic sun -> rich obsidian crust, glowing magma rivers & fiery atmosphere
                    new Vector3f(-0.72f, 0.26f, 0.64f).normalize(),
                    0.98f, 0.40f, 0.12f, 1.18f,
                    1.00f, 0.68f, 0.24f, 1.074f,
                    0.86f, 0.54f, 0.34f, 0.56f,
                    0.92f, 0.0f, 1.018f, 1.32f);
            case "ice" -> new PlanetStyle(
                    "ice", tex,
                    new Vector3f(-0.55f, 0.52f, 0.65f).normalize(),
                    0.42f, 0.86f, 1.00f, 1.12f,
                    0.72f, 0.92f, 1.00f, 1.068f,
                    0.90f, 0.97f, 1.00f, 0.48f,
                    0.0f, 0.35f, 1.014f, 0.85f);
            case "desert" -> new PlanetStyle(
                    "desert", tex,
                    new Vector3f(0.62f, 0.44f, 0.65f).normalize(),
                    0.96f, 0.66f, 0.36f, 1.05f,
                    1.00f, 0.46f, 0.18f, 1.064f,
                    0.94f, 0.84f, 0.68f, 0.34f,
                    0.0f, 0.0f, 1.014f, 1.00f);
            case "gas" -> new PlanetStyle(
                    "gas", tex,
                    new Vector3f(-0.66f, 0.38f, 0.65f).normalize(),
                    0.76f, 0.48f, 0.98f, 1.32f,
                    1.00f, 0.58f, 0.84f, 1.080f,
                    0.90f, 0.74f, 0.96f, 0.62f,
                    0.0f, 0.0f, 1.018f, 0.65f);
            default -> new PlanetStyle(
                    "earth", tex,
                    new Vector3f(-0.58f, 0.44f, 0.68f).normalize(),
                    0.26f, 0.60f, 1.00f, 1.18f,
                    0.98f, 0.52f, 0.28f, 1.068f,
                    0.96f, 0.98f, 1.00f, 0.56f,
                    0.0f, 0.85f, 1.015f, 0.72f);
        };
    }

    public static void prewarm(String planetId, StarCatalog catalog) {
        String skin = "basalt";
        if (catalog != null && catalog.planet(planetId) != null) {
            skin = catalog.planet(planetId).appearance();
        } else if ("flare".equals(planetId)) skin = "ember";
        else if ("earth".equals(planetId)) skin = "earth";
        else if ("frost".equals(planetId)) skin = "ice";
        else if ("dune".equals(planetId)) skin = "desert";
        else if ("storm".equals(planetId)) skin = "gas";
        var textures = Minecraft.getInstance().getTextureManager();
        textures.preload(styleFor(skin).surface(), Util.backgroundExecutor());
        textures.preload(CLOUD_TEX, Util.backgroundExecutor());
    }

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        spaceShader = null;
        shaderFailed = false;
        shaderFailureReason = "";
        try {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "bridge_space");
            event.registerShader(new ShaderInstance(event.getResourceProvider(), id, DefaultVertexFormat.POSITION_TEX),
                    shader -> spaceShader = shader);
        } catch (IOException | RuntimeException ex) {
            shaderFailed = true;
            shaderFailureReason = ex.toString();
            HD2Mission.logger().error("[Orbit] bridge_space shader failed to load; using basic sky fallback: {}",
                    shaderFailureReason, ex);
        }
    }

    @SubscribeEvent
    public static void preload(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ClientLevel level)
                || !level.dimension().location().getPath().startsWith("hd2deck_r31_")) return;
        var textures = Minecraft.getInstance().getTextureManager();
        var bg = Util.backgroundExecutor();
        for (ResourceLocation loc : HI_RES_SURFACES.values()) textures.preload(loc, bg);
        textures.preload(CLOUD_TEX, bg);
    }

    public static void release() {
        // Shaders and textures are managed by Minecraft's resource/texture managers.
    }

    /**
     * Builds the orthonormal rotation matrix mapping Super Destroyer deck space
     * (+X right, +Y up, -Z bow) into planet body space (+Y north, +Z lon 0, +X lon +90E).
     */
    public static Matrix4f deckToPlanetMatrix(OrbitNav.Vec3d subsat, double headingDeg,
                                              double bankRad, double pitchTrimRad) {
        OrbitNav.BridgeFrame f = OrbitNav.bridgeFrame(subsat, headingDeg, bankRad, pitchTrimRad);
        // Column-major JOML matrix: col0 = +X(right), col1 = +Y(up), col2 = +Z(aft = -forward)
        return new Matrix4f(
                (float) f.right().x(),    (float) f.right().y(),    (float) f.right().z(),    0f,
                (float) f.up().x(),       (float) f.up().y(),       (float) f.up().z(),       0f,
                (float) -f.forward().x(), (float) -f.forward().y(), (float) -f.forward().z(), 0f,
                0f,                       0f,                       0f,                       1f
        );
    }

    /**
     * Reconstructs the view-space direction ray at infinity (view-space w = 0) for an NDC pixel,
     * matching {@code bridge_space.fsh}. Cancels translation baked into Minecraft's projection
     * matrix ({@code GameRenderer.bobView}) while preserving FOV, aspect, and bob/hurt rotations.
     */
    public static Vector3f unprojectSkyRay(Matrix4f invProj, float ndcX, float ndcY) {
        Vector4f v0 = invProj.transform(new Vector4f(ndcX, ndcY, 0f, 1f));
        Vector4f vz = invProj.transform(new Vector4f(0f, 0f, 1f, 0f));
        Vector3f dir;
        if (Math.abs(vz.w) > 1e-6f) {
            float k = v0.w / vz.w;
            dir = new Vector3f(v0.x - k * vz.x, v0.y - k * vz.y, v0.z - k * vz.z);
        } else {
            float invW = 1f / Math.max(Math.abs(v0.w), 1e-6f);
            dir = new Vector3f(v0.x * invW, v0.y * invW, v0.z * invW);
        }
        return dir.normalize();
    }

    @SubscribeEvent
    public static void renderAfterSky(RenderLevelStageEvent event) {
        // Run after solid blocks with GL_LEQUAL at z=1.0 so hardware Early-Z
        // skips 85%+ bridge floor/wall/console pixels before fragment shading while still drawing
        // cleanly behind translucent viewport glass.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) return;
        if (!OrbitClient.inDeckWorld() || WarpCinema.active() || LaunchClient.departing()) return;

        OrbitNav.CruiseSample sample = OrbitClient.currentCruiseSample();
        PlanetStyle style = bridgeStyleFor(styleFor(OrbitClient.activeAppearance()));
        Matrix4f invProj = new Matrix4f(event.getProjectionMatrix()).invert();
        Matrix4f camToDeck = new Matrix4f(event.getModelViewMatrix()).invert();
        // Zero translation on camToDeck so walking around the deck never introduces star parallax.
        camToDeck.m30(0f).m31(0f).m32(0f);
        Matrix4f deckToPlanet = deckToPlanetMatrix(sample.subsat(), sample.headingDeg(),
                sample.bankRad(), sample.pitchTrimRad());
        Matrix4f camToPlanet = new Matrix4f(deckToPlanet).mul(camToDeck);

        float orbitRadius = OrbitNav.bridgeOrbitRadius();
        Vector3f camPosPlanet = new Vector3f(
                (float) (sample.subsat().x() * orbitRadius),
                (float) (sample.subsat().y() * orbitRadius),
                (float) (sample.subsat().z() * orbitRadius));
        float timeSec = (float) ((Util.getMillis() % 10_000_000L) * 0.001);
        float cloudDrift = timeSec * 0.35f + (float) (sample.arcProgress() * 0.9);
        boolean low = StarMapClient.low;

        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        renderBackdrop(main, invProj, camToPlanet, camPosPlanet, style, timeSec, cloudDrift, low, StarMapClient.bloom && !low, true);
    }

    /**
     * Scales the atmosphere and cloud shells to stay strictly below {@link #ORBIT_RADIUS} for the
     * low-orbit bridge window while preserving grazing atmospheric brightness, leaving WarpCinema's
     * higher-altitude exterior framing ({@link #styleFor}) completely untouched.
     */
    public static PlanetStyle bridgeStyleFor(PlanetStyle base) {
        float bridgeAtmoR = OrbitNav.bridgeAtmoRadius(base.atmoRadius());
        float bridgeCloudR = OrbitNav.bridgeCloudRadius(base.cloudRadius(), bridgeAtmoR);
        float densityBoost = OrbitNav.bridgeAtmoDensityScale(base.atmoRadius(), bridgeAtmoR);
        return new PlanetStyle(
                base.appearance(), base.surface(), base.sunDir(),
                base.atmoR(), base.atmoG(), base.atmoB(), base.atmoDensity() * densityBoost,
                base.twiR(), base.twiG(), base.twiB(), bridgeAtmoR,
                base.cloudR(), base.cloudG(), base.cloudB(), base.cloudOpacity(),
                base.lavaEmissive(), base.oceanSpec(), bridgeCloudR, base.detailAmp()
        );
    }

    /**
     * Reusable full-screen space + planet + cloud + atmosphere pass.
     * Shared by both the persistent bridge window (AFTER_SKY) and WarpCinema (off-screen scene FBO)
     * so destination planets match identically across exterior shots and the bridge view.
     */
    public static void renderBackdrop(RenderTarget destination, Matrix4f invProj, Matrix4f camToPlanet,
                                      Vector3f camPosPlanet, PlanetStyle style,
                                      float timeSec, float cloudDrift, boolean low, boolean bloom) {
        renderBackdrop(destination, invProj, camToPlanet, camPosPlanet, style, timeSec, cloudDrift, low, bloom, false);
    }

    public static void renderBackdrop(RenderTarget destination, Matrix4f invProj, Matrix4f camToPlanet,
                                      Vector3f camPosPlanet, PlanetStyle style,
                                      float timeSec, float cloudDrift, boolean low, boolean bloom,
                                      boolean earlyZ) {
        if (destination == null) return;
        if (spaceShader == null || shaderFailed) {
            renderFallbackSky(style);
            return;
        }
        int prevTex0 = RenderSystem.getShaderTexture(0);
        int prevTex1 = RenderSystem.getShaderTexture(1);
        var prevShader = RenderSystem.getShader();
        float[] prevColor = RenderSystem.getShaderColor();
        float cr = prevColor[0], cg = prevColor[1], cb = prevColor[2], ca = prevColor[3];

        try {
            destination.bindWrite(true);
            if (earlyZ) {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
            } else {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

            drawPass(invProj, camToPlanet, camPosPlanet, style, timeSec, cloudDrift, low, false);

            if (bloom) {
                SelectiveBloom.applyTo(destination, () -> {
                    if (earlyZ) {
                        RenderSystem.enableDepthTest();
                        RenderSystem.depthFunc(GL11.GL_LEQUAL);
                    } else {
                        RenderSystem.disableDepthTest();
                    }
                    RenderSystem.depthMask(false);
                    RenderSystem.disableCull();
                    RenderSystem.disableBlend();
                    drawPass(invProj, camToPlanet, camPosPlanet, style, timeSec, cloudDrift, low, true);
                }, 1.18f, earlyZ);
            }
        } catch (RuntimeException ex) {
            shaderFailed = true;
            shaderFailureReason = ex.toString();
            HD2Mission.logger().error("[Orbit] bridge_space render failure; falling back to basic sky", ex);
            renderFallbackSky(style);
        } finally {
            destination.bindWrite(true);
            RenderSystem.activeTexture(GL13.GL_TEXTURE1);
            RenderSystem.setShaderTexture(1, prevTex1);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.setShaderTexture(0, prevTex0);
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.setShaderColor(cr, cg, cb, ca);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    static void drawEmissiveBackdrop(Matrix4f invProj, Matrix4f camToPlanet, Vector3f camPosPlanet,
                                     PlanetStyle style, float timeSec, float cloudDrift) {
        if (spaceShader == null || shaderFailed) return;
        drawPass(invProj, camToPlanet, camPosPlanet, style, timeSec, cloudDrift, false, true);
    }

    private static void drawPass(Matrix4f invProj, Matrix4f camToPlanet, Vector3f camPosPlanet,
                                 PlanetStyle style, float timeSec, float cloudDrift,
                                 boolean low, boolean emissive) {
        RenderSystem.setShader(() -> spaceShader);
        RenderSystem.setShaderTexture(0, style.surface());
        RenderSystem.setShaderTexture(1, CLOUD_TEX);
        spaceShader.safeGetUniform("InvProjMat").set(invProj);
        spaceShader.safeGetUniform("CamToPlanet").set(camToPlanet);
        spaceShader.safeGetUniform("CamPosPlanet").set(camPosPlanet.x, camPosPlanet.y, camPosPlanet.z);
        spaceShader.safeGetUniform("SunDirPlanet").set(style.sunDir().x, style.sunDir().y, style.sunDir().z);
        spaceShader.safeGetUniform("TimeParams").set(timeSec, cloudDrift, low ? 1f : 0f, emissive ? 1f : 0f);
        spaceShader.safeGetUniform("AtmoColor").set(style.atmoR(), style.atmoG(), style.atmoB(), style.atmoDensity());
        spaceShader.safeGetUniform("TwilightColor").set(style.twiR(), style.twiG(), style.twiB(), style.atmoRadius());
        spaceShader.safeGetUniform("CloudColor").set(style.cloudR(), style.cloudG(), style.cloudB(), style.cloudOpacity());
        spaceShader.safeGetUniform("SurfaceParams").set(style.lavaEmissive(), style.oceanSpec(),
                style.cloudRadius(), style.detailAmp());

        var q = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        q.addVertex(-1f, -1f, 0f).setUv(0f, 0f);
        q.addVertex(1f, -1f, 0f).setUv(1f, 0f);
        q.addVertex(1f, 1f, 0f).setUv(1f, 1f);
        q.addVertex(-1f, 1f, 0f).setUv(0f, 1f);
        BufferUploader.drawWithShader(q.buildOrThrow());
    }

    /** Basic guaranteed-safe gradient sky fallback if custom GLSL shader compilation ever fails. */
    private static void renderFallbackSky(PlanetStyle style) {

        var prevShader = RenderSystem.getShader();
        var prevProj = new Matrix4f(RenderSystem.getProjectionMatrix());
        var prevSorting = RenderSystem.getVertexSorting();
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        try {
            mv.identity();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(new Matrix4f(), com.mojang.blaze3d.vertex.VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            int lowCol = 0xff000000
                    | ((int) (style.atmoR() * 75) << 16)
                    | ((int) (style.atmoG() * 75) << 8)
                    | (int) (style.atmoB() * 75);
            int topCol = 0xff02050c;
            var b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            b.addVertex(-1, -1, 0).setColor(lowCol);
            b.addVertex(1, -1, 0).setColor(lowCol);
            b.addVertex(1, 1, 0).setColor(topCol);
            b.addVertex(-1, 1, 0).setColor(topCol);
            BufferUploader.drawWithShader(b.buildOrThrow());
        } finally {
            mv.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(prevProj, prevSorting);
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
