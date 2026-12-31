package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.BuiltInPackSource;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Replaces the Eclipse R3.1 overhead globe module (X=28..30, Y=79..83, Z=70..80) with a
 * solid armored downward-tilted (~19.6 deg) command display screen that defaults to a matte
 * black powered-off screen, and registers the top-priority built-in {@code deck_emblems}
 * resource pack that unifies all remaining deck globe emblems to pure-white Earth icons.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class BridgeScreenRenderer {
    public static final ResourceLocation DEFAULT_OFF_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/starmap/bridge_screen_off.png");

    private static final AABB BOUNDS = new AABB(29.8, 78.6, 69.8, 33.1, 84.1, 81.2);
    private static final double MAX_RENDER_DIST_SQR = 96.0 * 96.0;

    private static volatile ResourceLocation customDisplayTexture;

    private BridgeScreenRenderer() {}

    /** Optional hook for future live screen content; pass {@code null} to return to default black screen. */
    public static void setDisplayTexture(ResourceLocation texture) {
        customDisplayTexture = texture;
    }

    public static ResourceLocation displayTexture() {
        ResourceLocation tex = customDisplayTexture;
        return tex != null ? tex : DEFAULT_OFF_TEXTURE;
    }

    /**
     * Registers the built-in {@code resourcepacks/deck_emblems} client resource pack as required
     * and fixed at {@link Pack.Position#TOP} so it automatically overrides {@code file/HD2Deck-R3.1.zip}
     * without modifying {@code Eclipse-R3.1-World.zip}.
     */
    @SubscribeEvent
    public static void addPacks(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) return;
        var container = ModList.get().getModContainerById(HD2Mission.MOD_ID).orElse(null);
        if (container == null) return;
        var modInfo = container.getModInfo();
        Path packPath = modInfo.getOwningFile().getFile().findResource("resourcepacks/deck_emblems");
        String packId = "mod/" + HD2Mission.MOD_ID + ":deck_emblems";
        PackLocationInfo info = new PackLocationInfo(
                packId,
                Component.literal("MyHD2 Super Earth Emblems"),
                PackSource.BUILT_IN,
                Optional.of(new KnownPack("neoforge", packId, modInfo.getVersion().toString()))
        );
        Pack pack = Pack.readMetaAndCreate(
                info,
                BuiltInPackSource.fromName(id -> new PathPackResources(id, packPath)),
                PackType.CLIENT_RESOURCES,
                new PackSelectionConfig(true, Pack.Position.TOP, true)
        );
        if (pack != null) {
            event.addRepositorySource(consumer -> consumer.accept(pack));
        } else {
            HD2Mission.logger().warn("[DeckEmblems] Built-in resource pack metadata missing at {}", packPath);
        }
    }

    @SubscribeEvent
    public static void preload(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ClientLevel level)
                || !level.dimension().location().getPath().startsWith("hd2deck_r31_")) return;
        Minecraft.getInstance().getTextureManager().preload(DEFAULT_OFF_TEXTURE, Util.backgroundExecutor());
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) return;
        if (!OrbitClient.inDeckWorld() || WarpCinema.active() || LaunchClient.departing()) return;
        Vec3 eye = event.getCamera().getPosition();
        if (eye.distanceToSqr(BridgeScreenGeometry.CENTER_X, BridgeScreenGeometry.CENTER_Y,
                BridgeScreenGeometry.CENTER_Z) > MAX_RENDER_DIST_SQR) return;
        if (!event.getFrustum().isVisible(BOUNDS)) return;

        final float ex = (float) eye.x, ey = (float) eye.y, ez = (float) eye.z;

        int active = GlStateManager._getActiveTexture();
        int prevTex0 = RenderSystem.getShaderTexture(0);
        var prevShader = RenderSystem.getShader();
        float[] prevColor = RenderSystem.getShaderColor().clone();

        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        try {
            mv.identity().mul(event.getModelViewMatrix());
            RenderSystem.applyModelViewMatrix();

            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

            // Pass 1: Solid armored 3D chassis, beveled frame, recessed inner walls, top hood & belly plate.
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferBuilder solid = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            BridgeScreenGeometry.emitChassis((ax, ay, az, bx, by, bz, cx, cy, cz, dx, dy, dz, argb) -> {
                solid.addVertex(ax - ex, ay - ey, az - ez).setColor(argb);
                solid.addVertex(bx - ex, by - ey, bz - ez).setColor(argb);
                solid.addVertex(cx - ex, cy - ey, cz - ez).setColor(argb);
                solid.addVertex(dx - ex, dy - ey, dz - ez).setColor(argb);
            });
            var solidData = solid.build();
            if (solidData != null) BufferUploader.drawWithShader(solidData);

            // Pass 2: Recessed giant display panel (default matte-black screen texture).
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, displayTexture());
            float[][] c = BridgeScreenGeometry.screenQuadCorners();
            BufferBuilder screen = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            screen.addVertex(c[0][0] - ex, c[0][1] - ey, c[0][2] - ez).setUv(0f, 1f).setColor(0xffffffff);
            screen.addVertex(c[1][0] - ex, c[1][1] - ey, c[1][2] - ez).setUv(1f, 1f).setColor(0xffffffff);
            screen.addVertex(c[2][0] - ex, c[2][1] - ey, c[2][2] - ez).setUv(1f, 0f).setColor(0xffffffff);
            screen.addVertex(c[3][0] - ex, c[3][1] - ey, c[3][2] - ez).setUv(0f, 0f).setColor(0xffffffff);
            var screenData = screen.build();
            if (screenData != null) BufferUploader.drawWithShader(screenData);
        } finally {
            mv.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.setShaderTexture(0, prevTex0);
            RenderSystem.activeTexture(active);
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
