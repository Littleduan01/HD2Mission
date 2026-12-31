package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.network.StarMapStatePayload;
import com.myhd2.hd2mission.starmap.DeckGeometry;
import com.myhd2.hd2mission.starmap.SectorView;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.StarCatalog.Mission;
import com.myhd2.hd2mission.starmap.StarCatalog.Planet;
import com.myhd2.hd2mission.starmap.StarMath;
import com.myhd2.hd2mission.starmap.StarMath.Disc;
import com.myhd2.hd2mission.starmap.StarSession;
import net.minecraft.Util;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.myhd2.hd2mission.starmap.StarSession.NONE;

/** One non-pausing screen owns every stage. Transitions can reverse without replacing the screen. */
final class StarMapScreen extends Screen {
    private static final long HOLD_GRACE_MS = 120L;
    private static final long TAP_MAX_MS = 260L;
    private static final long HOLD_CANCEL_MS = 1000L;

    com.myhd2.hd2mission.client.armory.SuitActor pilot;
    final UUID session, visit;
    final StarCatalog catalog;
    final double entered = StarProjection.clock();
    final CameraType initialView;
    final StarMath.Drag drag = new StarMath.Drag();
    final StarCamera.Tracking tracking = new StarCamera.Tracking();
    private final Quaternionf overview = new Quaternionf();
    private Quaternionf turnFrom, turnTo;
    private double turn;
    private SectorChoice sector;
    private UUID detailRequest = NONE;
    private long detailDeadline;
    private SectorView locate;
    private long locateAt;
    private Mission keyboardPin, pressedPin;
    private final List<SectorLabels.Tag> tags = new ArrayList<>(StarCatalog.MAX_MISSIONS);
    private boolean keyboard, report, enterHeld;
    private int lastMx = Integer.MIN_VALUE, lastMy = Integer.MIN_VALUE;
    final String prior;
    private long baseRevision;
    private long lastFrame = Util.getMillis(), deadline, noticeUntil, escHoldStartMs;
    private String message = "";
    private double expanded, travel;
    double distance = 6.89;
    private boolean exit, returning, acknowledged, syncing, escHeld, escCancelFired, cancelPending;
    private UUID request = NONE;
    private String highlight;
    Planet focus;
    Mission detail;
    double pickedAt;

    StarMapScreen(StarMapStatePayload packet) {
        super(Component.literal("舰桥星图"));
        session = packet.sessionId();
        visit = packet.visitId();
        catalog = packet.catalog();
        prior = highlight = packet.planetId();
        baseRevision = packet.revision();
        initialView = Minecraft.getInstance().options.getCameraType();
    }

    boolean exiting() { return exit; }
    boolean picking() { return !exit && !returning && focus != null && travel >= 1; }
    boolean waiting() { return !request.equals(NONE); }
    boolean hasActiveMission() {
        var st = StarMapClient.state();
        return st != null && visit.equals(st.visitId())
                && !st.planetId().isEmpty() && !st.missionId().isEmpty();
    }
    private String activeMissionName() {
        var st = StarMapClient.state();
        if (st == null || st.planetId().isEmpty() || st.missionId().isEmpty()) return "当前任务";
        for (var v : st.sectors())
            if (v.id().equals(st.selectedSectorId())) {
                String title = st.selectedTemplate().isEmpty() ? Integer.toString(st.selectedSlot()+1)
                        : MissionCards.title(st.selectedTemplate());
                return v.name() + " · " + title;
            }
        Planet p = catalog.planet(st.planetId());
        Mission m = p == null ? null : p.mission(st.missionId());
        return m != null ? m.title() : "当前任务";
    }
    double cancelHoldProgress() {
        if (cancelPending && waiting()) return 1.0;
        if (!escHeld || exit || waiting() || !hasActiveMission()) return 0.0;
        long elapsed = Util.getMillis() - escHoldStartMs;
        if (elapsed < HOLD_GRACE_MS) return 0.0;
        double span = StarMapClient.quick ? 350.0 : HOLD_CANCEL_MS;
        return Math.clamp((elapsed - HOLD_GRACE_MS) / span, 0.0, 1.0);
    }
    double shoulder() { return StarMath.ease(travel); }
    double expansion() { return StarMath.ease(expanded); }
    SectorGlobe sectorGlobe() { return sector == null ? null : sector.globe; }
    double zoom() { return sector == null ? 0 : sector.globe.zoom(); }
    int corridor() { return sector == null ? width : MissionCards.centerWidth(width, height); }
    double fov() {
        return SectorGlobe.fov(distance,width,height,corridor(),zoom());
    }
    Quaternionf rotation() {
        var q = new Quaternionf().rotationX((float)drag.pitch()).rotateY((float)drag.yaw()).mul(overview);
        return sector == null ? q : sector.globe.rotate(q);
    }

