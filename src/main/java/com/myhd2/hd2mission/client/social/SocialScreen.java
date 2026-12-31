package com.myhd2.hd2mission.client.social;

import com.myhd2.hd2mission.launch.SquadColors;
import com.myhd2.hd2mission.network.SocialPayload;
import com.myhd2.hd2mission.network.SocialPayload.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;

/**
 * [O] Social hub: Online Players, Friends List, Friend Requests, and Current Squad panel.
 * Clicking a player card selects it and exposes contextual action buttons (add friend / invite / remove).
 */
public final class SocialScreen extends Screen {
    private static final int GOLD = 0xffffd64e;
    private static final int CYAN = 0xff5eeeff;
    private static final int GREEN = 0xff7ce89e;
    private static final int RED = 0xffff6c62;
    private static final int WHITE = 0xfff2f7fb;
    private static final int MUTED = 0xff9db4c4;
    private static final int DARK = 0xff0d151d;

    private static final int TAB_ONLINE = 0;
    private static final int TAB_FRIENDS = 1;
    private static final int TAB_REQUESTS = 2;

    private static final int ROW_H = 28;

    private int tab = TAB_ONLINE;
    private int scroll;
    private UUID selectedId;

    // Computed layout coordinates
    private int px, py, pw, ph;
    private int listX, listY, listW, listH;
    private int sideX, sideY, sideW, sideH;

    public SocialScreen() {
        super(Component.literal("社交"));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    protected void init() {
        pw = Math.min(width - 28, 460);
        ph = Math.min(height - 28, 274);
        px = (width - pw) / 2;
        py = (height - ph) / 2;

        sideW = Math.min(148, pw / 3);
        listW = pw - sideW - 18;
        listX = px + 8;
        listY = py + 46;
        listH = ph - 72;

        sideX = listX + listW + 6;
        sideY = py + 46;
        sideH = ph - 72;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0x7a04090e);
        // Main frame
        g.fill(px, py, px + pw, py + ph, 0xef0a131c);
        g.fill(px, py, px + pw, py + 2, GOLD);
        g.renderOutline(px, py, pw, ph, 0xaa648599);

        // Title bar
        g.drawString(font, "社交终端  /  小队与好友", px + 10, py + 8, GOLD, false);
        drawButton(g, px + pw - 96, py + 5, 42, 14, "刷新", mx, my, CYAN);
        drawButton(g, px + pw - 48, py + 5, 40, 14, "关闭", mx, my, MUTED);

        // Tabs
        Snapshot snap = SocialClient.snapshot();
        int reqCount = snap == null ? SocialClient.pendingRequests() : snap.requests().size();
        int onlineCount = snap == null ? 0 : snap.online().size();
        int friendCount = snap == null ? 0 : snap.friends().size();
        String[] labels = {
                "在线玩家 (" + onlineCount + ")",
                "好友列表 (" + friendCount + ")",
                "好友申请" + (reqCount > 0 ? " (" + reqCount + ")" : "")
        };
        int tabW = (listW - 8) / 3;
        for (int i = 0; i < 3; i++) {
            int tx = listX + i * (tabW + 4);
            int ty = py + 24;
            boolean active = tab == i;
            boolean hot = inRect(mx, my, tx, ty, tabW, 17);
            g.fill(tx, ty, tx + tabW, ty + 17, active ? 0xff1e3342 : hot ? 0xff162633 : 0xff0f1a24);
            g.renderOutline(tx, ty, tabW, 17, active ? GOLD : 0x66648599);
            if (active) g.fill(tx, ty + 15, tx + tabW, ty + 17, GOLD);
            int col = active ? GOLD : (i == TAB_REQUESTS && reqCount > 0 ? GOLD : WHITE);
            g.drawCenteredString(font, labels[i], tx + tabW / 2, ty + 5, col);
        }

        // Left list area
        g.fill(listX, listY, listX + listW, listY + listH, 0xcc070e15);
        g.renderOutline(listX, listY, listW, listH, 0x555c788a);

        if (snap == null) {
            g.drawCenteredString(font, "正在同步在线玩家与好友列表…", listX + listW / 2, listY + listH / 2 - 4, MUTED);
        } else {
            switch (tab) {
                case TAB_ONLINE -> renderOnline(g, snap.online(), mx, my);
                case TAB_FRIENDS -> renderFriends(g, snap.friends(), mx, my);
                case TAB_REQUESTS -> renderRequests(g, snap.requests(), mx, my);
            }
        }

        // Right sidebar: Current Squad
        renderSquadSidebar(g, snap, mx, my);

        // Footer / notice bar
        int fy = py + ph - 20;
        g.fill(px + 1, fy, px + pw - 1, py + ph - 1, 0xff070d14);
        String notice = SocialClient.notice();
        String footer = notice.isEmpty()
                ? "点击玩家卡展开操作  ·  [O] / [Esc] 关闭  ·  收到邀请时按 [Y] 同意 / [N] 拒绝"
                : notice;
        g.drawString(font, font.plainSubstrByWidth(footer, pw - 18), px + 9, fy + 6,
                notice.isEmpty() ? MUTED : GOLD, false);
    }

