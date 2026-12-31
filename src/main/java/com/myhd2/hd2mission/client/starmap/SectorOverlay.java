package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.SectorView;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import static com.myhd2.hd2mission.client.starmap.SectorChoice.*;

/** Draw and pick from the same projected discs, including narrow-screen mode. */
final class SectorOverlay {
    private SectorOverlay() {}

    static int hit(SectorChoice choice, int w, int h, double x, double y, boolean report) {
        if (!choice.globe.ready() || !choice.loaded()) return NOTHING;
        if (choice.warning()) return new Prompt(w,h).button(x,y);
        // A button behind a mission hexagon must never receive that click.
        var pin = StarProjection.hit(StarProjection.POINTS, x, y);
        if (pin != null && pin.mission().equals(choice.globe.entry)) return pin.slot();
        return MissionCards.choose(w,h,x,y,report) ? CHOOSE : NOTHING;
    }

    static void draw(SectorChoice choice, GuiGraphics g, Font font, int mx, int my,
                     boolean report, boolean waiting, int selected, boolean hasActiveMission) {
        var globe = choice.globe;
        int w = g.guiWidth(), h = g.guiHeight();
        if (!choice.loaded()) {
            if (globe.ready()) {
                StarAtlas.header(g,w,"战区",choice.view().name());
                g.drawCenteredString(font,"正在接收行动简报…",w/2,h-42,0xffffe68c);
                StarAtlas.footer(g,w,h,"","返回");
            }
            return;
        }
        String reason = waiting ? "确认中…" : choice.disabled();
        if (globe.ready())
            MissionCards.draw(g,w,h,choice.view(),choice.detail(),mx,my,reason,report,hasActiveMission);
        int size = SectorGlobe.iconDiameter(MissionCards.centerWidth(w,h), h);
        // Keep the glyphs attached to the moving surface. Let the three pins
        // separate on the way in before displaying full-size symbols.
        int diameter = (int)Math.round(size * globe.opacity() * (.40 + .60 * globe.zoom()));
        if (diameter >= 8) {
            for (var p : StarProjection.POINTS) {
                if (p.slot() < 0 || !p.mission().equals(globe.entry)) continue;
                var slot = choice.view().slots().get(p.slot());
                boolean chosen = selected < 0 ? choice.detail() == p.slot() : selected == p.slot();
                int x = (int)Math.round(p.pixel().x()), y = (int)Math.round(p.pixel().y());
                MissionCards.icon(g,slot.template(),x,y,diameter,p.slot()==choice.focus(),chosen,choice.complete(p.slot()));
                if (globe.ready() && choice.view().requiredSlot() == p.slot()) {
                    int tagY = y + diameter*4/5 + 2;
                    g.fill(x-14,tagY-1,x+14,tagY+10,0xf0ffdc57);
                    g.drawCenteredString(font,"队长",x,tagY,0xff171614);
                }
            }
        }
        if (choice.warning()) new Prompt(w,h).draw(g,font,choice,mx,my);
    }

    /** Default button is always Back. The full text comes from the server's
     * revision-bound invitation, including the old sector and earned progress. */
    record Prompt(int width, int height) {
        int left() { return Math.max(10, width/2-164); }
        int right() { return width-left(); }
        int top() { return Math.max(5, height/2-64); }
        int bottom() { return height-top(); }
        // Keep the affirmative action away from the lower pin and the
        // right-hand Choose button. A second click there is not consent.
        int gutter() { return Math.clamp(height/10,20,56); }
        int button(double x, double y) {
            if (y < bottom()-32 || y >= bottom()-10) return NOTHING;
            if (x >= left()+10 && x < width/2-gutter()) return CANCEL;
            if (x >= width/2+gutter() && x < right()-10) return SWITCH;
            return NOTHING;
        }
        void draw(GuiGraphics g, Font font, SectorChoice c, int mx, int my) {
            int l = left(), t = top(), r = right(), b = bottom();
            g.pose().pushPose();
            try {
                g.pose().translate(0,0,120);
                g.fill(0,0,width,height,0x99040a11);
                g.fill(l,t,r,b,0xff161d29);
                g.fill(l,t,r,t+2,0xffffd63d);
                g.drawString(font,"确认更换战区",l+12,t+12,0xffffdc67,false);
                int y=t+31;
                for (var line : font.split(Component.literal(c.view().warning()),r-l-24)) {
                    g.drawString(font,line,l+12,y,0xffedf6ff,false);
                    y += font.lineHeight + 2;
                }
                int hover=button(mx,my);
                boolean yes=hover==SWITCH || hover==NOTHING && c.accept();
                g.fill(l+10,b-32,width/2-gutter(),b-10,yes?0xff39495a:0xffb6e5f4);
                g.fill(width/2+gutter(),b-32,r-10,b-10,yes?0xffffd63d:0xff5d4828);
                g.drawCenteredString(font,"返回", (l+10+width/2-gutter())/2,b-25,yes?0xffedf6ff:0xff10151b);
                g.drawCenteredString(font,"确认更换",(r-10+width/2+gutter())/2,b-25,yes?0xff10151b:0xffffe699);
            } finally { g.pose().popPose(); }
        }
    }

    static String name(SectorView v) {
        return v.name() + "  " + Integer.bitCount(v.completedMask()) + "/3";
    }
}
