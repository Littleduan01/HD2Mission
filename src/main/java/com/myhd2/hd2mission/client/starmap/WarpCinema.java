package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.HomecomingClient;
import com.myhd2.hd2mission.client.launch.CinemaModel;
import com.myhd2.hd2mission.client.launch.LaunchCinema;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.starmap.OrbitNav;
import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.WarpChoreography;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.io.IOException;

/**
 * Real-time 6-beat interplanetary FTL warp cinema (~9.0s).
 *
 * Uses the closed-hull SS Liberty path exclusively (CinemaModel.drawClosedHull,
 * zero hellpod_flight / reentry_plasma, zero mutation of launch matrices or bay doors).
 *
 * Standard 4-pass render pipeline:
 *   Pass 1 : Analytic space + origin/destination planet + clouds + atmosphere into sceneFbo.
 *   Pass 2 : Closed-hull SS Liberty (warp_ship) + 10 coaxial volumetric thruster plumes & wake (warp_plume).
 *   Pass 3 : SelectiveBloom on planet emissives, engine cores/plumes, stern spill & arrival armor sweep.
 *   Pass 4 : Off-screen displacement refraction + chromatic rim + local heat shimmer + directional star streak.
 *
 * Low-quality & shader-failure fallback preserves all 6 beats, distinct planets, closed-hull ship,
 * sequential engine ramp, and clean bridge cut without crashing or leaving locked states.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class WarpCinema {
    private static final int CONE_SEGMENTS = 12;

    private static ShaderInstance shipShader;
    private static ShaderInstance plumeShader;
    private static ShaderInstance refractShader;
    private static boolean shadersFailed;

    private static TextureTarget sceneFbo;
    private static int fboW, fboH;
    private static int allocations;

    private static OrbitState activeVoyage;
    private static BridgeSpaceRenderer.PlanetStyle originStyle;
    private static BridgeSpaceRenderer.PlanetStyle destStyle;
    private static boolean previewMode;
    private static float previewTimeSec;
    private static boolean arriveAudioTriggered;

    private WarpCinema() {}

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        release();
        shadersFailed = false;
        shipShader = plumeShader = refractShader = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "warp_ship"),
                    DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL), s -> shipShader = s);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "warp_plume"),
                    DefaultVertexFormat.POSITION_TEX_COLOR), s -> plumeShader = s);
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "warp_refract"),
                    DefaultVertexFormat.POSITION_TEX), s -> refractShader = s);
        } catch (IOException | RuntimeException ex) {
            shadersFailed = true;
            HD2Mission.logger().error("[Orbit] WarpCinema shaders failed to load; using fallback renderer", ex);
            release();
        }
    }

    public static boolean active() {
        return activeVoyage != null;
    }

    /** True only on frames where {@link #frame()} is guaranteed to paint a fullscreen opaque warp image. */
    public static boolean suppressWorldRender() {
        if (activeVoyage == null || LaunchClient.departing() || HomecomingClient.inSequence()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DisconnectedScreen || mc.screen instanceof TitleScreen) {
            return false;
        }
        return previewMode || activeVoyage.inTransit(OrbitClient.serverNowMs());
    }

    public static int allocations() {
        return allocations;
    }

    public static boolean shadersReady() {
        return !shadersFailed && shipShader != null && plumeShader != null && refractShader != null;
    }

    public static void begin(OrbitState voyage, StarCatalog catalog, long nowMs) {
        if (voyage == null || voyage.voyageKind() != OrbitState.WARP) return;
        if (LaunchClient.departing() || HomecomingClient.inSequence()) return;
        if (!voyage.inTransit(nowMs)) return;
        previewMode = false;
        activeVoyage = voyage;
        arriveAudioTriggered = false;
        originStyle = BridgeSpaceRenderer.styleFor(appearanceFor(voyage.fromPlanetId(), catalog));
        destStyle = BridgeSpaceRenderer.styleFor(appearanceFor(voyage.planetId(), catalog));
        double initialSec = voyage.progress(nowMs) * WarpChoreography.CANONICAL_SECONDS;
        if (initialSec < 1.2) {
            OrbitSound.playWarpDepart();
        } else if (initialSec >= 4.10 && initialSec < 4.75) {
            arriveAudioTriggered = true;
            OrbitSound.playWarpArrive();
        } else {
            OrbitSound.stopCruise();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof StarMapScreen screen) screen.abort();
        else if (mc.screen != null) mc.setScreen(null);
    }

    /** Isolated QA preview at an exact canonical timestamp [0, 9.0]. */
    public static void previewAt(OrbitState voyage, double seconds) {
        if (voyage == null) {
            stop();
            return;
        }
        var st = StarMapClient.state();
        StarCatalog catalog = st != null ? st.catalog() : null;
        previewMode = true;
        arriveAudioTriggered = true;
        OrbitSound.stopWarp();
        previewTimeSec = (float) Math.clamp(seconds, 0.0, WarpChoreography.CANONICAL_SECONDS);
        activeVoyage = voyage;
        originStyle = BridgeSpaceRenderer.styleFor(appearanceFor(voyage.fromPlanetId(), catalog));
        destStyle = BridgeSpaceRenderer.styleFor(appearanceFor(voyage.planetId(), catalog));
    }

    public static void stop() {
        activeVoyage = null;
        previewMode = false;
        arriveAudioTriggered = false;
        OrbitSound.stopWarp();
        release();
    }

    public static void release() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(WarpCinema::release);
            return;
        }
        if (sceneFbo != null) {
            sceneFbo.destroyBuffers();
            sceneFbo = null;
            fboW = fboH = 0;
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            if (main != null) main.bindWrite(true);
        }
    }

    public static void tick() {
        if (activeVoyage == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (LaunchClient.departing() || HomecomingClient.inSequence()
                || mc.screen instanceof DisconnectedScreen || mc.screen instanceof TitleScreen
                || (!previewMode && (!OrbitClient.inDeckWorld() || mc.player == null))) {
            stop();
            return;
        }
        if (!previewMode) {
            long nowMs = OrbitClient.serverNowMs();
            if (!activeVoyage.inTransit(nowMs)) {
                stop();
            }
        }
    }

    /** Called from LaunchFrameMixin at the very end of GameRenderer.render (after GUI flush). */
    public static void frame() {
        if (activeVoyage == null || LaunchClient.departing() || HomecomingClient.inSequence()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DisconnectedScreen || mc.screen instanceof TitleScreen) {
            stop();
            return;
        }
        float canonicalSec;
        if (previewMode) {
            canonicalSec = previewTimeSec;
        } else {
            long nowMs = OrbitClient.serverNowMs();
            if (!activeVoyage.inTransit(nowMs)) {
                stop();
                return;
            }
            canonicalSec = (float) (activeVoyage.progress(nowMs) * WarpChoreography.CANONICAL_SECONDS);
            if (!arriveAudioTriggered && canonicalSec >= 4.10f) {
                arriveAudioTriggered = true;
                OrbitSound.playWarpArrive();
            }
        }

        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width < 2 || main.height < 2) return;
        float aspect = main.width / (float) main.height;
        boolean low = StarMapClient.low;
        boolean useBloom = StarMapClient.bloom && !low;
        boolean useRefract = shadersReady() && !low;

        WarpChoreography.Frame f = WarpChoreography.sample(canonicalSec, (float) OrbitClient.shakeScale());
        BridgeSpaceRenderer.PlanetStyle style = f.destinationShot() ? destStyle : originStyle;
        if (style == null) style = BridgeSpaceRenderer.styleFor("basalt");

        double lat = f.destinationShot() ? activeVoyage.lat() : activeVoyage.fromLat();
        double lon = f.destinationShot() ? activeVoyage.lon() : activeVoyage.fromLon();
        double hdg = f.destinationShot() ? activeVoyage.heading() : activeVoyage.fromHeading();
        OrbitNav.Vec3d subsat = OrbitNav.unitFromLatLon(lat, lon);

        Matrix4f view = f.viewMatrix();
        Matrix4f proj = f.projectionMatrix(aspect);
        Matrix4f invProj = new Matrix4f(proj).invert();
        Matrix4f camToWarp = new Matrix4f(view).invert();
        camToWarp.m30(0f).m31(0f).m32(0f);
        Matrix4f warpToPlanet = WarpChoreography.warpToPlanetMatrix(subsat, hdg, f.planetUpWarp());
        Matrix4f camToPlanet = new Matrix4f(warpToPlanet).mul(camToWarp);
        Vector3f camPosPlanet = new Vector3f(
                (float) (subsat.x() * f.orbitRadius()),
                (float) (subsat.y() * f.orbitRadius()),
                (float) (subsat.z() * f.orbitRadius()));

        float animSec = previewMode ? canonicalSec : (float) ((Util.getMillis() % 10_000_000L) * 0.001);
        float cloudDrift = animSec * 0.28f;

        int activeTex = GlStateManager._getActiveTexture();
        int prevTex0 = RenderSystem.getShaderTexture(0);
        var prevShader = RenderSystem.getShader();
        var prevProj = new Matrix4f(RenderSystem.getProjectionMatrix());
        var prevSorting = RenderSystem.getVertexSorting();
        float[] prevColor = RenderSystem.getShaderColor().clone();

        try {
            RenderTarget sceneTarget = useRefract ? ensureSceneFbo(main.width, main.height) : main;
            sceneTarget.bindWrite(true);
            RenderSystem.clearColor(0f, 0f, 0f, 1f);
            RenderSystem.clearDepth(1.0);
            RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

            // Pass 1: Analytic space + planet + clouds + atmosphere (reusing BridgeSpaceRenderer).
            BridgeSpaceRenderer.renderBackdrop(sceneTarget, invProj, camToPlanet, camPosPlanet,
                    style, animSec, cloudDrift, low, false);

            // Pass 2: Closed-hull SS Liberty + multi-layer volumetric thruster plumes & wake.
            sceneTarget.bindWrite(true);
            renderShipAndPlumes(f, view, proj, warpToPlanet, style, animSec, false);

            // Pass 3: SelectiveBloom over planet limb/lava + engine plumes/cores + arrival hull sweep.
            // Borrows sceneTarget depth read-only so the hull cleanly occludes background planet rim
            // bloom and aft engine plumes behind the bow.
            if (useBloom) {
                final BridgeSpaceRenderer.PlanetStyle finalStyle = style;
                SelectiveBloom.applyTo(sceneTarget, () -> {
                    RenderSystem.disableDepthTest();
                    RenderSystem.depthMask(false);
                    RenderSystem.disableCull();
                    RenderSystem.disableBlend();
                    BridgeSpaceRenderer.drawEmissiveBackdrop(invProj, camToPlanet, camPosPlanet,
                            finalStyle, animSec, cloudDrift);
                    renderShipAndPlumes(f, view, proj, warpToPlanet, finalStyle, animSec, true);
                }, 0.96f, true);
            }

            // Pass 4: Off-screen displacement refraction + chromatic rim + heat shimmer + starlight streak.
            if (useRefract) {
                renderRefractionPass(main, sceneTarget, f, view, proj, aspect, animSec);
            }
        } catch (RuntimeException ex) {
            HD2Mission.logger().error("[Orbit] WarpCinema frame failed; falling back", ex);
            shadersFailed = true;
            release();
        } finally {
            com.mojang.blaze3d.vertex.VertexBuffer.unbind();
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            main.bindWrite(true);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.setShaderTexture(0, prevTex0);
            RenderSystem.activeTexture(activeTex);
            RenderSystem.setProjectionMatrix(prevProj, prevSorting);
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static TextureTarget ensureSceneFbo(int width, int height) {
        int w = Math.max(2, width);
        int h = Math.max(2, height);
        if (sceneFbo != null && fboW == w && fboH == h) return sceneFbo;
        release();
        sceneFbo = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        sceneFbo.setClearColor(0f, 0f, 0f, 1f);
        sceneFbo.setFilterMode(GL11.GL_LINEAR);
        fboW = w;
        fboH = h;
        allocations++;
        return sceneFbo;
    }

    private static void renderShipAndPlumes(WarpChoreography.Frame f, Matrix4f view, Matrix4f proj,
                                            Matrix4f warpToPlanet, BridgeSpaceRenderer.PlanetStyle style,
                                            float animSec, boolean emissivePass) {
        Matrix4f shipModel = f.shipModelMatrix();
        Matrix4f shipMV = new Matrix4f(view).mul(shipModel);

        // 2a. Closed-hull SS Liberty (depth-tested & depth-writing so hull occludes plumes from front!).
        if (f.showShip()) {
            CinemaModel model = LaunchCinema.hullModel();
            if (model != null) {
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_LEQUAL);
                RenderSystem.depthMask(!emissivePass);
                RenderSystem.disableBlend();
                RenderSystem.disableCull();
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                RenderSystem.setShaderTexture(0, LaunchCinema.HULL);

                if (shipShader != null && !shadersFailed) {
                    // Transform planet sun into WarpSpace then into camera ViewSpace.
                    Matrix4f planetToWarp = new Matrix4f(warpToPlanet).transpose();
                    Vector3f sunWarp = planetToWarp.transformDirection(new Vector3f(style.sunDir())).normalize();
                    Vector3f sunView = view.transformDirection(new Vector3f(sunWarp)).normalize();
                    // Keep subtle readable key even on night-side destinations so steel silhouette shines.
                    if (sunView.z < -0.55f) {
                        sunView.lerp(new Vector3f(0.45f, 0.55f, 0.70f).normalize(), 0.35f).normalize();
                    }
                    Vector3f planetUpView = view.transformDirection(new Vector3f(f.planetUpWarp())).normalize();

                    shipShader.safeGetUniform("SunDirView").set(sunView.x, sunView.y, sunView.z);
                    shipShader.safeGetUniform("PlanetUpView").set(planetUpView.x, planetUpView.y, planetUpView.z);
                    shipShader.safeGetUniform("BounceColor").set(
                            style.atmoR(), style.atmoG(), style.atmoB(),
                            f.destinationShot() ? 0.62f : 0.56f);
                    shipShader.safeGetUniform("WarpFx").set(
                            f.hullSweepPos(), f.hullSweepStrength(), f.engineBackGlow(),
                            emissivePass ? 1f : 0f);
                    model.drawClosedHull(shipMV, proj, shipShader);
                } else if (!emissivePass) {
                    ShaderInstance fallback = GameRenderer.getPositionTexColorShader();
                    if (fallback != null) {
                        model.drawClosedHull(shipMV, proj, fallback);
                    }
                }
            }
        }

        // 2b. Coaxial volumetric thruster plumes on all 10 stern nozzles (additive, depth-tested, no depth write).
        boolean hasEngines = f.showShip()
                && (f.outerEngine() > 0.01f || f.midEngine() > 0.01f || f.innerEngine() > 0.01f);
        if (hasEngines) {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GL11.GL_ONE, GL11.GL_ONE);

            var mvStack = RenderSystem.getModelViewStack();
            mvStack.pushMatrix();
            try {
                mvStack.set(shipMV);
                RenderSystem.applyModelViewMatrix();
                RenderSystem.setProjectionMatrix(proj, VertexSorting.DISTANCE_TO_ORIGIN);

                if (plumeShader != null && !shadersFailed) {
                    RenderSystem.setShader(() -> plumeShader);
                    plumeShader.safeGetUniform("PlumeParams").set(
                            animSec, f.plumeCompression(), emissivePass ? 1f : 0f, 0f);
                    drawAllNozzlePlumes(f, true);
                } else if (!emissivePass) {
                    RenderSystem.setShader(GameRenderer::getPositionColorShader);
                    drawAllNozzlePlumes(f, false);
                }
            } finally {
                mvStack.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }

        // 2c. Short-lived FTL slipstream wake ribbon behind departing / arriving Destroyer.
        if (f.wakeAlpha() > 0.01f) {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GL11.GL_ONE, GL11.GL_ONE);

            var mvStack = RenderSystem.getModelViewStack();
            mvStack.pushMatrix();
            try {
                mvStack.set(view);
                RenderSystem.applyModelViewMatrix();
                RenderSystem.setProjectionMatrix(proj, VertexSorting.DISTANCE_TO_ORIGIN);

                float headX = f.showShip() ? f.shipPos().x - 118f : Math.min(3600f, f.shipPos().x - 118f);
                float tailX = f.wakeTailX();
                if (headX > tailX + 20f) {
                    if (plumeShader != null && !shadersFailed) {
                        RenderSystem.setShader(() -> plumeShader);
                        plumeShader.safeGetUniform("PlumeParams").set(
                                animSec, 1f, emissivePass ? 1f : 0f, 1f);
                        drawWakeRibbons(headX, tailX, f.wakeAlpha(), true);
                    } else if (!emissivePass) {
                        RenderSystem.setShader(GameRenderer::getPositionColorShader);
                        drawWakeRibbons(headX, tailX, f.wakeAlpha(), false);
                    }
                }
            } finally {
                mvStack.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    private static void drawAllNozzlePlumes(WarpChoreography.Frame f, boolean withUv) {
        var format = withUv ? DefaultVertexFormat.POSITION_TEX_COLOR : DefaultVertexFormat.POSITION_COLOR;
        var b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, format);
        for (WarpChoreography.Nozzle n : WarpChoreography.NOZZLES) {
            float power = f.engineForTier(n.tier());
            if (power <= 0.01f) continue;

            float baseLen = (14f + 68f * power) * (n.tier() == 2 ? 1.24f : (n.tier() == 1 ? 1.08f : 0.88f));
            float r0 = n.radius() * (0.90f + 0.30f * power);

            // Outer turbulent blue shear sheath
            emitCone(b, withUv, n.x(), n.y(), n.z(), r0 * 1.28f, r0 * 0.72f, baseLen * 1.28f,
                    0.14f, 0.48f, 1.00f, Math.min(1f, 0.42f * power));
            // Mid cyan ion jet
            emitCone(b, withUv, n.x(), n.y(), n.z(), r0 * 0.94f, r0 * 0.36f, baseLen,
                    0.30f, 0.84f, 1.00f, Math.min(1f, 0.76f * power));
            // White-hot inner Mach core
            emitCone(b, withUv, n.x(), n.y(), n.z(), r0 * 0.52f, r0 * 0.10f, baseLen * 0.56f,
                    0.88f, 0.98f, 1.00f, Math.min(1f, 0.95f * power));

            // Glowing nozzle mouth cap right at engine exit (-X)
            emitCap(b, withUv, n.x() - 0.35f, n.y(), n.z(), r0 * 0.92f,
                    0.86f, 0.97f, 1.00f, Math.min(1f, 0.92f * power));
        }
        var built = b.build();
        if (built != null) BufferUploader.drawWithShader(built);
    }

    private static void emitCone(com.mojang.blaze3d.vertex.BufferBuilder b, boolean withUv,
                                 float nx, float ny, float nz, float rStart, float rEnd, float length,
                                 float cr, float cg, float cb, float ca) {
        float x0 = nx;
        float x1 = nx - length;
        for (int i = 0; i < CONE_SEGMENTS; i++) {
            float u0 = i / (float) CONE_SEGMENTS;
            float u1 = (i + 1) / (float) CONE_SEGMENTS;
            double a0 = u0 * Math.PI * 2.0;
            double a1 = u1 * Math.PI * 2.0;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            addPlumeVert(b, withUv, x0, ny + s0 * rStart, nz + c0 * rStart, u0, 0f, cr, cg, cb, ca);
            addPlumeVert(b, withUv, x0, ny + s1 * rStart, nz + c1 * rStart, u1, 0f, cr, cg, cb, ca);
            addPlumeVert(b, withUv, x1, ny + s1 * rEnd,   nz + c1 * rEnd,   u1, 1f, cr, cg, cb, ca * 0.08f);
            addPlumeVert(b, withUv, x1, ny + s0 * rEnd,   nz + c0 * rEnd,   u0, 1f, cr, cg, cb, ca * 0.08f);
        }
    }

    private static void emitCap(com.mojang.blaze3d.vertex.BufferBuilder b, boolean withUv,
                                float x, float ny, float nz, float r,
                                float cr, float cg, float cb, float ca) {
        addPlumeVert(b, withUv, x, ny - r, nz - r, 0f, 0.02f, cr, cg, cb, ca);
        addPlumeVert(b, withUv, x, ny + r, nz - r, 0.5f, 0.02f, cr, cg, cb, ca);
        addPlumeVert(b, withUv, x, ny + r, nz + r, 1f, 0.02f, cr, cg, cb, ca);
        addPlumeVert(b, withUv, x, ny - r, nz + r, 0.5f, 0.02f, cr, cg, cb, ca);
    }

    private static void drawWakeRibbons(float headX, float tailX, float alpha, boolean withUv) {
        var format = withUv ? DefaultVertexFormat.POSITION_TEX_COLOR : DefaultVertexFormat.POSITION_COLOR;
        var b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, format);
        float halfSpan = 34f;
        // Horizontal slipstream sheet
        addPlumeVert(b, withUv, headX, 2f, -halfSpan, 0f, 0f, 0.50f, 0.88f, 1.00f, alpha);
        addPlumeVert(b, withUv, headX, 2f,  halfSpan, 1f, 0f, 0.50f, 0.88f, 1.00f, alpha);
        addPlumeVert(b, withUv, tailX, 2f,  halfSpan * 0.45f, 1f, 1f, 0.20f, 0.65f, 1.00f, alpha * 0.1f);
        addPlumeVert(b, withUv, tailX, 2f, -halfSpan * 0.45f, 0f, 1f, 0.20f, 0.65f, 1.00f, alpha * 0.1f);
        // Vertical slipstream sheet
        addPlumeVert(b, withUv, headX, 2f - halfSpan * 0.65f, 0f, 0f, 0f, 0.50f, 0.88f, 1.00f, alpha * 0.85f);
        addPlumeVert(b, withUv, headX, 2f + halfSpan * 0.65f, 0f, 1f, 0f, 0.50f, 0.88f, 1.00f, alpha * 0.85f);
        addPlumeVert(b, withUv, tailX, 2f + halfSpan * 0.30f, 0f, 1f, 1f, 0.20f, 0.65f, 1.00f, alpha * 0.08f);
        addPlumeVert(b, withUv, tailX, 2f - halfSpan * 0.30f, 0f, 0f, 1f, 0.20f, 0.65f, 1.00f, alpha * 0.08f);
        var built = b.build();
        if (built != null) BufferUploader.drawWithShader(built);
    }

    private static void addPlumeVert(com.mojang.blaze3d.vertex.BufferBuilder b, boolean withUv,
                                     float x, float y, float z, float u, float v,
                                     float r, float g, float bl, float a) {
        if (withUv) b.addVertex(x, y, z).setUv(u, v).setColor(r, g, bl, a);
        else b.addVertex(x, y, z).setColor(r, g, bl, a);
    }

    private static void renderRefractionPass(RenderTarget main, RenderTarget sceneTarget,
                                             WarpChoreography.Frame f, Matrix4f view, Matrix4f proj,
                                             float aspect, float animSec) {
        Matrix4f vp = new Matrix4f(proj).mul(view);
        float[] waveUv = WarpChoreography.projectUv(vp, f.waveWorldAnchor());
        float waveU = waveUv != null ? waveUv[0] : 0.5f;
        float waveV = waveUv != null ? waveUv[1] : 0.5f;

        // Screen-space departure / arrival vector for directional starlight streak.
        float[] p0 = WarpChoreography.projectUv(vp, new Vector3f(f.shipPos().x, 0f, 0f));
        float[] p1 = WarpChoreography.projectUv(vp, new Vector3f(f.shipPos().x + 250f, 0f, 0f));
        float sdx = 1f, sdy = 0f;
        if (p0 != null && p1 != null) {
            float dx = p1[0] - p0[0], dy = p1[1] - p0[1];
            float len = (float) Math.hypot(dx, dy);
            if (len > 1e-4f) {
                sdx = dx / len;
                sdy = dy / len;
            }
        }

        // Local stern heat shimmer center strictly behind stern nozzles.
        Vector3f sternWorld = f.shipModelMatrix().transformPosition(new Vector3f(-168f, 2f, 0f));
        float[] heatUv = WarpChoreography.projectUv(vp, sternWorld);
        float heatU = heatUv != null ? heatUv[0] : 0.5f;
        float heatV = heatUv != null ? heatUv[1] : 0.5f;
        float heatAmt = (heatUv != null && f.showShip()) ? f.heatStrength() : 0f;

        main.bindWrite(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.setShader(() -> refractShader);
        RenderSystem.setShaderTexture(0, sceneTarget.getColorTextureId());

        refractShader.safeGetUniform("WaveCenter").set(waveU, waveV, aspect, animSec);
        refractShader.safeGetUniform("WaveParams").set(
                f.waveRadius(), f.waveWidth(), f.waveRefract(), f.waveChroma());
        refractShader.safeGetUniform("StreakParams").set(sdx, sdy, f.streakStrength(), heatAmt);
        refractShader.safeGetUniform("HeatCenter").set(heatU, heatV, 0.14f, f.waveGlow());

        var q = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        q.addVertex(-1f, -1f, 0f).setUv(0f, 0f);
        q.addVertex(1f, -1f, 0f).setUv(1f, 0f);
        q.addVertex(1f, 1f, 0f).setUv(1f, 1f);
        q.addVertex(-1f, 1f, 0f).setUv(0f, 1f);
        BufferUploader.drawWithShader(q.buildOrThrow());
    }

    private static String appearanceFor(String planetId, StarCatalog catalog) {
        if (catalog != null && catalog.planet(planetId) != null) {
            return catalog.planet(planetId).appearance();
        }
        if (planetId == null) return "earth";
        return switch (planetId) {
            case "cinder" -> "basalt";
            case "flare" -> "ember";
            case "frost" -> "ice";
            case "dune" -> "desert";
            case "storm" -> "gas";
            default -> "earth";
        };
    }
}