    private Vec3 gazePoint() {
        if (!picking()) return DeckGeometry.CENTER;
        if (sector != null) {
            for (var pin : StarProjection.POINTS)
                if (pin.slot() >= 0 && pin.slot() == sector.focus() && pin.mission().equals(sector.globe.entry))
                    return pin.position();
            return StarProjection.sectorCenter == null ? DeckGeometry.CENTER : StarProjection.sectorCenter;
        }
        for (var pin : StarProjection.POINTS)
            if (pin.slot() < 0 && pin.mission().equals(keyboardPin)) return pin.position();
        return DeckGeometry.CENTER;
    }

    void updateFrame(Vec3 eye) {
        long now = Util.getMillis();
        double dt = Math.clamp(now-lastFrame, 0, 100);
        lastFrame = now;
        tracking.update(eye,gazePoint(),dt);
        if (StarMapClient.quick) dt *= 5;
        if (turnTo != null) {
            turn = Math.min(1,turn+dt/540);
            overview.set(turnFrom).slerp(turnTo,(float)StarMath.ease(turn)).normalize();
            if (turn >= 1) turnTo = null;
        }
        if (sector != null) {
            if (exit) sector.globe.back();
            sector.globe.advance(exit ? dt*2.5 : dt);
            if (sector.globe.gone()) {
                sector = null;
                report = false;
            }
        }
        expanded = Math.clamp(expanded + (exit ? -dt/260 : dt/520), 0, 1);
        if (focus != null) {
            travel = Math.clamp(travel + (exit ? -dt/300 : returning ? -dt/640 : dt/950), 0, 1);
            if (returning && travel == 0) {
                returning = false;
                focus = null;
                drag.reset();
                overview.identity();
                turnTo = null;
                keyboardPin = pressedPin = null;
            }
        }
        long win = minecraft != null && minecraft.getWindow() != null ? minecraft.getWindow().getWindow() : 0L;
        if (escCancelFired && win != 0L && GLFW.glfwGetKey(win, GLFW.GLFW_KEY_ESCAPE) != GLFW.GLFW_PRESS) {
            escCancelFired = false;
        }
        if (escHeld) {
            if (win != 0L && GLFW.glfwGetKey(win, GLFW.GLFW_KEY_ESCAPE) != GLFW.GLFW_PRESS) {
                escHeld = false;
                escHoldStartMs = 0L;
            } else if (!exit && !waiting() && hasActiveMission() && cancelHoldProgress() >= 1.0) {
                escHeld = false;
                escCancelFired = true;
                cancelPending = true;
                syncing = false;
                deadline = now + 3600;
                request = StarMapClient.send(StarSession.CANCEL, session, "", "");
            } else if (!hasActiveMission() || exit) {
                escHeld = false;
                escHoldStartMs = 0L;
            }
        }
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void renderBackground(GuiGraphics g, int x, int y, float partial) {}

    @Override public void tick() {
        if (exit && travel == 0 && expanded == 0) { abort(); return; }
        if (minecraft.options.getCameraType() != initialView) { abort(); return; }
        if (!exit && !waiting()) {
            if (locate != null) approach();
            if (sector != null && !sector.prepared() && !sector.globe.leaving() && Util.getMillis() >= detailDeadline) {
                backToPlanet();
                notice("战区情报超时，请重新选择");
            }
        }
        if (!waiting() || Util.getMillis() < deadline) return;
        if (!syncing) {
            syncing = true;
            StarMapClient.send(StarSession.SYNC, session, "", "");
            deadline = Util.getMillis()+3000;
        } else {
            request = NONE;
            cancelPending = false;
            notice("未收到确认，可重试或按 Esc 退出");
        }
    }

    void reply(StarMapStatePayload packet) {
        if (!visit.equals(packet.visitId())) return;
        if (packet.kind() == StarSession.CLOSED && packet.sessionId().equals(session)) {
            if (!packet.reason().isEmpty()) StarMapClient.message(packet.reason());
            acknowledged = true;
            abort();
            return;
        }
        boolean snapshot = packet.kind() == StarSession.SNAPSHOT;
        if (!snapshot && !session.equals(packet.sessionId())) return;
        if (sector != null && !sector.globe.leaving() && session.equals(packet.sessionId())) {
            if (!detailRequest.equals(NONE) && detailRequest.equals(packet.requestId())
                    && packet.kind() == StarSession.REJECTED) {
                backToPlanet();
                notice(packet.reason());
                return;
            }
            if (snapshot || packet.kind()==StarSession.REJECTED) {
                if (!sector.refresh(summary(sector.globe.entry))) {
                    backToPlanet();
                    notice("战区已更新，请重新选择");
                } else if (sector.prepared()) detailRequest = NONE;
            }
        }
        boolean cancelConfirmed = (packet.kind() == StarSession.ACCEPTED
                && packet.planetId().isEmpty() && packet.missionId().isEmpty())
                || (cancelPending && syncing && snapshot && session.equals(packet.sessionId())
                && packet.revision() > baseRevision && packet.planetId().isEmpty() && packet.missionId().isEmpty());
        if (cancelConfirmed) {
            request = NONE;
            syncing = false;
            cancelPending = false;
            detail = null;
            if (sector != null) backToPlanet();
            locate = null;
            highlight = "";
            baseRevision = packet.revision();
            notice("已取消当前任务");
            return;
        }
        if (packet.kind() == StarSession.ACCEPTED || (snapshot && packet.sessionId().equals(NONE)
                && packet.revision() > baseRevision && focus != null && packet.planetId().equals(focus.id()))) {
            if (focus != null && packet.planetId().equals(focus.id()))
                StarProjection.keep(packet.revision(), new Quaternionf(minecraft.gameRenderer.getMainCamera().rotation()).mul(rotation()));
            request = NONE;
            cancelPending = false;
            detail = null;
            acknowledged = true;
            if (WarpCinema.active()) {
                abort();
            } else {
                exit = true;
            }
        } else if (snapshot && !packet.sessionId().equals(session)) {
            abort();
        } else if ((packet.kind() == StarSession.REJECTED && request.equals(packet.requestId()))
                || (syncing && snapshot)) {
            request = NONE;
            syncing = false;
            cancelPending = false;
            if (sector != null) sector.dismiss();
            notice(snapshot ? "尚未确认，请重试" : packet.reason());
        }
    }

    void notice(String text) { message = text; noticeUntil = Util.getMillis()+2900; }

    @Override public void render(GuiGraphics g, int x, int y, float partial) {
        boolean moved = x != lastMx || y != lastMy;
        lastMx=x; lastMy=y;
        if (moved) keyboard=false;
        if (!exit && !picking()) {
            StarAtlas.paint(this, g, keyboard ? -1 : x, keyboard ? -1 : y, highlight);
        } else if (picking() && sector != null) {
            if (!keyboard && !waiting() && sector.globe.ready())
                sector.hover(SectorOverlay.hit(sector,width,height,x,y,report));
            var st=StarMapClient.state();
            int selected = st != null && sector.view().id().equals(st.selectedSectorId()) ? st.selectedSlot() : -1;
            SectorOverlay.draw(sector,g,font,keyboard ? -1 : x,keyboard ? -1 : y,report,waiting(),selected,hasActiveMission());
        } else if (picking()) {
            selection(g, x, y);
        }
        double hold = cancelHoldProgress();
        if (!exit && hold > 0.0) {
            renderCancelHoldBar(g, hold);
        } else if (!exit && Util.getMillis()<noticeUntil) {
            int w = Math.min(width-10, font.width(message)+18);
            g.fill((width-w)/2,height-41,(width+w)/2,height-25,0xf20e151e);
            g.drawCenteredString(font,font.plainSubstrByWidth(message,w-8),width/2,height-37,0xffffd963);
        }
    }

    private void renderCancelHoldBar(GuiGraphics g, double progress) {
        float t = (float) Math.clamp(progress, 0.0, 1.0);
        int w = Math.min(width - 20, 236);
        int h = 28;
        int x0 = (width - w) / 2;
        int y0 = height - 62;
        int x1 = x0 + w;
        int y1 = y0 + h;

        int r = Math.round(255);
        int gr = Math.round(207 - 119 * t);
        int b = Math.round(64 - 16 * t);
        int accent = 0xff000000 | (r << 16) | (gr << 8) | b;
        int border = 0xaa000000 | (Math.round(82 + 173 * t) << 16) | (Math.round(126 - 14 * t) << 8) | Math.round(143 - 78 * t);

        g.fill(x0, y0, x1, y1, 0xf208121b);
        g.fill(x0, y0, x1, y0 + 1, border);
        g.fill(x0, y1 - 1, x1, y1, border);
        g.fill(x0, y0, x0 + 2, y1, accent);
        g.fill(x1 - 1, y0, x1, y1, border);

        String pct = Math.round(t * 100f) + "%";
        int pctW = font.width(pct);
        String rawTitle = cancelPending
                ? (syncing ? "正在核对取消…" : "正在取消任务…")
                : "长按 ESC 取消任务 · " + activeMissionName();
        String title = font.plainSubstrByWidth(rawTitle, Math.max(24, w - pctW - 20));
        g.drawString(font, title, x0 + 8, y0 + 5, cancelPending ? 0xffffe58f : 0xffeef6fa, false);
        g.drawString(font, pct, x1 - 7 - pctW, y0 + 5, accent, false);

        int bx0 = x0 + 8, bx1 = x1 - 8, by0 = y0 + 18, by1 = y0 + 23;
        int trackW = Math.max(1, bx1 - bx0);
        int fillW = Math.clamp(Math.round(trackW * t), 0, trackW);
        g.fill(bx0, by0, bx1, by1, 0xff13222e);
        if (fillW > 0) {
            g.fill(bx0, by0, bx0 + fillW, by1, accent);
            if (fillW < trackW) {
                int cap0 = Math.max(bx0, bx0 + fillW - 2);
                g.fill(cap0, by0, bx0 + fillW, by1, 0xfffff4c8);
            }
        }
    }

    private SectorView summary(Mission entry) {
        var st = StarMapClient.state();
        if (focus == null || st == null) return null;
        for (var v : st.sectors())
            if (v.planetId().equals(focus.id()) && v.missionId().equals(entry.id())) return v;
        return null;
    }

    private SectorView activeSector() {
        var st = StarMapClient.state();
        if (st != null) for (var v : st.sectors()) if (v.active() || v.requiredSlot()>=0) return v;
        return null;
    }

    String locator() {
        var active = activeSector();
        if (active == null) return "";
        return "Home  " + font.plainSubstrByWidth(active.requiredSlot()>=0 ? "定位队长" : SectorOverlay.name(active),
                Math.max(44, width/3-36));
    }

    private void locateActive() {
        var active = activeSector();
        if (active == null || sector != null || returning) return;
        locate = active;
        locateAt = 0;
        detail = null;
        if (focus != null && !active.planetId().equals(focus.id())) returning = true;
    }

    /** Show the whole planet for a beat even for the direct resume shortcut. */
    private void approach() {
        if (returning) return;
        Planet p = catalog.planet(locate.planetId());
        Mission m = p == null ? null : p.mission(locate.missionId());
        if (m == null || !catalog.selectable(p.id(),m.id())) { locate=null; return; }
        if (focus == null) { openPlanet(p); return; }
        if (!picking()) return;
        if (locateAt == 0) locateAt = Util.getMillis() + (StarMapClient.quick ? 50 : 300);
        if (Util.getMillis() < locateAt) return;
        locate = null;
        openEntry(m);
    }

    private void openPlanet(Planet p) {
        highlight = p.id();
        if (!"open".equals(p.status())) { notice(p.reason()); return; }
        focus = p;
        pickedAt = StarProjection.clock();
        drag.reset();
        overview.identity();
        turnTo = null;
        noticeUntil = 0;
    }

    private void openEntry(Mission m) {
        if (!"open".equals(m.status())) { notice("该行动尚未开放"); return; }
        if ("TEST".equals(m.content())) { detail=m; return; }
        SectorView v = summary(m);
        if (v == null) { notice("该战区暂无可用情报"); return; }
        var st=StarMapClient.state();
        keyboardPin = m;
        turnTo = null;
        pressedPin = null;
        drag.release();
        sector = new SectorChoice(m, v, st.selectedSectorId(), st.selectedSlot());
        detailDeadline = Util.getMillis()+20000;
        if (!sector.prepared()) detailRequest = StarMapClient.sector(StarSession.DETAIL, session, v, -1, false);
    }

    private void backToPlanet() {
        detailRequest=NONE;
        report=false;
        keyboard=true;
        keyboardPin=sector.globe.entry;
        sector.dismiss();
        sector.globe.back();
    }

    private void activate(int action) {
        if (action == SectorChoice.NOTHING || waiting()) return;
        if (!sector.refresh(summary(sector.globe.entry))) {
            backToPlanet();
            notice("战区已更新，请重新选择");
            return;
        }
        if (!sector.activate(action)) {
            if (!sector.warning() && action != SectorChoice.CANCEL && !sector.disabled().isEmpty())
                notice(sector.disabled());
            return;
        }
        syncing = false;
        deadline = Util.getMillis()+3600;
        request = StarMapClient.sector(StarSession.CONFIRM, session, sector.view(),
                sector.detail(), sector.warning());
        sector.dismiss();
    }

    private void confirmLegacy() {
        syncing = false;
        deadline = Util.getMillis()+3600;
        request = StarMapClient.send(StarSession.CONFIRM,session,focus.id(),detail.id());
    }

    private int cardW() { return Math.clamp(width/4, 114, 170); }
    private int cardX() { return width-cardW()-10; }
    private int cardY() { return Math.max(28, height-132); }
    private boolean onCard(double x,double y) {
        return detail!=null && x>=cardX() && x<=width-10 && y>=cardY() && y<=height-25;
    }

    private StarProjection.Point point(double x,double y) {
        if (onCard(x,y)) return null;
        var p=StarProjection.hit(StarProjection.POINTS,x,y);
        if (p != null && p.slot() < 0) return p;
        for (var tag : tags)
            if (tag.contains(x,y) && StarProjection.POINTS.contains(tag.pin())) return tag.pin();
        return null;
    }

    private void selection(GuiGraphics g, int mx, int my) {
        StarAtlas.header(g,width,catalog.usesSectors() ? "战区总览" : "地表行动",focus.name(),locator());
        tags.clear();
        for (var pin : StarProjection.POINTS) {
            if (pin.slot()>=0) continue;
            var view=summary(pin.mission());
            if (view==null) {
                if ("TEST".equals(pin.mission().content())) {
                    String title=font.plainSubstrByWidth(pin.mission().title(),Math.max(40,width/3));
                    String faction="终结族";
                    int size=Math.max(font.width(title),font.width(faction))+10;
                    SectorLabels.place(tags,StarProjection.POINTS,pin,title,faction,size,width,height);
                }
                continue;
            }
            String title=font.plainSubstrByWidth(SectorOverlay.name(view),Math.max(40,width/3));
            String faction=view.requiredSlot()>=0?"终结族 · 队长":view.active()?"终结族 · 进行中":"终结族";
            int size=Math.max(font.width(title),font.width(faction))+10;
            SectorLabels.place(tags,StarProjection.POINTS,pin,title,faction,size,width,height);
        }
        var hover = point(mx,my);
        if (!keyboard) keyboardPin = hover == null ? null : hover.mission();
        for (var tag:tags) {
            var point=tag.pin();
            int tx=tag.x(),ty=tag.y(),x=(int)Math.round(point.pixel().x()),y=(int)Math.round(point.pixel().y());
            int endX=Math.clamp(x,tx,tx+tag.width()),endY=Math.clamp(y,ty,ty+SectorLabels.HEIGHT);
            boolean hot=point.mission().equals(keyboardPin);
            int color=hot ? 0xffffdf53 : 0xffd4edf2;
            g.hLine(Math.min(x,endX),Math.max(x,endX),y,hot ? 0xccfddb57 : 0x887ea6b4);
            g.vLine(endX,Math.min(y,endY),Math.max(y,endY),hot ? 0xccfddb57 : 0x887ea6b4);
            g.fill(tx,ty,tx+tag.width(),ty+SectorLabels.HEIGHT,0xf609151e);
            g.fill(tx,ty,tx+1,ty+SectorLabels.HEIGHT,color);
            g.drawString(font,tag.title(),tx+5,ty+3,color,false);
            g.drawString(font,tag.faction(),tx+5,ty+14,0xffffd74e,false);
        }
        for (var p : StarProjection.POINTS) {
            if (p.slot() >= 0) continue;
            int x=(int)Math.round(p.pixel().x()), y=(int)Math.round(p.pixel().y());
            boolean hot = p.mission().equals(keyboardPin) || p.mission().equals(detail);
            int color = hot ? 0xffffdf53 : 0xffe9fdff;
            g.fill(x-2,y-2,x+3,y+3,0xee07141c);
            g.fill(x-1,y-1,x+2,y+2,color);
            StarAtlas.bracket(g,x,y,hot?8:6,color);
            if (hot && summary(p.mission()) == null && !"TEST".equals(p.mission().content())) {
                String title = p.mission().title();
                int w = font.width(title)+10;
                int tx = Math.clamp(x-w/2, 2, Math.max(2,width-w-2));
                int ty = y<50 ? y+11 : y-24;
                g.fill(tx,ty,tx+w,ty+14,0xf609151e);
                g.drawString(font,title,tx+5,ty+3,color,false);
            }
        }
        if (detail != null) {
            int x=cardX(), y=cardY(), right=width-10, bottom=height-25;
            g.fill(x,y,right,bottom,0xf209141e);
            g.fill(x,y,right,y+2,0xffffd74e);
            g.drawString(font,font.plainSubstrByWidth(detail.title(),cardW()-16),x+8,y+10,0xffffe77e,false);
            var lines = font.split(Component.literal(detail.summary()),cardW()-16);
            for (int i=0; i<lines.size() && y+34+i*11<bottom-29; i++)
                g.drawString(font,lines.get(i),x+8,y+26+i*11,0xffd2e8eb,false);
            boolean hoverButton=onCard(mx,my) && my>=bottom-24 && my<bottom-5;
            int bg=waiting() ? 0xff93aeb5 : hoverButton ? 0xffffec94 : 0xffffce36;
            g.fill(x+6,bottom-24,right-6,bottom-5,bg);
            g.drawCenteredString(font,waiting() ? syncing ? "正在核对…" : "确认中…" : "确认任务",
                    (x+right)/2,bottom-19,0xff10191e);
        }
        String escLabel = detail == null ? "返回星图" : "关闭详情";
        if (hasActiveMission()) escLabel += "  ·  长按取消任务";
        StarAtlas.footer(g,width,height,detail==null ? "拖动旋转  ·  ← → 聚焦  ·  Enter 选择" : "拖动旋转",escLabel);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button != 0 || exit || waiting() || expanded < 1 || locate != null) return true;
        keyboard=false;
        if (sector != null) {
            if (picking()) sector.press(SectorOverlay.hit(sector,width,height,x,y,report),x,y);
            return true;
        }
        String link = locator();
        if (!link.isEmpty() && (focus == null || picking()) && y >= 8 && y <= 25
                && x >= width-17-font.width(link) && x <= width-9) {
            locateActive();
            return true;
        }
        if (focus == null) {
            for (Planet p : catalog.planets()) {
                if (!StarMath.layout(p,width,height).contains(x,y)) continue;
                openPlanet(p);
                break;
            }
        } else if (picking()) {
            if (onCard(x,y)) {
                if (x>=cardX()+6 && x<width-16 && y>=height-49 && y<height-30) confirmLegacy();
                return true;
            }
            Disc target=StarProjection.target;
            var pin=point(x,y);
            if (target!=null && (target.contains(x,y) || pin!=null)) {
                turnTo=null;
                pressedPin=pin==null ? null : pin.mission();
                drag.press(x,y);
            }
        }
        return true;
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if (button==0 && picking() && !waiting()) {
            if (sector!=null) sector.move(x,y);
            else if (StarProjection.target!=null) drag.move(x,y,StarProjection.target.r());
        }
        return true;
    }

