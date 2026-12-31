package com.myhd2.hd2mission.client.starmap;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Public 24x24 survey only. North is -Z. Never reconstruct undiscovered points from a seed. */
final class MissionPreview {
    static final int SIZE = 160;
    private static final int GRID = 24;
    private static final int HEADER = GRID * GRID + 1;
    private static final int ANONYMOUS = 0, OBJECTIVE = 1, EXTRACTION = 2;
    private final byte[] heights;
    private final List<Mark> marks;
    private final double radius;

    private record Mark(int x, int z, int kind) {}

    private MissionPreview(byte[] heights, List<Mark> marks, double radius) {
        this.heights = heights;
        this.marks = marks;
        this.radius = radius;
    }

    static MissionPreview read(byte[] preview) {
        if (preview == null || preview.length < HEADER) return null;
        int count = preview[HEADER - 1] & 255;
        if (count < 1 || count > 9 || preview.length != HEADER + count * 5) return null;
        ByteBuffer in = ByteBuffer.wrap(preview);
        in.position(HEADER);
        var marks = new ArrayList<Mark>(count);
        double radius = 256;
        for (int i = 0; i < count; i++) {
            int x = in.getShort(), z = in.getShort(), kind = in.get() & 255;
            if (x < -256 || x >= 256 || z < -256 || z >= 256 || kind > EXTRACTION) return null;
            marks.add(new Mark(x, z, kind));
            // Expand the rim only if necessary. Do not crop the corners of the mission square.
            radius = Math.max(radius, Math.hypot(x, z) + (kind == ANONYMOUS ? 48 : 34));
        }
        return new MissionPreview(preview, marks, radius);
    }

    private int height(int x, int z) {
        return heights[Math.clamp(z, 0, GRID - 1) * GRID + Math.clamp(x, 0, GRID - 1)] & 255;
    }

    private double elevation(double x, double z) {
        double u = (x + 256) * GRID / 512 - .5, v = (z + 256) * GRID / 512 - .5;
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        double top = height(i, j) * (i + 1 - u) + height(i + 1, j) * (u - i);
        double bottom = height(i, j + 1) * (i + 1 - u) + height(i + 1, j + 1) * (u - i);
        return top * (j + 1 - v) + bottom * (v - j);
    }

    private static int mix(int a, int b, double f) {
        int r = (int) ((a >> 16) * (1 - f) + (b >> 16) * f);
        int g = (int) ((a >> 8 & 255) * (1 - f) + (b >> 8 & 255) * f);
        int blue = (int) ((a & 255) * (1 - f) + (b & 255) * f);
        return r << 16 | g << 8 | blue;
    }

    /** ARGB, so the same raster is available to the offline renderer. */
    int pixel(int u, int v) {
        double dx = u + .5 - SIZE / 2., dz = v + .5 - SIZE / 2.;
        double distance = Math.hypot(dx, dz);
        if (distance >= SIZE / 2.) return 0;
        if (distance >= SIZE / 2. - 1.6) return 0xff83a8bb;
        double step = radius * 2 / SIZE;
        double x = dx * step, z = dz * step;
        int rgb = 0x162636;
        if (Math.abs(x) <= 256 && Math.abs(z) <= 256) {
            double h = elevation(x, z);
            double slope = elevation(x + 6, z + 6) - elevation(x - 6, z - 6);
            double value = .36 + (h - 76) * .009 + slope * .052;
            rgb = mix(0x132536, 0x95b1bf, Math.clamp(value, 0, 1));
            if (h % 6 < .6) rgb = mix(rgb, 0xe8f5ff, .25);
            if ((v & 3) == 0) rgb = mix(rgb, 0x0c2036, .15);
        }
        if (u % 20 == 0 || v % 20 == 0) rgb = mix(rgb, 0xc5e2ee, .25);
        // Paint anonymous areas first, so they cannot obscure known objectives or extraction.
        for (var mark : marks) {
            if (mark.kind != ANONYMOUS) continue;
            double d = Math.hypot(mark.x - x, mark.z - z);
            if (d <= 44) rgb = mix(rgb, 0xff503b, d >= 38 ? .98 : .45);
        }
        for (var mark : marks) {
            if (mark.kind == ANONYMOUS) continue;
            double a = Math.abs(mark.x - x) / step, b = Math.abs(mark.z - z) / step;
            if (mark.kind == OBJECTIVE) {
                // Amber hex, with a dark centre legible even in a 54-pixel map.
                double edge = Math.max(a, a * .5 + b * .866);
                if (edge <= 7) rgb = edge <= 5.6 && edge >= 2.2 ? 0xffb030 : 0x211d1d;
            } else if (a + b < 8.5) {
                rgb = a + b < 6.3 ? 0xb1faff : 0x122432;
            }
        }
        return 0xff000000 | rgb;
    }
}