    private void renderOnline(GuiGraphics g, List<OnlineEntry> list, int mx, int my) {
        if (list.isEmpty()) {
            g.drawCenteredString(font, "当前没有其他在线玩家", listX + listW / 2, listY + listH / 2 - 4, MUTED);
            return;
        }
        int visible = Math.max(1, (listH - 6) / ROW_H);
        scroll = Math.clamp(scroll, 0, Math.max(0, list.size() - visible));
        for (int i = 0; i < visible && i + scroll < list.size(); i++) {
            var e = list.get(i + scroll);
            int ry = listY + 4 + i * ROW_H;
            boolean sel = e.id().equals(selectedId);
            boolean hot = inRect(mx, my, listX + 4, ry, listW - 8, ROW_H - 3);
            g.fill(listX + 4, ry, listX + listW - 4, ry + ROW_H - 3, sel ? 0xff1e3444 : hot ? 0xff142430 : 0xff0e1a24);
            g.renderOutline(listX + 4, ry, listW - 8, ROW_H - 3, sel ? GOLD : 0x55567485);

            g.drawString(font, font.plainSubstrByWidth(e.name(), listW - 110), listX + 10, ry + 4, WHITE, false);
            String locText = locLabel(e.loc()) + (e.squadSize() > 1 ? " · 小队 " + e.squadSize() + "/4" : "");
            g.drawString(font, locText, listX + 10, ry + 15, MUTED, false);

            int bx = listX + listW - 64;
            int by = ry + 5;
            if (e.relationFlag() == 1) {
                g.drawCenteredString(font, "已是好友", bx + 28, by + 4, GREEN);
            } else if (e.relationFlag() == 2) {
                g.drawCenteredString(font, "已申请", bx + 28, by + 4, GOLD);
            } else if (e.relationFlag() == 3) {
                if (sel) drawButton(g, bx, by, 56, 15, "同意好友", mx, my, GREEN);
                else g.drawCenteredString(font, "待你通过", bx + 28, by + 4, GOLD);
            } else {
                if (sel) drawButton(g, bx, by, 56, 15, "申请好友", mx, my, GOLD);
                else g.drawCenteredString(font, "点击选择", bx + 28, by + 4, MUTED);
            }
        }
    }

    private void renderFriends(GuiGraphics g, List<FriendEntry> list, int mx, int my) {
        if (list.isEmpty()) {
            g.drawCenteredString(font, "好友列表为空，可在「在线玩家」中申请好友", listX + listW / 2, listY + listH / 2 - 4, MUTED);
            return;
        }
        int visible = Math.max(1, (listH - 6) / ROW_H);
        scroll = Math.clamp(scroll, 0, Math.max(0, list.size() - visible));
        boolean inMission = SocialClient.isInMissionWorld();
        String inviteText = inMission ? "邀请增援" : "邀请登舰";
        for (int i = 0; i < visible && i + scroll < list.size(); i++) {
            var f = list.get(i + scroll);
            int ry = listY + 4 + i * ROW_H;
            boolean sel = f.id().equals(selectedId);
            boolean hot = inRect(mx, my, listX + 4, ry, listW - 8, ROW_H - 3);
            g.fill(listX + 4, ry, listX + listW - 4, ry + ROW_H - 3, sel ? 0xff1e3444 : hot ? 0xff142430 : 0xff0e1a24);
            g.renderOutline(listX + 4, ry, listW - 8, ROW_H - 3, sel ? GOLD : 0x55567485);

            // Online dot
            g.fill(listX + 9, ry + 7, listX + 13, ry + 11, f.online() ? GREEN : 0xff5a6b75);
            g.drawString(font, font.plainSubstrByWidth(f.name(), listW - 132), listX + 18, ry + 4,
                    f.online() ? WHITE : MUTED, false);
            String sub = f.sameSquad() ? "已在当前小队" : f.online() ? locLabel(f.loc()) : "离线";
            g.drawString(font, sub, listX + 18, ry + 15, f.sameSquad() ? CYAN : MUTED, false);

            if (sel) {
                int delX = listX + listW - 38;
                drawButton(g, delX, ry + 5, 30, 15, "删除", mx, my, RED);
                if (f.online() && !f.sameSquad()) {
                    drawButton(g, delX - 58, ry + 5, 54, 15, inviteText, mx, my, GOLD);
                }
            } else if (f.online() && !f.sameSquad()) {
                g.drawCenteredString(font, "点击邀请", listX + listW - 34, ry + 9, MUTED);
            }
        }
    }

