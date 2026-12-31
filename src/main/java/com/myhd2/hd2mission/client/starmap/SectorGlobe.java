package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.starmap.StarCatalog.Mission;
import com.myhd2.hd2mission.starmap.StarMath;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static com.myhd2.hd2mission.starmap.DeckGeometry.GLOBE_RADIUS;

/** One patch in planet coordinates. The atlas, camera and picker never invent
 * screen-space locations for the three jobs. Local +Z is the sector centre. */
final class SectorGlobe {
    static final int COUNT = 3;
    static final double RADIUS = GLOBE_RADIUS + .009;
    static final long IN_MS = 960, OUT_MS = 620;
    private static final double[][] JOBS = {{-.162,.035},{.155,.102},{.015,-.128}};
    private static final double[][] BORDER = {
            {-.314,-.058},{-.263,.032},{-.283,.073},{-.205,.141},{-.089,.145},
            {-.014,.225},{.044,.179},{.133,.198},{.189,.156},{.269,.116},
            {.288,.076},{.239,-.049},{.166,-.084},{.086,-.203},{.020,-.220},
            {-.017,-.242},{-.069,-.199},{-.161,-.163},{-.198,-.106},{-.26,-.099}
    };
    // A radial subdivision keeps chords shorter than 0.11 of the radius.
    // Even the coarsest quad sits just above the opaque planet's depth.
    private static final int RINGS = 5, DIVISIONS = 2, EDGES = BORDER.length * DIVISIONS;
    record Line(Vec3 a, Vec3 b) {}
    record Tile(Vec3 a, Vec3 b, Vec3 c, Vec3 d) {}
    static final List<Line> GRID = grid();

    final Mission entry;
    final Vec3 center;
    final Vec3[] jobs = new Vec3[COUNT];
    final List<Tile> tiles;
    final List<Line> edge;
    private final Quaternionf close;
    private double time;
    private boolean leaving;

    SectorGlobe(Mission entry) {
        this.entry = entry;
        Quaternionf frame = centered(entry).conjugate();
        close = new Quaternionf(frame).conjugate();
        center = surface(frame, 0, 0);
        for (int i = 0; i < COUNT; i++) jobs[i] = surface(frame, JOBS[i][0], JOBS[i][1]);
        var fill = new ArrayList<Tile>(EDGES * RINGS);
        var rim = new ArrayList<Line>(EDGES);
        Vec3[][] ring = new Vec3[RINGS + 1][EDGES];
        for (int i = 0; i < EDGES; i++) {
            double[] a = BORDER[i / DIVISIONS], b = BORDER[(i / DIVISIONS + 1) % BORDER.length];
            double t = (double) (i % DIVISIONS) / DIVISIONS;
            double x = a[0] + (b[0]-a[0])*t, y = a[1] + (b[1]-a[1])*t;
            for (int r = 0; r <= RINGS; r++) ring[r][i] = surface(frame, x*r/RINGS, y*r/RINGS);
        }
        for (int i = 0; i < EDGES; i++) {
            int j = (i + 1) % EDGES;
            for (int r = 1; r <= RINGS; r++)
                fill.add(new Tile(ring[r-1][i], ring[r][i], ring[r][j], ring[r-1][j]));
            rim.add(new Line(ring[RINGS][i], ring[RINGS][j]));
        }
        tiles = List.copyOf(fill);
        edge = List.copyOf(rim);
    }

    static Quaternionf centered(Mission m) {
        return new Quaternionf().rotationX((float)Math.toRadians(m.lat())).rotateY((float)-Math.toRadians(m.lon()));
    }

    private static Vec3 surface(Quaternionf frame, double x, double y) {
        return new Vec3(frame.transform(new Vector3f((float)x, (float)y, (float)Math.sqrt(1 - x*x - y*y)))).normalize();
    }

    private static List<Line> grid() {
        List<Line> result = new ArrayList<>();
        for (int lon = -180; lon < 180; lon += 15) {
            for (int lat = -90; lat < 90; lat += 5)
                result.add(new Line(geo(lat,lon), geo(lat+5,lon)));
        }
        for (int lat = -75; lat <= 75; lat += 15) {
            for (int lon = -180; lon < 180; lon += 5)
                result.add(new Line(geo(lat,lon), geo(lat,lon+5)));
        }
        return List.copyOf(result);
    }

    private static Vec3 geo(double lat, double lon) {
        var n = StarMath.normal(lat, lon);
        return new Vec3(n.x(), n.y(), n.z());
    }

    void advance(double millis) {
        time = Math.clamp(time + millis * (leaving ? -1d/OUT_MS : 1d/IN_MS), 0, 1);
    }
    void back() { leaving = true; }
    boolean ready() { return time >= 1 && !leaving; }
    boolean gone() { return leaving && time == 0; }
    boolean leaving() { return leaving; }
    double opacity() { return StarMath.ease(time/.48); }
    double zoom() { return StarMath.ease((time - .23) / .77); }
    Quaternionf rotate(Quaternionf overview) {
        return new Quaternionf(overview).slerp(close, (float)StarMath.ease(time/.78)).normalize();
    }

    /** Solve for apparent radius instead of scaling the planet mesh. This
     * keeps terrain, parked ship, hit tests and occlusion in one world. */
    static double fov(double distance, int width, int height, int centerWidth, double zoom) {
        double tangent = GLOBE_RADIUS / Math.sqrt(Math.max(.1, distance*distance - GLOBE_RADIUS*GLOBE_RADIUS));
        double overview = Math.clamp(2 * Math.toDegrees(Math.atan(tangent / .55)), 36, 54);
        // Tall windows must fit the full planet horizontally on the way in.
        if (width < height)
            overview = Math.max(overview,Math.min(105, 2*Math.toDegrees(Math.atan(tangent*height/(.75*Math.max(1,width))))));
        double radius = fill(width,height,centerWidth);
        double close = Math.toDegrees(2 * Math.atan(tangent / (2 * radius)));
        return overview + (close - overview) * zoom;
    }

    static double fill(int width,int height,int centerWidth) {
        // Cross the shorter edge of the screen. On a tall, narrow window the
        // previous vertical-only bound would push both outer pins under cards.
        double span = Math.max(1,height);
        return Math.clamp(1.28*centerWidth / span,.52*Math.max(1,Math.min(width,height)) / span,.81);
    }

    static int iconDiameter(int centerWidth, int height) {
        return Math.clamp((int)Math.round(Math.min(centerWidth * .175, height * .105)), 16, 88);
    }
}
