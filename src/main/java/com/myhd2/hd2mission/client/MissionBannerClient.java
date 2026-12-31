package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.MissionBannerState;
import com.myhd2.hd2mission.core.MissionBannerState.DeathView;
import com.myhd2.hd2mission.core.MissionBannerState.ObjectiveView;
import com.myhd2.hd2mission.network.MissionBannerPayload;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * Renders the two Helldivers 2 HUD banners:
 * 1) Death banner ("阵亡"): dark translucent plate with coral-red 45° diagonal hazard stripes
 *    on left/right and "已被<击杀者>击杀" subtitle bar underneath (Screenshot 2).
 * 2) Objective/Mission Complete banner ("目标达成"): silver-gray translucent bar with white
 *    3-bar tapered wings on left/right and objective name + R / XP reward badges below (Screenshot 3).
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class MissionBannerClient {
    private static final MissionBannerState STATE = new MissionBannerState();
    private static ResourceLocation boundWorld;

    private MissionBannerClient() {}

    public static void accept(MissionBannerPayload payload) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || payload == null) return;
        ResourceLocation current = mc.level.dimension().location();
        if (!current.equals(payload.world())) return;
        boundWorld = current;
        long nowMs = Util.getMillis();
        switch (payload.kind()) {
            case MissionBannerPayload.KIND_DEATH -> STATE.showDeath(resolveText(payload.subtitle()), nowMs);
            case MissionBannerPayload.KIND_OBJECTIVE -> STATE.enqueueObjective(
                    resolveText(payload.title()),
                    resolveText(payload.subtitle()),
                    payload.requisition(),
                    payload.xp(),
                    nowMs);
            case MissionBannerPayload.KIND_CLEAR_DEATH -> STATE.fadeDeathEarly(nowMs);
            default -> {}
        }
    }

    private static String resolveText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.startsWith("lang:")) {
            String key = raw.substring(5);
            return I18n.exists(key) ? I18n.get(key) : key;
        }
        return raw;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        STATE.clearAll();
        boundWorld = null;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            if (boundWorld != null) {
                STATE.clearAll();
                boundWorld = null;
            }
            return;
        }
        ResourceLocation current = mc.level.dimension().location();
        if (boundWorld != null && !boundWorld.equals(current)) {
            STATE.clearAll();
            boundWorld = null;
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.options.hideGui) return;
        long nowMs = Util.getMillis();
        ObjectiveView obj = STATE.currentObjective(nowMs);
        DeathView death = STATE.currentDeath(nowMs);
        if (obj == null && death == null) return;

        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        if (obj != null && obj.alpha() > 0.01F) {
            renderObjectiveBanner(g, font, obj);
        }
        if (death != null && death.alpha() > 0.01F) {
            renderDeathBanner(g, font, death);
        }
    }

    // ------------------------------------------------------------------ Screenshot 2: "阵亡"

    private static void renderDeathBanner(GuiGraphics g, Font font, DeathView view) {
        int guiW = g.guiWidth();
        int guiH = g.guiHeight();
        int cx = guiW / 2;
        float alpha = view.alpha();
        float enter = view.enterProgress();

        int barW = Math.clamp(Math.round(guiW * 0.42F), 212, 290);
        int barH = 34;
        int cy = Math.round(guiH * 0.43F);
        int slideY = Math.round((1.0F - enter) * 6.0F);
        int top = cy - barH / 2 + slideY;
        int left = cx - barW / 2;
        int right = cx + barW / 2;

        // Main dark translucent plate
        g.fill(left, top, right, top + barH, withAlpha(0x161212, 0.78F * alpha));

        // Center coral-red bold "阵亡" text (wide spacing matching Screenshot 2)
        String label = "阵 亡";
        float titleScale = 2.15F;
        int scaledTitleW = Math.round(font.width(label) * titleScale);
        int textLeft = cx - scaledTitleW / 2;
        int textRight = cx + scaledTitleW / 2;

        // Coral-red 45° diagonal hazard stripes on left & right wings of the bar
        int stripeTop = top + 5;
        int stripeBot = top + barH - 5;
        int stripeH = Math.max(1, stripeBot - stripeTop);
        int leftStart = left + 7;
        int leftEnd = textLeft - 10;
        int rightStart = textRight + 10;
        int rightEnd = right - 7;
        int stripeColor = withAlpha(0xEB6060, 0.90F * alpha);

        drawHazardStripes(g, leftStart, leftEnd, stripeTop, stripeBot, stripeH, stripeColor);
        drawHazardStripes(g, rightStart, rightEnd, stripeTop, stripeBot, stripeH, stripeColor);

        float titleY = top + (barH - 8.0F * titleScale) * 0.5F + 0.5F;
        g.pose().pushPose();
        g.pose().translate(cx, titleY, 0.0F);
        g.pose().scale(titleScale, titleScale, 1.0F);
        g.drawCenteredString(font, label, 0, 0, withAlpha(0xF56868, alpha));
        g.pose().popPose();

        // Subtitle bar directly underneath: "已被" (white) + <cause> (coral-red) + "击杀" (white)
        String prefix = "已被";
        String cause = view.cause();
        String suffix = "击杀";
        int wPre = font.width(prefix);
        int wCause = font.width(cause);
        int wSuf = font.width(suffix);
        int totalSubW = wPre + wCause + wSuf;

        int subTop = top + barH + 4;
        int subH = 20;
        int subW = Math.max(totalSubW + 28, Math.round(barW * 0.68F));
        int subLeft = cx - subW / 2;
        int subRight = cx + subW / 2;
        g.fill(subLeft, subTop, subRight, subTop + subH, withAlpha(0x141212, 0.72F * alpha));

        int startX = cx - totalSubW / 2;
        int textY = subTop + (subH - font.lineHeight) / 2 + 1;
        int whiteCol = withAlpha(0xECECEC, alpha);
        int redCol = withAlpha(0xF56868, alpha);
        g.drawString(font, prefix, startX, textY, whiteCol, true);
        g.drawString(font, cause, startX + wPre, textY, redCol, true);
        g.drawString(font, suffix, startX + wPre + wCause, textY, whiteCol, true);
    }

    private static void drawHazardStripes(GuiGraphics g, int zoneStart, int zoneEnd,
                                          int top, int bot, int stripeH, int color) {
        if (zoneEnd <= zoneStart) return;
        int pitch = 6;
        int stripeW = 3;
        g.enableScissor(zoneStart, top, zoneEnd, bot);
        for (int base = zoneStart - stripeH; base < zoneEnd + stripeH; base += pitch) {
            for (int dy = 0; dy < stripeH; dy++) {
                // "/" slope (bottom-left to top-right), matching Screenshot 2
                int px = base + (stripeH - 1 - dy);
                int x0 = Math.max(zoneStart, px);
                int x1 = Math.min(zoneEnd, px + stripeW);
                if (x1 > x0) {
                    g.fill(x0, top + dy, x1, top + dy + 1, color);
                }
            }
        }
        g.disableScissor();
    }

    // ------------------------------------------------------------------ Screenshot 3: "目标达成"

    private static void renderObjectiveBanner(GuiGraphics g, Font font, ObjectiveView view) {
        int guiW = g.guiWidth();
        int guiH = g.guiHeight();
        int cx = guiW / 2;
        float alpha = view.alpha();
        float enter = view.enterProgress();

        // Positioned right below compass / evac countdown around upper-middle of screen (Screenshot 3)
        int compassY = Math.max(4, Math.round(guiH * 0.025F));
        int compassH = Math.clamp(Math.round(guiH * 0.032F), 10, 12);
        int minTop = compassY + compassH + 24 + EvacCountdownClient.bottomOffset();
        int baseTop = Math.max(minTop, Math.round(guiH * 0.25F));
        int top = baseTop - Math.round((1.0F - enter) * 6.0F);

        int barW = Math.clamp(Math.round(guiW * 0.34F), 196, 248);
        int barH = 26;
        int halfW = Math.round((barW * 0.5F) * (0.78F + 0.22F * enter));
        int left = cx - halfW;
        int right = cx + halfW;

        // Top cool silver-gray translucent banner bar
        g.fill(left, top, right, top + barH, withAlpha(0xB4BAB8, 0.76F * alpha));
        g.fill(left, top, right, top + 1, withAlpha(0xFFFFFF, 0.22F * alpha));
        g.fill(left, top + barH - 1, right, top + barH, withAlpha(0x283032, 0.24F * alpha));

        String title = view.title();
        float titleScale = 1.62F;
        int scaledTitleW = Math.round(font.width(title) * titleScale);
        int titleLeft = cx - scaledTitleW / 2;
        int titleRight = cx + scaledTitleW / 2;

        // Stylized 3-bar white tapered wings flanking "目标达成" on left & right (exact Screenshot 3 motif)
        float wingGap = 8.0F;
        float leftWingInner = titleLeft - wingGap;
        float leftWingOuter = left + 8.0F;
        float rightWingInner = titleRight + wingGap;
        float rightWingOuter = right - 8.0F;
        if (leftWingInner - leftWingOuter >= 14.0F && rightWingOuter - rightWingInner >= 14.0F) {
            g.flush();
            drawTaperedWings(g.pose().last().pose(),
                    leftWingOuter, leftWingInner,
                    rightWingInner, rightWingOuter,
                    top + barH * 0.5F,
                    withAlpha(0xFFFFFF, 0.94F * alpha));
        }

        float titleY = top + (barH - 8.0F * titleScale) * 0.5F + 0.5F;
        g.pose().pushPose();
        g.pose().translate(cx, titleY, 0.0F);
        g.pose().scale(titleScale, titleScale, 1.0F);
        g.drawCenteredString(font, title, 0, 0, withAlpha(0xFFFFFF, alpha));
        g.pose().popPose();

        // Dark translucent info box directly beneath the top bar (subtitle + R / XP badges)
        String subtitle = view.subtitle();
        boolean hasSubtitle = subtitle != null && !subtitle.isEmpty();
        boolean hasReq = view.requisition() > 0;
        boolean hasXp = view.xp() > 0;
        boolean hasBadges = hasReq || hasXp;
        if (!hasSubtitle && !hasBadges) return;

        float badgeScale = 0.84F;
        String reqText = "+" + view.requisition();
        String xpText = "经验 +" + view.xp();
        int reqBadgeW = hasReq ? Math.round((12 + font.width(reqText)) * badgeScale) + 8 : 0;
        int xpBadgeW = hasXp ? Math.round(font.width(xpText) * badgeScale) + 10 : 0;
        int badgesTotalW = reqBadgeW + xpBadgeW + (hasReq && hasXp ? 6 : 0);
        int subW = hasSubtitle ? font.width(subtitle) : 0;

        int infoW = Math.max(Math.max(subW + 24, badgesTotalW + 20), Math.round(barW * 0.54F));
        int infoH = (hasSubtitle ? 15 : 4) + (hasBadges ? 18 : 3);
        int infoTop = top + barH + 2;
        int infoLeft = cx - infoW / 2;
        int infoRight = cx + infoW / 2;

        g.fill(infoLeft, infoTop, infoRight, infoTop + infoH, withAlpha(0x3C4244, 0.72F * alpha));

        int cursorY = infoTop + 4;
        if (hasSubtitle) {
            g.drawCenteredString(font, subtitle, cx, cursorY, withAlpha(0xF6F8F8, alpha));
            cursorY += 13;
        }
        if (hasBadges) {
            int bx = cx - badgesTotalW / 2;
            int bh = 13;
            if (hasReq) {
                drawRequisitionBadge(g, font, bx, cursorY, reqBadgeW, bh, reqText, badgeScale, alpha);
                bx += reqBadgeW + 6;
            }
            if (hasXp) {
                drawXpBadge(g, font, bx, cursorY, xpBadgeW, bh, xpText, badgeScale, alpha);
            }
        }
    }

    private static void drawRequisitionBadge(GuiGraphics g, Font font, int x, int y, int w, int h,
                                             String text, float scale, float alpha) {
        int bg = withAlpha(0x2E2810, 0.62F * alpha);
        int border = withAlpha(0xE8C842, 0.92F * alpha);
        int gold = withAlpha(0xF5DA58, alpha);
        int darkText = withAlpha(0x1C1808, alpha);

        g.fill(x, y, x + w, y + h, bg);
        g.renderOutline(x, y, w, h, border);

        // Mini yellow [R] square emblem matching Screenshot 3
        int iconSize = 7;
        int ix = x + 3;
        int iy = y + (h - iconSize) / 2;
        g.fill(ix, iy, ix + iconSize, iy + iconSize, gold);
        g.pose().pushPose();
        g.pose().translate(ix + 1.8F, iy + 1.0F, 0.0F);
        g.pose().scale(0.62F, 0.62F, 1.0F);
        g.drawString(font, "R", 0, 0, darkText, false);
        g.pose().popPose();

        g.pose().pushPose();
        g.pose().translate(ix + iconSize + 3.0F, y + (h - 7.5F * scale) * 0.5F + 0.5F, 0.0F);
        g.pose().scale(scale, scale, 1.0F);
        g.drawString(font, text, 0, 0, gold, false);
        g.pose().popPose();
    }

    private static void drawXpBadge(GuiGraphics g, Font font, int x, int y, int w, int h,
                                    String text, float scale, float alpha) {
        int bg = withAlpha(0x102830, 0.62F * alpha);
        int border = withAlpha(0x68CBE0, 0.92F * alpha);
        int cyan = withAlpha(0x8CE6FA, alpha);

        g.fill(x, y, x + w, y + h, bg);
        g.renderOutline(x, y, w, h, border);

        g.pose().pushPose();
        g.pose().translate(x + w * 0.5F, y + (h - 7.5F * scale) * 0.5F + 0.5F, 0.0F);
        g.pose().scale(scale, scale, 1.0F);
        g.drawCenteredString(font, text, 0, 0, cyan);
        g.pose().popPose();
    }

    /**
     * Draws the 3-bar tapered white Super Earth wing bars on both sides of "目标达成":
     * top bar longest, middle medium, bottom shortest, outer tips slanted inward diagonally.
     */
    private static void drawTaperedWings(Matrix4f pose, float leftOuter, float leftInner,
                                         float rightInner, float rightOuter, float midY, int argb) {
        BufferBuilder buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float barH = 2.3F;
        float gap = 2.2F;
        float[] yOffsets = { -(barH + gap), 0.0F, (barH + gap) };
        float[] lengthRatios = { 1.00F, 0.78F, 0.56F };
        float leftSpan = leftInner - leftOuter;
        float rightSpan = rightOuter - rightInner;

        for (int i = 0; i < 3; i++) {
            float y0 = midY + yOffsets[i] - barH * 0.5F;
            float y1 = y0 + barH;

            // Left wing: inner edge vertical at leftInner; outer edge tapers rightward as y goes down
            float lLen = leftSpan * lengthRatios[i];
            float lTopX = leftInner - lLen;
            float lBotX = Math.min(leftInner - 2.0F, lTopX + barH * 1.15F);
            buf.addVertex(pose, lTopX, y0, 0.0F).setColor(argb);
            buf.addVertex(pose, lBotX, y1, 0.0F).setColor(argb);
            buf.addVertex(pose, leftInner, y1, 0.0F).setColor(argb);
            buf.addVertex(pose, leftInner, y0, 0.0F).setColor(argb);

            // Right wing: mirror symmetric
            float rLen = rightSpan * lengthRatios[i];
            float rTopX = rightInner + rLen;
            float rBotX = Math.max(rightInner + 2.0F, rTopX - barH * 1.15F);
            buf.addVertex(pose, rightInner, y0, 0.0F).setColor(argb);
            buf.addVertex(pose, rightInner, y1, 0.0F).setColor(argb);
            buf.addVertex(pose, rBotX, y1, 0.0F).setColor(argb);
            buf.addVertex(pose, rTopX, y0, 0.0F).setColor(argb);
        }

        var mesh = buf.build();
        if (mesh == null) return;
        var prevShader = RenderSystem.getShader();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferUploader.drawWithShader(mesh);
        } finally {
            RenderSystem.setShader(() -> prevShader);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableBlend();
        }
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = Math.clamp(Math.round(255.0F * alpha), 0, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }
}