    private void renderRequests(GuiGraphics g, List<RequestEntry> list, int mx, int my) {
        if (list.isEmpty()) {
            g.drawCenteredString(font, "暂无待处理的好友申请", listX + listW / 2, listY + listH / 2 - 4, MUTED);
            return;
        }
        int visible = Math.max(1, (listH - 6) / ROW_H);
        scroll = Math.clamp(scroll, 0, Math.max(0, list.size() - visible));
        for (int i = 0; i < visible && i + scroll < list.size(); i++) {
            var r = list.get(i + scroll);
            int ry = listY + 4 + i * ROW_H;
            g.fill(listX + 4, ry, listX + listW - 4, ry + ROW_H - 3, 0xff10202b);
            g.renderOutline(listX + 4, ry, listW - 8, ROW_H - 3, 0x77ffd64e);

            g.drawString(font, font.plainSubstrByWidth(r.name(), listW - 104), listX + 10, ry + 4, WHITE, false);
            g.drawString(font, "请求添加你为好友", listX + 10, ry + 15, MUTED, false);

            int rejX = listX + listW - 42;
            drawButton(g, rejX - 40, ry + 5, 36, 15, "同意", mx, my, GREEN);
            drawButton(g, rejX, ry + 5, 36, 15, "拒绝", mx, my, RED);
        }
    }

