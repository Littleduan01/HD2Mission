package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.starmap.DeckGeometry;
import com.myhd2.hd2mission.starmap.StarCatalog.Planet;
import com.myhd2.hd2mission.starmap.StarMath;
import com.myhd2.hd2mission.starmap.StarMath.Disc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.myhd2.hd2mission.client.starmap.LightMesh.alpha;

/** Screen-space atlas. Input and drawing use the same logical pixels from Screen. */
final class StarAtlas {
    private static final int GOLD=0xffffd54e, ICE=0xffb8e6f4;
    private static final float[] STARS = new float[1800];
    static {
        Random r = new Random(160031);
        for (int i=0;i<STARS.length;i++) STARS[i]=r.nextFloat();
    }
    private StarAtlas() {}
    private record Icon(Planet planet, Disc disc, Quaternionf orientation, float alpha, boolean hot) {}

    static void paint(StarMapScreen s, GuiGraphics g, int mx, int my, String highlight) {
        double open = s.expansion(), pivot = s.shoulder();
        double sky = open*(1-pivot);
        int w=s.width,h=s.height;
        if (sky>.001) {
            g.fillGradient(0,0,w,h,alpha(0x020713,sky),alpha(0x0a2032,sky));
            g.flush();
            LightMesh.batch(mesh -> backdrop(mesh,w,h,sky));
        }
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        double time = s.focus == null ? StarProjection.clock() : s.pickedAt;
        List<Icon> icons=new ArrayList<>(s.catalog.planets().size());
        for (Planet p : s.catalog.planets()) {
            boolean selected = p == s.focus;
            Disc end = StarMath.layout(p,w,h);
            boolean hover = end.contains(mx,my);
            Disc d = end;
            Quaternionf rot = StarProjection.spin(p,time);
            if (open < 1) {
                var begin = StarProjection.sphereBounds(StarProjection.orbit(p,s.entered),
                        DeckGeometry.CHART_RADIUS*p.radius());
                if (begin == null || Math.abs(begin.x()) > 3*w || Math.abs(begin.y()) > 3*h)
                    begin = new Disc(w*.5,h*.5,0);
                d = begin.toward(end,open);
                rot = new Quaternionf(camera.rotation()).conjugate().mul(rot).slerp(rot,(float)open);
            }
            if (selected && StarProjection.target != null) {
                d = end.toward(StarProjection.target,pivot);
                rot.slerp(s.rotation(),(float)pivot);
            }
            float opacity = selected ? 1 : (float)Math.max(0,1-pivot*1.42);
            if (opacity > 0 && d.r()>.05) icons.add(new Icon(p,d,rot,opacity,hover || p.id().equals(highlight)));
        }
        g.flush();
        // Reserve a separate, bounded depth interval for the GUI globes.
        PoseStack pose=g.pose();
        for (Icon icon:icons) {
            Disc d=icon.disc;
            pose.pushPose();
            try {
                pose.translate(d.x(),d.y(),300);
                pose.scale((float)d.r(),-(float)d.r(),(float)d.r());
                PlanetRenderer.sphere(pose,icon.planet.appearance(),icon.orientation,icon.alpha,StarMapClient.low);
            } finally { pose.popPose(); }
        }
        LightMesh.batch(mesh -> accents(mesh,icons,w,h,sky,false));
        if (StarMapClient.bloom && !StarMapClient.low)
            SelectiveBloom.apply(() -> LightMesh.batch(mesh -> accents(mesh,icons,w,h,sky,true)),.92f);

        if (sky < .12) return;
        var font = Minecraft.getInstance().font;
        for (Icon icon : icons) {
            if (icon.planet == s.focus && pivot>.05) continue;
            Planet p=icon.planet;
            Disc d=icon.disc;
            int x=(int)Math.round(d.x()), y=(int)Math.round(d.y()+d.r())+5;
            boolean live="open".equals(p.status());
            String status=live ? "可选" : "locked".equals(p.status()) ? "锁定" : "预览";
            String label=p.name()+"  "+status;
            int half=font.width(label)/2+4;
            x=Math.clamp(x,half+2,Math.max(half+2,w-half-2));
            int color=icon.hot || live ? GOLD : "locked".equals(p.status()) ? 0xff8a9eae : ICE;
            g.fill(x-half,y-2,x+half,y+10,alpha(0x050e18,sky*.87));
            g.fill(x-half,y-2,x-half+1,y+10,alpha(color,sky));
            g.drawCenteredString(font,label,x,y,alpha(color,sky));
        }
        if (sky > .35) {
            header(g,w,"舰桥星图","选择星球",s.locator());
            footer(g,w,h,"单击星球  ·  ← → 聚焦  ·  Enter 选择", s.hasActiveMission() ? "退出  ·  长按取消任务" : "退出");
        }
    }

