package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.Random;

/** Clip-space sky layers. No dependency on the server's current sky, fog, or dimension. */
final class CinemaSky {
    private record Star(float x,float y,float z,float intensity) {}
    private static final Star[] STARS = new Star[2800];
    private static final float[] X = new float[65], Y = new float[65];
    private static final float[] SX = new float[9], SY = new float[9];
    private static final Matrix4f ORBIT_ROTATION = new Matrix4f().setLookAt(144,-160,252,3,4,0,0,1,0).invert();
    private static final Matrix4f SKY_MAT = new Matrix4f();
    private static VertexBuffer starVbo;
    static {
        var rng=new Random(0x00165a);
        for (int i=0;i<STARS.length;i++) {
            float x=rng.nextFloat()-.5f, y=rng.nextFloat()-.5f;
            float intensity=rng.nextFloat();
            STARS[i]=new Star(x,y,1,rng.nextBoolean()?intensity*intensity:.08f);
        }
        for (int i=0;i<X.length;i++) {
            X[i]=(float)Math.cos(i*Math.PI/32);
            Y[i]=(float)Math.sin(i*Math.PI/32);
        }
        for (int i=0;i<SX.length;i++) {
            SX[i]=(float)Math.cos(i*Math.PI/4);
            SY[i]=(float)Math.sin(i*Math.PI/4);
        }
    }
    private CinemaSky() {}

    private static BufferBuilder colors() {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
    }

    private static void rect(BufferBuilder b,float x,float y,float w,float h,int bottom,int top) {
        b.addVertex(x,y,0).setColor(bottom);
        b.addVertex(x+w,y,0).setColor(bottom);
        b.addVertex(x+w,y+h,0).setColor(top);
        b.addVertex(x,y+h,0).setColor(top);
    }

    private static void halo(BufferBuilder b,float aspect,float cx,float cy,float radius,int tint) {
        for (int i=0;i<64;i++) {
            b.addVertex(cx,cy,0).setColor(tint);
            b.addVertex(cx+radius*X[i]/aspect,cy+radius*Y[i],0).setColor(tint&0xffffff);
            b.addVertex(cx+radius*X[i+1]/aspect,cy+radius*Y[i+1],0).setColor(tint&0xffffff);
            b.addVertex(cx,cy,0).setColor(tint);
        }
    }

    static void release() {
        if (starVbo != null) {
            starVbo.close();
            starVbo = null;
        }
    }

    /** Pre-bake all 2,800 orbital stars and bright halos into one static GPU VBO (zero per-frame CPU loop). */
    private static VertexBuffer ensureStarVbo() {
        if (starVbo != null) return starVbo;
        var format = DefaultVertexFormat.POSITION_COLOR;
        int brightCount = 0;
        for (Star s : STARS) if (s.intensity > .94f) brightCount++;
        int vertCount = (STARS.length + brightCount * 8) * 4;
        VertexBuffer vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try (var mem = new ByteBufferBuilder(vertCount * format.getVertexSize())) {
            var b = new BufferBuilder(mem, VertexFormat.Mode.QUADS, format);
            var dir = new Vector3f();
            var right = new Vector3f();
            var up = new Vector3f();
            final float dist = 200f;
            for (Star s : STARS) {
                dir.set(s.x, s.y, -s.z).normalize();
                if (Math.abs(dir.y) < 0.99f) right.set(0, 1, 0).cross(dir).normalize();
                else right.set(1, 0, 0).cross(dir).normalize();
                up.set(dir).cross(right).normalize();
                float cx = dir.x * dist, cy = dir.y * dist, cz = dir.z * dist;
                float half = (0.095f + s.intensity * 0.165f);
                int color = (int)(55 + 185 * s.intensity) << 24 | (s.x > 0 ? 0xc9e7ff : 0xffeed9);
                float rx = right.x * half, ry = right.y * half, rz = right.z * half;
                float ux = up.x * half, uy = up.y * half, uz = up.z * half;
                b.addVertex(cx - rx - ux, cy - ry - uy, cz - rz - uz).setColor(color);
                b.addVertex(cx + rx - ux, cy + ry - uy, cz + rz - uz).setColor(color);
                b.addVertex(cx + rx + ux, cy + ry + uy, cz + rz + uz).setColor(color);
                b.addVertex(cx - rx + ux, cy - ry + uy, cz - rz + uz).setColor(color);
                if (s.intensity > .94f) {
                    float hr = half * 4.5f;
                    int glint = 0x3ab7ddff;
                    int edge = glint & 0xffffff;
                    for (int i = 0; i < 8; i++) {
                        float ax = right.x * (SX[i] * hr) + up.x * (SY[i] * hr);
                        float ay = right.y * (SX[i] * hr) + up.y * (SY[i] * hr);
                        float az = right.z * (SX[i] * hr) + up.z * (SY[i] * hr);
                        float bx = right.x * (SX[i + 1] * hr) + up.x * (SY[i + 1] * hr);
                        float by = right.y * (SX[i + 1] * hr) + up.y * (SY[i + 1] * hr);
                        float bz = right.z * (SX[i + 1] * hr) + up.z * (SY[i + 1] * hr);
                        b.addVertex(cx, cy, cz).setColor(glint);
                        b.addVertex(cx + ax, cy + ay, cz + az).setColor(edge);
                        b.addVertex(cx + bx, cy + by, cz + bz).setColor(edge);
                        b.addVertex(cx, cy, cz).setColor(glint);
                    }
                }
            }
            vbo.bind();
            vbo.upload(b.buildOrThrow());
            VertexBuffer.unbind();
            starVbo = vbo;
            return vbo;
        } catch (RuntimeException | Error ex) {
            vbo.close();
            throw ex;
        }
    }

