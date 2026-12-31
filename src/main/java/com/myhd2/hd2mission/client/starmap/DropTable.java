package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.vertex.*;
import com.myhd2.hd2mission.launch.LaunchManifest.Drop;
import com.myhd2.hd2mission.starmap.DeckGeometry;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.myhd2.hd2mission.launch.SquadColors;
import com.myhd2.hd2mission.launch.SurveyGrid;
import com.myhd2.hd2mission.network.LaunchPayload.DropSync;
import java.util.List;
import java.util.UUID;

/** One immutable survey per boarding. Local units are mission blocks, north is -Z. */
public final class DropTable implements AutoCloseable {
    private static final ResourceLocation TEXTURE=ResourceLocation.fromNamespaceAndPath("hd2mission","drop_survey");
    private static final int[] STONE={0x322e39,0x494854,0x846451,0x918786,0xaaa6a4,0x706e68,0xe5b446,
            0xdad9cf,0xff671d,0x487fa7,0x924735,0x647080,0x515967};
    private static final int RED=0xffff514c, GOLD=0xffffa131, BLUE=0xff55cfff;
    private static final int GRID_CELLS = 128;
    private static final int GRID_STEP = 4;
    private final byte[] data;
    private final Drop[] sites;
    private final SurveyGrid survey;
    private final String operationIcon;
    private final String primaryLabel;
    private final Matrix4f vp=new Matrix4f(), inverse=new Matrix4f();
    private final java.util.concurrent.CompletableFuture<BakedSurvey> bakeFuture;
    private int width,height;
    private VertexBuffer terrain;
    private boolean uploaded;
    private volatile boolean closed;

    private record BakedSurvey(int[] abgrPixels, float[] gridHeights) {}

    public DropTable(byte[] data) { this(data,"M01"); }

    public DropTable(byte[] data,String template) {
        this.data=data;
        survey=java.util.Objects.requireNonNull(SurveyGrid.read(data));
        operationIcon=survey.layoutId()==null ? null : MissionCardLayout.key(template,false);
        primaryLabel=operationIcon==null ? "主线虫巢" : MissionCards.dropLabel(template);
        sites=survey.markers().stream().map(p->new Drop(p.x(),p.z())).toArray(Drop[]::new);
        this.bakeFuture = java.util.concurrent.CompletableFuture.supplyAsync(this::bakeOffThread, Util.backgroundExecutor());
    }

