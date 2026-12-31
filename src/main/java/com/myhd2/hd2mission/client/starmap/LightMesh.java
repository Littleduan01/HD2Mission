package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.util.function.Consumer;

/** Small unlit strips and dots, batched once per layer. Body textures never enter the light mask. */
final class LightMesh {
    private static final int STEPS = 128;
    private static final float[] X = new float[STEPS+1], Y = new float[STEPS+1];
    static {
        for (int i=0; i<=STEPS; i++) {
            X[i]=(float)Math.cos(i * Math.PI*2 / STEPS);
            Y[i]=(float)Math.sin(i * Math.PI*2 / STEPS);
        }
    }
    private final BufferBuilder vertices = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

    /** Graticule, terrain tint and a bright border share the sphere's transform.
     * Draw into the existing planet depth, never into the colour-only HUD. */
    void sector(Matrix4f planet, SectorGlobe sector, Vec3 eyeLocal, boolean emission) {
        double a = sector.opacity();
        if (a <= .001) return;
        var start = new Vector3f();
        var end = new Vector3f();
        if (!emission) {
            int grid = alpha(0xaff5ff, a * .37);
            for (var line : SectorGlobe.GRID) {
                if (line.a().dot(eyeLocal) < SectorGlobe.RADIUS
                        && line.b().dot(eyeLocal) < SectorGlobe.RADIUS) continue;
                line(planet, line, .00165f, grid, start, end);
            }
            int tint = alpha(0xffd339, a * .35);
            for (var tile : sector.tiles) {
                vertex(planet, tile.a(), tint);
                vertex(planet, tile.b(), tint);
                vertex(planet, tile.c(), tint);
                vertex(planet, tile.d(), tint);
            }
        }
        int border = alpha(0xffe670, a * (emission ? .82 : .96));
        for (var line : sector.edge) line(planet, line, emission ? .0085f : .005f, border, start, end);
    }

    private void vertex(Matrix4f planet, Vec3 p, int tint) {
        vertices.addVertex(planet, (float)p.x, (float)p.y, (float)p.z).setColor(tint);
    }

    private void line(Matrix4f planet, SectorGlobe.Line line, float width, int color, Vector3f start, Vector3f end) {
        Vec3 a = line.a(), b = line.b();
        planet.transformPosition((float)a.x, (float)a.y, (float)a.z, start);
        planet.transformPosition((float)b.x, (float)b.y, (float)b.z, end);
        ribbon3D(start.x, start.y, start.z, end.x, end.y, end.z, width, color, color);
    }

    static void batch(Consumer<LightMesh> emit) {
        batch(false, emit);
    }

    static void batch(boolean requireDepth, Consumer<LightMesh> emit) {
        LightMesh mesh = new LightMesh();
        emit.accept(mesh);
        var data = mesh.vertices.build();
        if (data == null) return;
        var shader = RenderSystem.getShader();
        try {
            if (requireDepth) RenderSystem.enableDepthTest();
            else RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferUploader.drawWithShader(data);
        } finally {
            RenderSystem.setShader(() -> shader);
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    static int alpha(int rgb, double alpha) {
        return (rgb & 0xffffff) | ((int)(255 * Math.clamp(alpha, 0, 1)) << 24);
    }

    void ring(Matrix4f m, double inner, double outer, int color, int fade, boolean dashed) {
        int inc = StarMapClient.low ? 4 : 2;
        float a=(float)inner, b=(float)outer;
        for (int i=0; i<STEPS; i+=inc) {
            if (dashed && i%8==0) continue;
            int j=i+inc;
            vertices.addVertex(m,X[i]*a,Y[i]*a,0).setColor(color);
            vertices.addVertex(m,X[i]*b,Y[i]*b,0).setColor(fade);
            vertices.addVertex(m,X[j]*b,Y[j]*b,0).setColor(fade);
            vertices.addVertex(m,X[j]*a,Y[j]*a,0).setColor(color);
        }
    }

    void stroke(Matrix4f m,float x,float y,float a,float b,float width,int color) {
        float k=(float)(width*.5/Math.hypot(a-x,b-y));
        float dx=(y-b)*k,dy=(a-x)*k;
        vertices.addVertex(m,x-dx,y-dy,0).setColor(color);
        vertices.addVertex(m,x+dx,y+dy,0).setColor(color);
        vertices.addVertex(m,a+dx,b+dy,0).setColor(color);
        vertices.addVertex(m,a-dx,b-dy,0).setColor(color);
    }

    /** Camera-facing 3D ribbon segment in camera-relative world coordinates (for spherical route arcs). */
    void ribbon3D(float ax, float ay, float az, float bx, float by, float bz,
                  float halfWidth, int colorA, int colorB) {
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float mx = (ax + bx) * 0.5f, my = (ay + by) * 0.5f, mz = (az + bz) * 0.5f;
        // Side vector = normalize(segmentDir x (-midPoint)) so ribbon always faces camera at origin.
        float sx = dy * (-mz) - dz * (-my);
        float sy = dz * (-mx) - dx * (-mz);
        float sz = dx * (-my) - dy * (-mx);
        float len = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (len < 1e-6f) return;
        float k = halfWidth / len;
        sx *= k; sy *= k; sz *= k;
        vertices.addVertex(ax - sx, ay - sy, az - sz).setColor(colorA);
        vertices.addVertex(ax + sx, ay + sy, az + sz).setColor(colorA);
        vertices.addVertex(bx + sx, by + sy, bz + sz).setColor(colorB);
        vertices.addVertex(bx - sx, by - sy, bz - sz).setColor(colorB);
    }

    void star(Matrix4f m, float x, float y, float size, int color) {
        vertices.addVertex(m,x-size,y,0).setColor(color);
        vertices.addVertex(m,x,y+size,0).setColor(color);
        vertices.addVertex(m,x+size,y,0).setColor(color);
        vertices.addVertex(m,x,y-size,0).setColor(color);
    }

    void belt(Matrix4f m) {
        // Luminous top and bottom seams only. Ink is drawn on the main buffer after composition.
        int inc = StarMapClient.low ? 4 : 1;
        for (int i=0; i<STEPS; i+=inc) {
            int j=i+inc;
            for (float h=-.125f; h<.13f; h+=.25f) {
                vertices.addVertex(m, X[i]*1.21f,h-.01f,Y[i]*1.21f).setColor(0xffffca30);
                vertices.addVertex(m, X[j]*1.21f,h-.01f,Y[j]*1.21f).setColor(0xffffca30);
                vertices.addVertex(m, X[j]*1.21f,h+.01f,Y[j]*1.21f).setColor(0xffffca30);
                vertices.addVertex(m, X[i]*1.21f,h+.01f,Y[i]*1.21f).setColor(0xffffca30);
            }
        }
    }
}
