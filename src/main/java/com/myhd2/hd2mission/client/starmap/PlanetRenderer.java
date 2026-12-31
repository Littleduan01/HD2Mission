package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

/** One mesh per shape and quality, irrespective of the number of planets or visits. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class PlanetRenderer {
    private static final EnumMap<PlanetMesh, VertexBuffer> BUFFERS = new EnumMap<>(PlanetMesh.class);
    private static final Map<String, ResourceLocation> SURFACES = Map.of(
            "earth", texture("earth"), "basalt", texture("basalt"), "ice", texture("ice"),
            "desert", texture("desert"), "gas", texture("gas"), "ember", texture("ember"));
    private static final ResourceLocation BOARDING = texture("boarding");
    private static final ResourceLocation BOARDING_LEGACY = texture("boarding_legacy");
    private static final ResourceLocation READY = texture("ready");
    private static ShaderInstance planetShader;
    private static int uploads;

    private PlanetRenderer() {}

    private static ResourceLocation texture(String key) {
        return ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/starmap/" + key + ".png");
    }

    /** The game owns the registered shader and PNG textures. Only the VBOs belong to this renderer. */
    @SubscribeEvent
    public static void register(RegisterShadersEvent event) {
        releaseBuffers();
        planetShader = null;
        try {
            ResourceLocation name = ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "planet");
            event.registerShader(new ShaderInstance(event.getResourceProvider(), name,
                    DefaultVertexFormat.POSITION_TEX_COLOR), shader -> planetShader = shader);
        } catch (IOException | RuntimeException ex) {
            HD2Mission.logger().warn("Star map lighting unavailable, using vanilla textured planets", ex);
        }
    }

    @SubscribeEvent
    public static void preload(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof ClientLevel level)
                || !level.dimension().location().getPath().startsWith("hd2deck_r31_")) return;
        // Decode in the background during the walk from the cryopod.
        var textures = Minecraft.getInstance().getTextureManager();
        var executor = Util.backgroundExecutor();
        for (var surface : SURFACES.values()) textures.preload(surface, executor);
        textures.preload(BOARDING, executor);
        textures.preload(BOARDING_LEGACY, executor);
        textures.preload(READY, executor);
        MissionCards.preload(textures,executor);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        // Keep static planet sphere/band VBOs warm across Velocity transfers; release only on true disconnect or F3+T.
        if (event.getConnection() == null || !event.getConnection().isConnected()) {
            closeOnRenderThread();
        }
    }

    private static void closeOnRenderThread() {
        if (RenderSystem.isOnRenderThread()) releaseBuffers();
        else RenderSystem.recordRenderCall(PlanetRenderer::releaseBuffers);
    }

    private static void releaseBuffers() {
        BUFFERS.values().forEach(VertexBuffer::close);
        BUFFERS.clear();
    }

    public static int gpuObjects() { return BUFFERS.size(); }
    public static int uploads() { return uploads; }

    private static VertexBuffer upload(PlanetMesh mesh) {
        var format = DefaultVertexFormat.POSITION_TEX_COLOR;
        VertexBuffer vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try (var memory = new ByteBufferBuilder(mesh.vertexCount() * format.getVertexSize())) {
            var builder = new BufferBuilder(memory, VertexFormat.Mode.TRIANGLE_STRIP, format);
            mesh.write((x, y, z, u, v) -> builder.addVertex(x, y, z).setUv(u, v).setColor(0xffffffff));
            vbo.bind();
            vbo.upload(builder.buildOrThrow());
            uploads++;
            return vbo;
        } catch (RuntimeException | Error ex) {
            vbo.close();
            throw ex;
        } finally {
            VertexBuffer.unbind();
        }
    }

    /** The incoming pose translates to the centre and scales one unit to the sphere radius. */
    public static void sphere(PoseStack pose, String appearance, Quaternionf rotation, float alpha, boolean low) {
        if (!(alpha > 0)) return;
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose()).rotate(rotation);
        draw(low ? PlanetMesh.SPHERE_LOW : PlanetMesh.SPHERE, view,
                SURFACES.getOrDefault(appearance, SURFACES.get("basalt")), alpha,
                planetShader != null ? planetShader : GameRenderer.getPositionTexColorShader());
    }

    /** Run after the glow pass. The art contains opaque black ink, never an additive text pass. */
    public static void belt(PoseStack pose, double seconds, float alpha, boolean low) {
        if (!(alpha > 0) || !Double.isFinite(seconds)) return;
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.last().pose())
                .rotateY(PlanetMesh.bandAngle(seconds));
        var label = com.myhd2.hd2mission.client.launch.LaunchClient.inLoadout()
                ? READY
                : (com.myhd2.hd2mission.starmap.BoardingCopy.legacy() ? BOARDING_LEGACY : BOARDING);
        draw(low ? PlanetMesh.BAND_LOW : PlanetMesh.BAND, view, label, alpha,
                GameRenderer.getPositionTexColorShader());
    }

    private static void draw(PlanetMesh mesh, Matrix4f view, ResourceLocation texture,
                             float alpha, ShaderInstance shader) {
        drawBuffer(() -> BUFFERS.computeIfAbsent(mesh, PlanetRenderer::upload),view,texture,alpha,shader);
    }

    static void drawBuffer(java.util.function.Supplier<VertexBuffer> source, Matrix4f view, ResourceLocation texture,
                           float alpha, ShaderInstance shader) {
        if (shader == null) return;
        // Both world and GuiGraphics may call us. Preserve their distinct entry states.
        int sampler = RenderSystem.getShaderTexture(0);
        float[] color = RenderSystem.getShaderColor();
        float r = color[0], g = color[1], b = color[2], a = color[3];
        boolean fade = alpha < 1;
        try {
            RenderSystem.enableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            if (fade) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
            } else {
                RenderSystem.disableBlend();
            }
            RenderSystem.setShaderColor(1, 1, 1, Math.min(1, alpha));
            RenderSystem.setShaderTexture(0, texture);
            VertexBuffer vbo = source.get();
            vbo.bind();
            vbo.drawWithShader(view, RenderSystem.getProjectionMatrix(), shader);
        } finally {
            VertexBuffer.unbind();
            GlStateManager._glBindVertexArray(0);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.setShaderTexture(0, sampler);
            RenderSystem.setShaderColor(r, g, b, a);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
