package com.myhd2.hd2mission.client.starmap;

/** Static triangle strips. Longitude 0 faces +Z, longitude 90 faces +X, north is +Y. */
enum PlanetMesh {
    SPHERE(64, 32), SPHERE_LOW(32, 16), BAND(100, 1), BAND_LOW(50, 1);

    static final float BAND_RADIUS = 1.21f;
    static final float HALF_HEIGHT = .124f;
    static final int COPIES = 5;
    private final int slices;
    private final int rows;

    PlanetMesh(int slices, int rows) {
        this.slices = slices;
        this.rows = rows;
    }

    @FunctionalInterface
    interface Writer {
        void vertex(float x, float y, float z, float u, float v);
    }

    static float bandAngle(double seconds) {
        return (float) (-Math.TAU * ((seconds % 12.0) / 12.0));
    }

    int vertexCount() {
        return rows * (slices + 1) * 2;
    }

    // Invoked only on upload. The last lower vertex in a row and the first
    // upper vertex of the next are identical, so the seam spans no pixels.
    void write(Writer out) {
        boolean band = rows == 1;
        for (int row = 0; row < rows; row++) {
            for (int i = 0; i <= slices; i++) {
                float u = (float) i / slices;
                double longitude = Math.TAU * (u - .5);
                float sin = (i == 0 || i == slices) ? 0 : (float) Math.sin(longitude);
                float cos = (float) Math.cos(longitude);
                for (int j = row; j <= row + 1; j++) {
                    float v = (float) j / rows;
                    float radius = band ? BAND_RADIUS : (j == 0 || j == rows ? 0 : (float) Math.sin(Math.PI * v));
                    float y = band ? (1 - 2*v) * HALF_HEIGHT : (float) Math.cos(Math.PI * v);
                    out.vertex(radius * sin, y, radius * cos, band ? u * COPIES : u, v);
                }
            }
        }
    }
}
