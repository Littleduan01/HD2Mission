package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.myhd2.hd2mission.launch.Bays;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;

import static com.myhd2.hd2mission.client.launch.BoardMotion.smooth;
import static java.lang.Math.*;

/** Additional clamp shoes, rail lights and pressure relief for one R3.1 mount.
 * Time and the jet index determine every sample. No client particles survive a cut. */
final class BayEjection {
    private static final double TAU = 2 * PI;
    private static final int YELLOW = 0xffd52d;
    private static final int WHITE = 0xf7ffff;
    private static final int COOL = 0xbbd5e6;
    private static final int MIST_SIDES = 5;
    private static final int LAMP_SEGMENTS = 48;
    private static final int FIN_ARC_STEPS = 8;
    private static final int FIN_LEN_STEPS = 6;
    private static final int MIST_PUFFS_PER_VENT = 18;
    private static final double[] MIST_COS = new double[MIST_SIDES + 1];
    private static final double[] MIST_SIN = new double[MIST_SIDES + 1];
    private static final double[] MIST_A3 = new double[MIST_SIDES + 1];
    private static final Matrix4f SCRATCH_BASE = new Matrix4f();
    private static final Matrix4f SCRATCH_MOUNT = new Matrix4f();
    private static final Matrix4f SCRATCH_SHOE = new Matrix4f();
    private static final Matrix4f SCRATCH_VENT = new Matrix4f();
    private static final Matrix4f SCRATCH_CLOUD = new Matrix4f();
    private static final Quaternionf SCRATCH_FACE = new Quaternionf();
    static {
        for (int i = 0; i <= MIST_SIDES; i++) {
            double a = TAU * i / MIST_SIDES;
            MIST_COS[i] = cos(a);
            MIST_SIN[i] = sin(a);
            MIST_A3[i] = 3.0 * a;
        }
    }

    private BayEjection() {}

    static Vec3 jolt(double t) {
        if (t < 1.30) return Vec3.ZERO;
        double clamp = smooth(t, 1.56, 1.64);
        double latch = max(0, t - 1.61);
        double impulse = max(0, t - 2.04);
        double shock = exp(-7.1 * impulse);
        double hammer = sin(latch * 76) * exp(-19 * latch);
        double down = smooth(impulse, 0, .082);
        double recover = smooth(impulse, .082, .245);
        return new Vec3(.025 * hammer + .102 * shock * sin(impulse * 91),
                -.035 * clamp - .041 * hammer - .376 * down + .305 * recover
                        + .103 * down * shock * sin((impulse - .082) * 62),
                .062 * shock * sin(impulse * 120));
    }

    static void render(RenderLevelStageEvent event, int bay, double seconds) {
        if (bay < 0 || bay >= 4) return;
        renderAll(event, 1 << bay, seconds);
    }

