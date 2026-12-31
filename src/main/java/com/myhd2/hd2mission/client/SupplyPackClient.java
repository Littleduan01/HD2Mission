package com.myhd2.hd2mission.client;

import com.mojang.math.Axis;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.SupplyPack;
import com.myhd2.hd2mission.network.SupplyPackPayload;
import com.myhd2.hd2mission.network.SupplyPackPayload.State;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class SupplyPackClient {
    private record View(State state, long received) {}
    private static final Map<UUID, View> VIEWS = new HashMap<>();
    private static long tick;
    private static int world;
    private SupplyPackClient() {}

    private static void checkWorld() {
        int current = System.identityHashCode(Minecraft.getInstance().level);
        if (current != world) { VIEWS.clear(); world = current; }
    }
    public static void accept(State state) {
        checkWorld();
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(state.world())) return;
        if (state.boxes() < 0) VIEWS.remove(state.owner());
        else VIEWS.put(state.owner(), new View(state, tick));
    }
    @SubscribeEvent public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) { VIEWS.clear(); }
    @SubscribeEvent public static void update(ClientTickEvent.Post event) {
        checkWorld();
        if (++tick % 40 == 0) VIEWS.values().removeIf(v -> tick - v.received > 160);
    }
    public static int boxes(Player player) {
        View view = VIEWS.get(player.getUUID());
        return view == null ? -1 : view.state.boxes();
    }
    public static float progress(Player player, float partial) {
        View v = VIEWS.get(player.getUUID());
        if (v == null || v.state.elapsed() < 0) return -1;
        float age = tick - v.received + v.state.elapsed() + partial;
        return age > SupplyPack.DRAW_TICKS + 5 ? -1 : Math.min(1, age / SupplyPack.DRAW_TICKS);
    }

    /** While worn, use 5 as an action rather than switching to the temporary beacon slot. */
    public static boolean key(int key, int action) {
        if (key != GLFW.GLFW_KEY_5 || action == GLFW.GLFW_RELEASE) return false;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator() || mc.screen != null || !mc.isWindowActive()) return false;
        View v = VIEWS.get(p.getUUID());
        if (v == null) return false;
        if (action == GLFW.GLFW_PRESS && !TacticalClient.reading() && !EvacPanelClient.ownsPanel(p)) {
            if (v.state.boxes() == 0) p.displayClientMessage(Component.literal("琛ョ粰鑳屽寘宸茬┖"), true);
            else if (v.state.elapsed() < 0) PacketDistributor.sendToServer(new SupplyPackPayload(v.state.ticket()));
        }
        return true;
    }

    @SubscribeEvent public static void hud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || !player.isAlive() || player.isSpectator() || mc.options.hideGui
                || mc.screen != null || TacticalClient.reading()) return;
        if (TacticalClient.active()) return; // the scaled field HUD draws it beside the stim counter
        var g = event.getGuiGraphics();
        drawStock(g, player, 8, g.guiHeight() - (g.guiWidth()/2 - 91 < 98 ? 99 : 62));
    }

    static void drawStock(net.minecraft.client.gui.GuiGraphics g, Player player, int x, int y) {
        int n = boxes(player);
        if (n < 0) return;
        var font = Minecraft.getInstance().font;
        g.fill(x, y, x+79, y+15, 0xc5091720);
        g.drawString(font, "[5]", x+4, y+4, 0xff88deff, false);
        for (int i = 0; i < SupplyPack.CAPACITY; i++) {
            int left = x + 26 + (i % 3) * 9, top = y + 3 + (i / 3) * 5;
            g.fill(left, top, left+7, top+4, i < n ? 0xffffd452 : 0xff40505c);
        }
        g.drawString(font, n + "/" + SupplyPack.CAPACITY, x+56, y+4, 0xffe6f7ff, false);
        float t = progress(player, 0);
        if (t >= 0) g.fill(x, y+14, x+Math.round(79*t), y+15, 0xff77d6ff);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hand(RenderHandEvent event) {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (event.getHand() != InteractionHand.MAIN_HAND || p == null || mc.getCameraEntity() != p
                || !p.isAlive() || p.isSpectator() || mc.screen != null || mc.options.hideGui) return;
        float t = progress(p, event.getPartialTick());
        if (t < 0 || t >= 1) return;
        event.setCanceled(true);
        if (t < .30f) return;
        float lift = smooth((t - .30f) / .25f) * smooth((1 - t) / .20f);
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(-.45 + .29*lift, -.62 + .43*lift, -.53 - .04*lift);
            pose.mulPose(Axis.ZP.rotationDegrees(32 - 42*lift));
            pose.mulPose(Axis.YP.rotationDegrees(180 + 18*(1-lift)));
            pose.mulPose(Axis.XP.rotationDegrees(12*lift));
            SupplyPackRenderer.renderBox(pose, event.getMultiBufferSource(), event.getPackedLight());
        } finally { pose.popPose(); }
    }
    private static float smooth(float t) {
        t = Math.clamp(t, 0, 1);
        return t*t*(3 - 2*t);
    }
}
