package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.EvacCountdownState;
import com.myhd2.hd2mission.core.EvacCountdownState.Mode;
import com.myhd2.hd2mission.network.EvacCountdownPayload;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * Top-of-screen synchronized extraction countdown HUD aligned directly beneath the tactical compass.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class EvacCountdownClient {
    private static final int BAR_HEIGHT = 20;
    private static final int HEARTBEAT_TIMEOUT_TICKS = 60;

    private static ResourceLocation world;
    private static EvacCountdownState state;
    private static Vec3 screenCenter;
    private static int localRemainingTicks;
    private static int silenceTicks;

    private EvacCountdownClient() {}

    public static void accept(EvacCountdownPayload packet) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || packet == null || !mc.level.dimension().location().equals(packet.world())) {
            return;
        }
        EvacCountdownState incoming = packet.state();
        if (incoming == null || !incoming.visible()) {
            clear();
            return;
        }
        world = packet.world();
        state = incoming;
        screenCenter = packet.screenCenter();
        localRemainingTicks = incoming.remainingTicks();
        silenceTicks = 0;
    }

    public static boolean hasState() {
        var mc = Minecraft.getInstance();
        return state != null && state.visible() && mc.level != null && mc.player != null
                && mc.level.dimension().location().equals(world);
    }

    public static boolean isVisible() {
        var mc = Minecraft.getInstance();
        return hasState() && !mc.options.hideGui;
    }

    public static EvacCountdownState currentState() {
        return hasState() ? state : null;
    }

    public static Vec3 screenCenter() {
        return hasState() ? screenCenter : null;
    }

    public static int remainingTicks() {
        return hasState() ? localRemainingTicks : 0;
    }

    /** Vertical pixel offset reserved below the top compass when the extraction countdown is active. */
    public static int bottomOffset() {
        return isVisible() ? BAR_HEIGHT + 8 : 0;
    }

    private static void clear() {
        world = null;
        state = null;
        screenCenter = null;
        localRemainingTicks = 0;
        silenceTicks = 0;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (state == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !mc.level.dimension().location().equals(world)) {
            clear();
            return;
        }
        if (mc.isPaused()) return;
        if (!state.paused() && localRemainingTicks > 0) {
            localRemainingTicks--;
        }
        if (state.mode() == Mode.ABORTED) {
            if (localRemainingTicks <= 0) clear();
            return;
        }
        if (++silenceTicks > HEARTBEAT_TIMEOUT_TICKS) {
            clear();
        }
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        if (!isVisible()) return;
        var mc = Minecraft.getInstance();
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        int guiW = g.guiWidth();
        int guiH = g.guiHeight();

        // Match horizontal alignment with TacticalClient.drawCompass, positioned cleanly beneath compass pins.
        int compassBarW = com.myhd2.hd2mission.client.hud.CompassLayout.barWidth(guiW);
        int barW = Math.max(compassBarW + 8, 176);
        int half = barW / 2;
        int cx = com.myhd2.hd2mission.client.hud.CompassLayout.centerX(guiW);
        int compassY = com.myhd2.hd2mission.client.hud.CompassLayout.topY(guiH);
        int compassH = com.myhd2.hd2mission.client.hud.CompassLayout.barHeight(guiH);
        int left = cx - half;
        int right = cx + half;
        int y = compassY + compassH + 9;
        int h = BAR_HEIGHT;

        Mode mode = state.mode();
        boolean urgent = mode == Mode.ABSENCE_WARNING || mode == Mode.ABORTED
                || (state.hasPrimaryClock() && EvacCountdownState.displaySeconds(localRemainingTicks) <= 10);
        float pulse = urgent ? (0.72F + 0.28F * (float) Math.sin(Util.getMillis() * 0.012D)) : 1.0F;

        int accentRgb = switch (mode) {
            case ABSENCE_WARNING, ABORTED -> 0xFF4448;
            case BOARDING_READY, BOARDING_COUNTDOWN -> 0xFFD23F;
            default -> 0x4AD8FF;
        };
        int bgColor = (mode == Mode.ABSENCE_WARNING || mode == Mode.ABORTED) ? 0xD42A0B0E : 0xCC0D141C;
        int trimAlpha = Math.clamp(Math.round(230 * pulse), 120, 255);
        int accentArgb = (trimAlpha << 24) | accentRgb;
        int solidAccent = 0xFF000000 | accentRgb;

        // Tactical backing plate + crisp top border & left chevron bar
        g.fill(left, y, right, y + h, bgColor);
        g.fill(left, y, right, y + 1, accentArgb);
        g.fill(left, y, left + 3, y + h, solidAccent);
        g.fill(right - 1, y, right, y + h, (0x66 << 24) | accentRgb);

        // Progress track along the bottom edge of the countdown bar
        int trackTop = y + h - 3;
        int trackLeft = left + 4;
        int trackRight = right - 2;
        g.fill(trackLeft, trackTop, trackRight, y + h - 1, 0x661C2833);
        float progress = state.progress(localRemainingTicks);
        int fillW = Math.round((trackRight - trackLeft) * progress);
        if (fillW > 0) {
            g.fill(trackLeft, trackTop, trackLeft + fillW, y + h - 1, solidAccent);
        }

        // Right-aligned MM:SS synchronized countdown clock (when active)
        int textRightLimit = right - 6;
        if (state.hasPrimaryClock()) {
            String clock = EvacCountdownState.formatClock(localRemainingTicks);
            int clockColor = urgent ? ((Math.round(255 * Math.max(0.82F, pulse)) << 24) | 0xFFE866) : 0xFFF4FAFF;
            int clockW = font.width(clock);
            int clockX = right - 6 - clockW;
            g.drawString(font, clock, clockX, y + 5, clockColor, true);
            textRightLimit = clockX - 8;
        }

        // Secondary paused ETA indicator when squad steps outside the hold zone
        String secondary = state.secondaryLabel();
        if (!secondary.isEmpty() && textRightLimit - (left + 8) > 110) {
            float secScale = 0.78F;
            int secW = Math.round(font.width(secondary) * secScale);
            int secX = textRightLimit - secW;
            g.pose().pushPose();
            g.pose().translate(secX, y + 6.0F, 0.0F);
            g.pose().scale(secScale, secScale, 1.0F);
            g.drawString(font, secondary, 0, 0, 0xFFFFB86C, true);
            g.pose().popPose();
            textRightLimit = secX - 6;
        }

        // Left status title
        String title = state.title();
        int maxTitleW = Math.max(24, textRightLimit - (left + 8));
        String clipped = font.plainSubstrByWidth(title, maxTitleW);
        int titleColor = (mode == Mode.ABSENCE_WARNING || mode == Mode.ABORTED) ? 0xFFFFD6D6
                : (mode == Mode.BOARDING_READY || mode == Mode.BOARDING_COUNTDOWN) ? 0xFFFFE680 : 0xFFDDF6FF;
        g.drawString(font, clipped, left + 8, y + 5, titleColor, true);
    }
}
