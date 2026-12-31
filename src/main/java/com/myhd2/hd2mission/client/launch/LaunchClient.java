package com.myhd2.hd2mission.client.launch;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.HellpodFlightClient;
import com.myhd2.hd2mission.client.starmap.MissionCards;
import com.myhd2.hd2mission.client.starmap.OrbitClient;
import com.myhd2.hd2mission.client.starmap.StarMapClient;
import com.myhd2.hd2mission.client.starmap.WarpCinema;
import com.myhd2.hd2mission.entity.HellpodEntity;
import com.myhd2.hd2mission.launch.Bays;
import com.myhd2.hd2mission.launch.DeckShot;
import com.myhd2.hd2mission.launch.Equipment;
import com.myhd2.hd2mission.launch.LaunchManifest;
import com.myhd2.hd2mission.launch.ReadyWindow;
import com.myhd2.hd2mission.network.LaunchPayload;
import com.myhd2.hd2mission.network.LaunchPayload.DeckSync;
import com.myhd2.hd2mission.network.LaunchPayload.DropInput;
import com.myhd2.hd2mission.network.LaunchPayload.DropSync;
import com.myhd2.hd2mission.network.LaunchPayload.State;
import com.myhd2.hd2mission.starmap.BoardingCopy;
import com.myhd2.hd2mission.starmap.StarSession;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.*;

