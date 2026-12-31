package com.myhd2.hd2mission.client.starmap;

/**
 * Pure-JDK world-space geometry for the Eclipse R3.1 overhead downward-tilted command screen.
 * Kept free of Minecraft/OpenGL types so geometry, clearances, and CCW face winding are
 * directly unit-tested without a client runtime.
 */
public final class BridgeScreenGeometry {
    // Calibrated to Eclipse R3.1 region/r.0.0.mca:
    //   Old module front face: X=31.0 (blocks X=30, Y=79..84, Z=70..80; sea lanterns at Y=79, Z=72..78)
    //   Upper overhang:        X=31..32, Y=83..84 (cyan_terracotta)
    //   Forward ceiling beam:  X=33..34, Y=84..85 (netherite_block)
    public static final float Z_MIN = 69.96f;
    public static final float Z_MAX = 81.04f;
    public static final float X_BACK_BELLY = 29.96f;   // seals underside of X=30 sea lanterns to X=29 netherite
    public static final float X_BACK_CHASSIS = 30.98f; // tucks into X=30 module front face (X=31.0)
    public static final float X_BACK_HOOD = 31.96f;    // seals top hood into X=31, Y=83 overhang
    public static final float X_BOT = 31.14f;
    public static final float Y_BOT = 78.88f;
    public static final float X_TOP = 32.86f;
    public static final float Y_TOP = 83.72f;
    public static final float Y_HOOD_BACK = 83.86f;
    public static final float Y_BELLY_TOP = 79.02f;

    public static final float BEZEL_SIDE = 0.42f;
    public static final float BEZEL_TOP = 0.38f;
    public static final float BEZEL_BOT = 0.46f;
    public static final float RECESS_DEPTH = 0.13f;

    // Derived orthonormal screen-face frame:
    //   u = unit up along tilted screen face (+X, +Y)
    //   n = outward normal facing +X bridge hall and angled downward (-Y)
    //   r = viewer-right when facing -X = (0, 0, -1) so r x u = n
    public static final float SLANT_HEIGHT = (float) Math.hypot(X_TOP - X_BOT, Y_TOP - Y_BOT);
    public static final float UX = (X_TOP - X_BOT) / SLANT_HEIGHT;
    public static final float UY = (Y_TOP - Y_BOT) / SLANT_HEIGHT;
    public static final float NX = UY;
    public static final float NY = -UX;
    public static final double TILT_DOWN_DEG = Math.toDegrees(Math.atan2(X_TOP - X_BOT, Y_TOP - Y_BOT));

    public static final double CENTER_X = 31.9, CENTER_Y = 81.3, CENTER_Z = 75.5;

    // Dim bridge-matched gunmetal/netherite armor palette (opaque ARGB).
    static final int COL_BEZEL_FRONT = 0xff262b34;
    static final int COL_BEZEL_CHAMFER = 0xff363d49;
    static final int COL_BEZEL_SEAM = 0xff171b22;
    static final int COL_SIDE_CHEEK = 0xff1e232b;
    static final int COL_SIDE_FLANGE = 0xff2b313c;
    static final int COL_TOP_HOOD = 0xff2c323d;
    static final int COL_MOUNT_BRACKET = 0xff1b1f26;
    static final int COL_BELLY = 0xff15181f;
    static final int COL_BELLY_RIB = 0xff222730;
    static final int COL_RECESS_TOP = 0xff0d1016;
    static final int COL_RECESS_BOT = 0xff2e3542;
    static final int COL_RECESS_SIDE = 0xff191e26;
    static final int COL_TRIM_BRASS = 0xff8a6e28;
    static final int COL_LED_STANDBY = 0xff6e231c;

    private BridgeScreenGeometry() {}

    @FunctionalInterface
    public interface QuadSink {
        void quad(float ax, float ay, float az,
                  float bx, float by, float bz,
                  float cx, float cy, float cz,
                  float dx, float dy, float dz,
                  int argb);
    }

    /** World X on the tilted screen coordinate frame (s = slant distance up, depth = inward along -n). */
    public static float faceX(float s, float depth) {
        return X_BOT + UX * s - NX * depth;
    }

    /** World Y on the tilted screen coordinate frame (s = slant distance up, depth = inward along -n). */
    public static float faceY(float s, float depth) {
        return Y_BOT + UY * s - NY * depth;
    }

    /**
     * Returns the 4 recessed display glass corners in outward CCW order for texture mapping:
     * [0]=BL (u=0,v=1), [1]=BR (u=1,v=1), [2]=TR (u=1,v=0), [3]=TL (u=0,v=0).
     * Viewer faces -X so viewer-left (u=0) is +Z (Z_MAX) and viewer-right (u=1) is -Z (Z_MIN).
     */
    public static float[][] screenQuadCorners() {
        float s0 = BEZEL_BOT;
        float s1 = SLANT_HEIGHT - BEZEL_TOP;
        float zLeft = Z_MAX - BEZEL_SIDE;
        float zRight = Z_MIN + BEZEL_SIDE;
        float bx = faceX(s0, RECESS_DEPTH), by = faceY(s0, RECESS_DEPTH);
        float tx = faceX(s1, RECESS_DEPTH), ty = faceY(s1, RECESS_DEPTH);
        return new float[][]{
                {bx, by, zLeft},
                {bx, by, zRight},
                {tx, ty, zRight},
                {tx, ty, zLeft}
        };
    }