    static void orbit(float seconds,float aspect,int height,Matrix4f view,Matrix4f projection) {
        var b=colors();
        rect(b,-1,-1,2,2,0xff0a1829,0xff02040b);
        halo(b,aspect,.88f,.34f,1.7f,0x223b729f);
        halo(b,aspect,-.81f,-.18f,.85f,0x16275a84);
        BufferUploader.drawWithShader(b.buildOrThrow());

        float visibility=1-LaunchCinema.ramp(seconds,4.16f,4.52f);
        if (visibility > 0.001f) {
            // Orient the pre-baked celestial sphere about the opening eyeline (rotation only, no ship translation).
            Matrix4f sky = SKY_MAT.set(view).m30(0f).m31(0f).m32(0f).mul(ORBIT_ROTATION);
            sky.m30(0f).m31(0f).m32(0f);
            var shader = GameRenderer.getPositionColorShader();
            if (shader != null) {
                RenderSystem.setShaderColor(1f, 1f, 1f, visibility);
                VertexBuffer vbo = ensureStarVbo();
                vbo.bind();
                vbo.drawWithShader(sky, projection, shader);
                VertexBuffer.unbind();
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            }
        }
    }

    private static void strip(BufferBuilder b,float x,float y,float x2,float y2,float h,int low,int high) {
        b.addVertex(x,y,0).setColor(low);
        b.addVertex(x2,y2,0).setColor(low);
        b.addVertex(x2,y2+h,0).setColor(high);
        b.addVertex(x,y+h,0).setColor(high);
    }

    private static int alpha(int color,float factor) {
        return color&0x00ffffff | Math.round((color>>>24)*factor)<<24;
    }

    static float cloudTime(float seconds) { return seconds*.42f; }