    private BakedSurvey bakeOffThread() {
        int[] pixels = new int[512 * 512];
        for (int z = -256; z < 256; z++) {
            int row = (z + 256) * 512;
            for (int x = -256; x < 256; x++) {
                if (closed) return null;
                pixels[row + (x + 256)] = color(x, z);
            }
        }
        int stride = GRID_CELLS + 1;
        float[] heights = new float[stride * stride];
        for (int gz = 0; gz <= GRID_CELLS; gz++) {
            int wz = -256 + gz * GRID_STEP;
            int row = gz * stride;
            for (int gx = 0; gx <= GRID_CELLS; gx++) {
                int wx = -256 + gx * GRID_STEP;
                heights[row + gx] = y(wx, wz);
            }
        }
        return new BakedSurvey(pixels, heights);
    }
    private int index(int x,int z) {
        return survey.offset()+2*((Math.clamp(z,-256,255)+256)*512+Math.clamp(x,-256,255)+256);
    }
    private int elevation(int x,int z) { return data[index(x,z)]&255; }
    private int stone(int x,int z) { return data[index(x,z)+1]&255; }
    private static int square(int n) { return n*n; }
    private int distance(int x,int z,int i) {
        return square(x-sites[i].x())+square(z-sites[i].z());
    }
    // Both secondary categories share the same radius, treatment and warning.
    private int hazardDistance(int x,int z) {
        int d=Integer.MAX_VALUE;
        for(int i=0;i<sites.length;i++) if(survey.markers().get(i).kind()!=2) d=Math.min(d,distance(x,z,i));
        return d;
    }
    private boolean danger(Drop p) {
        int x=p.x(),z=p.z(),kind=stone(x,z);
        return hazardDistance(x,z)<44*44 || kind==8 || kind==9
                || Math.abs(elevation(x-2,z)-elevation(x+2,z))>4
                || Math.abs(elevation(x,z-2)-elevation(x,z+2))>4;
    }
    private static int mix(int rgb,int tint,float f) {
        int r=(int)((rgb>>16)*(1-f)+(tint>>16)*f);
        int g=(int)((rgb>>8&255)*(1-f)+(tint>>8&255)*f);
        int b=(int)((rgb&255)*(1-f)+(tint&255)*f);
        return r<<16 | g<<8 | b;
    }
    private int color(int x,int z) {
        int h=elevation(x,z);
        int dx=elevation(x+2,z)-elevation(x-2,z),dz=elevation(x,z+2)-elevation(x,z-2);
        int kind=stone(x,z);
        int rgb=STONE[kind<STONE.length?kind:0];
        // Keep the block palette, soften the one-block gravel speckle at satellite scale.
        if (kind<6) {
            int r=0,g=0,b=0;
            for (int i=-1;i<=1;i++) for (int j=-1;j<=1;j++) {
                int neighbor=stone(x+i,z+j);
                int tint=neighbor<6?STONE[neighbor]:rgb;
                r+=tint>>16; g+=tint>>8&255; b+=tint&255;
            }
            rgb=mix(rgb,r/9<<16 | g/9<<8 | b/9,.67f);
        }
        float light=Math.clamp((dx+dz)*.077f+(h-75)*.006f,-.65f,.47f);
        rgb=mix(rgb,light<0?0x121322:0xffead0,Math.abs(light));
        rgb=mix(rgb,0x78ddff,((x&63)==0 || (z&63)==0)?.25f:.052f);
        if ((z&3)==0) rgb=mix(rgb,0x0b1f31,.075f);
        int d=hazardDistance(x,z);
        if (d<44*44) rgb=mix(rgb,0xff2327,d>42*42?.84f:.46f-.17f*d/(44*44));
        int border=Math.min(Math.min(x+256,255-x),Math.min(z+256,255-z));
        if (border<2 || border<7 && ((x+z)&63)<2) rgb=0x91edff;
        return 0xff000000 | (rgb&255)<<16 | (rgb&0xff00) | rgb>>16;
    }
    private void uploadBaked(BakedSurvey baked) {
        var tex=new DynamicTexture(512,512,false);
        var pixels=tex.getPixels();
        int[] src=baked.abgrPixels();
        for (int z=0;z<512;z++) {
            int row=z*512;
            for (int x=0;x<512;x++) {
                pixels.setPixelRGBA(x,z,src[row+x]);
            }
        }
        tex.upload();
        tex.setFilter(true,false);
        Minecraft.getInstance().getTextureManager().register(TEXTURE,tex);
        uploaded=true;

        var format=DefaultVertexFormat.POSITION_TEX_COLOR;
        int stride=GRID_CELLS+1;
        float[] h=baked.gridHeights();
        try (var mem=new ByteBufferBuilder(GRID_CELLS*GRID_CELLS*4*format.getVertexSize())) {
            var b=new BufferBuilder(mem,VertexFormat.Mode.QUADS,format);
            for (int gz=0;gz<GRID_CELLS;gz++) {
                int z0=-256+gz*GRID_STEP, z1=z0+GRID_STEP;
                float v0=.5f+z0/512f, v1=.5f+z1/512f;
                int r0=gz*stride, r1=(gz+1)*stride;
                for (int gx=0;gx<GRID_CELLS;gx++) {
                    int x0=-256+gx*GRID_STEP, x1=x0+GRID_STEP;
                    float u0=.5f+x0/512f, u1=.5f+x1/512f;
                    b.addVertex(x0,h[r0+gx],z0).setUv(u0,v0).setColor(0xffffffff);
                    b.addVertex(x0,h[r1+gx],z1).setUv(u0,v1).setColor(0xffffffff);
                    b.addVertex(x1,h[r1+gx+1],z1).setUv(u1,v1).setColor(0xffffffff);
                    b.addVertex(x1,h[r0+gx+1],z0).setUv(u1,v0).setColor(0xffffffff);
                }
            }
            terrain=new VertexBuffer(VertexBuffer.Usage.STATIC);
            terrain.bind();
            terrain.upload(b.buildOrThrow());
            VertexBuffer.unbind();
        }
    }
    // Smooth four adjoining columns at each corner. Both picking and drawing use this triangulation.
    private float y(int x,int z) {
        return .25f*(elevation(x,z)+elevation(x-1,z)+elevation(x,z-1)+elevation(x-1,z-1))-76;
    }
    private float surface(float x,float z) {
        int a=(int)Math.floor(x/GRID_STEP)*GRID_STEP,b=(int)Math.floor(z/GRID_STEP)*GRID_STEP;
        float u=(x-a)/(float)GRID_STEP,v=(z-b)/(float)GRID_STEP;
        float nw=y(a,b),se=y(a+GRID_STEP,b+GRID_STEP);
        return u>v ? nw*(1-u)+se*v+y(a+GRID_STEP,b)*(u-v) : nw*(1-v)+se*u+y(a,b+GRID_STEP)*(v-u);
    }
    private VertexBuffer mesh() {
        return terrain;
    }
    public void draw(RenderLevelStageEvent event,double zoom,double open) {
        if (open<=0 || closed) return;
        if (!uploaded) {
            if (!bakeFuture.isDone()) return;
            BakedSurvey baked = bakeFuture.join();
            if (baked == null || closed) return;
            uploadBaked(baked);
        }
        if (terrain==null) return;
        var w=Minecraft.getInstance().getWindow();
        width=w.getGuiScaledWidth();
        height=w.getGuiScaledHeight();
        var offset=DeckGeometry.CENTER.subtract(event.getCamera().getPosition());
        float scale=(float)(.01035*(.18+.82*open*(2-open)));
        var view=new Matrix4f(event.getModelViewMatrix())
                .translate((float)offset.x,(float)(offset.y-1.18+.22*zoom),(float)offset.z)
                .scale(scale,scale*1.27f,scale);
        vp.set(event.getProjectionMatrix()).mul(view);
        vp.invert(inverse);
        PlanetRenderer.drawBuffer(this::mesh,view,TEXTURE,(float)Math.min(1,open*2),GameRenderer.getPositionTexColorShader());
    }
    private Vector3f project(Drop p) {
        float x=p.x()+.5f,z=p.z()+.5f;
        var v=vp.transformProject(new Vector3f(x,surface(x,z),z));
        return v.set((1+v.x)*width*.5f,(1-v.y)*height*.5f,0);
    }
    /** Near-to-far height intersection avoids picking through the near face of a ridge. */
    public Drop hit(double mx,double my) {
        if (width==0 || height==0) return null;
        float u=(float)(2*mx/width-1),v=(float)(1-2*my/height);
        var origin=inverse.transformProject(new Vector3f(u,v,-1));
        var ray=inverse.transformProject(new Vector3f(u,v,.8f)).sub(origin);
        if (!(ray.y<0)) return null;
        float dx=ray.x/ray.y,dz=ray.z/ray.y;
        for (float h=180;h>=-76;h-=.5f) {
            float x=origin.x+(h-origin.y)*dx,z=origin.z+(h-origin.y)*dz;
            if (h>surface(x,z)) continue;
            float lo=h,hi=h+.5f;
            for (int i=0;i<8;i++) {
                float mid=(hi+lo)*.5f;
                x=origin.x+(mid-origin.y)*dx;
                z=origin.z+(mid-origin.y)*dz;
                if (mid>surface(x,z)) hi=mid; else lo=mid;
            }
            int a=(int)Math.floor(x),b=(int)Math.floor(z);
            return Drop.inside(a,b)?new Drop(a,b):null;
        }
        return null;
    }
    @Override public void close() {
        closed=true;
        bakeFuture.cancel(false);
        if (terrain!=null) terrain.close();
        terrain=null;
        if (uploaded) Minecraft.getInstance().getTextureManager().release(TEXTURE);
        uploaded=false;
    }
    public void overlay(GuiGraphics g,Drop fixed,boolean picking,boolean active,String title,double zoom) {
        overlay(g, fixed, picking, active, title, zoom, false, 1, null, List.of());
    }

