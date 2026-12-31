package com.myhd2.hd2mission.client.hud;

import com.myhd2.hd2mission.client.EvacCountdownClient;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Straight HD2-style "侦测发现虫族入侵" alert bar directly beneath the top compass. */
public final class BreachBannerHud {
    private static long breachBannerStartMs, breachBannerUntilMs;
    private static final long BREACH_FADE_MS = 800L;
    private static final String BREACH_BANNER_TEXT = "侦测发现虫族入侵";

    private BreachBannerHud() {}

    public static void reset() {
        breachBannerStartMs = breachBannerUntilMs = 0L;
    }

    /** Updates banner visibility from the scoreboard's invasion flag. */
    public static void update(boolean invasion) {
        if (invasion) {
            if (breachBannerUntilMs != Long.MAX_VALUE) breachBannerStartMs = Util.getMillis();
            breachBannerUntilMs = Long.MAX_VALUE;
        } else if (breachBannerUntilMs == Long.MAX_VALUE) {
            breachBannerUntilMs = Util.getMillis() + BREACH_FADE_MS;
        }
    }

    public static void render(GuiGraphics g, Font font) {
        if (breachBannerUntilMs == 0L) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.options.hideGui) return;
        long nowMs = Util.getMillis();
        long remain = breachBannerUntilMs - nowMs;
        if (remain <= 0L) {
            breachBannerStartMs = breachBannerUntilMs = 0L;
            return;
        }
        long elapsed = Math.max(0L, nowMs - breachBannerStartMs);
        float fadeIn = Math.min(1.0F, elapsed / 220.0F);
        float fadeOut = Math.min(1.0F, remain / (float) BREACH_FADE_MS);
        float alpha = fadeIn * fadeOut;
        if (alpha <= 0.01F) return;

        int guiW = g.guiWidth();
        int guiH = g.guiHeight();
        // Align width & horizontal center with the top compass via CompassLayout.
        int barW = CompassLayout.barWidth(guiW);
        int half = barW / 2;
        int cx = CompassLayout.centerX(guiW);
        int compassY = CompassLayout.topY(guiH);
        int compassH = CompassLayout.barHeight(guiH);
        int left = cx - half - 4;
        int right = cx + half + 4;
        int y = compassY + compassH + 5 + EvacCountdownClient.bottomOffset();
        int h = Math.clamp(Math.round(guiH * 0.044F), 14, 18);

        int bgAlpha = Math.round(225 * alpha);
        int borderAlpha = Math.round(240 * alpha);
        // Dark crimson base with slight inner glow behind text
        g.fill(left, y, right, y + h, (bgAlpha << 24) | 0x820508);
        int innerHalf = Math.max(24, (right - left) / 4);
        g.fill(cx - innerHalf, y + 1, cx + innerHalf, y + h - 1, (Math.round(70 * alpha) << 24) | 0xC81414);
        // Top / bottom bright red trim & side edge caps
        g.fill(left, y, right, y + 1, (borderAlpha << 24) | 0xDE444A);
        g.fill(left, y + h - 1, right, y + h, (borderAlpha << 24) | 0xD83A40);
        g.fill(left, y, left + 1, y + h, (borderAlpha << 24) | 0xA81820);
        g.fill(right - 1, y, right, y + h, (borderAlpha << 24) | 0xA81820);

        float textScale = Math.min(0.88F, (h - 4) / 10.0F);
        int scaledTextW = Math.round(font.width(BREACH_BANNER_TEXT) * textScale);
        int textLeft = cx - scaledTextW / 2;
        int textRight = cx + scaledTextW / 2;

        // Diagonal amber/orange hazard stripes fading outward on both sides of the label
        float pulse = 0.88F + 0.12F * (float) Math.sin(elapsed * 0.0085D);
        int innerTop = y + 2;
        int innerBot = y + h - 2;
        int stripeH = Math.max(1, innerBot - innerTop);
        int pitch = 6;
        int stripeW = 3;
        int leftZoneStart = left + 3;
        int leftZoneEnd = textLeft - 5;
        int rightZoneStart = textRight + 5;
        int rightZoneEnd = right - 3;

        g.enableScissor(left + 2, innerTop, right - 2, innerBot);
        if (leftZoneEnd > leftZoneStart) {
            int span = Math.max(1, leftZoneEnd - leftZoneStart);
            for (int base = leftZoneStart - stripeH; base < leftZoneEnd + stripeH; base += pitch) {
                for (int dy = 0; dy < stripeH; dy++) {
                    int px = base + (stripeH - 1 - dy);
                    int x0 = Math.max(leftZoneStart, px);
                    int x1 = Math.min(leftZoneEnd, px + stripeW);
                    if (x1 <= x0) continue;
                    float distRatio = Math.clamp((x0 - leftZoneStart) / (float) span, 0.0F, 1.0F);
                    float sAlpha = alpha * pulse * (0.08F + 0.84F * distRatio * distRatio);
                    int argb = (Math.round(255 * sAlpha) << 24) | 0xFF9418;
                    g.fill(x0, innerTop + dy, x1, innerTop + dy + 1, argb);
                }
            }
        }
        if (rightZoneEnd > rightZoneStart) {
            int span = Math.max(1, rightZoneEnd - rightZoneStart);
            for (int base = rightZoneStart - stripeH; base < rightZoneEnd + stripeH; base += pitch) {
                for (int dy = 0; dy < stripeH; dy++) {
                    int px = base + (stripeH - 1 - dy);
                    int x0 = Math.max(rightZoneStart, px);
                    int x1 = Math.min(rightZoneEnd, px + stripeW);
                    if (x1 <= x0) continue;
                    float distRatio = Math.clamp((rightZoneEnd - x1) / (float) span, 0.0F, 1.0F);
                    float sAlpha = alpha * pulse * (0.08F + 0.84F * distRatio * distRatio);
                    int argb = (Math.round(255 * sAlpha) << 24) | 0xFF9418;
                    g.fill(x0, innerTop + dy, x1, innerTop + dy + 1, argb);
                }
            }
        }
        g.disableScissor();

        // Centered crisp amber-yellow alert text
        int textAlpha = Math.round(255 * alpha);
        float textY = y + (h - 8 * textScale) * 0.5F + 0.5F;
        g.pose().pushPose();
        g.pose().translate(cx, textY, 0.0F);
        g.pose().scale(textScale, textScale, 1.0F);
        g.drawCenteredString(font, BREACH_BANNER_TEXT, 0, 0, (textAlpha << 24) | 0xFFD45A);
        g.pose().popPose();
    }
}