@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class LaunchClient {
    private static UUID visit, token;
    private static long revision, asked, entered, film, handoff, loaded;
    private static int bay, mask;
    private static LaunchPayload.Crew roster;
    private static int editId, pending;
    private static long editDeadline;
    private static String planet, title;
    private static LaunchCinema.Destination destination;
    private static boolean held, follower, assembled;

    // Shared Destroyer sync state (received by ALL players on the ship, even before boarding!)
    private static UUID deckVisitId;
    private static int deckPhase = DeckSync.PHASE_IDLE;
    private static long countdownEndMs;
    private static int activeBaysMask;
    private static int launchSquadCount = 1;
    private static List<DropSync.DropMarker> dropMarkers = List.of();
    private static long lastHoverSentMs;
    private static int lastHoverX = Integer.MIN_VALUE, lastHoverZ = Integer.MIN_VALUE;

    private static com.myhd2.hd2mission.client.starmap.DropTable table;
    private static long surveyAt, locked, cameraAt;
    private static LaunchManifest.Drop drop;
    private static List<Equipment.Choice> choices = List.of();
    private static final ReadyWindow ready = new ReadyWindow();

    private LaunchClient() {}

    static boolean follower() { return follower; }
    static boolean assembled() { return assembled; }
    static LaunchPayload.Crew roster() { return roster; }
    static boolean editing() { return pending != 0; }
    static int activeBaysMask() { return activeBaysMask != 0 ? activeBaysMask : (entered != 0 || film != 0 ? 1 << bay : 0); }

    static String booster() {
        var player = Minecraft.getInstance().player;
        var owner = roster == null ? null : roster.owner();
        return player != null && owner != null && owner.id().equals(player.getUUID()) ? owner.boosterId() : null;
    }

    public static void deckSync(DeckSync sync) {
        var state = StarMapClient.state();
        if (state == null || !state.visitId().equals(sync.visit())) return;
        deckVisitId = sync.visit();
        deckPhase = sync.phase();
        countdownEndMs = sync.phase() == DeckSync.PHASE_COUNTDOWN
                ? Util.getMillis() + sync.countdownRemainingMs() : 0L;
        if (sync.activeBaysMask() != 0 || sync.phase() == DeckSync.PHASE_IDLE) {
            activeBaysMask = sync.activeBaysMask();
        }
        if (sync.squadCount() > 0) {
            launchSquadCount = sync.squadCount();
        }
        BoardingScene.syncDeck(sync);
    }

    public static void dropSync(DropSync sync) {
        if (film != 0 || visit == null || !visit.equals(sync.visit())) return;
        dropMarkers = sync.markers();
        deckPhase = sync.phase();
        if (sync.locked() && LaunchManifest.Drop.inside(sync.finalX(), sync.finalZ())) {
            drop = new LaunchManifest.Drop(sync.finalX(), sync.finalZ());
            if (locked == 0) {
                locked = Util.getMillis();
                HD2Mission.logger().info("[Launch] squad drop locked at ({},{})", sync.finalX(), sync.finalZ());
            }
        } else if (!sync.locked() && locked != 0) {
            // Host pressed Esc in Loadout to reselect drop zone -> reverse everyone cleanly back to DropTable!
            long now = Util.getMillis();
            surveyAt = now - (long) (Math.clamp(1 - (now - locked - 1000) / 790.0, 0, 1) * 950);
            drop = null;
            locked = 0;
            assembled = false;
            ready.reset();
        }
    }

    public static void crew(LaunchPayload.Crew state) {
        var mc = Minecraft.getInstance();
        if (film != 0 || mc.player == null || !state.visit().equals(visit) || !state.token().equals(token)
                || state.index(mc.player.getUUID()) < 0) return;
        if (state.ack() != 0 && state.ack() != editId) return;
        if (roster == null && !state.template().isEmpty()) {
            var selection = StarMapClient.state();
            if (selection == null || selection.selectedTemplate().isEmpty())
                title += "  /  " + MissionCards.title(state.template());
        }
        roster = state;
        if (state.ack() != 0) pending = 0;
        if (!state.reason().isEmpty() && mc.screen instanceof LoadoutScreen screen) screen.notice(state.reason());
    }

    static void edit(List<String> slots, String boosterId) {
        if (waiting() || editing() || token == null || film != 0 || Minecraft.getInstance().getConnection() == null)
            return;
        pending = ++editId;
        editDeadline = Util.getMillis() + 3000;
        PacketDistributor.sendToServer(new LaunchPayload(LaunchPayload.EDIT, visit, revision, bay, token, slots,
                0, 0, "", "", "", boosterId, pending));
    }

    static boolean picking() { return locked == 0 || Util.getMillis() - locked < 1000; }
    static boolean canPick() { return table != null && locked == 0 && zoom() >= .9999; }

    static double zoom() {
        long now = Util.getMillis();
        if (surveyAt == 0) return 0;
        double t = locked == 0 ? (now - surveyAt) / 950.0 : 1 - (now - locked - 1000) / 790.0;
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    static void reselect() {
        if (follower || visit == null || token == null) return;
        if (Minecraft.getInstance().getConnection() != null) {
            PacketDistributor.sendToServer(new DropInput(DropInput.RESELECT, visit, token, 0, 0));
        }
        long now = Util.getMillis();
        surveyAt = now - (long) (Math.clamp(1 - (now - locked - 1000) / 790.0, 0, 1) * 950);
        drop = null;
        locked = 0;
    }

    static void choose(double x, double y) {
        if (!canPick() || visit == null || token == null) return;
        var hit = table.hit(x, y);
        if (hit == null || Minecraft.getInstance().getConnection() == null) return;
        if (follower) {
            PacketDistributor.sendToServer(new DropInput(DropInput.RECOMMEND, visit, token, hit.x(), hit.z()));
        } else {
            drop = hit;
            locked = Util.getMillis();
            PacketDistributor.sendToServer(new DropInput(DropInput.CONFIRM, visit, token, hit.x(), hit.z()));
            HD2Mission.logger().info("[Launch] selected {}", drop);
        }
    }

    static void clearRecommendation() {
        if (!canPick() || !follower || visit == null || token == null) return;
        if (Minecraft.getInstance().getConnection() != null) {
            PacketDistributor.sendToServer(new DropInput(DropInput.CLEAR_RECOMMEND, visit, token, 0, 0));
        }
    }

    public static void survey(LaunchPayload.Grid grid) {
        if (entered == 0 || film != 0) return;
        // Accept either our own token (Host) or the Host's shared survey token (Guest).
        if (!follower && !grid.token().equals(token)) return;
        com.myhd2.hd2mission.client.WristTerrain.prepare(grid.data());
        if (table != null) return;
        var active = StarMapClient.state();
        String main = roster != null ? roster.template() : active == null ? "" : active.selectedTemplate();
        table = new com.myhd2.hd2mission.client.starmap.DropTable(grid.data(), main);
        surveyAt = Math.max(entered + 5000, Util.getMillis());
    }

    private static int selfRosterSlot() {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return 1;
        if (roster != null) {
            int idx = roster.index(mc.player.getUUID());
            if (idx >= 0) return idx + 1;
        }
        for (var m : dropMarkers) {
            if (m.playerId().equals(mc.player.getUUID())) return m.slot();
        }
        return follower ? 2 : 1;
    }

    static void overlay(GuiGraphics g) {
        var mc = Minecraft.getInstance();
        if (table == null) {
            String msg = deckPhase == DeckSync.PHASE_COUNTDOWN
                    ? "全员登舱倒计时 " + Math.max(0, (int) Math.ceil((countdownEndMs - Util.getMillis()) / 1000.0)) + "s · 等待队友入舱…"
                    : (follower && deckPhase == DeckSync.PHASE_IDLE)
                    ? "已登舱 · 等待主持人进入空降舱…   [Esc] 退出"
                    : "正在扫描任务区域…";
            g.drawCenteredString(mc.font, msg, g.guiWidth() / 2, g.guiHeight() - 22, 0xffb0f2ff);
            return;
        }
        // Throttled live hover broadcast during DROP_SELECT so Host & Guests see every player's real-time cursor!
        if (canPick() && visit != null && token != null && mc.getConnection() != null) {
            long now = Util.getMillis();
            if (now - lastHoverSentMs >= 90L) {
                var w = mc.getWindow();
                double mx = mc.mouseHandler.xpos() * g.guiWidth() / Math.max(1, w.getScreenWidth());
                double my = mc.mouseHandler.ypos() * g.guiHeight() / Math.max(1, w.getScreenHeight());
                var hover = table.hit(mx, my);
                if (hover != null && (hover.x() != lastHoverX || hover.z() != lastHoverZ)) {
                    lastHoverX = hover.x();
                    lastHoverZ = hover.z();
                    lastHoverSentMs = now;
                    PacketDistributor.sendToServer(new DropInput(DropInput.HOVER, visit, token, hover.x(), hover.z()));
                }
            }
        }
        UUID selfId = mc.player == null ? null : mc.player.getUUID();
        table.overlay(g, drop, picking(), canPick(), title, zoom(), follower, selfRosterSlot(), selfId, dropMarkers);
    }

    private static void releaseTable() {
        if (table != null) table.close();
        table = null;
        drop = null;
        surveyAt = locked = 0;
        dropMarkers = List.of();
        lastHoverX = lastHoverZ = Integer.MIN_VALUE;
    }

    private static final long CHUNK_PUMP_BUDGET_NANOS = 3_000_000L; // 3 ms/frame upload budget during LaunchCinema
    private static boolean chunkUploadBudgeted;
    private static long chunkUploadDeadlineNanos;

    public static boolean departing() { return film != 0; }
    public static boolean isChunkUploadBudgeted() { return chunkUploadBudgeted; }
    public static long chunkUploadDeadlineNanos() { return chunkUploadDeadlineNanos; }

    /**
     * LaunchCinema is 100% fullscreen opaque from film start all the way until handoff completes
     * (handoff > 0.60 fades cinema to full black before revealing HellpodFlightClient).
     * Never render the hidden 3D world behind it.
     */
    public static boolean suppressWorldRender() {
        if (film == 0 || Util.getMillis() < film) return false;
        return Minecraft.getInstance().level != null;
    }

    /** Advances vanilla chunk mesh compilation & GPU upload within a 3ms/frame budget while hidden behind LaunchCinema. */
    public static void pumpMissionChunks(net.minecraft.client.DeltaTracker timer) {
        if (film == 0 || token == null) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.levelRenderer == null) return;
        String path = mc.level.dimension().location().getPath();
        if (!path.equals("mission_" + token.toString().substring(0, 8))) return;
        if (!(mc.levelRenderer instanceof ChunkWarmupAccess access)) return;
        chunkUploadBudgeted = true;
        chunkUploadDeadlineNanos = System.nanoTime() + CHUNK_PUMP_BUDGET_NANOS;
        try {
            access.hd2mission$pumpMissionChunks(mc.gameRenderer.getMainCamera(), timer);
        } catch (RuntimeException ignored) {
            // Never interrupt LaunchCinema if transient level state isn't ready yet.
        } finally {
            chunkUploadBudgeted = false;
        }
    }

    static boolean available(int index) { return (mask & 1 << index) != 0; }
    static String title() { return title; }
    static boolean waiting() { return ready.active(); }
    static long undoRemaining() { return ready.undoRemaining(Util.getMillis()); }

    static void undoReady() {
        if (assembled) {
            assembled = false;
            ready.reset();
            send(LaunchPayload.UNREADY, null);
        } else {
            ready.undo(Util.getMillis());
        }
    }

    static double deckTime() {
        return film == 0 ? -1 : (Util.getMillis() - film + DeckShot.DURATION_MS) * .001;
    }

    public static boolean hideChart() { return film != 0 || inLoadout() && table != null; }
    public static boolean inLoadout() { return entered != 0 && film == 0 && Util.getMillis() - entered >= 5000; }

    private static void send(int action, ReadyWindow.Selection selection) {
        var gear = selection == null ? null : selection.equipment();
        var mc = Minecraft.getInstance();
        if (visit != null && mc.getConnection() != null)
            PacketDistributor.sendToServer(new LaunchPayload(action, visit, revision, bay,
                    token == null ? StarSession.NONE : token, selection == null ? LaunchManifest.BLANK : selection.slots(),
                    drop == null ? 32767 : drop.x(), drop == null ? 32767 : drop.z(),
                    gear == null ? "" : gear.primary(), gear == null ? "" : gear.secondary(),
                    selection == null ? "" : selection.grenade(), selection == null ? null : selection.boosterId(), 0));
    }

    static void ready(List<String> slots, Equipment equipment, String grenade) {
        if (token != null && film == 0 && drop != null && !picking() && !editing())
            ready.press(Util.getMillis(), slots, equipment, grenade, booster());
    }

    static void cancel() {
        if (film != 0 || waiting()) return;
        if (token != null) send(LaunchPayload.CANCEL, null);
        reset("");
    }

    private static void reset(String reason) {
        reset(reason, false);
    }

    private static void reset(String reason, boolean releaseCinemaBuffers) {
        var mc = Minecraft.getInstance();
        if (entered != 0) BoardingScene.end();
        if (film != 0) {
            if (releaseCinemaBuffers) LaunchCinema.release();
            DeckSound.stop();
        }
        releaseTable();
        asked = entered = film = handoff = loaded = cameraAt = 0;
        token = visit = null;
        roster = null;
        editId = pending = 0;
        editDeadline = 0;
        choices = List.of();
        ready.reset();
        planet = title = null;
        destination = null;
        held = follower = assembled = false;
        activeBaysMask = 0;
        launchSquadCount = 1;
        if (mc.screen instanceof LoadoutScreen) mc.setScreen(null);
        if (!reason.isEmpty() && mc.player != null) mc.player.displayClientMessage(Component.literal(reason), true);
    }

    private static boolean initFromStarMap(int bayIndex) {
        var state = StarMapClient.state();
        if (state == null || !state.catalog().selectable(state.planetId(), state.missionId())) return false;
        visit = state.visitId();
        revision = state.revision();
        planet = state.planetId();
        var selected = state.catalog().planet(planet);
        var point = selected.mission(state.missionId());
        destination = LaunchCinema.Destination.from(selected, point);
        title = selected.name() + "  /  " + point.title();
        if (!state.selectedTemplate().isEmpty()) title += "  /  " + MissionCards.title(state.selectedTemplate());
        bay = bayIndex;
        return true;
    }

    public static boolean key(int key, int action) {
        return key(key, 0, action);
    }

    public static boolean key(int key, int scan, int action) {
        if (key == GLFW.GLFW_KEY_B && Minecraft.getInstance().screen instanceof LoadoutScreen screen) {
            if (action == GLFW.GLFW_PRESS) screen.toggleReady();
            return true;
        }
        if (film != 0 || entered != 0 && !(Minecraft.getInstance().screen instanceof LoadoutScreen)) {
            if (key == GLFW.GLFW_KEY_ESCAPE && action == GLFW.GLFW_PRESS) cancel();
            return true;
        }
        if (!com.myhd2.hd2mission.client.input.ClientInputRouter.interactMatches(key, scan)) return false;
        if (action == GLFW.GLFW_RELEASE) { boolean h = held; held = false; return h; }
        if (action != GLFW.GLFW_PRESS || held) return held;
        var mc = Minecraft.getInstance();
        if (mc.screen != null || !StarMapClient.enabled() || WarpCinema.active() || mc.options.hideGui) return false;
        int index = Bays.near(mc.player);
        var state = StarMapClient.state();
        if (index < 0 || !OrbitClient.boardingAllowed()
                || !state.catalog().selectable(state.planetId(), state.missionId())) return false;
        held = true;
        if (visit != null) return true;
        if (!initFromStarMap(index)) return false;
        asked = Util.getMillis();
        send(LaunchPayload.ENTER, null);
        return true;
    }

    public static void accept(State s) {
        if (s.action() == State.RESELECT) {
            EquipmentRecoveryScreen.open(s);
            return;
        }
        var mc = Minecraft.getInstance();
        // Forced boarding at end of 30s countdown: accept even though player never pressed E!
        if (s.action() == State.BOARD && "force".equals(s.reason()) && token == null && film == 0) {
            if (mc.screen != null) mc.setScreen(null);
            if (!initFromStarMap(s.bay())) return;
            asked = 0;
            token = s.token();
            follower = true;
            mask = s.mask();
            choices = s.choices();
            entered = Util.getMillis();
            BoardingScene.begin(bay);
            return;
        }
        if (!s.visit().equals(visit) || s.bay() != bay || token != null && !token.equals(s.token())) return;
        if (s.action() == State.EXIT) { reset(s.reason()); return; }
        if (s.action() == State.BOARD && token == null && asked != 0) {
            asked = 0;
            token = s.token();
            follower = "wing".equals(s.reason());
            mask = s.mask();
            choices = s.choices();
            if (!StarMapClient.enabled() || mc.screen != null) { cancel(); return; }
            entered = Util.getMillis();
            BoardingScene.begin(bay);
        } else if (s.action() == State.WAIT && ready.submitted() && film == 0) {
            assembled = true;
        } else if (s.action() == State.DENY && film == 0) {
            assembled = false;
            mask = s.mask();
            choices = s.choices();
            ready.reset();
            if (!s.reason().isEmpty() && mc.screen instanceof LoadoutScreen screen) screen.denied(s.reason(), choices);
        } else if (s.action() == State.FLY && ready.submitted() && film == 0) {
            releaseTable();
            if (!s.reason().isEmpty()) {
                String[] parts = s.reason().split("[|]", -1);
                try {
                    token = UUID.fromString(parts[0]);
                    if (parts.length >= 2) activeBaysMask = Integer.parseInt(parts[1]) & 0xF;
                    if (parts.length >= 3) launchSquadCount = Math.clamp(Integer.parseInt(parts[2]), 1, 4);
                } catch (IllegalArgumentException invalid) {
                    reset("任务标识无效，请重新登舱");
                    return;
                }
            }
            if (activeBaysMask == 0) activeBaysMask = 1 << bay;
            com.myhd2.hd2mission.client.WristTerrain.commit(token);
            assembled = false;
            film = Util.getMillis() + DeckShot.DURATION_MS;
            ready.reset();
            if (mc.screen instanceof LoadoutScreen) mc.setScreen(null);
            DeckSound.start();
            com.myhd2.hd2mission.client.MissionScore.onLaunchStarted();
            HD2Mission.logger().info("[Launch] bridge bay={} mask={} crew={} planet={}",
                    bay, activeBaysMask, launchSquadCount, planet);
        }
    }

    public static void insertionEnded(UUID mission) {
        if (film != 0 && mission.equals(token)) reset("");
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof DisconnectedScreen || mc.screen instanceof TitleScreen) {
            BoardingScene.clearDeck();
            deckPhase = DeckSync.PHASE_IDLE;
            deckVisitId = null;
            if (visit != null) reset("", true);
            else LaunchCinema.release();
            return;
        }
        if (visit == null) return;
        long now = Util.getMillis();
        if (film != 0) {
            if (now < film) return;
            endBridge();
            boolean screenReady = mc.screen == null
                    || mc.screen instanceof net.minecraft.client.gui.screens.ReceivingLevelScreen;
            // With early cutover (t=5.5s), chunks warm in background during LaunchCinema; send WORLD_LOADED
            // right before the 5.0s handoff gate so the Hellpod spawns just in time without losing descent time.
            if (loaded == 0 && now - film >= 4350 && mc.level != null && mc.player != null && screenReady
                    && mc.getConnection() != null
                    && mc.level.dimension().location().getPath().equals("mission_" + token.toString().substring(0, 8))
                    && mc.level.hasChunkAt(mc.player.blockPosition())) {
                loaded = now;
                send(LaunchPayload.WORLD_LOADED, null);
                HD2Mission.logger().info("[Launch] mission level ready after {}ms", now - film);
            }
            if (now - film > 60000) reset("任务转接超时");
            return;
        }
        var state = StarMapClient.state();
        if (!StarMapClient.enabled() || !visit.equals(state.visitId()) || revision != state.revision()) {
            reset("");
            return;
        }
        if (asked != 0 && now - asked > 5000) { reset("未收到舱位确认"); return; }
        if (pending != 0 && now >= editDeadline) {
            pending = 0;
            if (mc.screen instanceof LoadoutScreen screen) screen.notice("配装同步超时，请重新选择");
        }
        var confirmed = ready.take(now);
        if (confirmed != null) send(LaunchPayload.READY, confirmed);
        if (!assembled && ready.timedOut(now)) {
            send(LaunchPayload.CANCEL, null);
            reset("未收到准备确认，请检查任务状态");
            return;
        }
        if (entered != 0 && now - entered >= 5000 && mc.screen == null && !waiting()) {
            mc.setScreen(new LoadoutScreen(choices));
        }
    }

    private static void endBridge() {
        if (entered == 0) return;
        BoardingScene.end();
        BoardingScene.clearDeck();
        DeckSound.stop();
        entered = 0;
        HD2Mission.logger().info("[Launch] cinema bay={} mask={} crew={} planet={}",
                bay, activeBaysMask, launchSquadCount, planet);
    }

    @SubscribeEvent public static void bridge(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !StarMapClient.enabled()) return;
        if (inLoadout() && table != null)
            table.draw(event, zoom(), Math.clamp((Util.getMillis() - surveyAt) / 530.0, 0, 1));
        double t = deckTime();
        if (t >= 3) return;
        DeckBeacons.render(event, t);
        if (t >= 0) {
            BayEjection.renderAll(event, activeBaysMask(), t);
        }
    }

    private static boolean groundReady(Minecraft mc, HellpodEntity pod) {
        if (mc.level == null) return false;
        var pos = pod.blockPosition();
        for (int dx = -32; dx <= 32; dx += 16) for (int dz = -32; dz <= 32; dz += 16) {
            int x = pos.getX() + dx, z = pos.getZ() + dz;
            if (!mc.level.hasChunk(x >> 4, z >> 4)) return false;
            int y = mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
            if (!mc.levelRenderer.isSectionCompiled(new net.minecraft.core.BlockPos(x, y - 1, z))) return false;
        }
        return true;
    }

    public static void frame() {
        if (film == 0) return;
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof DisconnectedScreen || mc.screen instanceof TitleScreen) { reset(""); return; }
        long now = Util.getMillis();
        if (now < film) return;
        endBridge();
        if (loaded != 0 && now - film >= 5000 && handoff == 0 && mc.getCameraEntity() instanceof HellpodEntity pod
                && mc.screen == null) {
            if (cameraAt == 0) cameraAt = now;
            if (now - cameraAt >= 900 || groundReady(mc, pod)) handoff = now;
        }
        float progress = handoff == 0 ? 0 : Math.min(1, (now - handoff) / 380f);
        var g = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        LaunchCinema.render(g, bay, activeBaysMask(), launchSquadCount, (now - film) * .001, progress, destination);
        g.flush();
        if (progress >= 1) {
            HD2Mission.logger().info("[Launch] first pod camera after {}ms", now - film);
            HellpodFlightClient.reveal();
            reset("");
        }
    }

    @SubscribeEvent public static void prompt(RenderGuiEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || !StarMapClient.enabled() || WarpCinema.active()
                || OrbitClient.previewHideHud() || mc.options.hideGui || film != 0) return;
        var g = e.getGuiGraphics();

        // Top-center 30s boarding countdown banner visible to unboarded players walking on deck!
        var state = StarMapClient.state();
        if (state != null && state.visitId().equals(deckVisitId) && deckPhase == DeckSync.PHASE_COUNTDOWN) {
            long rem = Math.max(0L, countdownEndMs - Util.getMillis());
            int secs = (int) Math.ceil(rem / 1000.0);
            float frac = Math.clamp(rem / 30_000f, 0f, 1f);
            String titleLine = "全员登舱倒计时  " + secs + "s";
            String subLine = entered == 0 ? "主持人已登舱，请立即进入空闲空降舱（超时强制入舱）" : "已登舱，等待队友进入空降舱…";
            int bw = Math.max(mc.font.width(titleLine), mc.font.width(subLine)) + 20;
            int bx = (g.guiWidth() - bw) / 2;
            int by = 18;
            int accent = secs <= 5 ? 0xffff554d : 0xffffd64e;
            g.fill(bx, by, bx + bw, by + 30, 0xe40c1721);
            g.renderOutline(bx, by, bw, 30, accent);
            g.drawCenteredString(mc.font, titleLine, g.guiWidth() / 2, by + 4, accent);
            g.drawCenteredString(mc.font, subLine, g.guiWidth() / 2, by + 16, 0xfff0f7fb);
            g.fill(bx + 2, by + 27, bx + 2 + Math.round((bw - 4) * frac), by + 29, accent);
        }

        if (entered != 0) return;
        int index = Bays.near(mc.player);
        if (index < 0) return;
        String label;
        int barColor = 0xffffd64e;
        int textColor = 0xffffe275;
        if (OrbitClient.inTransit()) {
            label = BoardingCopy.bayInTransit();
            barColor = 0xff5eeeff;
            textColor = 0xffb8f2ff;
        } else if (state.missionId().isEmpty() || !OrbitClient.boardingAllowed()) {
            label = BoardingCopy.bayNeedMission();
        } else if (BoardingScene.isBayOccupied(index)) {
            label = "该空降舱已有队友占用";
            barColor = 0xffff6655;
            textColor = 0xffff9a90;
        } else {
            label = asked == 0
                    ? BoardingCopy.bayPrompt(index, com.myhd2.hd2mission.client.input.ClientInputRouter.interactLabel())
                    : BoardingCopy.bayLocking();
        }
        int x = g.guiWidth() / 2, y = g.guiHeight() / 2 + 21;
        com.myhd2.hd2mission.client.hud.ClientHudRouter.drawPrompt(g, mc.font, label, 21, barColor, textColor);
        if (OrbitClient.boardingAllowed() && !state.selectedTemplate().isEmpty()) {
            String action = mc.font.plainSubstrByWidth(MissionCards.title(state.selectedTemplate()), g.guiWidth() - 20);
            g.drawCenteredString(mc.font, action, x, y + 16, 0xfff0f2f4);
        }
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Pre event) {
        if (entered != 0 || film != 0) event.setCanceled(true);
    }

    @SubscribeEvent public static void hand(RenderHandEvent event) {
        if (entered != 0 || film != 0) event.setCanceled(true);
    }

    @SubscribeEvent public static void lock(MovementInputUpdateEvent event) {
        if (com.myhd2.hd2mission.client.input.ClientInputRouter.launchMovementLock(
                entered != 0 || film != 0, event.getEntity() == Minecraft.getInstance().player) == 0) return;
        var i = event.getInput();
        i.forwardImpulse = i.leftImpulse = 0;
        i.up = i.down = i.left = i.right = i.jumping = i.shiftKeyDown = false;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        BoardingScene.clearDeck();
        deckPhase = DeckSync.PHASE_IDLE;
        deckVisitId = null;
        boolean disconnected = event.getConnection() == null || !event.getConnection().isConnected();
        if (visit != null && (film == 0 || disconnected)) {
            reset("", disconnected);
        }
    }
}