    @Override public boolean mouseReleased(double x,double y,int button) {
        if (button!=0 || !picking() || waiting()) return true;
        if (sector!=null) {
            activate(sector.release(SectorOverlay.hit(sector,width,height,x,y,report),x,y));
            return true;
        }
        if (StarProjection.target!=null) drag.move(x,y,StarProjection.target.r());
        if (drag.release()) {
            var p=point(x,y);
            if (p!=null && p.mission().equals(pressedPin)) openEntry(p.mission());
        }
        pressedPin=null;
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) { return true; }

    private void performEscapeStep() {
        locate=null;
        if (sector != null) {
            if (sector.warning()) sector.dismiss();
            else if (!sector.globe.leaving()) backToPlanet();
        } else if (detail != null) detail = null;
        else if (focus != null && !returning) returning = true;
        else exit = true;
    }

    private void cycle(int step) {
        keyboard = true;
        if (focus == null) {
            var all = catalog.planets();
            Planet p=catalog.planet(highlight);
            int current = p==null ? -1 : all.indexOf(p);
            highlight = all.get(Math.floorMod((current<0 && step<0 ? 0 : current)+step,all.size())).id();
        } else if (picking() && sector != null) {
            if (sector.globe.ready() && sector.loaded()) sector.cycle(step);
        } else if (picking() && detail == null && !focus.missions().isEmpty()) {
            var all=focus.missions();
            int current=keyboardPin==null?-1:all.indexOf(keyboardPin);
            keyboardPin=all.get(Math.floorMod((current<0 && step<0 ? 0 : current)+step,all.size()));
            // The globe turns first. An offscreen or rear-facing pin is never
            // selectable until it also passes the normal projection/clip tests.
            turnFrom=rotation();
            drag.reset();
            overview.set(turnFrom);
            turnTo=SectorGlobe.centered(keyboardPin);
            turn=0;
        }
    }

