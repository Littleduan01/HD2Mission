package com.myhd2.hd2mission.client.hud;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.social.SocialHud;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.joml.Matrix4f;

/**
 * Shared HUD geometry helpers and top-right collision router.
 *
 * <p>Pure math helpers take socialBottom / scale as explicit parameters so JUnit can verify
 * non-overlap across GUI scales without a running client.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class ClientHudRouter {
    private ClientHudRouter() {
    }

    /** Screen-pixel Y for ObjectiveHud's top line when fieldTracker is inactive. */
    public static int objectiveTopRightY(int socialBottom) {
        return socialBottom > 0 ? socialBottom + 4 : 6;
    }

    public static int objectiveTopRightY() {
        return objectiveTopRightY(SocialHud.topRightBottomY());
    }

    /**
     * Screen-pixel top edge of the FieldHud objective stack's top bracket (layout y - 3).
     * When the social pill is hidden (socialBottomPx <= 0), returns the legacy 14*scale top.
     */
    public static float fieldObjectiveScreenTop(float socialBottomPx, float layoutScale) {
        if (layoutScale <= 0f) return 0f;
        if (socialBottomPx <= 0f) return 14f * layoutScale;
        float layoutTop = Math.max(14f, fieldObjectiveMinLayoutY(socialBottomPx, layoutScale) - 3);
        return layoutTop * layoutScale;
    }

    /**
     * Minimum layout-space text y for FieldHud.objective row 0 so the top bracket (y-3 in layout
     * units) renders on screen at >= socialBottomPx + 4. Returns 17 (legacy value) when no pill.
     */
    public static int fieldObjectiveMinLayoutY(float socialBottomPx, float layoutScale) {
        if (socialBottomPx <= 0f || layoutScale <= 0f) return 17;
        int minLayoutY = (int) Math.ceil((socialBottomPx + 4f) / layoutScale) + 3;
        return Math.max(17, minLayoutY);
    }

    private static final class ObjectivesLink {
        static void installSupplier() {
            com.myhd2.hd2objectives.client.ObjectiveHud.topRightMinY = ClientHudRouter::objectiveTopRightY;
        }
    }

    /** Re-asserts the supplier each HUD pass so no third-party bootstrap file needs modification. */
    @SubscribeEvent
    public static void onRenderGuiPre(RenderGuiEvent.Pre event) {
        if (ModList.get().isLoaded("hd2objectives")) {
            ObjectivesLink.installSupplier();
        }
    }

    /**
     * Crosshair prompt with dark backing plate and 2px left accent bar (LaunchClient / StarMapClient
     * exact geometry). Only the vertical offset from screen centre varies per caller.
     */
    public static void drawPrompt(GuiGraphics g, Font font, String text, int yOffsetFromCenter,
                                  int barColor, int textColor) {
        int x = g.guiWidth() / 2, y = g.guiHeight() / 2 + yOffsetFromCenter, w = font.width(text) / 2 + 9;
        g.fill(x - w, y - 4, x + w, y + 13, 0xe2101f29);
        g.fill(x - w, y - 4, x - w + 2, y + 13, barColor);
        g.drawCenteredString(font, text, x, y, textColor);
    }

    /** Plain centred crosshair prompt without backing box (SupplyRenderer exact geometry). */
    public static void drawCenteredPrompt(GuiGraphics g, Font font, net.minecraft.network.chat.Component text,
                                          int yOffsetFromCenter, int color) {
        g.drawCenteredString(font, text, g.guiWidth() / 2, g.guiHeight() / 2 + yOffsetFromCenter, color);
    }

    /** Shared POSITION_COLOR quad emission; RenderSystem blend/shader setup stays with the caller. */
    public static void drawWashQuad(Tesselator tess, Matrix4f mat, float x0, float y0, float x1, float y1,
                                    int r, int g, int b, int a) {
        if (a <= 0) return;
        BufferBuilder buf = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        buf.addVertex(mat, x0, y0, 0).setColor(r, g, b, a);
        buf.addVertex(mat, x0, y1, 0).setColor(r, g, b, a);
        buf.addVertex(mat, x1, y1, 0).setColor(r, g, b, a);
        buf.addVertex(mat, x1, y0, 0).setColor(r, g, b, a);
        BufferUploader.drawWithShader(buf.buildOrThrow());
    }

    /** Shared four-band gradient edge vignette emission (identical vertex order in Stim & FieldBody). */
    public static void drawEdgeVignette(Tesselator tess, Matrix4f mat, float w, float h,
                                        float bx, float by, int r, int g, int b, int a) {
        if (a <= 0) return;
        BufferBuilder buf = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        // Top
        buf.addVertex(mat, 0, 0, 0).setColor(r, g, b, a);
        buf.addVertex(mat, 0, by, 0).setColor(r, g, b, 0);
        buf.addVertex(mat, w, by, 0).setColor(r, g, b, 0);
        buf.addVertex(mat, w, 0, 0).setColor(r, g, b, a);
        // Bottom
        buf.addVertex(mat, 0, h - by, 0).setColor(r, g, b, 0);
        buf.addVertex(mat, 0, h, 0).setColor(r, g, b, a);
        buf.addVertex(mat, w, h, 0).setColor(r, g, b, a);
        buf.addVertex(mat, w, h - by, 0).setColor(r, g, b, 0);
        // Left
        buf.addVertex(mat, 0, 0, 0).setColor(r, g, b, a);
        buf.addVertex(mat, 0, h, 0).setColor(r, g, b, a);
        buf.addVertex(mat, bx, h, 0).setColor(r, g, b, 0);
        buf.addVertex(mat, bx, 0, 0).setColor(r, g, b, 0);
        // Right
        buf.addVertex(mat, w - bx, 0, 0).setColor(r, g, b, 0);
        buf.addVertex(mat, w - bx, h, 0).setColor(r, g, b, 0);
        buf.addVertex(mat, w, h, 0).setColor(r, g, b, a);
        buf.addVertex(mat, w, 0, 0).setColor(r, g, b, a);
        BufferUploader.drawWithShader(buf.buildOrThrow());
    }
}
