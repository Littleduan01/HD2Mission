package com.myhd2.hd2mission.client.social;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.client.starmap.WarpCinema;
import com.myhd2.hd2mission.network.SocialPayload;
import com.myhd2.hd2mission.network.SocialPayload.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;

/** Client-side state holder and O / Y / N input handler for the social & invite system. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class SocialClient {
    public static final long OFFER_DURATION_MS = 20_000L;

    private static Snapshot snapshot;
    private static UUID hostId = SocialPayload.NONE;
    private static List<UUID> squadIds = List.of();
    private static int pendingRequests;
    private static OfferView activeOffer = OfferView.EMPTY;
    private static long offerDeadlineMs;
    private static String lastNotice = "";
    private static long noticeUntilMs;

    private SocialClient() {}

    public static Snapshot snapshot() { return snapshot; }
    public static UUID hostId() { return hostId; }
    public static List<UUID> squadIds() { return squadIds; }
    public static int pendingRequests() { return pendingRequests; }

    public static String notice() {
        return Util.getMillis() < noticeUntilMs ? lastNotice : "";
    }

    public static OfferView activeOffer() {
        if (!activeOffer.present()) return OfferView.EMPTY;
        if (offerRemainingMs() <= 0L) {
            activeOffer = OfferView.EMPTY;
            return OfferView.EMPTY;
        }
        return activeOffer;
    }

    public static boolean hasActiveOffer() {
        return activeOffer().present();
    }

    public static long offerRemainingMs() {
        if (!activeOffer.present()) return 0L;
        return Math.max(0L, offerDeadlineMs - Util.getMillis());
    }

    public static boolean isInMissionWorld() {
        var mc = Minecraft.getInstance();
        return mc.level != null && mc.level.dimension().location().getPath().startsWith("mission_");
    }

    public static void onSnapshot(Snapshot next) {
        snapshot = next;
        hostId = next.hostId();
        squadIds = next.squad().stream().map(SquadMember::id).toList();
        pendingRequests = next.requests().size();
        applyOffer(next.offer());
        if (next.notice() != null && !next.notice().isEmpty()) {
            lastNotice = next.notice();
            noticeUntilMs = Util.getMillis() + 4500L;
        }
    }

    public static void onHudSync(HudSync sync) {
        hostId = sync.hostId();
        squadIds = sync.squadIds();
        pendingRequests = sync.pendingRequests();
        applyOffer(sync.offer());
    }

    private static void applyOffer(OfferView offer) {
        if (offer == null || !offer.present()) {
            activeOffer = OfferView.EMPTY;
            offerDeadlineMs = 0L;
            return;
        }
        long now = Util.getMillis();
        long incomingDeadline = now + Math.min(offer.remainingMs(), OFFER_DURATION_MS);
        if (!activeOffer.present() || !activeOffer.id().equals(offer.id())) {
            activeOffer = offer;
            offerDeadlineMs = incomingDeadline;
        } else {
            // Smooth monotonic clamp so server polls never make the bar jump backwards.
            offerDeadlineMs = Math.min(offerDeadlineMs, incomingDeadline + 350L);
            if (Math.abs(offerDeadlineMs - incomingDeadline) > 1500L) offerDeadlineMs = incomingDeadline;
        }
    }

    public static void sendAction(int op, UUID target) {
        if (Minecraft.getInstance().getConnection() == null) return;
        PacketDistributor.sendToServer(new Action(op, target == null ? SocialPayload.NONE : target, SocialPayload.NONE, false));
    }

    public static void replyOffer(boolean accept) {
        OfferView offer = activeOffer();
        if (!offer.present() || Minecraft.getInstance().getConnection() == null) return;
        UUID id = offer.id();
        activeOffer = OfferView.EMPTY;
        offerDeadlineMs = 0L;
        PacketDistributor.sendToServer(new Action(SocialPayload.OP_OFFER_REPLY, SocialPayload.NONE, id, accept));
    }

    /** Hooked from EvacPanelKeyboardMixin before vanilla key processing. */
    public static boolean key(int key, int action) {
        if (action != GLFW.GLFW_PRESS) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getConnection() == null) return false;

        if (key == GLFW.GLFW_KEY_O) {
            if (mc.screen instanceof SocialScreen) {
                mc.setScreen(null);
                return true;
            }
            if (mc.screen == null && !LaunchClient.departing() && !WarpCinema.active()) {
                sendAction(SocialPayload.OP_OPEN, SocialPayload.NONE);
                mc.setScreen(new SocialScreen());
                return true;
            }
            return false;
        }

        // Y / N quick-reply to left-side 20s invite / rejoin popup when no GUI screen is open.
        if ((key == GLFW.GLFW_KEY_Y || key == GLFW.GLFW_KEY_N)
                && mc.screen == null && !LaunchClient.departing() && !WarpCinema.active() && hasActiveOffer()) {
            replyOffer(key == GLFW.GLFW_KEY_Y);
            return true;
        }
        return false;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        snapshot = null;
        hostId = SocialPayload.NONE;
        squadIds = List.of();
        pendingRequests = 0;
        activeOffer = OfferView.EMPTY;
        offerDeadlineMs = 0L;
        lastNotice = "";
        noticeUntilMs = 0L;
    }
}
