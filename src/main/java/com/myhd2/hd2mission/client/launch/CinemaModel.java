package com.myhd2.hd2mission.client.launch;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.InflaterInputStream;

/** Static geometry baked from the original BB project. Animated parents retain model-space pivots. */
public final class CinemaModel {
    public static final int CLOSED_HULL_FACES = 1913;
    private static final float RAD = (float)Math.PI / 180;
    // Facing the bow on deck, port appears on the RIGHT of the ventral drawing.
    // Port outer / inner, starboard inner / outer -> launch_04 / 02 / 01 / 03 (zero based below).
    private static final int[] CLIP = {3, 1, 0, 2};
    // The shutters finish opening at 1.45 s in all four clips. Accelerate only the
    // released shell, in the ship's frame, before its children inherit its matrix.
    private static final float RELEASE = 1.45f;
    private static final float STROKE = .18f;
    private static final float EXIT_BOOST = 42f;

    static float ejectionTravel(float time) {
        float elapsed = Math.max(0, time - RELEASE);
        // Constant acceleration in the barrel, then coast in addition to the baked descent.
        return EXIT_BOOST * (elapsed < STROKE ? .5f*elapsed*elapsed/STROKE : elapsed - .5f*STROKE);
    }
    private final Group[] groups;
    private final Group pod;
    private final Group slide;
    // Per-group bay index for ventral shutter doors (0..3), or -1 for hull/pod/plasma.
    private final int[] shutterBay;
    private final Matrix4f drawModelView = new Matrix4f();
    private final Matrix4f trailMatrix = new Matrix4f();
    private final Vector3f podCenter = new Vector3f();
    private VertexBuffer closedHullVbo;
    // Staggered trailing teammate Hellpod offsets behind the center local Hellpod during reentry.
    private static final float[][] REENTRY_TRAIL = {
            {-4.2f, 6.2f, -3.6f},
            {4.6f, 9.0f, -2.8f},
            {-1.4f, 13.2f, -6.0f}
    };

    public CinemaModel(InputStream source) throws IOException {
        Group flight = null;
        Group slideGroup = null;
        try (var in = new DataInputStream(new InflaterInputStream(source))) {
            if (in.readInt() != 0x4c494231 || in.readInt() != 21) throw new IOException("Invalid Liberty mesh");
            groups = new Group[21];
            shutterBay = new int[21];
            int faces = 0;
            for (int i=0; i<groups.length; i++) {
                String name = in.readUTF();
                int parent = in.readInt();
                if (parent >= i || (i==0 ? parent!=-1 : parent<0)) throw new IOException("Invalid hierarchy");
                var pivot = new Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
                int count = in.readInt();
                if (count<0 || count>4677-faces) throw new IOException("Invalid mesh size");
                faces += count;
                Group group = new Group(parent<0 ? null : groups[parent], pivot, count, in);
                groups[i] = group;
                if ("hellpod_flight".equals(name)) flight = group;
                if ("hellpod_slide".equals(name)) slideGroup = group;
                group.descending = group == flight || group.parent!=null && group.parent.descending;
                // Map shutter port_01..04 to bay index matching CLIP = {3, 1, 0, 2}:
                // port_04 -> clip 3 -> bay 0, port_02 -> clip 1 -> bay 1, port_01 -> clip 0 -> bay 2, port_03 -> clip 2 -> bay 3.
                shutterBay[i] = name.startsWith("port_04") ? 0
                        : name.startsWith("port_02") ? 1
                        : name.startsWith("port_01") ? 2
                        : name.startsWith("port_03") ? 3 : -1;
            }
            if (faces!=4677 || flight==null || in.read()!=-1) throw new IOException("Incomplete Liberty mesh");
        }
        pod = flight;
        slide = slideGroup;
    }

    Vector3f pose(int bay, float time, float flameTime) {
        int clip = CLIP[Math.clamp(bay,0,3)];
        for (Group group : groups) {
            boolean plasma = group.descending && group!=pod;
            group.evaluate(clip, plasma ? flameTime : time);
            if (group == pod) group.matrix.translate(0, -ejectionTravel(time), 0);
        }
        // The authored pivot is at the nose tip. The centre of the folded shell is 1.836 units above it.
        return pod.matrix.transformPosition(podCenter.set(pod.pivot).add(0,1.836f,0));
    }

    void preloadBuffers() {
        for (Group group : groups) {
            if (group.colors.length>0 && group.vbo==null) group.upload();
        }
    }

    void draw(Matrix4f view, Matrix4f projection, boolean fall) {
        var shader = GameRenderer.getPositionTexColorShader();
        if (shader == null) return;
        for (Group group : groups) {
            if (group.colors.length==0 || fall && !group.descending) continue;
            if (group.vbo == null) group.upload();
            group.vbo.bind();
            group.vbo.drawWithShader(drawModelView.set(view).mul(group.matrix), projection, shader);
        }
    }