    private void enter() {
        keyboard = true;
        if (focus == null) {
            Planet p=catalog.planet(highlight);
            if (p==null) cycle(1); else openPlanet(p);
        } else if (picking() && sector != null) {
            if (!sector.globe.ready() || !sector.loaded()) return;
            if (!sector.warning() && !MissionCardLayout.of(width,height).showsMission(report)) return;
            int action = sector.warning() ? sector.accept() ? SectorChoice.SWITCH : SectorChoice.CANCEL : SectorChoice.CHOOSE;
            activate(action);
        } else if (picking() && detail != null) confirmLegacy();
        else if (picking()) {
            if (keyboardPin == null) { cycle(1); return; }
            for (var p : StarProjection.POINTS) if (p.slot()<0 && p.mission().equals(keyboardPin)) {
                openEntry(keyboardPin);
                break;
            }
        }
    }

    @Override public boolean keyPressed(int key,int code,int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (exit) { abort(); return true; }
            noticeUntil = 0;
            if (waiting()) {
                if (!cancelPending) abort();
                return true;
            }
            if (escHeld || escCancelFired) return true;
            if (hasActiveMission()) {
                escHeld = true;
                escHoldStartMs = Util.getMillis();
                return true;
            }
            performEscapeStep();
        } else if (exit || waiting() || expanded < 1 || locate != null) return true;
        else if (key == GLFW.GLFW_KEY_HOME) locateActive();
        else if (key == GLFW.GLFW_KEY_TAB && sector != null) report=true;
        else if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_UP) cycle(-1);
        else if (key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_DOWN) cycle(1);
        else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (!enterHeld) { enterHeld=true; enter(); }
        } else if (key == GLFW.GLFW_KEY_B) {
            StarMapClient.bloom=!StarMapClient.bloom;
            notice(StarMapClient.low ? "低配模式不启用辉光" : StarMapClient.bloom ? "辉光已开启" : "辉光已关闭");
        } else if (key == GLFW.GLFW_KEY_L) {
            StarMapClient.low=!StarMapClient.low;
            notice(StarMapClient.low ? "低配模式" : "标准模式");
        } else if (key == GLFW.GLFW_KEY_R) {
            StarMapClient.quick=!StarMapClient.quick;
            notice(StarMapClient.quick ? "已缩短过渡动画" : "已恢复过渡动画");
        }
        return true;
    }

    @Override public boolean keyReleased(int key, int code, int modifiers) {
        if (key == GLFW.GLFW_KEY_TAB) { report=false; return true; }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { enterHeld=false; return true; }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (escCancelFired) {
                escCancelFired = false;
                escHeld = false;
                escHoldStartMs = 0L;
                return true;
            }
            if (escHeld) {
                long heldMs = Util.getMillis() - escHoldStartMs;
                escHeld = false;
                escHoldStartMs = 0L;
                if (heldMs < TAP_MAX_MS && !exit && !waiting()) {
                    performEscapeStep();
                }
                return true;
            }
        }
        return super.keyReleased(key, code, modifiers);
    }

    void abort() {
        if (minecraft != null && minecraft.screen == this && minecraft.level != null) minecraft.setScreen(null);
    }

    @Override public void removed() {
        escHeld = false;
        escCancelFired = false;
        cancelPending = false;
        if (!acknowledged && StarMapClient.state() != null && visit.equals(StarMapClient.state().visitId()))
            StarMapClient.close(session);
        drag.reset();
        sector=null;
        locate=null;
        tags.clear();
        pilot=null;
        MissionCards.close();
        super.removed();
    }
}
