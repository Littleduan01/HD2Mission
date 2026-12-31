package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.starmap.StarCatalog;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.util.Optional;

/** Fullscreen scene with a wall clock supplied by the launch session. No live level, entity or player needed. */
@EventBusSubscriber(modid=HD2Mission.MOD_ID, value=Dist.CLIENT)
public final class LaunchCinema {
    public static final ResourceLocation HULL = asset("ss_liberty.png");
    static final ResourceLocation CLOUD = asset("atmosphere.png");
    private static final ResourceLocation BASALT=asset("basalt.png"), EMBER=asset("ember.png");
    private static CinemaModel model;
    private static boolean failed;
    private static final Matrix4f IDENTITY_MAT = new Matrix4f();
    private static final Matrix4f SCENE_PROJECTION = new Matrix4f();
    private static final Matrix4f SAVED_PROJECTION = new Matrix4f();
    private static final Vector3f ZERO_VEC = new Vector3f();

    private LaunchCinema() {}

    /** Read-only shared access to the loaded SS Liberty mesh for closed-hull orbit & warp rendering. */
    public static CinemaModel hullModel() { return model; }

    /** Snapshot only the chosen display data. The terminal session is gone during transfer. */
    public record Destination(ResourceLocation surface,boolean molten,float u,float v) {
        static Destination from(StarCatalog.Planet planet,StarCatalog.Mission point) {
            String skin=planet.appearance();
            ResourceLocation surface=switch (skin) {
                case "basalt" -> BASALT;
                case "ember" -> EMBER;
                default -> ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID,"textures/starmap/"+skin+".png");
            };
            return new Destination(surface,"ember".equals(skin),
                    (float)(.5+point.lon()/360),(float)(.5-point.lat()/180));
        }
    }

    private static ResourceLocation asset(String file) {
        return ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "launch/"+file);
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Optional<CinemaModel>>() {
            @Override protected Optional<CinemaModel> prepare(ResourceManager manager, ProfilerFiller profiler) {
                try (var stream=manager.open(asset("liberty.bin"))) {
                    return Optional.of(new CinemaModel(stream));
                } catch (IOException | RuntimeException e) {
                    HD2Mission.logger().error("Cannot read Liberty flight mesh",e);
                    return Optional.empty();
                }
            }

            @Override protected void apply(Optional<CinemaModel> scene, ResourceManager manager, ProfilerFiller profiler) {
                release();
                failed=false;
                model=scene.orElse(null);
            }
        });
    }

    @SubscribeEvent
    public static void preload(LevelEvent.Load event) {
        if (!(event.getLevel() instanceof net.minecraft.client.multiplayer.ClientLevel level)
                || !level.dimension().location().getPath().startsWith("hd2deck_r31_")) return;
        var textures=Minecraft.getInstance().getTextureManager();
        textures.preload(HULL, Util.backgroundExecutor());
        textures.preload(CLOUD, Util.backgroundExecutor());
        textures.preload(BASALT, Util.backgroundExecutor());
        textures.preload(EMBER, Util.backgroundExecutor());
        // Pre-upload all 21 ship/pod VBOs while standing on the Destroyer so frame 0 of LaunchCinema has zero hitch.
        if (model!=null) {
            RenderSystem.recordRenderCall(() -> {
                if (model!=null) model.preloadBuffers();
            });
        }
    }

    public static void release() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(LaunchCinema::release);
        } else {
            if (model!=null) model.release();
            CinemaSky.release();
        }
    }

    static float ramp(float t, float start, float end) {
        float f=Math.clamp((t-start)/(end-start),0,1);
        return f*f*(3-2*f);
    }

    // The launch clip is in the moving vessel's frame. Keep its forward velocity on the
    // released pod as well, including the interval when its tail is still in the sleeve.
    static float shipX(float seconds) {
        return 41f*(seconds-2.85f);
    }

    // Once clear of the ship, push in on the same shell. The five-second clock
    // remains the transfer gate, but is no longer a cut in the image.
    static float entryBlend(float seconds) {
        return ramp(seconds,4.22f,5f);
    }

    private static Matrix4f departure(Vector3f center, float t, float aspect, Matrix4f projection) {
        float x=shipX(t);
        float target=ramp(t,1.75f,3.30f);
        float zoom=ramp(t,1.4f,3.45f);
        float wide=Math.max(.225f,.47f/aspect);
        float close=.025f*Math.max(1,.64f/aspect);
        float half=wide*(float)Math.pow(close/wide,zoom);
        float blend=entryBlend(t);
        if (blend>0) {
            float dx=144-x-center.x, dy=-160-center.y, dz=252-center.z;
            float horizontal=(float)Math.hypot(dx,dz);
            float range=(float)Math.hypot(horizontal,dy);
            float pitch=(float)Math.atan2(dy,horizontal);
            float yaw=-(float)Math.atan2(dx,dz);
            // Interpolate the visible half-height at the pod, not the FOV and distance
            // separately. Otherwise a long-lens to wide-lens change briefly shrinks it.
            float inverse=(1-blend)/range+blend/entryDistance(aspect);
            float span=(1-blend)*range*half+blend*entryDistance(aspect)*(float)Math.tan(.34);
            float tilt=pitch+(.13f-pitch)*blend;
            float spin=yaw+(.43f+.24f*(t-5)-yaw)*blend;
            projection.setPerspective(2*(float)Math.atan(span*inverse),aspect,.1f,800);
            return centered(center,1/inverse,blend*inclination(0),tilt,spin);
        }
        projection.setPerspective(2*(float)Math.atan(half),aspect,1,800);
        return new Matrix4f().setLookAt(144,-160,252,3+(x+center.x-3)*target,
                4+(center.y-4)*target,center.z*target,0,1,0).translate(x,0,0);
    }

    // Positive screen-space roll points the nose down and to the right. Keep the horizon level.
    static float inclination(float top) {
        return (float)Math.toRadians(27)*(1-top);
    }

    private static float entryDistance(float aspect) {
        return 12.8f*Math.max(1,.62f/aspect);
    }

    private static Matrix4f centered(Vector3f center,float distance,float roll,float pitch,float yaw) {
        return new Matrix4f().translation(0,0,-distance)
                .rotateZ(roll).rotateX(pitch).rotateY(yaw)
                .translate(-center.x,-center.y,-center.z);
    }

    private static Matrix4f descent(Vector3f center, float t, float top, float aspect, Matrix4f projection) {
        projection.setPerspective(.68f,aspect,.1f,800);
        float distance=entryDistance(aspect)-2.6f*top*Math.max(1,.62f/aspect);
        float spin=.43f+t*.24f;
        // Pitching the camera in its own coordinate frame avoids the pole flip of a lookAt straight down.
        return centered(center,distance,inclination(top),.13f+1.44f*top,spin);
    }

    private static void scene(float aspect, int bay, int activeBaysMask, int squadCount,
                              float seconds, float handoff, Destination planet, int height) {
        boolean falling=seconds>=5;
        float t=Math.max(0,seconds-5);
        float clip=Math.clamp(seconds-1.2f,0,3.8f);
        // The last second of turbulence is continued without replaying ignition or reopening the ship.
        float flame=falling ? 2.8f+Math.abs(1-t%2) : clip;
        float top=ramp(handoff,0,.84f);

        Vector3f center=model==null ? ZERO_VEC : model.pose(bay,clip,flame);
        Matrix4f projection=SCENE_PROJECTION.identity();
        Matrix4f view=falling ? descent(center,t,top,aspect,projection)
                : departure(center,seconds,aspect,projection);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1,1,1,1);
        RenderSystem.setProjectionMatrix(IDENTITY_MAT, VertexSorting.ORTHOGRAPHIC_Z);
        float blend=entryBlend(seconds);
        if (blend<1) CinemaSky.orbit(seconds,aspect,height,view,projection);
        if (seconds>3.2f) CinemaSky.reentry(seconds,aspect,top,planet,blend);
        if (model!=null) {
            RenderSystem.depthMask(true);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT,Minecraft.ON_OSX);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableBlend();
            RenderSystem.setShaderTexture(0,HULL);
            model.drawMulti(view,projection,falling,bay,activeBaysMask,squadCount,clip,flame,t);
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT,Minecraft.ON_OSX);
        }
        if (handoff>.60f) {
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            CinemaSky.fade(ramp(handoff,.60f,1));
        }
    }

    public static void render(GuiGraphics gui, int bay, double seconds, float handoff, Destination planet) {
        render(gui, bay, 1 << Math.clamp(bay, 0, 3), 1, seconds, handoff, planet);
    }

    public static void render(GuiGraphics gui, int bay, int activeBaysMask, int squadCount,
                              double seconds, float handoff, Destination planet) {
        if (!Double.isFinite(seconds) || !Float.isFinite(handoff) || failed || gui.guiHeight()<1) return;
        gui.flush();
        int sampler=RenderSystem.getShaderTexture(0);
        var shader=RenderSystem.getShader();
        var sorting=RenderSystem.getVertexSorting();
        SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
        float[] sc=RenderSystem.getShaderColor();
        float cr=sc[0], cg=sc[1], cb=sc[2], ca=sc[3];
        var view=RenderSystem.getModelViewStack();
        view.pushMatrix();
        try {
            view.identity();
            RenderSystem.applyModelViewMatrix();
            scene((float)gui.guiWidth()/gui.guiHeight(),bay,activeBaysMask,squadCount,(float)seconds,handoff,planet,
                    Minecraft.getInstance().getWindow().getHeight());
        } catch (RuntimeException ex) {
            failed=true;
            HD2Mission.logger().error("Liberty cinematic disabled until resource reload",ex);
        } finally {
            VertexBuffer.unbind();
            RenderSystem.setShaderTexture(0,sampler);
            RenderSystem.setShaderColor(cr,cg,cb,ca);
            RenderSystem.setShader(() -> shader);
            RenderSystem.setProjectionMatrix(SAVED_PROJECTION,sorting);
            view.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.enableCull();
        }
    }
}