    /**
     * Multi-pod exterior launch & multi-pod atmospheric reentry renderer:
     * - Exterior launch (!fall): opens ventral shutters for every occupied bay in activeBaysMask,
     *   draws the hull once, and drops one Hellpod from every occupied bay simultaneously.
     * - Reentry (fall): draws local player's Hellpod fixed at screen center, with (squadCount - 1)
     *   staggered teammate Hellpods trailing behind it.
     */
    void drawMulti(Matrix4f view, Matrix4f projection, boolean fall,
                   int localBay, int activeBaysMask, int squadCount,
                   float clipTime, float flameTime, float reentryTime) {
        int mask = activeBaysMask & 0xF;
        if (mask == 0) mask = 1 << Math.clamp(localBay, 0, 3);
        int count = Math.clamp(squadCount, 1, 4);
        if (count <= 1 && Integer.bitCount(mask) <= 1) {
            draw(view, projection, fall);
            return;
        }
        var shader = GameRenderer.getPositionTexColorShader();
        if (shader == null) return;

        if (!fall) {
            // 1. Evaluate & draw hull (group 0) and all 8 ventral shutters (open for active bays, closed for idle bays).
            groups[0].evaluate(0, clipTime);
            drawGroup(groups[0], view, projection, shader);
            for (int i = 1; i < groups.length; i++) {
                int sBay = shutterBay[i];
                if (sBay < 0) continue;
                boolean open = (mask & (1 << sBay)) != 0;
                groups[i].evaluate(CLIP[sBay], open ? clipTime : 0f);
                drawGroup(groups[i], view, projection, shader);
            }
            // 2. For every occupied bay, evaluate & draw its hellpod_slide + hellpod_flight + plasma children!
            for (int b = 0; b < 4; b++) {
                if ((mask & (1 << b)) == 0) continue;
                int clip = CLIP[b];
                float podFlame = flameTime + b * 0.17f;
                if (slide != null) {
                    slide.evaluate(clip, clipTime);
                    drawGroup(slide, view, projection, shader);
                }
                for (Group group : groups) {
                    if (!group.descending) continue;
                    boolean plasma = group != pod;
                    group.evaluate(clip, plasma ? podFlame : clipTime);
                    if (group == pod) group.matrix.translate(0, -ejectionTravel(clipTime), 0);
                    drawGroup(group, view, projection, shader);
                }
            }
            return;
        }

        // Atmospheric reentry (seconds >= 5):
        // 1. Local player's Hellpod stays centered exactly as posed.
        for (Group group : groups) {
            if (!group.descending) continue;
            drawGroup(group, view, projection, shader);
        }
        // 2. Draw (squadCount - 1) trailing teammate Hellpods staggered behind the center pod.
        int localClip = CLIP[Math.clamp(localBay, 0, 3)];
        int trailing = Math.min(REENTRY_TRAIL.length, count - 1);
        for (int k = 0; k < trailing; k++) {
            float[] off = REENTRY_TRAIL[k];
            float phase = reentryTime * 2.1f + k * 2.09f;
            float wobX = 0.22f * (float) Math.sin(phase);
            float wobY = 0.30f * (float) Math.cos(phase * 0.85f);
            float wobZ = 0.18f * (float) Math.sin(phase * 1.15f + 1.0f);
            float mateFlame = 2.8f + Math.abs(1f - ((reentryTime + 0.41f * (k + 1)) % 2f));
            for (Group group : groups) {
                if (!group.descending) continue;
                boolean plasma = group != pod;
                group.evaluate(localClip, plasma ? mateFlame : clipTime);
                if (group == pod) {
                    group.matrix.translate(0, -ejectionTravel(clipTime), 0);
                }
                trailMatrix.set(view)
                        .translate(off[0] + wobX, off[1] + wobY, off[2] + wobZ)
                        .mul(group.matrix);
                if (group.colors.length == 0) continue;
                if (group.vbo == null) group.upload();
                group.vbo.bind();
                group.vbo.drawWithShader(trailMatrix, projection, shader);
            }
        }
    }

    private void drawGroup(Group group, Matrix4f view, Matrix4f projection,
                           net.minecraft.client.renderer.ShaderInstance shader) {
        if (group.colors.length == 0) return;
        if (group.vbo == null) group.upload();
        group.vbo.bind();
        group.vbo.drawWithShader(drawModelView.set(view).mul(group.matrix), projection, shader);
    }

    /** Face count belonging strictly to the closed hull (excluding hellpod_flight and reentry plasma). */
    public int closedHullFaceCount() {
        int total = 0;
        for (Group group : groups) {
            if (!group.descending) total += group.colors.length;
        }
        return total;
    }

    /**
     * Draws ONLY the closed-bay SS Liberty hull (groups 0..9, excluding hellpod_flight & flames)
     * in rest pose using its own dedicated VBO with per-face geometric normals.
     * Completely isolated from launch clip matrices, timers, and bay hatch animation.
     */
    public void drawClosedHull(Matrix4f modelView, Matrix4f projection,
                               net.minecraft.client.renderer.ShaderInstance shader) {
        if (shader == null) return;
        if (closedHullVbo == null) closedHullVbo = uploadClosedHull();
        closedHullVbo.bind();
        closedHullVbo.drawWithShader(modelView, projection, shader);
    }