    static void reentry(float seconds,float aspect,float top,LaunchCinema.Destination planet,float entry) {
        float t=seconds-3.2f;
        boolean flare=planet.molten();
        float rise=LaunchCinema.ramp(seconds,3.2f,4.22f);
        float line=-1.09f+.46f*rise+1.01f*entry+1.8f*top;
        float curve=.19f*(1-entry);
        var b=colors();
        int sky=alpha(flare ? 0xff36152d : 0xff0b1b2f,entry);
        int horizon=flare ? 0xffffb677 : 0xffcce2ec;
        int land=flare ? 0xff591d37 : 0xff1a2636;
        int rim=flare ? 0xffffcb6f : 0xffffdfa0;
        int scatter=flare ? 0x90ff481a : 0x60f17632;
        for(int i=0;i<64;i++) {
            float x=i/32f-1,x2=x+1/32f;
            float y=line-curve*x*x,y2=line-curve*x2*x2;
            strip(b,x,y,x2,y2,2.15f-1.38f*entry,alpha(horizon,entry),sky);
            float depth=.52f+1.12f*entry+1.8f*top;
            strip(b,x,y,x2,y2,-depth,flare ? 0xfff36838 : 0xff697784,land);
            strip(b,x,y,x2,y2,-depth,alpha(horizon,entry),land&0xffffff);
            strip(b,x,y,x2,y2,.24f,alpha(scatter,1-entry),scatter&0xffffff);
            strip(b,x,y,x2,y2,-.018f,alpha(rim,1-entry),rim&0xffffff);
        }
        halo(b,aspect,-.68f,line+.11f,.92f,alpha(flare?0xb5ff6d31:0x8fffe7b2,entry));
        BufferUploader.drawWithShader(b.buildOrThrow());

        // Reuse the star map's own equirectangular mineral surface on a curved horizon.
        // Distance haze blends the far edge. Cloud decks move independently of the ground.
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0,planet.surface());
        b=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
        float drift=cloudTime(t);
        for(int i=0;i<48;i++) {
            float x=i/24f-1,x2=(i+1)/24f-1;
            for(int j=0;j<16;j++) {
                float depth=j/16f,next=(j+1)/16f;
                ground(b,x,depth,line,curve,entry,drift,aspect,planet);
                ground(b,x2,depth,line,curve,entry,drift,aspect,planet);
                ground(b,x2,next,line,curve,entry,drift,aspect,planet);
                ground(b,x,next,line,curve,entry,drift,aspect,planet);
            }
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
        if (entry<=0) return;
        RenderSystem.setShaderTexture(0,LaunchCinema.CLOUD);
        b=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
        int tint=flare ? 0xffcf98 : 0xe5f1ff;
        for (int layer=0;layer<3;layer++) {
            float base=.44f+layer*.19f;
            float phase=(drift*(.17f+.1f*layer)+layer*.31f)%1;
            float size=layer==0 ? base : base*(1-.55f*phase);
            float opacity=entry*(layer==0 ? .90f : .82f*(float)Math.sin(Math.PI*phase));
            float horizonY=line+layer*.15f;
            float bound=Math.min(1,horizonY);
            for (int j=0;j<36;j++) {
                float y1=-1+(bound+1)*j/36, y2=-1+(bound+1)*(j+1)/36;
                row(b,y1,horizonY,aspect,size,opacity,drift,layer,tint,false);
                row(b,y2,horizonY,aspect,size,opacity,drift,layer,tint,true);
            }
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
        b=colors();
        float pulse=(float)Math.sin(36*t)*.018f+(float)Math.cos(19*t)*.014f;
        float tilt=entry*LaunchCinema.inclination(top);
        float wx=-(float)Math.sin(tilt)/aspect, wy=(float)Math.cos(tilt);
        halo(b,aspect,-.14f*wx*(1-top),-.14f*wy*(1-top),.65f+pulse,alpha(0x72ff6328,entry));
        halo(b,aspect,-.22f*wx*(1-top),-.22f*wy*(1-top),.41f+pulse,alpha(0xbfff9941,entry));
        for (int i=0;i<110;i++) {
            Star p=STARS[i];
            float age=(t*(1.4f+1.8f*p.intensity)+p.y+1)%1;
            float travel=age*2.7f-1.35f;
            float x=p.x*(2+1.8f/aspect)+wx*travel, y=wy*travel;
            float radial=.14f+age*1.52f;
            x+=(X[i%64]*radial/aspect-x)*top;
            y+=(Y[i%64]*radial-y)*top;
            float length=.038f+p.intensity*.21f;
            float dx=length*((1-top)*wx+top*X[i%64]/aspect), dy=length*((1-top)*wy+top*Y[i%64]);
            float w=.0008f+.0018f*p.intensity;
            int c=0xffe8c3|((int)(entry*125*Math.sin(age*Math.PI))<<24);
            b.addVertex(x,y,0).setColor(c);
            b.addVertex(x+w,y-w,0).setColor(c);
            b.addVertex(x+dx+w,y+dy-w,0).setColor(0x00ffe8c3);
            b.addVertex(x+dx,y+dy,0).setColor(0x00ffe8c3);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    private static void ground(BufferBuilder b,float x,float depth,float line,float curve,
                               float entry,float drift,float aspect,LaunchCinema.Destination planet) {
        float edge=line-curve*x*x;
        float y=edge-depth*(1+edge);
        float span=(.24f-.095f*entry)/(1+depth*.85f);
        float u=planet.u()+x*aspect*span+.012f*drift;
        float v=planet.v()+(depth-.55f)*(.38f-.12f*entry)-.019f*drift;
        float haze=LaunchCinema.ramp(depth,.01f,.38f);
        int color=0xffffff | Math.round(haze*(211-135*entry))<<24;
        b.addVertex(x,y,0).setUv(u,v).setColor(color);
    }

    private static void row(BufferBuilder b,float y,float horizon,float aspect,float size,float opacity,
                            float time,int layer,int tint,boolean reverse) {
        float d=horizon-y;
        float near=size/(.39f+d);
        float u=(.074f+layer*.055f)*time+layer*.67f;
        float v=near*2.65f-time*(.14f+layer*.29f);
        float offset=near*aspect*(reverse ? -1 : 1);
        int color=tint|((int)(opacity*255*LaunchCinema.ramp(d,0,.32f))<<24);
        b.addVertex(reverse?1:-1,y,0).setUv(u-offset,v).setColor(color);
        b.addVertex(reverse?-1:1,y,0).setUv(u+offset,v).setColor(color);
    }

    static void fade(float alpha) {
        var b=colors();
        int mask=(int)(alpha*255)<<24;
        rect(b,-1,-1,2,2,mask,mask);
        BufferUploader.drawWithShader(b.buildOrThrow());
    }
}
