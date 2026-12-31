package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.io.IOException;

/** Paired R3.1 warning beacons suspended from the two andesite rails. No spawned entities or light blocks. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID, value=Dist.CLIENT)
public final class DeckBeacons {
    private static final int SIDES=20;
    private static final float[] X=new float[SIDES+1], Z=new float[SIDES+1];
    private static ShaderInstance shader;
    private static TextureTarget light;
    static {
        for (int i=0;i<=SIDES;i++) {
            X[i]=(float)Math.cos(i*2*Math.PI/SIDES);
            Z[i]=(float)Math.sin(i*2*Math.PI/SIDES);
        }
    }
    private DeckBeacons() {}

    @SubscribeEvent
    public static void load(RegisterShadersEvent event) {
        release();
        shader=null;
        ResourceProvider files=id -> event.getResourceProvider().getResource(
                id.getNamespace().equals(HD2Mission.MOD_ID) && id.getPath().startsWith("shaders/core/deck_beacon.")
                ? id.withPath(id.getPath().replace("shaders/core/deck_beacon.","launch/beacon.")) : id);
        try {
            event.registerShader(new ShaderInstance(files,
                    ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"deck_beacon"),
                    DefaultVertexFormat.POSITION_TEX), program -> shader=program);
        } catch (IOException | RuntimeException e) {
            HD2Mission.logger().warn("[Launch] Beacon surface projection unavailable",e);
        }
    }

    @SubscribeEvent
    public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        if (event.getConnection() == null || !event.getConnection().isConnected()) {
            if (RenderSystem.isOnRenderThread()) release();
            else RenderSystem.recordRenderCall(DeckBeacons::release);
        }
    }

    private static void release() {
        if (light==null) return;
        light.destroyBuffers();
        light=null;
        Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
    }

    public static void render(RenderLevelStageEvent event,double seconds) {
        boolean on=seconds>=0 && seconds<=3.05;
        Vec3 eye=event.getCamera().getPosition();
        if (eye.distanceToSqr(42.5,80.55,13.5)>48*48) return;
        float angle=(float)(.48+Math.max(0,seconds)*Math.PI*1.56);
        float dx=(float)Math.sin(angle), dz=(float)Math.cos(angle);
        var previous=RenderSystem.getShader();
        int texture=RenderSystem.getShaderTexture(0);
        float[] tint=RenderSystem.getShaderColor().clone();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            var mesh=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            for (int sign:new int[]{-1,1}) {
                Matrix4f m=new Matrix4f(event.getModelViewMatrix()).translate((float)(42.5+10*sign-eye.x),
                        (float)(80.55-eye.y),(float)(13.5-eye.z));
                body(mesh,m,on,-sign*dx,dz);
            }
            BufferUploader.drawWithShader(mesh.buildOrThrow());
            if (on && shader!=null) {
                try { sweep(event,eye,dx,dz); }
                catch (RuntimeException e) {
                    shader=null;
                    release();
                    HD2Mission.logger().warn("[Launch] Beacon sweep disabled until resource reload",e);
                } finally { Minecraft.getInstance().getMainRenderTarget().bindWrite(true); }
            }
        } finally {
            RenderSystem.setShader(() -> previous);
            RenderSystem.setShaderTexture(0,texture);
            RenderSystem.setShaderColor(tint[0],tint[1],tint[2],tint[3]);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void sweep(RenderLevelStageEvent event,Vec3 eye,float dx,float dz) {
        var main=Minecraft.getInstance().getMainRenderTarget();
        if (main.getDepthTextureId()<=0 || main.width<2 || main.height<2) return;
        // Never sample a texture that is attached to the current draw framebuffer.
        int w=(main.width+1)/2, h=(main.height+1)/2;
        if (light==null || light.width!=w || light.height!=h) {
            release();
            light=new TextureTarget(w,h,false,Minecraft.ON_OSX);
            light.setFilterMode(GL11.GL_LINEAR);
        }
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(() -> shader);
        light.bindWrite(true);
        RenderSystem.setShaderTexture(0,main.getDepthTextureId());
        shader.safeGetUniform("ToWorld").set(new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix()).invert());
        shader.safeGetUniform("Origin").set((float)(eye.x-42.5),(float)eye.y,(float)eye.z);
        shader.safeGetUniform("Aim").set(dx,dz,0f);
        quad();
        main.bindWrite(true);
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_COLOR,GL11.GL_ZERO,GL11.GL_ONE);
        RenderSystem.setShaderTexture(0,light.getColorTextureId());
        shader.safeGetUniform("Aim").set(dx,dz,1f);
        quad();
    }

    private static void quad() {
        var b=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        b.addVertex(-1,-1,0).setUv(0,0);
        b.addVertex(1,-1,0).setUv(1,0);
        b.addVertex(1,1,0).setUv(1,1);
        b.addVertex(-1,1,0).setUv(0,1);
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    private static void body(BufferBuilder b, Matrix4f m, boolean on, float dx, float dz) {
        // Rail plate, strut, stepped iron retaining rings, rotating Fresnel optic, lower cap and guard cage.
        ring(b,m,1.39f,1.98f,.44f,.44f,0x394553);
        ring(b,m,1.38f,1.39f,0,.44f,0x1d2731);
        ring(b,m,.63f,1.39f,.17f,.17f,0x455062);
        ring(b,m,.53f,.65f,.47f,.25f,0x4c5b6e);
        ring(b,m,.37f,.53f,.53f,.53f,0x2c3849);
        ring(b,m,.34f,.38f,.51f,.53f,0x9da7aa);
        ring(b,m,.33f,.34f,.42f,.51f,0x212d3a);
        for (int i=0;i<SIDES;i++) {
            float d=Math.abs(dx*(X[i]+X[i+1])*.5f+dz*(Z[i]+Z[i+1])*.5f);
            float center=(float)Math.pow(d,9);
            int amber=on ? rgb(255,83+164*center,4+151*center) : rgb(83+15*d,43+10*d,15);
            int edge=on ? rgb(245,52+110*center,4) : 0x4c260d;
            span(b,m,i,-.34f,-.22f,.39f,.44f,edge);
            span(b,m,i,-.22f,.22f,.44f,.44f,amber);
            span(b,m,i,.22f,.34f,.44f,.4f,edge);
            if (i%5==0) span(b,m,i,-.39f,.36f,.481f,.481f,0x28303a);
        }
        ring(b,m,-.39f,-.34f,.51f,.51f,0x778490);
        ring(b,m,-.51f,-.39f,.42f,.51f,0x28333d);
        ring(b,m,-.52f,-.51f,0,.42f,0x151f28);
        ring(b,m,-.56f,-.53f,0,.27f,on ? 0xffb523 : 0x462a11);
    }

    private static void ring(BufferBuilder b,Matrix4f m,float low,float high,float r,float s,int color) {
        for (int i=0;i<SIDES;i++) {
            float l=.73f+.25f*Z[i]-.07f*X[i];
            span(b,m,i,low,high,r,s,rgb((color>>16)*l,(color>>8&255)*l,(color&255)*l));
        }
    }

    private static int rgb(float r,float g,float b) {
        return 0xff000000|((int)r<<16)|((int)g<<8)|(int)b;
    }

    private static void span(BufferBuilder b,Matrix4f m,int i,float y,float top,float r,float s,int color) {
        int c=color|0xff000000;
        b.addVertex(m,X[i]*r,y,Z[i]*r).setColor(c);
        b.addVertex(m,X[i+1]*r,y,Z[i+1]*r).setColor(c);
        b.addVertex(m,X[i+1]*s,top,Z[i+1]*s).setColor(c);
        b.addVertex(m,X[i]*s,top,Z[i]*s).setColor(c);
    }
}