    private VertexBuffer uploadClosedHull() {
        int faces = closedHullFaceCount();
        var format = DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL;
        VertexBuffer result = new VertexBuffer(VertexBuffer.Usage.STATIC);
        try (var memory = new ByteBufferBuilder(faces * 4 * format.getVertexSize())) {
            var builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
            for (Group group : groups) {
                if (group.descending || group.colors.length == 0) continue;
                float[] v = group.vertices;
                for (int f = 0; f < group.colors.length; f++) {
                    int base = f * 20;
                    float x0 = v[base],      y0 = v[base + 1],  z0 = v[base + 2];
                    float x1 = v[base + 5],  y1 = v[base + 6],  z1 = v[base + 7];
                    float x3 = v[base + 15], y3 = v[base + 16], z3 = v[base + 17];
                    float ax = x3 - x0, ay = y3 - y0, az = z3 - z0;
                    float bx = x1 - x0, by = y1 - y0, bz = z1 - z0;
                    float nx = ay * bz - az * by;
                    float ny = az * bx - ax * bz;
                    float nz = ax * by - ay * bx;
                    float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (len > 1e-6f) { nx /= len; ny /= len; nz /= len; }
                    else { nx = 0f; ny = 1f; nz = 0f; }
                    int col = group.colors[f];
                    for (int k = 0; k < 4; k++) {
                        int o = base + k * 5;
                        builder.addVertex(v[o], v[o + 1], v[o + 2])
                                .setUv(v[o + 3], v[o + 4])
                                .setColor(col)
                                .setNormal(nx, ny, nz);
                    }
                }
            }
            result.bind();
            result.upload(builder.buildOrThrow());
            return result;
        } catch (RuntimeException | Error failure) {
            result.close();
            throw failure;
        } finally {
            VertexBuffer.unbind();
        }
    }

    void release() {
        if (closedHullVbo != null) {
            closedHullVbo.close();
            closedHullVbo = null;
        }
        for (Group group : groups) {
            if (group.vbo!=null) group.vbo.close();
            group.vbo=null;
        }
    }

    private static final class Group {
        final Group parent;
        final Vector3f pivot;
        final Matrix4f matrix = new Matrix4f();
        final Vector3f value = new Vector3f();
        final float[] vertices;
        final int[] colors;
        final float[][] curves = new float[12][];
        boolean descending;
        VertexBuffer vbo;

        Group(Group parent, Vector3f pivot, int count, DataInputStream in) throws IOException {
            this.parent=parent;
            this.pivot=pivot;
            vertices = new float[20*count];
            colors = new int[count];
            for (int i=0; i<count; i++) {
                colors[i]=in.readInt();
                for (int n=0; n<20; n++) vertices[20*i+n]=in.readFloat();
            }
            for (int k=0; k<curves.length; k++) {
                int size = in.readInt();
                if (size<0 || size>64) throw new IOException("Invalid Liberty animation");
                float[] c = curves[k] = new float[4*size];
                for (int i=0; i<c.length; i++) {
                    c[i]=in.readFloat();
                    if (!Float.isFinite(c[i]) || i%4==0 && i>0 && c[i]<=c[i-4])
                        throw new IOException("Invalid Liberty keyframe");
                }
            }
        }

        void evaluate(int clip, float time) {
            if (parent==null) matrix.identity();
            else matrix.set(parent.matrix);
            int start = clip*3;
            if (sample(curves[start],time)) matrix.translate(value);
            if (curves[start+1].length==0 && curves[start+2].length==0) return;
            matrix.translate(pivot);
            if (sample(curves[start+1],time)) matrix.rotateZYX(value.z*RAD,value.y*RAD,value.x*RAD);
            if (sample(curves[start+2],time)) matrix.scale(value);
            matrix.translate(-pivot.x,-pivot.y,-pivot.z);
        }

        private boolean sample(float[] curve, float t) {
            if (curve.length==0) return false;
            int right=4;
            while (right<curve.length && curve[right]<=t) right+=4;
            int left=right-4;
            value.set(curve[left+1],curve[left+2],curve[left+3]);
            if (right<curve.length && t>curve[left]) {
                float f=(t-curve[left])/(curve[right]-curve[left]);
                value.add((curve[right+1]-value.x)*f,(curve[right+2]-value.y)*f,(curve[right+3]-value.z)*f);
            }
            return true;
        }

        private void upload() {
            var format=DefaultVertexFormat.POSITION_TEX_COLOR;
            VertexBuffer result = new VertexBuffer(VertexBuffer.Usage.STATIC);
            try (var memory=new ByteBufferBuilder(colors.length*4*format.getVertexSize())) {
                var builder=new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
                for (int i=0; i<vertices.length; i+=5) {
                    builder.addVertex(vertices[i],vertices[i+1],vertices[i+2])
                            .setUv(vertices[i+3],vertices[i+4]).setColor(colors[i/20]);
                }
                result.bind();
                result.upload(builder.buildOrThrow());
                vbo=result;
            } catch (RuntimeException | Error failure) {
                result.close();
                throw failure;
            } finally { VertexBuffer.unbind(); }
        }
    }
}