    /** Batches all active bays into 2 draw calls (solid + glow) and <25k total vertices for 4-player launch. */
    static void renderAll(RenderLevelStageEvent event, int activeBaysMask, double seconds) {
        int mask = activeBaysMask & 0xF;
        if (seconds < 0 || seconds > 3 || mask == 0) return;
        Vec3 camPos = event.getCamera().getPosition();
        Vec3 kick = jolt(seconds);
        var shader = RenderSystem.getShader();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferBuilder solid = batch();
            for (int bay = 0; bay < 4; bay++) {
                if ((mask & (1 << bay)) == 0) continue;
                Vec3 offset = Bays.center(bay).subtract(camPos);
                Vec3 front = Bays.front(bay);
                float yaw = (float)atan2(front.x, front.z);
                Matrix4f mount = SCRATCH_MOUNT.set(event.getModelViewMatrix())
                        .translate((float)offset.x, (float)offset.y, (float)offset.z)
                        .rotateY(yaw)
                        .translate((float)kick.x, (float)kick.y, (float)kick.z);
                clamps(solid, mount, seconds);
            }
            draw(solid);

            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            BufferBuilder glow = batch();
            for (int bay = 0; bay < 4; bay++) {
                if ((mask & (1 << bay)) == 0) continue;
                Vec3 offset = Bays.center(bay).subtract(camPos);
                Vec3 front = Bays.front(bay);
                float yaw = (float)atan2(front.x, front.z);
                Matrix4f base = SCRATCH_BASE.set(event.getModelViewMatrix())
                        .translate((float)offset.x, (float)offset.y, (float)offset.z).rotateY(yaw);
                Matrix4f mount = SCRATCH_MOUNT.set(base).translate((float)kick.x, (float)kick.y, (float)kick.z);
                Quaternionf face = SCRATCH_FACE.rotationY(-yaw).mul(event.getCamera().rotation());
                lamps(glow, mount, seconds);
                if (seconds > 2.04) {
                    for (int i = 0; i < 8; i++) {
                        int pair = i / 2;
                        double angle = (i % 2 == 0 ? -1 : 1) * (3.5 - pair) * PI / 4;
                        jet(glow, base, face, angle, seconds - 2.04, i, kick.y);
                    }
                }
            }
            draw(glow);
        } finally {
            RenderSystem.setShader(() -> shader);
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
        }
    }

    private static BufferBuilder batch() {
        return Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
    }

    private static void draw(BufferBuilder b) {
        var vertices = b.build();
        if (vertices != null) BufferUploader.drawWithShader(vertices);
    }

    private static void v(BufferBuilder b, Matrix4f m, double x, double y, double z, int rgb, double opacity) {
        b.addVertex(m, (float)x, (float)y, (float)z)
                .setColor(rgb | (int)(255 * Math.clamp(opacity, 0, 1)) << 24);
    }

    /** Hydraulic shoes slide over the twelve lid sectors in three opposing pairs. */
    private static void clamps(BufferBuilder b, Matrix4f m, double t) {
        for (int i = 0; i < 6; i++) {
            Matrix4f shoe = SCRATCH_SHOE.set(m).rotateY((float)(i * TAU / 6));
            double phase = t - (i % 3) * .032;
            double drive = smooth(phase, 1.30, 1.54);
            double squeeze = smooth(phase, 1.51, 1.585);
            double y = 1.84 - .30 * (1 - smooth(t, 0, .22)) - .07 * squeeze;
            block(b, shoe, .29, 1.28, y, 2.14, 2.49, 0x556579, 0x24303f);
            block(b, shoe, .21, y, y + .035, 2.27, 2.42, 0x8394a3, 0x36475a);
            double tip = 2.04 - .57 * drive;
            block(b, shoe, .135, y, y + .10, tip + .125, 2.31, 0x99a4ad, 0x475b6e);
            block(b, shoe, .248, y - .034, y + .155, tip, tip + .37, 0x455263, 0x182331);
            block(b, shoe, .191, y + .155, y + .179, tip + .058, tip + .148, 0xffcb25, 0xb07612);
            block(b, shoe, .145, y + .155, y + .182, tip + .216, tip + .287,
                    squeeze > .5 ? 0xfff09a : 0x98a6b9, 0x454f5e);
        }
    }

    private static void block(BufferBuilder b, Matrix4f m, double x, double l, double h,
                              double near, double far, int top, int edge) {
        v(b,m,-x,h,near,top,1); v(b,m,x,h,near,top,1); v(b,m,x,h,far,top,1); v(b,m,-x,h,far,top,1);
        for (int sign = -1; sign <= 1; sign += 2) {
            double p = sign * x, z = sign < 0 ? near : far;
            v(b,m,p,l,near,edge,1); v(b,m,p,h,near,edge,1); v(b,m,p,h,far,edge,1); v(b,m,p,l,far,edge,1);
            v(b,m,-x,l,z,edge,1); v(b,m,-x,h,z,edge,1); v(b,m,x,h,z,edge,1); v(b,m,x,l,z,edge,1);
        }
    }

    private static void lamps(BufferBuilder b, Matrix4f m, double t) {
        double pulse = .82 + .18 * sin(13 * t);
        double flash = exp(-8 * abs(t - 2.09));
        for (int i = 0; i < LAMP_SEGMENTS; i++) {
            double a = i * TAU / LAMP_SEGMENTS, z = a + TAU / LAMP_SEGMENTS;
            double light = smooth(t, i * .0052, .16 + i * .0052) *
                    (pulse + .45 * flash - .27 * smooth(t, 2.32, 3));
            if (i % 3 != 2) {
                band(b,m,a,z,1.775,1.665,1.775,1.865,YELLOW,light,YELLOW,light);
                band(b,m,a,z,1.78,1.715,1.78,1.778,0xfffac0,light,0xffef74,light);
            }
            band(b,m,a,z,1.77,1.25,1.77,1.77,YELLOW,0,YELLOW,.46*light);
            band(b,m,a,z,1.77,1.77,1.77,2.29,YELLOW,.59*light,YELLOW,0);
            band(b,m,a,z,1.77,1.77,2.12+.61*flash,1.86,YELLOW,.39*light,YELLOW,0);
            if (flash > .02)
                band(b,m,a,z,1.83,1.85,1.88,2.85,WHITE,.48*flash,0xe3f3ff,0);
        }
    }

    private static void band(BufferBuilder b, Matrix4f m, double a, double c, double y1, double r1,
                             double y2, double r2, int rgb, double v1, int hue, double v2) {
        v(b,m,r1*sin(a),y1,r1*cos(a),rgb,v1); v(b,m,r1*sin(c),y1,r1*cos(c),rgb,v1);
        v(b,m,r2*sin(c),y2,r2*cos(c),hue,v2); v(b,m,r2*sin(a),y2,r2*cos(a),hue,v2);
    }

    /** Eight curved fins with expanding cross sections, an incandescent white
     * pressure core, and a turbulent skirt that breaks away from the vent. */
    private static void jet(BufferBuilder b, Matrix4f base, Quaternionf face, double a,
                            double elapsed, int index, double recoil) {
        double age = elapsed - .025 * hash(index * 811);
        if (age <= 0) return;
        double strength = 1 - smooth(age, .22, .72);
        double height = (cos(a) > .65 ? 1.62 : 2.69) + .54 * hash(index * 57 + 7);
        double r = 2.23;
        Matrix4f vent = SCRATCH_VENT.set(base).rotateY((float)a).translate(0, (float)(1.62+recoil), (float)r);
        if (strength > 0) {
            double reach = 1 - pow(1 - min(age / .165, 1), 2);
            double invLen = 1.0 / FIN_LEN_STEPS;
            for (int j = 0; j < FIN_ARC_STEPS; j++) {
                double arc = TAU * j / FIN_ARC_STEPS, next = TAU * (j+1) / FIN_ARC_STEPS;
                for (int k = 0; k < FIN_LEN_STEPS; k++) {
                    double p = k * invLen, q = (k+1) * invLen;
                    fin(b,vent,p,arc,reach,height,strength,age,index);
                    fin(b,vent,q,arc,reach,height,strength,age,index);
                    fin(b,vent,q,next,reach,height,strength,age,index);
                    fin(b,vent,p,next,reach,height,strength,age,index);
                }
            }
        }
        double sinA = sin(a), cosA = cos(a), sin4A = sin(4 * a);
        for (int n = 0; n < MIST_PUFFS_PER_VENT; n++) {
            int key = index * 1000 + n * 11;
            double birth = .57 * pow(hash(key + 1), 1.8);
            double life = .48 + .68 * hash(key + 2);
            double u = (age - birth) / life;
            if (u < 0 || u >= 1) continue;
            double rise = 1 - pow(1-u, 3);
            double swirl = 7 * u + TAU * hash(key + 3);
            double radius = (.075 + .64 * rise) * hash(key + 4);
            double lateral = radius * sin(swirl) + .36 * u * sin4A;
            double dist = r + (.43 + 1.44 * hash(key + 5)) * rise + .71 * rise * rise
                    + radius * cos(swirl);
            double y = 1.55 + recoil * (1-rise) + height * rise * (.39 + .63 * hash(key + 6))
                    + .17 * sin(swirl * 2) * rise;
            double size = (.11 + .76 * rise) * (.56 + hash(key + 7));
            double alpha = (.19 + .32 * hash(key + 8)) * smooth(u,0,.054)
                    * (1-smooth(u,.15,1)) * (1-.49*birth);
            Matrix4f cloud = SCRATCH_CLOUD.set(base).translate((float)(sinA*dist + cosA*lateral),
                    (float)y, (float)(cosA*dist - sinA*lateral)).rotate(face)
                    .rotateZ((float)(swirl*.45));
            mist(b, cloud, size, alpha, key, u);
        }
    }

    private static void fin(BufferBuilder b, Matrix4f m, double u, double angle, double reach,
                            double height, double pressure, double age, int index) {
        double curl = sin(15*u - age*28 + index);
        double width = (.105 + .335 * sin(PI * pow(u,.77))) * (1-.87*u) * (.95 + .15*curl);
        double x = width * sin(angle) + .098 * curl * u;
        double z = reach * (1.88 * u - .61 * u*u) + width * cos(angle) * (1.2 + .48 * u);
        double y = height * u * reach * (1 + .07 * sin(3*angle + index) * u);
        double opacity = pressure * (1 - smooth(u,.24,1)) * (.78 - .29*u + .12*curl);
        v(b,m,x,y,z,u < .32 ? WHITE : 0xdaebf7,opacity);
    }

    /** Irregular soft billows, with a dense interior and a zero-alpha perimeter. */
    private static void mist(BufferBuilder b, Matrix4f m, double size, double alpha, int seed, double u) {
        double phase = seed + u * 5;
        for (int i = 0; i < MIST_SIDES; i++) {
            double s = size * (1 + .17 * sin(MIST_A3[i] + phase));
            double t = size * (1 + .17 * sin(MIST_A3[i + 1] + phase));
            double x = MIST_COS[i] * s, y = MIST_SIN[i] * s, x2 = MIST_COS[i + 1] * t, y2 = MIST_SIN[i + 1] * t;
            v(b,m,0,0,0,WHITE,alpha);
            v(b,m,x*.39,y*.39,0,WHITE,alpha*.63);
            v(b,m,x2*.39,y2*.39,0,WHITE,alpha*.63);
            v(b,m,0,0,0,WHITE,alpha);
            v(b,m,x*.39,y*.39,0,WHITE,alpha*.63);
            v(b,m,x,y,0,COOL,0);
            v(b,m,x2,y2,0,COOL,0);
            v(b,m,x2*.39,y2*.39,0,WHITE,alpha*.63);
        }
    }

    private static double hash(int x) {
        x ^= x >>> 16;
        x *= 0x7feb352d;
        x ^= x >>> 15;
        x *= 0x846ca68b;
        return ((x ^ (x >>> 16)) & 0xffff) / 65535.0;
    }
}
