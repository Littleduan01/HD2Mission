package com.myhd2.hd2mission.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.DropWheelState;
import com.myhd2.hd2mission.core.DropWheelState.Slot;
import com.myhd2.hd2mission.core.SupplyPack;
import com.myhd2.hd2mission.network.DropGearPayload;
import com.myhd2.hd2mission.server.EquipmentPodPayload;
import com.myhd2.hd2weapons.data.HD2WeaponDefinition.WeaponSlot;
import com.myhd2.hd2weapons.data.HD2WeaponRegistry;
import com.myhd2.hd2weapons.stratagem.client.StratagemClient;
import com.myhd2.hd2weapons.stratagem.client.StratagemClientState;
import com.tacz.guns.api.item.IGun;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Helldivers 2 Hold-X radial gear drop wheel:
 * - Hold X to open centered circular ring (pauses camera look, tracks mouse left/right)
 * - Left half: Backpack (Supply Pack); Right half: Support Weapon
 * - Release X (or click/release Left Mouse Button) while hovering a sector to drop it
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class DropWheelClient {
    private static final KeyMapping DROP_WHEEL_KEY = new KeyMapping(
            "key.hd2mission.drop_wheel", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_X, "key.categories.hd2mission.field");

    private static final int RING_SEGMENTS = 48;
    private static final long OPEN_ANIM_MS = 130L;

    /** Static client-side fallback set so multiplayer clients detect support weapons even without server datapack reload. */
    private static final Set<String> KNOWN_SUPPORT_GUNS = buildKnownSupportGuns();

    private static final DropWheelState wheel = new DropWheelState();
    private static boolean open;
    private static boolean suppressUntilRelease;
    private static long openedAtMs;

    private record CarriedSupport(String gunId, String displayName, ResourceLocation hudTexture) {}

    private DropWheelClient() {}

    private static Set<String> buildKnownSupportGuns() {
        Set<String> ids = new HashSet<>(EquipmentPodPayload.SUPPORT_TO_GUN.values());
        ids.add("tacz:ai_awp");
        ids.add("tacz:fn_evolys");
        ids.add("tacz:m107");
        ids.add("tacz:m249");
        ids.add("tacz:m320");
        ids.add("tacz:m95");
        ids.add("tacz:minigun");
        ids.add("tacz:rpg7");
        ids.add("tacz:rpk");
        return Set.copyOf(ids);
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(DROP_WHEEL_KEY);
    }

    public static boolean isOpen() {
        return open;
    }

    public static void close() {
        open = false;
        wheel.reset();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        close();
        suppressUntilRelease = false;
    }

    private static boolean canStayOpen(Minecraft mc) {
        var p = mc.player;
        return p != null && mc.level != null && mc.getConnection() != null
                && p.isAlive() && !p.isSpectator() && !p.isPassenger()
                && mc.getCameraEntity() == p
                && mc.screen == null && mc.getOverlay() == null
                && mc.isWindowActive() && !mc.options.hideGui
                && !TacticalClient.reading()
                && !EvacPanelClient.ownsPanel(p)
                && !StratagemClient.STRATAGEM_KEY.isDown()
                && !StratagemClientState.inputting();
    }

    /** Keyboard hook invoked from EvacPanelKeyboardMixin. */
    public static boolean key(int key, int scan, int action) {
        var mc = Minecraft.getInstance();
        if (DROP_WHEEL_KEY.matches(key, scan)) {
            if (action == GLFW.GLFW_RELEASE) {
                suppressUntilRelease = false;
                if (open) {
                    commitAndClose(mc);
                    return true;
                }
                return false;
            }
            if (suppressUntilRelease) return true;
            if (action == GLFW.GLFW_PRESS && !open && canStayOpen(mc)) {
                open = true;
                openedAtMs = Util.getMillis();
                wheel.reset();
                return true;
            }
            return open;
        }
        if (open && key == GLFW.GLFW_KEY_ESCAPE && action == GLFW.GLFW_PRESS) {
            close();
            suppressUntilRelease = true;
            return true;
        }
        return false;
    }

    /** Mouse movement hook invoked from WristMouseMixin: moves radial cursor instead of turning camera. */
    public static boolean point(double dx, double dy) {
        if (!open) return false;
        var mc = Minecraft.getInstance();
        if (!canStayOpen(mc)) {
            close();
            return false;
        }
        double units = Math.max(1.0D, mc.getWindow().getScreenHeight() * 0.19D);
        wheel.move(dx / units, dy / units);
        return true;
    }

    /**
     * Mouse click hook invoked from WristMouseMixin:
     * - Releasing Left Mouse Button (from either click or hold-and-release) drops the hovered gear
     * - Right Mouse Button cancels safely
     */
    public static boolean click(long window, int button, int action) {
        if (!open) return false;
        var mc = Minecraft.getInstance();
        if (window != mc.getWindow().getWindow() || !canStayOpen(mc)) {
            close();
            return false;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (action == GLFW.GLFW_RELEASE) {
                Slot selected = wheel.selection();
                if (selected != Slot.NONE) {
                    commitAndClose(mc);
                    suppressUntilRelease = true;
                }
            }
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            if (action == GLFW.GLFW_PRESS) {
                close();
                suppressUntilRelease = true;
            }
            return true;
        }
        return true;
    }

    private static void commitAndClose(Minecraft mc) {
        Slot selected = wheel.selection();
        close();
        var p = mc.player;
        if (p == null || mc.getConnection() == null || !p.isAlive() || p.isSpectator()) return;
        if (selected == Slot.BACKPACK && SupplyPackClient.boxes(p) >= 0) {
            PacketDistributor.sendToServer(new DropGearPayload(DropGearPayload.SLOT_BACKPACK));
        } else if (selected == Slot.SUPPORT_WEAPON && findCarriedSupportWeapon(p) != null) {
            PacketDistributor.sendToServer(new DropGearPayload(DropGearPayload.SLOT_SUPPORT_WEAPON));
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (open && !canStayOpen(mc)) {
            close();
        }
    }

    @SubscribeEvent
    public static void hideCrosshair(RenderGuiLayerEvent.Pre event) {
        if (open && event.getName().equals(VanillaGuiLayers.CROSSHAIR)) {
            event.setCanceled(true);
        }
    }

    private static CarriedSupport findCarriedSupportWeapon(Player player) {
        if (player == null) return null;
        Inventory inv = player.getInventory();
        CarriedSupport slotThree = inspectSupportStack(inv.getItem(EquipmentPodPayload.SUPPORT_SLOT));
        if (slotThree != null) return slotThree;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (i == EquipmentPodPayload.SUPPORT_SLOT) continue;
            CarriedSupport found = inspectSupportStack(inv.getItem(i));
            if (found != null) return found;
        }
        return null;
    }

    private static CarriedSupport inspectSupportStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun iGun)) return null;
        ResourceLocation id = iGun.getGunId(stack);
        if (id == null) return null;
        String raw = id.toString();
        boolean isSupport = KNOWN_SUPPORT_GUNS.contains(raw)
                || HD2WeaponRegistry.get(id).map(d -> d.weaponSlot() == WeaponSlot.SUPPORT).orElse(false);
        if (!isSupport) return null;
        String name = SupplyRenderer.localizedGunName(raw, stack.getHoverName().getString());
        ResourceLocation tex = WeaponSilhouette.gunTexture(raw);
        return new CarriedSupport(raw, name, tex);
    }

    // ------------------------------------------------------------------ rendering

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        if (!open) return;
        var mc = Minecraft.getInstance();
        if (!canStayOpen(mc)) {
            close();
            return;
        }
        Player player = mc.player;
        GuiGraphics g = event.getGuiGraphics();
        Font font = mc.font;
        int guiW = g.guiWidth();
        int guiH = g.guiHeight();
        float cx = guiW * 0.5F;
        float cy = guiH * 0.5F;

        float t = Math.clamp((Util.getMillis() - openedAtMs) / (float) OPEN_ANIM_MS, 0.0F, 1.0F);
        float ease = 1.0F - (1.0F - t) * (1.0F - t);
        float alpha = ease;

        float baseOuterR = Math.clamp(guiH * 0.285F, 64.0F, 108.0F);
        float outerR = baseOuterR * (0.90F + 0.10F * ease);
        float innerR = outerR * 0.48F;
        float midR = (innerR + outerR) * 0.50F;

        int packBoxes = SupplyPackClient.boxes(player);
        boolean hasPack = packBoxes >= 0;
        CarriedSupport support = findCarriedSupportWeapon(player);
        boolean hasSupport = support != null;
        Slot selected = wheel.selection();

        // Colors matching Reference Screenshot 1:
        // Selected sector = cool translucent light-gray; unselected = dark charcoal translucent;
        // bright pure-white inner arc along the hovered half.
        int leftFill = selected == Slot.BACKPACK
                ? (hasPack ? withAlpha(0xC2C8C6, 0.76F * alpha) : withAlpha(0x707678, 0.58F * alpha))
                : withAlpha(0x16181A, 0.68F * alpha);
        int rightFill = selected == Slot.SUPPORT_WEAPON
                ? (hasSupport ? withAlpha(0xC2C8C6, 0.76F * alpha) : withAlpha(0x707678, 0.58F * alpha))
                : withAlpha(0x16181A, 0.68F * alpha);
        int centerFill = withAlpha(0x0E1012, 0.56F * alpha);
        int seamColor = withAlpha(0xFFFFFF, 0.18F * alpha);
        int outerRimColor = withAlpha(0xFFFFFF, 0.14F * alpha);
        int innerRimColor = withAlpha(0xFFFFFF, 0.22F * alpha);
        int activeArcColor = withAlpha(0xFFFFFF, 0.96F * alpha);

        g.flush();
        Matrix4f pose = g.pose().last().pose();
        drawWheelGeometry(pose, cx, cy, innerR, outerR,
                leftFill, rightFill, centerFill, seamColor, outerRimColor, innerRimColor,
                selected, activeArcColor);

        // Left sector icon: Backpack + drop arrow
        int leftIconX = Math.round(cx - midR);
        int leftIconY = Math.round(cy);
        float packAlpha = (hasPack ? 0.96F : 0.34F) * alpha;
        drawBackpackIcon(g, leftIconX, leftIconY, packAlpha);
        if (hasPack) {
            String stock = packBoxes + "/" + SupplyPack.CAPACITY;
            g.pose().pushPose();
            g.pose().translate(leftIconX, leftIconY + 15.0F, 0.0F);
            g.pose().scale(0.76F, 0.76F, 1.0F);
            g.drawCenteredString(font, stock, 0, 0,
                    withAlpha(selected == Slot.BACKPACK ? 0x1A1E20 : 0xFFE066, alpha));
            g.pose().popPose();
        }

        // Right sector icon: Support Weapon silhouette + drop arrow
        int rightIconX = Math.round(cx + midR);
        int rightIconY = Math.round(cy);
        float supportAlpha = (hasSupport ? 0.96F : 0.34F) * alpha;
        drawSupportWeaponIcon(g, rightIconX, rightIconY, support, supportAlpha);

        // 4-corner white diamond reticle cursor tracking virtual mouse position (just like Screenshot 1)
        float cursorTravel = innerR + (outerR - innerR) * 0.55F;
        int curX = Math.round(cx + (float) wheel.cursorX() * cursorTravel);
        int curY = Math.round(cy + (float) wheel.cursorY() * cursorTravel);
        drawCursorReticle(g, curX, curY, withAlpha(0xFFFFFF, 0.88F * alpha));

        // Center text block: muted header "物品栏选项" + dynamic bold white action label
        int maxTextW = Math.max(44, Math.round(innerR * 1.66F));
        String header = "物品栏选项";
        float headerScale = 0.74F;
        g.pose().pushPose();
        g.pose().translate(cx, cy - 18.0F, 0.0F);
        g.pose().scale(headerScale, headerScale, 1.0F);
        g.drawCenteredString(font, header, 0, 0, withAlpha(0xC2C8CC, alpha));
        g.pose().popPose();

        String actionLabel;
        int actionColor;
        if (selected == Slot.BACKPACK) {
            if (hasPack) {
                actionLabel = "投放补给背包";
                actionColor = withAlpha(0xFFFFFF, alpha);
            } else {
                actionLabel = "无背包";
                actionColor = withAlpha(0x9CA4AA, alpha);
            }
        } else if (selected == Slot.SUPPORT_WEAPON) {
            if (hasSupport) {
                actionLabel = "丢弃" + support.displayName();
                actionColor = withAlpha(0xFFFFFF, alpha);
            } else {
                actionLabel = "无支援武器";
                actionColor = withAlpha(0x9CA4AA, alpha);
            }
        } else {
            actionLabel = "左右移动选择";
            actionColor = withAlpha(0xC8D0D6, 0.86F * alpha);
        }

        List<FormattedCharSequence> lines = font.split(net.minecraft.network.chat.Component.literal(actionLabel), maxTextW);
        int lineStep = font.lineHeight + 1;
        int startY = Math.round(cy - 6.0F);
        int maxLines = Math.min(2, lines.size());
        for (int i = 0; i < maxLines; i++) {
            g.drawCenteredString(font, lines.get(i), Math.round(cx), startY + i * lineStep, actionColor);
        }

        // Subtle footer hint below the ring
        String hint = selected == Slot.NONE
                ? "移动鼠标选择 · 松开丢弃 · 右键取消"
                : ((selected == Slot.BACKPACK && hasPack) || (selected == Slot.SUPPORT_WEAPON && hasSupport))
                ? "松开 [X] 或左键丢弃"
                : "当前槽位无装备";
        g.pose().pushPose();
        g.pose().translate(cx, cy + outerR + 8.0F, 0.0F);
        g.pose().scale(0.80F, 0.80F, 1.0F);
        g.drawCenteredString(font, hint, 0, 0, withAlpha(0xDCE4EA, 0.88F * alpha));
        g.pose().popPose();
    }

    private static void drawWheelGeometry(Matrix4f pose, float cx, float cy, float innerR, float outerR,
                                          int leftFill, int rightFill, int centerFill,
                                          int seamColor, int outerRimColor, int innerRimColor,
                                          Slot selected, int activeArcColor) {
        BufferBuilder buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        // Inner translucent dark disc
        addRingArc(buf, pose, cx, cy, 0.0F, innerR, 0.0D, Math.TAU, RING_SEGMENTS * 2, centerFill);
        // Left semicircle (90 deg -> 270 deg = Backpack)
        addRingArc(buf, pose, cx, cy, innerR, outerR, Math.PI * 0.5D, Math.PI * 1.5D, RING_SEGMENTS, leftFill);
        // Right semicircle (-90 deg -> 90 deg = Support Weapon)
        addRingArc(buf, pose, cx, cy, innerR, outerR, -Math.PI * 0.5D, Math.PI * 0.5D, RING_SEGMENTS, rightFill);
        // Subtle outer & inner border rings
        addRingArc(buf, pose, cx, cy, outerR - 1.0F, outerR, 0.0D, Math.TAU, RING_SEGMENTS * 2, outerRimColor);
        addRingArc(buf, pose, cx, cy, innerR - 0.8F, innerR + 0.4F, 0.0D, Math.TAU, RING_SEGMENTS * 2, innerRimColor);
        // Crisp vertical divider seams at 12 o'clock and 6 o'clock
        addQuad(buf, pose, cx - 0.6F, cy - outerR, cx + 0.6F, cy - innerR, seamColor);
        addQuad(buf, pose, cx - 0.6F, cy + innerR, cx + 0.6F, cy + outerR, seamColor);
        // Iconic bright white inner-arc highlight on the selected sector
        if (selected == Slot.BACKPACK) {
            addRingArc(buf, pose, cx, cy, innerR - 1.0F, innerR + 2.0F, Math.PI * 0.5D, Math.PI * 1.5D,
                    RING_SEGMENTS, activeArcColor);
        } else if (selected == Slot.SUPPORT_WEAPON) {
            addRingArc(buf, pose, cx, cy, innerR - 1.0F, innerR + 2.0F, -Math.PI * 0.5D, Math.PI * 0.5D,
                    RING_SEGMENTS, activeArcColor);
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
            RenderSystem.disableBlend();
        }
    }

    private static void addRingArc(BufferBuilder buf, Matrix4f pose, float cx, float cy,
                                   float rIn, float rOut, double startRad, double endRad, int segments, int argb) {
        double step = (endRad - startRad) / segments;
        for (int i = 0; i < segments; i++) {
            double a0 = startRad + i * step;
            double a1 = a0 + step;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            buf.addVertex(pose, cx + c0 * rIn, cy + s0 * rIn, 0.0F).setColor(argb);
            buf.addVertex(pose, cx + c0 * rOut, cy + s0 * rOut, 0.0F).setColor(argb);
            buf.addVertex(pose, cx + c1 * rOut, cy + s1 * rOut, 0.0F).setColor(argb);
            buf.addVertex(pose, cx + c1 * rIn, cy + s1 * rIn, 0.0F).setColor(argb);
        }
    }

    private static void addQuad(BufferBuilder buf, Matrix4f pose, float x0, float y0, float x1, float y1, int argb) {
        buf.addVertex(pose, x0, y0, 0.0F).setColor(argb);
        buf.addVertex(pose, x0, y1, 0.0F).setColor(argb);
        buf.addVertex(pose, x1, y1, 0.0F).setColor(argb);
        buf.addVertex(pose, x1, y0, 0.0F).setColor(argb);
    }

    /** Crisp procedural HD2-style backpack silhouette + bottom-right drop arrow (matches Screenshot 1). */
    private static void drawBackpackIcon(GuiGraphics g, int cx, int cy, float alpha) {
        int col = withAlpha(0xFFFFFF, alpha);
        int dark = withAlpha(0x14181C, Math.min(1.0F, alpha * 0.90F));
        // Top handle / flap cap
        g.fill(cx - 5, cy - 12, cx + 5, cy - 10, col);
        g.fill(cx - 7, cy - 10, cx + 7, cy - 8, col);
        // Main pack body
        g.fill(cx - 8, cy - 8, cx + 8, cy + 9, col);
        // Side shoulder-strap notches & horizontal flap groove
        g.fill(cx - 7, cy - 3, cx + 7, cy - 2, dark);
        g.fill(cx - 5, cy + 1, cx - 2, cy + 3, dark);
        g.fill(cx + 2, cy + 1, cx + 5, cy + 3, dark);
        // Bottom-right downward drop arrow badge (cutout rim + crisp white arrow)
        drawDropArrowBadge(g, cx + 7, cy + 7, col, dark);
    }

    /** Crisp HD2-style support weapon silhouette (uses actual weapon HUD silhouette if carried) + drop arrow. */
    private static void drawSupportWeaponIcon(GuiGraphics g, int cx, int cy, CarriedSupport carried, float alpha) {
        int col = withAlpha(0xFFFFFF, alpha);
        int dark = withAlpha(0x14181C, Math.min(1.0F, alpha * 0.90F));
        if (carried != null && carried.hudTexture() != null) {
            g.pose().pushPose();
            g.pose().translate(cx, cy - 3.0F, 0.0F);
            g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-28.0F));
            WeaponSilhouette.drawIcon(g, carried.hudTexture(), -16, -6, 32, 11, true);
            g.pose().popPose();
            drawDropArrowBadge(g, cx + 6, cy + 8, col, dark);
            return;
        }
        // Procedural angled launcher / support rifle silhouette (matching Screenshot 1)
        g.pose().pushPose();
        g.pose().translate(cx, cy - 2.0F, 0.0F);
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-42.0F));
        // Long main barrel / receiver
        g.fill(-13, -2, 13, 2, col);
        // Muzzle flare & rear stock
        g.fill(10, -3, 14, 3, col);
        g.fill(-14, -3, -9, 3, col);
        // Top optic & grip underneath
        g.fill(-4, -5, 4, -2, col);
        g.fill(-2, 2, 2, 6, col);
        g.pose().popPose();
        drawDropArrowBadge(g, cx + 6, cy + 8, col, dark);
    }

    private static void drawDropArrowBadge(GuiGraphics g, int ax, int ay, int col, int rim) {
        // Dark cutout backing so arrow stands out clearly against the white pack/weapon silhouette
        g.fill(ax - 3, ay - 5, ax + 4, ay + 1, rim);
        g.fill(ax - 6, ay - 1, ax + 7, ay + 2, rim);
        g.fill(ax - 4, ay + 2, ax + 5, ay + 4, rim);
        g.fill(ax - 2, ay + 4, ax + 3, ay + 6, rim);
        // Crisp white downward arrow
        g.fill(ax - 1, ay - 4, ax + 2, ay + 1, col);
        g.fill(ax - 4, ay, ax + 5, ay + 1, col);
        g.fill(ax - 3, ay + 1, ax + 4, ay + 2, col);
        g.fill(ax - 2, ay + 2, ax + 3, ay + 3, col);
        g.fill(ax - 1, ay + 3, ax + 2, ay + 4, col);
        g.fill(ax, ay + 4, ax + 1, ay + 5, col);
    }

    /** 4-corner diamond bracket cursor matching Screenshot 1. */
    private static void drawCursorReticle(GuiGraphics g, int x, int y, int col) {
        int r = 5;
        // Top-left diagonal tick
        g.fill(x - r, y - 1, x - r + 2, y, col);
        g.fill(x - r + 1, y - 2, x - r + 3, y - 1, col);
        // Top-right diagonal tick
        g.fill(x + r - 2, y - 1, x + r, y, col);
        g.fill(x + r - 3, y - 2, x + r - 1, y - 1, col);
        // Bottom-left diagonal tick
        g.fill(x - r, y + 1, x - r + 2, y + 2, col);
        g.fill(x - r + 1, y + 2, x - r + 3, y + 3, col);
        // Bottom-right diagonal tick
        g.fill(x + r - 2, y + 1, x + r, y + 2, col);
        g.fill(x + r - 3, y + 2, x + r - 1, y + 3, col);
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = Math.clamp(Math.round(255.0F * alpha), 0, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }
}