    private static void backdrop(LightMesh mesh,int w,int h,double a) {
        Matrix4f m=new Matrix4f().translation(0,0,6);
        if (!StarMapClient.low) {
            mesh.ring(new Matrix4f().translation(.5f*w,.5f*h,7).scale(1.45f,1,1),0,
                    .61*h,alpha(0x095981,.58*a),alpha(0x0b5081,0),false);
            mesh.ring(new Matrix4f().translation(.24f*w,.57f*h,7).rotateZ(-.55f).scale(3,.8f,1),0,
                    .22*h,alpha(0x237797,.21*a),alpha(0x165673,0),false);
        }
        int limit=StarMapClient.low ? 360 : STARS.length;
        for(int i=0;i<limit;i+=3) {
            float intensity=STARS[i+2];
            mesh.star(m,w*STARS[i],h*STARS[i+1], .32f+.8f*intensity*intensity*intensity,
                    alpha(0xc4ecff,a*(.21+.62*intensity)));
        }
    }

    private static void accents(LightMesh mesh,List<Icon> icons,int w,int h,double a,boolean mask) {
        if (a>.05) {
            double s = Math.max(36,Math.min((w-76)/1.78,(h-70)/1.67));
            double k = Math.min((w-76)/1.78,s*Math.clamp((double)w/h*.87,1,1.75))/s;
            Matrix4f grid = new Matrix4f().translation(w*.5f,h*.5f-5,11).scale((float)k,1,1);
            for (double r : new double[]{.38,.665,.745,.88}) {
                int c=alpha(0x62bada,a*(mask?.34:.39));
                mesh.ring(grid,r*s-.35,r*s+.35,c,c,r==.88 || r==.38);
            }
        }
        for (Icon icon : icons) {
            var d=icon.disc;
            var m=new Matrix4f().translation((float)d.x(),(float)d.y(),300);
            int tint=StarProjection.tint(icon.planet);
            float v = icon.alpha;
            mesh.ring(m,d.r()-.3,d.r()+Math.max(2,d.r()*.1),alpha(tint,v*(mask?.98:.75)),alpha(tint,0),false);
            if (icon.hot && a>.25) {
                int c=alpha(GOLD,a);
                mesh.ring(m,d.r()+2,d.r()+3,c,c,false);
            }
        }
    }

    static void header(GuiGraphics g,int width,String section,String name) {
        header(g,width,section,name,"");
    }

    static void header(GuiGraphics g,int width,String section,String name,String link) {
        var font = Minecraft.getInstance().font;
        g.fillGradient(0,0,width,37,0xc0030b14,0x00030b14);
        g.fill(12,11,15,23,GOLD);
        g.fill(18,11,20,19,GOLD);
        g.drawString(font,section,26,13,0xfff5f8fc,false);
        int divider=32+font.width(section);
        g.fill(divider,12,divider+1,21,0x99517c88);
        g.drawString(font,name,divider+7,13,ICE,false);
        if (link.isEmpty()) {
            String q=StarMapClient.low?"低配":StarMapClient.bloom?"辉光开":"辉光关";
            g.drawString(font,q,width-13-font.width(q),13,ICE,false);
        } else {
            g.fill(width-17-font.width(link),8,width-9,25,0xdd152534);
            g.drawString(font,link,width-13-font.width(link),13,GOLD,false);
        }
        g.fill(12,27,width-12,28,0x55507f91);
    }

    static void footer(GuiGraphics g,int width,int height,String left,String esc) {
        var font=Minecraft.getInstance().font;
        g.fillGradient(0,height-28,width,height,0x00101a25,0xed030910);
        String end="ESC  "+esc;
        g.drawString(font,font.plainSubstrByWidth(left, Math.max(0,width-33-font.width(end))),12,height-15,ICE,false);
        String keys="B 辉光   L 低配   R 动画";
        if (width>font.width(left)+font.width(keys)+font.width(end)+65)
            g.drawCenteredString(font,keys,width/2,height-15,0xffa9c5d0);
        g.drawString(font,end,width-12-font.width(end),height-15,GOLD,false);
    }

    static void bracket(GuiGraphics g,int x,int y,int r,int color) {
        for (int dx=-1;dx<=1;dx+=2) for (int dy=-1;dy<=1;dy+=2) {
            int px=x+dx*r, py=y+dy*r;
            g.fill(px-(dx>0?3:0),py,px+(dx<0?4:1),py+1,color);
            g.fill(px,py-(dy>0?3:0),px+1,py+(dy<0?4:1),color);
        }
    }
}
