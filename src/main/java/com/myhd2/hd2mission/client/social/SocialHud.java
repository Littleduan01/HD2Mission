package com.myhd2.hd2mission.client.social;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.client.starmap.WarpCinema;
import com.myhd2.hd2mission.network.SocialPayload;
import com.myhd2.hd2mission.network.SocialPayload.OfferView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * Renders:
 * 1) Top-right compact "[O] 社交" indicator (with pending friend request count badge).
 * 2) Left-side 20-second invite / reconnect offer card with [Y] accept / [N] reject & live countdown bar.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class SocialHud {
    private static final int GOLD = 0xffffd64e;
    private static final int CYAN = 0xff5eeeff;
    private static final int GREEN = 0xff7ce89e;
    private static final int RED = 0xffff6c62;
    private static final int WHITE = 0xfff2f7fb;
    private static final int MUTED = 0xffa6bcc8;
    private static final int BG = 0xd90b151e;

    private SocialHud() {}

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) return;
        if (LaunchClient.departing() || WarpCinema.active()) return;
        GuiGraphics g = event.getGuiGraphics();

        // 1. Top-right "[O] 社交" pill (y=4..17; HUD router places objectives beneath it).
        if (isTopRightHintVisible(mc)) {
            drawTopRightHint(mc, g);
        }

        // 2. Left-side 20-second invite / reconnect offer popup.
        OfferView offer = SocialClient.activeOffer();
        if (offer.present()) {
            drawOfferCard(mc, g, offer);
        }
    }

    /** Exact visibility condition of the top-right pill (drawTopRightHint call condition + render guards). */
    public static boolean isTopRightHintVisible(Minecraft mc) {
        return mc.player != null && mc.level != null && !mc.options.hideGui
                && !LaunchClient.departing() && !WarpCinema.active()
                && mc.screen == null && !LaunchClient.inLoadout();
    }

    /** Bottom screen Y (exclusive) of the top-right pill when drawn (y=4, h=13 -> 17), else 0. */
    public static int topRightBottomY() {
        Minecraft mc = Minecraft.getInstance();
        return isTopRightHintVisible(mc) ? 17 : 0;
    }

    private static void drawTopRightHint(Minecraft mc, GuiGraphics g) {
        var font = mc.font;
        int reqs = SocialClient.pendingRequests();
        String base = "[O] 社交";
        String badge = reqs > 0 ? " +" + reqs : "";
        int bw = font.width(base);
        int badgeW = reqs > 0 ? font.width(badge) : 0;
        int totalW = bw + badgeW + 14;
        int x = g.guiWidth() - totalW - 8;
        int y = 4;
        int h = 13;

        g.fill(x, y, x + totalW, y + h, BG);
        g.fill(x, y, x + 2, y + h, reqs > 0 ? GOLD : CYAN);
        g.renderOutline(x, y, totalW, h, reqs > 0 ? 0xaaffd64e : 0x6689b6cc);
        g.drawString(font, base, x + 7, y + 3, WHITE, false);
        if (reqs > 0) {
            g.drawString(font, badge, x + 7 + bw, y + 3, GOLD, false);
        }
    }

    private static void drawOfferCard(Minecraft mc, GuiGraphics g, OfferView offer) {
        var font = mc.font;
        long remMs = SocialClient.offerRemainingMs();
        float frac = Math.clamp((float) remMs / SocialClient.OFFER_DURATION_MS, 0f, 1f);
        int secs = (int) Math.ceil(remMs / 1000.0);

        boolean rejoin = offer.kind() == SocialPayload.OFFER_REJOIN_MISSION;
        boolean midJoin = offer.kind() == SocialPayload.OFFER_MISSION_INVITE;
        int accent = rejoin ? CYAN : GOLD;
        String header = rejoin ? "重连任务对局" : midJoin ? "任务空降邀请" : "驱逐舰邀请";
        String body = rejoin
                ? "是否重新加入正在进行的任务？"
                : midJoin
                ? offer.fromName() + " 邀请你空降增援"
                : offer.fromName() + " 邀请你加入驱逐舰";

        int cardW = 178;
        int cardH = 58;
        int x = 10;
        int y = Math.max(54, Math.min(g.guiHeight() - cardH - 76, (int) (g.guiHeight() * 0.34f)));

        g.fill(x, y, x + cardW, y + cardH, 0xe80a141d);
        g.fill(x, y, x + 3, y + cardH, accent);
        g.renderOutline(x, y, cardW, cardH, (accent & 0x00ffffff) | 0xaa000000);

        // Header + countdown seconds
        g.drawString(font, header, x + 9, y + 6, accent, false);
        String secText = secs + "s";
        g.drawString(font, secText, x + cardW - 8 - font.width(secText), y + 6, secs <= 5 ? RED : WHITE, false);

        // Body
        String cutBody = font.plainSubstrByWidth(body, cardW - 16);
        g.drawString(font, cutBody, x + 9, y + 20, WHITE, false);

        // [Y] / [N] action row
        g.fill(x + 9, y + 34, x + 82, y + 48, 0x442a6b48);
        g.renderOutline(x + 9, y + 34, 73, 14, 0xaa7ce89e);
        g.drawCenteredString(font, "[Y] 同意", x + 45, y + 37, GREEN);

        g.fill(x + 92, y + 34, x + 165, y + 48, 0x446b2a2a);
        g.renderOutline(x + 92, y + 34, 73, 14, 0xaaff6c62);
        g.drawCenteredString(font, "[N] 拒绝", x + 128, y + 37, RED);

        // Smooth 20-second depleting progress bar along the bottom edge
        int barX = x + 3;
        int barW = cardW - 4;
        int barY = y + cardH - 4;
        g.fill(barX, barY, barX + barW, barY + 3, 0xff1e2d38);
        int fillW = Math.round(barW * frac);
        if (fillW > 0) {
            g.fill(barX, barY, barX + fillW, barY + 3, secs <= 5 ? RED : accent);
        }
    }
}