    private void renderSquadSidebar(GuiGraphics g, Snapshot snap, int mx, int my) {
        g.fill(sideX, py + 24, sideX + sideW, sideY + sideH, 0xcc08111a);
        g.renderOutline(sideX, py + 24, sideW, (sideY + sideH) - (py + 24), 0x66648599);

        List<SquadMember> squad = snap == null ? List.of() : snap.squad();
        g.drawString(font, "当前小队  " + Math.max(1, squad.size()) + "/4", sideX + 7, py + 29, GOLD, false);
        g.fill(sideX + 5, py + 41, sideX + sideW - 5, py + 42, 0x55648599);

        UUID me = minecraft != null && minecraft.player != null ? minecraft.player.getUUID() : SocialPayload.NONE;
        boolean iAmHost = snap != null && me.equals(snap.hostId());

        for (int i = 0; i < squad.size() && i < 4; i++) {
            SquadMember m = squad.get(i);
            int sy = sideY + 4 + i * 32;
            int color = SquadColors.forSlot(i + 1);
            g.fill(sideX + 5, sy, sideX + sideW - 5, sy + 28, 0xff101c26);
            g.fill(sideX + 5, sy, sideX + 8, sy + 28, color);
            g.renderOutline(sideX + 5, sy, sideW - 10, 28, 0x55607c8f);

            String tag = "P" + (i + 1);
            g.drawString(font, tag, sideX + 12, sy + 4, color, false);
            g.drawString(font, font.plainSubstrByWidth(m.name(), sideW - 44), sideX + 29, sy + 4, WHITE, false);
            String role = m.host() ? "★ 主持人" : locLabel(m.loc());
            g.drawString(font, role, sideX + 12, sy + 16, m.host() ? GOLD : MUTED, false);

            if (iAmHost && !m.id().equals(me)) {
                drawButton(g, sideX + sideW - 36, sy + 11, 28, 13, "踢出", mx, my, RED);
            }
        }

        if (squad.size() > 1) {
            drawButton(g, sideX + 8, sideY + sideH - 22, sideW - 16, 16, "离开小队", mx, my, RED);
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button != 0) return true;
        int mx = (int) x, my = (int) y;

        // Top buttons
        if (inRect(mx, my, px + pw - 96, py + 5, 42, 14)) {
            SocialClient.sendAction(SocialPayload.OP_OPEN, SocialPayload.NONE);
            return true;
        }
        if (inRect(mx, my, px + pw - 48, py + 5, 40, 14)) {
            onClose();
            return true;
        }

        // Tabs
        int tabW = (listW - 8) / 3;
        for (int i = 0; i < 3; i++) {
            int tx = listX + i * (tabW + 4);
            if (inRect(mx, my, tx, py + 24, tabW, 17)) {
                tab = i;
                scroll = 0;
                selectedId = null;
                return true;
            }
        }

        Snapshot snap = SocialClient.snapshot();
        if (snap == null) return true;

        // Squad sidebar actions
        UUID me = minecraft != null && minecraft.player != null ? minecraft.player.getUUID() : SocialPayload.NONE;
        boolean iAmHost = me.equals(snap.hostId());
        var squad = snap.squad();
        if (iAmHost) {
            for (int i = 0; i < squad.size() && i < 4; i++) {
                SquadMember m = squad.get(i);
                int sy = sideY + 4 + i * 32;
                if (!m.id().equals(me) && inRect(mx, my, sideX + sideW - 36, sy + 11, 28, 13)) {
                    SocialClient.sendAction(SocialPayload.OP_SQUAD_KICK, m.id());
                    return true;
                }
            }
        }
        if (squad.size() > 1 && inRect(mx, my, sideX + 8, sideY + sideH - 22, sideW - 16, 16)) {
            SocialClient.sendAction(SocialPayload.OP_SQUAD_LEAVE, SocialPayload.NONE);
            return true;
        }

        // Left list clicks
        int visible = Math.max(1, (listH - 6) / ROW_H);
        if (tab == TAB_ONLINE) {
            var list = snap.online();
            for (int i = 0; i < visible && i + scroll < list.size(); i++) {
                var e = list.get(i + scroll);
                int ry = listY + 4 + i * ROW_H;
                if (!inRect(mx, my, listX + 4, ry, listW - 8, ROW_H - 3)) continue;
                boolean sel = e.id().equals(selectedId);
                int bx = listX + listW - 64;
                if (sel && inRect(mx, my, bx, ry + 5, 56, 15)) {
                    if (e.relationFlag() == 0) SocialClient.sendAction(SocialPayload.OP_FRIEND_ADD, e.id());
                    else if (e.relationFlag() == 3) SocialClient.sendAction(SocialPayload.OP_FRIEND_ACCEPT, e.id());
                    return true;
                }
                selectedId = sel ? null : e.id();
                return true;
            }
        } else if (tab == TAB_FRIENDS) {
            var list = snap.friends();
            for (int i = 0; i < visible && i + scroll < list.size(); i++) {
                var f = list.get(i + scroll);
                int ry = listY + 4 + i * ROW_H;
                if (!inRect(mx, my, listX + 4, ry, listW - 8, ROW_H - 3)) continue;
                boolean sel = f.id().equals(selectedId);
                int delX = listX + listW - 38;
                if (sel && inRect(mx, my, delX, ry + 5, 30, 15)) {
                    SocialClient.sendAction(SocialPayload.OP_FRIEND_REMOVE, f.id());
                    selectedId = null;
                    return true;
                }
                if (sel && f.online() && !f.sameSquad() && inRect(mx, my, delX - 58, ry + 5, 54, 15)) {
                    SocialClient.sendAction(SocialPayload.OP_INVITE, f.id());
                    return true;
                }
                selectedId = sel ? null : f.id();
                return true;
            }
        } else if (tab == TAB_REQUESTS) {
            var list = snap.requests();
            for (int i = 0; i < visible && i + scroll < list.size(); i++) {
                var r = list.get(i + scroll);
                int ry = listY + 4 + i * ROW_H;
                int rejX = listX + listW - 42;
                if (inRect(mx, my, rejX - 40, ry + 5, 36, 15)) {
                    SocialClient.sendAction(SocialPayload.OP_FRIEND_ACCEPT, r.id());
                    return true;
                }
                if (inRect(mx, my, rejX, ry + 5, 36, 15)) {
                    SocialClient.sendAction(SocialPayload.OP_FRIEND_REJECT, r.id());
                    return true;
                }
            }
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy != 0) scroll = Math.max(0, scroll + (dy < 0 ? 1 : -1));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_O) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private void drawButton(GuiGraphics g, int x, int y, int w, int h, String label, int mx, int my, int accent) {
        boolean hot = inRect(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, hot ? accent : 0xff162430);
        g.renderOutline(x, y, w, h, accent);
        g.drawCenteredString(font, label, x + w / 2, y + (h - 8) / 2, hot ? DARK : WHITE);
    }

    private static boolean inRect(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String locLabel(String code) {
        return switch (code) {
            case "D" -> "驱逐舰";
            case "M" -> "任务中";
            default -> "离线";
        };
    }
}