    private static void emitFrontRect(QuadSink sink, float zLeft, float zRight, float s0, float s1,
                                      float depth, int color) {
        float bx = faceX(s0, depth), by = faceY(s0, depth);
        float tx = faceX(s1, depth), ty = faceY(s1, depth);
        sink.quad(bx, by, zLeft, bx, by, zRight, tx, ty, zRight, tx, ty, zLeft, color);
    }

    /** Emits all solid armored chassis, bezel, recess bevel, hood, mount, and underside quads in world space. */
    public static void emitChassis(QuadSink sink) {
        final float s0 = BEZEL_BOT;
        final float s1 = SLANT_HEIGHT - BEZEL_TOP;
        final float zL = Z_MAX - BEZEL_SIDE;
        final float zR = Z_MIN + BEZEL_SIDE;

        // 1. Front tilted outer armored bezel (4 frame bars surrounding the recessed opening).
        emitFrontRect(sink, Z_MAX, Z_MIN, 0f, s0, 0f, COL_BEZEL_FRONT);
        emitFrontRect(sink, Z_MAX, Z_MIN, s1, SLANT_HEIGHT, 0f, COL_BEZEL_FRONT);
        emitFrontRect(sink, Z_MAX, zL, s0, s1, 0f, COL_BEZEL_FRONT);
        emitFrontRect(sink, zR, Z_MIN, s0, s1, 0f, COL_BEZEL_FRONT);

        // Subtle outer chamfer highlight strips along outer perimeter and inner rim lip.
        float rim = 0.055f;
        emitFrontRect(sink, Z_MAX, Z_MIN, 0f, rim, -0.004f, COL_BEZEL_CHAMFER);
        emitFrontRect(sink, Z_MAX, Z_MIN, SLANT_HEIGHT - rim, SLANT_HEIGHT, -0.004f, COL_BEZEL_CHAMFER);
        emitFrontRect(sink, Z_MAX, Z_MAX - rim, rim, SLANT_HEIGHT - rim, -0.004f, COL_BEZEL_CHAMFER);
        emitFrontRect(sink, Z_MIN + rim, Z_MIN, rim, SLANT_HEIGHT - rim, -0.004f, COL_BEZEL_CHAMFER);
        float lip = 0.035f;
        emitFrontRect(sink, zL + lip, zR - lip, s0 - lip, s0, -0.003f, COL_BEZEL_CHAMFER);
        emitFrontRect(sink, zL + lip, zR - lip, s1, s1 + lip, -0.003f, COL_BEZEL_CHAMFER);

        // Industrial armor panel seams across the wide 11-block header & chin.
        for (float seamZ : new float[]{72.75f, 75.50f, 78.25f}) {
            emitFrontRect(sink, seamZ + 0.025f, seamZ - 0.025f, rim, s0 - lip, -0.004f, COL_BEZEL_SEAM);
            emitFrontRect(sink, seamZ + 0.025f, seamZ - 0.025f, s1 + lip, SLANT_HEIGHT - rim, -0.004f, COL_BEZEL_SEAM);
        }

        // Understated brushed-brass corner accent bars on bottom chin + bottom-right standby LED.
        emitFrontRect(sink, Z_MAX - 0.44f, Z_MAX - 1.48f, 0.14f, 0.22f, -0.006f, COL_TRIM_BRASS);
        emitFrontRect(sink, Z_MIN + 1.48f, Z_MIN + 0.44f, 0.14f, 0.22f, -0.006f, COL_TRIM_BRASS);
        emitFrontRect(sink, Z_MIN + 0.34f, Z_MIN + 0.22f, 0.15f, 0.21f, -0.007f, COL_LED_STANDBY);

        // 2. Physical 0.13-block recessed inner bezel walls around the display glass.
        float fbx = faceX(s0, 0f), fby = faceY(s0, 0f);
        float rbx = faceX(s0, RECESS_DEPTH), rby = faceY(s0, RECESS_DEPTH);
        float ftx = faceX(s1, 0f), fty = faceY(s1, 0f);
        float rtx = faceX(s1, RECESS_DEPTH), rty = faceY(s1, RECESS_DEPTH);
        // Bottom inner sill (normal = +u, facing upward into opening)
        sink.quad(fbx, fby, zL, fbx, fby, zR, rbx, rby, zR, rbx, rby, zL, COL_RECESS_BOT);
        // Top inner overhang (normal = -u, facing downward into opening)
        sink.quad(rtx, rty, zL, rtx, rty, zR, ftx, fty, zR, ftx, fty, zL, COL_RECESS_TOP);
        // Left inner wall at zL (normal = -Z, facing inward right toward screen center)
        sink.quad(fbx, fby, zL, rbx, rby, zL, rtx, rty, zL, ftx, fty, zL, COL_RECESS_SIDE);
        // Right inner wall at zR (normal = +Z, facing inward left toward screen center)
        sink.quad(rbx, rby, zR, fbx, fby, zR, ftx, fty, zR, rtx, rty, zR, COL_RECESS_SIDE);

        // 3. Solid tapered armored side cheeks (sealing front tilted face back into X=30 module).
        sink.quad(X_BACK_CHASSIS, Y_BOT, Z_MAX, X_BOT, Y_BOT, Z_MAX, X_TOP, Y_TOP, Z_MAX, X_BACK_CHASSIS, Y_TOP, Z_MAX, COL_SIDE_CHEEK);
        sink.quad(X_BOT, Y_BOT, Z_MIN, X_BACK_CHASSIS, Y_BOT, Z_MIN, X_BACK_CHASSIS, Y_TOP, Z_MIN, X_TOP, Y_TOP, Z_MIN, COL_SIDE_CHEEK);

        // Side armor reinforcement ribs.
        float flX0 = X_BOT - 0.04f, flX1 = X_TOP - 0.14f;
        float flY0 = Y_BOT + 0.55f, flY1 = Y_TOP - 0.55f;
        sink.quad(flX0 - 0.16f, flY0, Z_MAX + 0.015f, flX0, flY0, Z_MAX + 0.015f,
                flX1, flY1, Z_MAX + 0.015f, flX1 - 0.16f, flY1, Z_MAX + 0.015f, COL_SIDE_FLANGE);
        sink.quad(flX0, flY0, Z_MIN - 0.015f, flX0 - 0.16f, flY0, Z_MIN - 0.015f,
                flX1 - 0.16f, flY1, Z_MIN - 0.015f, flX1, flY1, Z_MIN - 0.015f, COL_SIDE_FLANGE);

        // 4. Solid top hood sealing top-front edge back into X=31, Y=83 cyan overhang.
        sink.quad(X_TOP, Y_TOP, Z_MAX, X_TOP, Y_TOP, Z_MIN, X_BACK_HOOD, Y_HOOD_BACK, Z_MIN, X_BACK_HOOD, Y_HOOD_BACK, Z_MAX, COL_TOP_HOOD);
        sink.quad(X_BACK_HOOD, Y_TOP, Z_MAX, X_TOP, Y_TOP, Z_MAX, X_BACK_HOOD, Y_HOOD_BACK, Z_MAX, X_BACK_HOOD, Y_HOOD_BACK, Z_MAX, COL_SIDE_CHEEK);
        sink.quad(X_TOP, Y_TOP, Z_MIN, X_BACK_HOOD, Y_TOP, Z_MIN, X_BACK_HOOD, Y_HOOD_BACK, Z_MIN, X_BACK_HOOD, Y_HOOD_BACK, Z_MIN, COL_SIDE_CHEEK);

        // Three compact overhead mounting brackets anchoring top hood into ceiling overhang.
        for (float bz : new float[]{71.5f, 75.5f, 79.5f}) {
            emitBox(sink, 31.98f, 32.68f, Y_TOP, 83.94f, bz - 0.24f, bz + 0.24f, COL_MOUNT_BRACKET);
        }

        // 5. Solid armored underside belly plate covering the bottom of all 7 sea lanterns (X=30, Y=79).
        sink.quad(X_BACK_BELLY, Y_BOT, Z_MIN, X_BOT, Y_BOT, Z_MIN, X_BOT, Y_BOT, Z_MAX, X_BACK_BELLY, Y_BOT, Z_MAX, COL_BELLY);
        sink.quad(X_BACK_BELLY, Y_BOT, Z_MAX, X_BACK_BELLY, Y_BELLY_TOP, Z_MAX, X_BACK_BELLY, Y_BELLY_TOP, Z_MIN, X_BACK_BELLY, Y_BOT, Z_MIN, COL_BELLY);
        sink.quad(X_BACK_BELLY, Y_BOT, Z_MAX, X_BACK_CHASSIS, Y_BOT, Z_MAX, X_BACK_CHASSIS, Y_BELLY_TOP, Z_MAX, X_BACK_BELLY, Y_BELLY_TOP, Z_MAX, COL_SIDE_CHEEK);
        sink.quad(X_BACK_CHASSIS, Y_BOT, Z_MIN, X_BACK_BELLY, Y_BOT, Z_MIN, X_BACK_BELLY, Y_BELLY_TOP, Z_MIN, X_BACK_CHASSIS, Y_BELLY_TOP, Z_MIN, COL_SIDE_CHEEK);

        // Two subtle structural armor ribs on underside belly plate.
        for (float rx : new float[]{30.22f, 30.78f}) {
            emitBox(sink, rx, rx + 0.14f, Y_BOT - 0.035f, Y_BOT, Z_MIN + 0.28f, Z_MAX - 0.28f, COL_BELLY_RIB);
        }
    }

    private static void emitBox(QuadSink sink, float x0, float x1, float y0, float y1, float z0, float z1, int color) {
        sink.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, color);
        sink.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, color);
        sink.quad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, color);
        sink.quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, color);
        sink.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, color);
        sink.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, color);
    }
}