    public void overlay(GuiGraphics g, Drop fixed, boolean picking, boolean active, String title, double zoom,
                        boolean follower, int selfSlot, UUID selfId, List<DropSync.DropMarker> markers) {
        if (width<=0 || width!=g.guiWidth() || height!=g.guiHeight()) return;
        var mc=Minecraft.getInstance();
        var w=mc.getWindow();
        double mx=mc.mouseHandler.xpos()*width/w.getScreenWidth();
        double my=mc.mouseHandler.ypos()*height/w.getScreenHeight();
        Drop localHover = active ? hit(mx,my) : null;
        Drop point = fixed!=null ? fixed : localHover;
        float size=(float)(.58+.42*zoom)*Math.clamp(height/265f,.91f,1.45f);
        var pose=g.pose().last().pose();
        if (operationIcon!=null) {
            int diameter=Math.max(10,Math.round(19*size));
            for (int i=0;i<sites.length;i++) {
                if(survey.markers().get(i).kind()!=1) continue;
                var pos=project(sites[i]);
                int x=Math.round(pos.x),y=Math.round(pos.y);
                MissionCards.symbol(g,"plate",x,y,diameter,GOLD);
                MissionCards.symbol(g,operationIcon,x,y,Math.round(.68f*diameter),0xff121721);
            }
        }
        g.flush();
        var ringLabels = new java.util.ArrayList<RingLabel>();
        LightMesh.batch(mesh -> {
            for (int i=0;i<sites.length;i++) {
                var pos=project(sites[i]);
                int kind=survey.markers().get(i).kind();
                if(kind==0 || kind==1 && operationIcon!=null) continue;
                var mat=new Matrix4f(pose).translate(pos.x,pos.y,30).scale(size);
                int ink=kind==2?BLUE:RED;
                mesh.ring(mat,0,5.5,0xf20a1521,0xf2121825,false);
                mesh.ring(mat,4.5,5.6,ink,ink,false);
                if (kind==1) mesh.ring(mat,6.3,7.8,GOLD,GOLD,false);
                if (kind==2) {
                    mesh.star(mat,0,0,3.4f,BLUE);
                } else {
                    for (int j=-1;j<2;j++) mesh.star(mat,j*1.85f,j==0?-1.5f:1.2f,1.55f,RED);
                }
            }

            // 1. Draw all squadmates' recommended drop rings & live hover rings (P1-P4 color-coded).
            if (markers != null && fixed == null) {
                for (var m : markers) {
                    int rgb = SquadColors.forSlot(m.slot()) & 0x00ffffff;
                    int full = 0xff000000 | rgb;
                    int soft = 0x99000000 | rgb;
                    int outer = 0x00000000 | rgb;
                    // Recommended drop ring (for guests, visible to Host AND all guests including self)
                    if (m.hasRec() && Drop.inside(m.recX(), m.recZ())) {
                        var p = project(new Drop(m.recX(), m.recZ()));
                        double pulse = 1.0 + 0.08 * Math.sin(Util.getMillis() * 0.008 + m.slot());
                        var mat = new Matrix4f(pose).translate(p.x, p.y, 33).scale((float) (size * pulse));
                        mesh.ring(mat, 8.2, 9.6, outer, soft, false);
                        mesh.ring(mat, 9.6, 11.2, full, full, false);
                        mesh.ring(mat, 11.2, 14.0, soft, outer, false);
                        mesh.ring(mat, 3.0, 4.2, full, full, false);
                        ringLabels.add(new RingLabel("P" + m.slot() + " 推荐", Math.round(p.x), Math.round(p.y - 16 * size), full));
                    }
                    // Live hover ring of remote players (Host sees guests as P2..P4; guests see Host as P1 + other guests)
                    boolean isSelf = selfId != null && selfId.equals(m.playerId());
                    if (!isSelf && m.hasHover() && Drop.inside(m.hoverX(), m.hoverZ())) {
                        var p = project(new Drop(m.hoverX(), m.hoverZ()));
                        var mat = new Matrix4f(pose).translate(p.x, p.y, 34).scale(size);
                        mesh.ring(mat, 8.5, 9.5, outer, soft, false);
                        mesh.ring(mat, 9.5, 10.8, full, full, false);
                        mesh.ring(mat, 10.8, 13.5, soft, outer, false);
                        ringLabels.add(new RingLabel("P" + m.slot(), Math.round(p.x), Math.round(p.y + 13 * size), full));
                    }
                }
            }

            // 2. Local cursor ring or locked final drop ring:
            // Host's own cursor is white; Guest's own live cursor is their Px color; locked final drop is white + animated chevron.
            if (point == null) return;
            var pin = project(point);
            float px = fixed == null ? (float) mx : pin.x;
            float py = fixed == null ? (float) my : pin.y;
            int ringRgb = (fixed != null || !follower) ? 0xffffff : (SquadColors.forSlot(selfSlot) & 0x00ffffff);
            var mat = new Matrix4f(pose).translate(px, py, 35).scale(size);
            mesh.ring(mat, 9, 10, ringRgb, 0xaa000000 | ringRgb, false);
            mesh.ring(mat, 10, 11.3, 0xff000000 | ringRgb, 0xff000000 | ringRgb, false);
            mesh.ring(mat, 11.3, 15, 0x9f000000 | ringRgb, ringRgb, false);
            if (fixed == null && follower) {
                ringLabels.add(new RingLabel("P" + selfSlot, Math.round(px), Math.round(py + 13 * size), 0xff000000 | ringRgb));
            }
            if (fixed != null) {
                double t = Util.getMillis() % 820 / 820.0;
                int white = LightMesh.alpha(0xffffff, Math.min(1, Math.min(t, 1 - t) * 6));
                mat.translate(0, (float) (t * 7 - 3.5), 0);
                mesh.stroke(mat, 0, -5, 0, 4, 1.8f, white);
                mesh.stroke(mat, -4, .3f, 0, 4.4f, 1.8f, white);
                mesh.stroke(mat, 4, .3f, 0, 4.4f, 1.8f, white);
            }
        });
        // Draw P1..P4 tags above/below rings after LightMesh batch flushes.
        if (picking && zoom >= .95) {
            var font = mc.font;
            for (var rl : ringLabels) {
                int hw = font.width(rl.text) / 2 + 3;
                g.fill(rl.x - hw, rl.y - 2, rl.x + hw, rl.y + 9, 0xcc08121b);
                g.drawCenteredString(font, rl.text, rl.x, rl.y, rl.color);
            }
        }
        if (!picking || zoom<.98) return;
        String heading="选择空降落点   /   "+title;
        label(g,heading,width/2,5,0xffffd764);
        String help;
        if (fixed != null) help = "落点已确认";
        else if (follower) help = localHover == null ? "移动光圈可标记推荐落点  ·  等待主持人确认"
                : "左键放置 P" + selfSlot + " 推荐落点  ·  右键清除  ·  最终由主持人确认";
        else help = localHover == null ? "将光圈移至任务区域   ·   Esc 返回甲板"
                : "左键确认最终落点   ·   Esc 返回甲板";
        label(g,help,width/2,height-16,0xfff0fbff);
        if (point!=null && danger(point)) {
            int warning=project(point).y>height*.65f?22:height-32;
            label(g,"危险区域   /   允许空降",width/2,warning,0xffff6255);
        }
        if (width-height>=160) {
            String[] key={primaryLabel,"支线区域","撤离点"};
            int[] colors={GOLD,RED,BLUE};
            int cx=(width-height)/4;
            for (int i=0;i<key.length;i++) label(g,key[i],cx,height/2-22+i*17,colors[i]);
            if (point!=null) {
                label(g,"X  "+point.x(),width-cx,height/2-15,0xffbef4ff);
                label(g,"Z  "+point.z(),width-cx,height/2+2,0xffbef4ff);
            }
        }
    }
    private record RingLabel(String text, int x, int y, int color) {}
    private static void label(GuiGraphics g,String text,int center,int y,int color) {
        var font=Minecraft.getInstance().font;
        int half=font.width(text)/2+6;
        g.fill(center-half,y-3,center+half,y+11,0xe00a141d);
        g.drawCenteredString(font,text,center,y,color);
    }
}
