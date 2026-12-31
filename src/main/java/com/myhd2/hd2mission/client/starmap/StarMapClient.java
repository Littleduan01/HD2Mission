package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.network.StarMapInputPayload;
import com.myhd2.hd2mission.network.StarMapStatePayload;
import com.myhd2.hd2mission.starmap.DeckAnchor;
import com.myhd2.hd2mission.starmap.SectorView;
import com.myhd2.hd2mission.starmap.StarSession;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.UUID;

import static com.myhd2.hd2mission.starmap.StarSession.NONE;

@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class StarMapClient {
    private static StarMapStatePayload state;
    private static UUID opening = NONE;
    private static int levelId;
    private static long lastSequence, waitUntil, promptUntil, retryAt;
    private static boolean holding, pack, warned, checkedHardware;
    static boolean low = Boolean.getBoolean("hd2mission.starmap.low");
    static boolean bloom = !"false".equalsIgnoreCase(System.getProperty("hd2mission.starmap.bloom"));
    static boolean quick = Boolean.getBoolean("hd2mission.starmap.quick");
    private static final ResourceLocation PANEL = ResourceLocation.fromNamespaceAndPath("eclipse", "models/item/deck_32159.json");
    private StarMapClient() {}

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            pack = manager.getResource(PANEL).isPresent();
            warned = false;
            promptUntil = 0;
            MissionCards.close();
            StarProjection.clear();
        });
    }

    private static void checkLevel(Minecraft mc) {
        int id = System.identityHashCode(mc.level);
        if (levelId == id) return;
        levelId = id;
        state = null;
        opening = NONE;
        holding = warned = false;
        promptUntil = 0;
        retryAt = Util.getMillis() + 8000;
        StarProjection.clear();
        SelectiveBloom.release();
    }

    static boolean local(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.player.isAlive() && !mc.player.isSpectator()
                && !mc.player.isPassenger() && mc.getCameraEntity() == mc.player && mc.getConnection() != null;
    }

    public static boolean enabled() {
        Minecraft mc = Minecraft.getInstance();
        return pack && state != null && local(mc) && System.identityHashCode(mc.level) == levelId;
    }

    public static StarMapStatePayload state() { return state; }

    static StarMapScreen active() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen instanceof StarMapScreen screen && enabled() && screen.visit.equals(state.visitId()) ? screen : null;
    }

    public static void accept(StarMapStatePayload next) {
        Minecraft mc = Minecraft.getInstance();
        checkLevel(mc);
        if (mc.level == null || !mc.level.dimension().location().getPath().equals(next.world())
                || next.sequence() <= lastSequence) return;
        boolean changed = state == null || !state.visitId().equals(next.visitId());
        if (changed && next.kind() != StarSession.AVAILABLE && next.kind() != StarSession.SNAPSHOT) return;
        lastSequence = next.sequence();
        if (next.kind() == StarSession.CLEARED || changed) {
            opening = NONE;
            state = null;
            promptUntil = 0;
            StarProjection.clear();
            if (mc.screen instanceof StarMapScreen screen) screen.abort();
            if (next.kind() == StarSession.CLEARED) return;
        }
        if (state != null && next.revision() < state.revision()) return;
        state = next;
        OrbitClient.accept(next);
        if (next.kind() == StarSession.OPENED) {
            if (opening.equals(next.requestId()) && mc.screen == null && enabled()
                    && Util.getMillis() <= waitUntil && DeckAnchor.matches(mc.player, false)) {
                opening = NONE;
                var terminal = new StarMapScreen(next);
                mc.setScreen(terminal);
                if (mc.screen != terminal) close(next.sessionId());
            } else if (!(mc.screen instanceof StarMapScreen s && s.session.equals(next.sessionId()))) {
                close(next.sessionId());
            }
            return;
        }
        if (!opening.equals(NONE) && next.requestId().equals(opening)) {
            opening = NONE;
            if (next.kind() == StarSession.REJECTED) message(next.reason());
        }
        if (mc.screen instanceof StarMapScreen screen) screen.reply(next);
        else if (next.kind() == StarSession.SNAPSHOT && !next.sessionId().equals(NONE) && opening.equals(NONE))
            close(next.sessionId());
    }

    static void message(String reason) {
        if (!reason.isEmpty() && Minecraft.getInstance().player != null)
            Minecraft.getInstance().player.displayClientMessage(Component.literal(reason), true);
    }

    static UUID send(int action, UUID session, String planet, String mission) {
        UUID id = UUID.randomUUID();
        if (Minecraft.getInstance().getConnection() != null) PacketDistributor.sendToServer(new StarMapInputPayload(
                action, state == null ? NONE : state.visitId(), session, state == null ? 0 : state.catalog().version(),
                planet, mission, id));
        return id;
    }

    /** Send identifiers only. Rewards, layout and switch authority stay upstream. */
    static UUID sector(int action, UUID session, SectorView view, int slot, boolean confirmed) {
        UUID id = UUID.randomUUID();
        if (state != null && Minecraft.getInstance().getConnection() != null)
            PacketDistributor.sendToServer(new StarMapInputPayload(action, state.visitId(), session,
                    state.catalog().version(), view.planetId(), view.missionId(), id,
                    view.id(), view.revision(), slot, confirmed));
        return id;
    }

    static void close(UUID session) {
        if (state != null) send(StarSession.CLOSE, session, "", "");
    }

    /** The current prompt, the instantaneous ray and the server must agree. */
    public static boolean key(int key, int action) {
        return key(key, 0, action);
    }

    public static boolean key(int key, int scan, int action) {
        if (!com.myhd2.hd2mission.client.input.ClientInputRouter.interactMatches(key, scan)) return false;
        if (action == GLFW.GLFW_RELEASE) {
            boolean handled = holding;
            holding = false;
            return handled;
        }
        if (action != GLFW.GLFW_PRESS || holding) return holding;
        Minecraft mc = Minecraft.getInstance();
        long now = Util.getMillis();
        if (mc.screen != null || !enabled() || OrbitClient.inTransit()
                || now > promptUntil || !DeckAnchor.matches(mc.player, true)) return false;
        holding = true;
        if (opening.equals(NONE)) {
            opening = send(StarSession.OPEN, NONE, "", "");
            waitUntil = now + 3500;
        }
        return true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        checkLevel(mc);
        if (mc.screen instanceof StarMapScreen screen && (active() == null || !DeckAnchor.matches(mc.player, false))) {
            screen.abort();
        }
        if (mc.level == null || !mc.level.dimension().location().getPath().startsWith("hd2deck_r31_")) return;
        long now = Util.getMillis();
        if (!checkedHardware) {
            String gpu = GL11.glGetString(GL11.GL_RENDERER);
            if (gpu != null && gpu.contains("Intel") && gpu.contains("4400")) low = true;
            checkedHardware = true;
        }
        if (!opening.equals(NONE) && (now > waitUntil || mc.screen != null || !local(mc))) {
            opening = NONE;
            if (mc.screen == null && local(mc)) {
                send(StarSession.SYNC, NONE, "", "");
                message("星图连接超时，请重新瞄准");
            }
        }
        if (state == null && local(mc) && now >= retryAt) {
            retryAt = Long.MAX_VALUE;
            send(StarSession.SYNC, NONE, "", "");
        }
        if (state != null && !pack && !warned && local(mc)) {
            warned = true;
            message("未加载 HD2Deck-R3.1 资源包，星图已停用");
            HD2Mission.logger().warn("[StarMap] Missing R3.1 deck resource {}", PANEL);
        }
        if (low || !bloom || (!enabled() && !OrbitClient.inDeckWorld())) SelectiveBloom.release();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        state = null;
        lastSequence = 0;
        levelId = 0;
        opening = NONE;
        holding = false;
        promptUntil = 0;
        StarProjection.clear();
        SelectiveBloom.release();
        OrbitClient.reset();
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Pre event) {
        if (active() != null || WarpCinema.active()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void hand(RenderHandEvent event) {
        if (active() != null || WarpCinema.active()) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void prompt(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        promptUntil = 0;
        if (!WarpCinema.active()) StarProjection.renderRouteHud(event.getGuiGraphics());
        if (!enabled() || WarpCinema.active() || OrbitClient.previewHideHud()
                || mc.screen != null || mc.options.hideGui || !DeckAnchor.matches(mc.player, true)) return;
        if (OrbitClient.inTransit()) {
            GuiGraphics g = event.getGuiGraphics();
            String label = com.myhd2.hd2mission.starmap.BoardingCopy.serverDenyInTransit();
            com.myhd2.hd2mission.client.hud.ClientHudRouter.drawPrompt(g, mc.font, label, 21, 0xff5eeeff, 0xffb8f2ff);
            return;
        }
        promptUntil = Util.getMillis() + 250;
        GuiGraphics g = event.getGuiGraphics();
        String label = opening.equals(NONE)
                ? com.myhd2.hd2mission.client.input.ClientInputRouter.promptWithLabel(
                        com.myhd2.hd2mission.client.input.ClientInputRouter.interactLabel(), "   星图终端")
                : "接入中…";
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawPrompt(g, mc.font, label, 21, 0xffffd64e, 0xffffe275);
    }

    @SubscribeEvent
    public static void movement(MovementInputUpdateEvent event) {
        if (com.myhd2.hd2mission.client.input.ClientInputRouter.starMapMovementLock(
                active() != null || WarpCinema.active(), event.getEntity() == Minecraft.getInstance().player) == 0) return;
        var input = event.getInput();
        input.forwardImpulse = input.leftImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
    }

    @SubscribeEvent
    public static void fov(ViewportEvent.ComputeFov event) {
        var screen = active();
        if (screen != null && event.usedConfiguredFov())
            event.setFOV(event.getFOV() + (screen.fov() - event.getFOV()) * screen.shoulder());
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) StarCamera.renderPilot(event);
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL && enabled()
                && !WarpCinema.active()
                && !com.myhd2.hd2mission.client.launch.LaunchClient.hideChart())
            StarProjection.render(event, state, active());
    }
}
