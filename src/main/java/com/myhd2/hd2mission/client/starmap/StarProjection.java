package com.myhd2.hd2mission.client.starmap;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.network.StarMapStatePayload;
import com.myhd2.hd2mission.starmap.BoardingCopy;
import com.myhd2.hd2mission.starmap.OrbitNav;
import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.StarCatalog.Mission;
import com.myhd2.hd2mission.starmap.StarCatalog.Planet;
import com.myhd2.hd2mission.starmap.StarMath;
import com.myhd2.hd2mission.starmap.StarMath.Disc;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.myhd2.hd2mission.client.starmap.LightMesh.alpha;
import static com.myhd2.hd2mission.starmap.DeckGeometry.BOUNDS;
import static com.myhd2.hd2mission.starmap.DeckGeometry.CENTER;
import static com.myhd2.hd2mission.starmap.DeckGeometry.CHART_RADIUS;
import static com.myhd2.hd2mission.starmap.DeckGeometry.GLOBE_RADIUS;

/** Only the current frame's geometry, never a retained level, player or camera. */
final class StarProjection {
    /** Negative slot is an overview pin. Detail pins are always from the
     * current sector and share this exact hit disc with the GUI. */
    record Point(Mission mission, int slot, Disc pixel, Vec3 position) {}
    record Body(Planet planet, Vec3 center, double radius, Quaternionf rotation) {}
    record RouteHud(boolean visible, String text, double anchorX, double anchorY,
                    double labelX, double labelY, boolean leader, float opacity, boolean nearby) {}

    private static final float[] VP = new float[16];
    private static final List<Body> BODIES = new ArrayList<>(StarCatalog.MAX_PLANETS);
    static final List<Point> POINTS = new ArrayList<>(StarCatalog.MAX_MISSIONS);
    static Disc target;
    static Vec3 sectorCenter;
    private static Vec3 eye = Vec3.ZERO;
    private static double width, height, focal;
    private static Quaternionf savedPose;
    private static long savedRevision;
    private static Quaternionf smoothCruisePose;
    private static long lastCruiseFrameMs;
    private static RouteHud currentRouteHud;
    private static final int VISIBILITY_CACHE_MAX = 256;
    private static final long VISIBILITY_TTL_TICKS = 10L;
    private record VisibilityKey(long ex, long ey, long ez, long px, long py, long pz, int slot, String missionId) {}
    private record VisibilityEntry(boolean visible, long tick) {}
    /** Bounded value-only cache: no Level, Player or Vec3 references retained. */
    private static final Map<VisibilityKey, VisibilityEntry> VISIBILITY_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<VisibilityKey, VisibilityEntry> eldest) {
                    return size() > VISIBILITY_CACHE_MAX;
                }
            };

    private StarProjection() {}

    static void clear() {
        VISIBILITY_CACHE.clear();
        target = null;
        sectorCenter = null;
        POINTS.clear();
        BODIES.clear();
        savedPose = null;
        savedRevision = -1;
        smoothCruisePose = null;
        lastCruiseFrameMs = 0L;
        currentRouteHud = null;
        HoloShipRenderer.clearFrame();
    }

    static void keep(long revision, Quaternionf orientation) {
        savedRevision = revision;
        savedPose = new Quaternionf(orientation);
    }

    static double clock() {
        var mc = Minecraft.getInstance();
        return mc.level == null ? 0 : (mc.level.getGameTime() + mc.getTimer().getGameTimeDeltaPartialTick(false)) / 20.0;
    }

    static Quaternionf spin(Planet planet, double seconds) {
        return new Quaternionf().rotationY((float) ((seconds * ("earth".equals(planet.id()) ? .095 : .17)) % (2 * Math.PI)));
    }

    static Vec3 orbit(Planet p, double seconds) {
        if ("earth".equals(p.id())) return CENTER;
        double angle = Math.atan2(p.y(), p.x()) + seconds * .032;
        double r = Math.hypot(p.x(), p.y()) * CHART_RADIUS;
        return CENTER.add(r * Math.cos(angle), -.32 + .28 * Math.sin(angle * 2), r * Math.sin(angle));
    }

    private static Disc project(Vec3 position) {
        return StarMath.project(VP, position.x - eye.x, position.y - eye.y, position.z - eye.z, width, height);
    }

    static Disc sphereBounds(Vec3 center, double radius) {
        Disc point = project(center);
        if (point == null) return null;
        double d = center.distanceToSqr(eye) - radius * radius;
        if (d <= .01) return null;
        return new Disc(point.x(), point.y(), focal * radius / Math.sqrt(d));
    }

    /** Computes a clean upright globe orientation that turns focusUnit toward the viewer. */
    private static Quaternionf orientPointTowardViewer(OrbitNav.Vec3d focusUnit, Vec3 viewerPos) {
        Vec3 toViewer = viewerPos.subtract(CENTER);
        double len = toViewer.length();
        Vector3f camDir = len > 1e-4
                ? new Vector3f((float) (toViewer.x / len), (float) (toViewer.y / len), (float) (toViewer.z / len))
                : new Vector3f(0, 0.25f, 0.96f).normalize();
        // Slight upward tilt so route & ship sit pleasantly above the console rim.
        camDir.y = Math.clamp(camDir.y + 0.14f, -0.55f, 0.72f);
        camDir.normalize();

        // First rotate around Y so focus longitude faces camDir's horizontal azimuth.
        double targetAz = Math.atan2(camDir.x, camDir.z);
        double focusAz = Math.atan2(focusUnit.x(), focusUnit.z());
        float yaw = (float) (targetAz - focusAz);

        // Rotate focusUnit by yaw around Y, then gently pitch around camera-right axis if focus is high/low lat.
        Quaternionf qYaw = new Quaternionf().rotationY(yaw);
        Vector3f afterYaw = qYaw.transform(new Vector3f((float) focusUnit.x(), (float) focusUnit.y(), (float) focusUnit.z()));
        Vector3f right = new Vector3f(0, 1, 0).cross(camDir);
        if (right.lengthSquared() < 1e-5f) right.set(1, 0, 0);
        else right.normalize();
        float pitchCurrent = (float) Math.asin(Math.clamp(afterYaw.y, -1f, 1f));
        float pitchGoal = (float) Math.asin(Math.clamp(camDir.y, -0.55f, 0.65f));
        float pitchDelta = Math.clamp(pitchGoal - pitchCurrent, -0.85f, 0.85f);
        return new Quaternionf().rotationAxis(-pitchDelta, right.x, right.y, right.z).mul(qYaw).normalize();
    }

    static void render(RenderLevelStageEvent event, StarMapStatePayload state, StarMapScreen screen) {
        Camera camera = event.getCamera();
        eye = camera.getPosition();
        target = null;
        sectorCenter = null;
        POINTS.clear();
        BODIES.clear();
        currentRouteHud = null;
        HoloShipRenderer.clearFrame();
        if (eye.distanceToSqr(CENTER) > 48 * 48 || (screen == null && !event.getFrustum().isVisible(BOUNDS))) return;
        var window = Minecraft.getInstance().getWindow();
        width = window.getGuiScaledWidth();
        height = window.getGuiScaledHeight();
        new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix()).get(VP);
        focal = Math.abs(event.getProjectionMatrix().m11()) * height * .5;
        target = sphereBounds(CENTER, GLOBE_RADIUS);
        double time = clock();
        boolean picking = screen != null && screen.picking();
        SectorGlobe sector = picking ? screen.sectorGlobe() : null;
        if (screen != null && !picking && !screen.exiting()) return;

        OrbitState orbit = OrbitClient.orbit();
        long nowMs = OrbitClient.serverNowMs();
        boolean boarding = !picking && (OrbitClient.boardingAllowed()
                || com.myhd2.hd2mission.client.launch.LaunchClient.inLoadout());
        float cruiseOpacity = picking ? 0f : OrbitClient.arrivalFade();
        boolean showCruise = !picking && orbit.voyageKind() == OrbitState.CRUISE && cruiseOpacity > 0.01f;
        float nearbyProg = picking ? -1f : OrbitClient.nearbyPulseProgress();
        boolean showNearby = !picking && nearbyProg >= 0f && !state.planetId().isEmpty();

        // Determine what globe(s) appear on the table.
        Planet singlePlanet = null;
        Quaternionf singleOrientation = null;
        double since = Math.max(0, time - state.startedAt() / 20.0);

        if (picking) {
            singlePlanet = screen.focus;
            singleOrientation = new Quaternionf(camera.rotation()).mul(screen.rotation());
            BODIES.add(new Body(singlePlanet, CENTER, GLOBE_RADIUS, singleOrientation));
            markers(singlePlanet, singleOrientation, sector);
        } else if (showCruise) {
            singlePlanet = state.catalog().planet(orbit.planetId());
            if (singlePlanet == null) return;
            OrbitNav.CruiseSample sample = OrbitClient.currentCruiseSample();
            OrbitNav.Vec3d destU = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
            OrbitNav.Vec3d focusU = OrbitNav.slerpUnit(sample.subsat(), destU, 0.34);
            Quaternionf desired = orientPointTowardViewer(focusU, eye);
            long frameNow = Util.getMillis();
            double dt = lastCruiseFrameMs == 0 ? 0.016 : Math.clamp((frameNow - lastCruiseFrameMs) * 0.001, 0.0, 0.1);
            lastCruiseFrameMs = frameNow;
            if (smoothCruisePose == null) {
                smoothCruisePose = new Quaternionf(desired);
            } else {
                float blend = OrbitClient.previewActive() ? 1.0f : (float) (1.0 - Math.exp(-dt * 4.2));
                smoothCruisePose.slerp(desired, Math.clamp(blend, 0f, 1f)).normalize();
            }
            singleOrientation = new Quaternionf(smoothCruisePose);
            savedPose = new Quaternionf(singleOrientation);
            savedRevision = state.revision();
            BODIES.add(new Body(singlePlanet, CENTER, GLOBE_RADIUS, singleOrientation));
        } else if (boarding || showNearby || (!state.planetId().isEmpty())
                || (!OrbitState.DEFAULT_PLANET.equals(orbit.planetId()) && state.catalog().planet(orbit.planetId()) != null)) {
            smoothCruisePose = null;
            lastCruiseFrameMs = 0L;
            String displayId = !state.planetId().isEmpty() ? state.planetId() : orbit.planetId();
            singlePlanet = state.catalog().planet(displayId);
            if (singlePlanet == null) return;
            Quaternionf q = new Quaternionf().rotationY((float) (since * .085 % (2 * Math.PI)));
            if (showNearby) {
                OrbitNav.Vec3d destU = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
                q = orientPointTowardViewer(destU, eye);
                savedPose = new Quaternionf(q);
                savedRevision = state.revision();
            } else if (savedRevision == state.revision() && savedPose != null) {
                q.mul(savedPose);
            }
            singleOrientation = q;
            BODIES.add(new Body(singlePlanet, CENTER, GLOBE_RADIUS, q));
        } else {
            smoothCruisePose = null;
            lastCruiseFrameMs = 0L;
            for (Planet planet : state.catalog().planets()) {
                BODIES.add(new Body(planet, orbit(planet, time), planet.radius() * CHART_RADIUS, spin(planet, time)));
            }
        }

        // Prepare miniature holographic SS Liberty G-buffer BEFORE entering main scene render pass.
        // Always display the holographic Super Destroyer orbiting whichever planet it currently occupies.
        OrbitNav.CruiseSample cruiseSample = null;
        if (showCruise && singleOrientation != null) {
            cruiseSample = OrbitClient.currentCruiseSample();
            OrbitNav.Vec3d sub = cruiseSample.subsat();
            OrbitNav.Vec3d bowP = OrbitNav.tangentFromHeading(sub, cruiseSample.headingDeg());
            OrbitNav.Vec3d rightP = bowP.cross(sub).normalize();

            Vector3f subW = singleOrientation.transform(new Vector3f((float) sub.x(), (float) sub.y(), (float) sub.z())).normalize();
            Vector3f bowW = singleOrientation.transform(new Vector3f((float) bowP.x(), (float) bowP.y(), (float) bowP.z())).normalize();
            Vector3f rightW = singleOrientation.transform(new Vector3f((float) rightP.x(), (float) rightP.y(), (float) rightP.z())).normalize();

            Vec3 shipWorldPos = CENTER.add(subW.x * (GLOBE_RADIUS + 0.155), subW.y * (GLOBE_RADIUS + 0.155), subW.z * (GLOBE_RADIUS + 0.155));
            HoloShipRenderer.prepare(camera, shipWorldPos, bowW, subW, rightW,
                    1.05f, 1.0f, (float) time, StarMapClient.low, 1.0f);

            buildCruiseHud(orbit, singleOrientation, cruiseSample, cruiseOpacity);
        } else {
            if (showNearby && singleOrientation != null) {
                buildNearbyHud(orbit, singleOrientation, nearbyProg);
            }
            // Persistent parked / orbiting Super Destroyer hologram on both single-planet and solar-system views.
            Body hostBody = null;
            for (Body b : BODIES) {
                if (b.planet.id().equals(orbit.planetId())) {
                    hostBody = b;
                    break;
                }
            }
            if (hostBody != null) {
                OrbitNav.Vec3d sub = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
                OrbitNav.Vec3d bowP = OrbitNav.tangentFromHeading(sub, orbit.heading());
                OrbitNav.Vec3d rightP = bowP.cross(sub).normalize();

                Vector3f subW = hostBody.rotation.transform(new Vector3f((float) sub.x(), (float) sub.y(), (float) sub.z())).normalize();
                Vector3f bowW = hostBody.rotation.transform(new Vector3f((float) bowP.x(), (float) bowP.y(), (float) bowP.z())).normalize();
                Vector3f rightW = hostBody.rotation.transform(new Vector3f((float) rightP.x(), (float) rightP.y(), (float) rightP.z())).normalize();

                boolean compact = singlePlanet == null;
                double hover = Math.sin(time * 1.9) * (compact ? 0.009 : 0.012);
                double alt = hostBody.radius + (compact ? 0.145 : 0.160) + hover;
                Vec3 shipWorldPos = hostBody.center.add(subW.x * alt, subW.y * alt, subW.z * alt);
                float shipScale = compact ? 0.78f : 1.0f;
                HoloShipRenderer.prepare(camera, shipWorldPos, bowW, subW, rightW,
                        1.05f, 0.96f, (float) time, StarMapClient.low, shipScale);
            }
        }

        // AFTER_LEVEL is after the scene and before the hand/depth clear.
        final OrbitNav.CruiseSample finalSample = cruiseSample;
        final Quaternionf finalOrient = singleOrientation;
        final boolean drawRoute = showCruise && finalSample != null && finalOrient != null;
        final boolean drawNearbyRing = showNearby && finalOrient != null;
        final boolean drawShip = HoloShipRenderer.isPrepared();
        Matrix4f patch = sector == null ? null : at(CENTER).rotate(singleOrientation).scale((float) SectorGlobe.RADIUS);
        Vec3 localEye = sector == null ? null : new Vec3(singleOrientation.transformInverse(eye.subtract(CENTER).toVector3f()));

        var view = RenderSystem.getModelViewStack();
        view.pushMatrix();
        try {
            view.mul(event.getModelViewMatrix());
            RenderSystem.applyModelViewMatrix();
            PoseStack poses = event.getPoseStack();
            for (Body b : BODIES) {
                poses.pushPose();
                try {
                    Vec3 local = b.center.subtract(eye);
                    poses.translate(local.x, local.y, local.z);
                    float r = (float) b.radius;
                    poses.scale(r, r, r);
                    PlanetRenderer.sphere(poses, b.planet.appearance(), b.rotation, 1, StarMapClient.low);
                } finally { poses.popPose(); }
            }
            LightMesh.batch(sector != null, mesh -> {
                lights(mesh, camera, boarding, false);
                if (sector != null) mesh.sector(patch, sector, localEye, false);
                if (drawRoute) routeAndTarget(mesh, orbit, finalOrient, finalSample, time, cruiseOpacity, false);
                if (drawNearbyRing) nearbyRings(mesh, orbit, finalOrient, nearbyProg, false);
            });
            if (drawShip) HoloShipRenderer.drawBillboard(false);

            if (StarMapClient.bloom && !StarMapClient.low) {
                SelectiveBloom.apply(() -> {
                    LightMesh.batch(sector != null, mesh -> {
                        lights(mesh, camera, boarding, true);
                        if (sector != null) mesh.sector(patch, sector, localEye, true);
                        if (drawRoute) routeAndTarget(mesh, orbit, finalOrient, finalSample, time, cruiseOpacity, true);
                        if (drawNearbyRing) nearbyRings(mesh, orbit, finalOrient, nearbyProg, true);
                    });
                    if (drawShip) HoloShipRenderer.drawBillboard(true);
                }, 1);
            }
            if (boarding) {
                Vec3 offset = CENTER.subtract(eye);
                poses.pushPose();
                try {
                    poses.translate(offset.x, offset.y, offset.z);
                    float scale = (float) GLOBE_RADIUS;
                    poses.scale(scale, scale, scale);
                    PlanetRenderer.belt(poses, since, 1, StarMapClient.low);
                } finally { poses.popPose(); }
            }
        } finally {
            view.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void routeAndTarget(LightMesh mesh, OrbitState orbit, Quaternionf globeRot,
                                       OrbitNav.CruiseSample sample, double time, float opacity, boolean emission) {
        OrbitNav.Vec3d startU = OrbitNav.unitFromLatLon(orbit.fromLat(), orbit.fromLon());
        OrbitNav.Vec3d endU = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
        double progress = sample.arcProgress();
        int steps = StarMapClient.low ? 36 : 72;
        double arcR = GLOBE_RADIUS + 0.036;
        Vector3f prev = null;
        double prevT = 0.0;
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            OrbitNav.Vec3d u = OrbitNav.slerpUnit(startU, endU, t);
            Vector3f w = globeRot.transform(new Vector3f((float) u.x(), (float) u.y(), (float) u.z()));
            float lx = (float) (CENTER.x + w.x * arcR - eye.x);
            float ly = (float) (CENTER.y + w.y * arcR - eye.y);
            float lz = (float) (CENTER.z + w.z * arcR - eye.z);
            if (prev != null) {
                double mid = (prevT + t) * 0.5;
                if (mid >= progress) {
                    // Unflown arc: luminous directional cyan-gold pulse stream.
                    double pulse = 0.55 + 0.45 * Math.sin((mid - progress) * 26.0 - time * 7.5);
                    int rgb = pulse > 0.72 ? 0xffe97d : 0x56ecff;
                    double a = (emission ? 0.92 : 0.78) * (0.65 + 0.35 * pulse) * opacity;
                    float hw = emission ? 0.022f : 0.017f;
                    int col = alpha(rgb, a);
                    mesh.ribbon3D(prev.x, prev.y, prev.z, lx, ly, lz, hw, col, col);
                } else {
                    // Flown segment: dimmed, fading out behind ship; short bright ion wake right behind stern.
                    double behind = progress - mid;
                    double wake = behind < 0.10 ? (1.0 - behind / 0.10) : 0.0;
                    double flownFade = Math.max(0.0, 1.0 - behind * 1.45);
                    double a = ((emission ? 0.08 : 0.22) * flownFade + wake * (emission ? 0.85 : 0.65)) * opacity;
                    if (a > 0.02) {
                        int rgb = wake > 0.2 ? 0x6cf4ff : 0x2e8cb0;
                        int col = alpha(rgb, a);
                        mesh.ribbon3D(prev.x, prev.y, prev.z, lx, ly, lz,
                                (float) (0.010 + 0.010 * wake), col, col);
                    }
                }
            }
            prev = new Vector3f(lx, ly, lz);
            prevT = t;
        }

        // Contracting targeting rings at destination on the globe surface.
        Vector3f destW = globeRot.transform(new Vector3f((float) endU.x(), (float) endU.y(), (float) endU.z())).normalize();
        Vec3 ringPos = CENTER.add(destW.x * (GLOBE_RADIUS + 0.024), destW.y * (GLOBE_RADIUS + 0.024), destW.z * (GLOBE_RADIUS + 0.024));
        Quaternionf align = new Quaternionf().rotationTo(0, 0, 1, destW.x, destW.y, destW.z);
        for (int k = 0; k < 2; k++) {
            double cycle = (time * 0.85 + k * 0.5) % 1.0;
            double r = 0.22 * (1.0 - cycle) + 0.035;
            double a = Math.sin(cycle * Math.PI) * (emission ? 0.90 : 0.82) * opacity;
            int col = alpha(0xffde59, a);
            Matrix4f m = at(ringPos).rotate(align);
            mesh.ring(m, r, r + 0.018, col, col, false);
        }
        int dotCol = alpha(0xfff1a6, (emission ? 0.95 : 0.90) * opacity);
        mesh.ring(at(ringPos).rotate(align), 0.0, 0.036, dotCol, dotCol, false);
    }

    private static void nearbyRings(LightMesh mesh, OrbitState orbit, Quaternionf globeRot,
                                    float prog, boolean emission) {
        OrbitNav.Vec3d destU = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
        Vector3f destW = globeRot.transform(new Vector3f((float) destU.x(), (float) destU.y(), (float) destU.z())).normalize();
        Vec3 ringPos = CENTER.add(destW.x * (GLOBE_RADIUS + 0.028), destW.y * (GLOBE_RADIUS + 0.028), destW.z * (GLOBE_RADIUS + 0.028));
        Quaternionf align = new Quaternionf().rotationTo(0, 0, 1, destW.x, destW.y, destW.z);
        double fade = Math.sin(Math.clamp(prog, 0f, 1f) * Math.PI);
        double r1 = 0.05 + 0.34 * prog;
        double r2 = 0.28 * (1.0 - prog) + 0.04;
        int c1 = alpha(0x6cf4ff, fade * (emission ? 0.95 : 0.85));
        int c2 = alpha(0xffdf53, fade * (emission ? 0.95 : 0.85));
        mesh.ring(at(ringPos).rotate(align), r1, r1 + 0.022, c1, c1, false);
        mesh.ring(at(ringPos).rotate(align), r2, r2 + 0.018, c2, c2, false);
    }

    private static void buildCruiseHud(OrbitState orbit, Quaternionf globeRot,
                                       OrbitNav.CruiseSample sample, float opacity) {
        OrbitNav.Vec3d startU = OrbitNav.unitFromLatLon(orbit.fromLat(), orbit.fromLon());
        OrbitNav.Vec3d endU = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
        double aheadT = Math.min(1.0, sample.arcProgress() + 0.09);
        OrbitNav.Vec3d aheadU = OrbitNav.slerpUnit(startU, endU, aheadT);
        Vector3f aheadW = globeRot.transform(new Vector3f((float) aheadU.x(), (float) aheadU.y(), (float) aheadU.z())).normalize();
        Vec3 anchor3D = CENTER.add(aheadW.x * (GLOBE_RADIUS + 0.17), aheadW.y * (GLOBE_RADIUS + 0.17), aheadW.z * (GLOBE_RADIUS + 0.17));
        Disc anchor2D = project(anchor3D);
        if (anchor2D == null) return;

        // Check if near/behind limb or overlapping ship silhouette; shift outward with crisp leader line.
        double facingDot = new Vec3(aheadW.x, aheadW.y, aheadW.z).dot(eye.subtract(CENTER));
        boolean occludedOrLimb = !StarMath.facing(facingDot, GLOBE_RADIUS + 0.05);
        Disc center2D = project(CENTER);
        double lx = anchor2D.x();
        double ly = anchor2D.y() - 18.0;
        boolean needLeader = false;
        if (occludedOrLimb && center2D != null) {
            double dx = anchor2D.x() - center2D.x();
            double dy = anchor2D.y() - center2D.y();
            double d = Math.hypot(dx, dy);
            if (d < 1.0) { dx = 0.0; dy = -1.0; d = 1.0; }
            double push = Math.max(36.0, (target != null ? target.r() * 0.22 : 36.0));
            lx = anchor2D.x() + (dx / d) * push;
            ly = anchor2D.y() + (dy / d) * push;
            needLeader = true;
        }
        String label = String.format(Locale.US, "剩余 %,d km", sample.displayRemainingKm());
        currentRouteHud = new RouteHud(true, label, anchor2D.x(), anchor2D.y(), lx, ly, needLeader, opacity, false);
    }

    private static void buildNearbyHud(OrbitState orbit, Quaternionf globeRot, float prog) {
        OrbitNav.Vec3d destU = OrbitNav.unitFromLatLon(orbit.lat(), orbit.lon());
        Vector3f destW = globeRot.transform(new Vector3f((float) destU.x(), (float) destU.y(), (float) destU.z())).normalize();
        Vec3 anchor3D = CENTER.add(destW.x * (GLOBE_RADIUS + 0.16), destW.y * (GLOBE_RADIUS + 0.16), destW.z * (GLOBE_RADIUS + 0.16));
        Disc p = project(anchor3D);
        if (p == null) return;
        float op = (float) Math.sin(Math.clamp(prog, 0f, 1f) * Math.PI);
        currentRouteHud = new RouteHud(true, BoardingCopy.nearbyReady(), p.x(), p.y(), p.x(), p.y() - 16, false, op, true);
    }

    /** Drawn in RenderGuiEvent.Post (AFTER SelectiveBloom) so distance text stays razor-sharp and never blooms. */
    static void renderRouteHud(GuiGraphics g) {
        RouteHud hud = currentRouteHud;
        if (hud == null || !hud.visible || hud.opacity <= 0.04f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.options.hideGui || OrbitClient.previewHideHud()) return;
        var font = mc.font;
        int tw = font.width(hud.text);
        int pad = 6;
        int w = tw + pad * 2;
        int h = 15;
        int lx = Math.clamp((int) Math.round(hud.labelX) - w / 2, 6, Math.max(6, g.guiWidth() - w - 6));
        int ly = Math.clamp((int) Math.round(hud.labelY) - h / 2, 6, Math.max(6, g.guiHeight() - h - 6));
        int ax = (int) Math.round(hud.anchorX);
        int ay = (int) Math.round(hud.anchorY);
        int accent = hud.nearby ? 0xffd74e : 0x5eeeff;

        if (hud.leader) {
            // Draw crisp orthogonal-angled leader line from anchor to label edge.
            int tx = lx + w / 2;
            int ty = ly + h / 2;
            int steps = Math.max(1, (int) Math.ceil(Math.hypot(tx - ax, ty - ay)));
            int lineCol = alpha(accent, hud.opacity * 0.85);
            for (int i = 0; i <= steps; i += 2) {
                int px = ax + (tx - ax) * i / steps;
                int py = ay + (ty - ay) * i / steps;
                g.fill(px, py, px + 1, py + 1, lineCol);
            }
            g.fill(ax - 1, ay - 1, ax + 2, ay + 2, alpha(0xffe870, hud.opacity));
        }

        g.fill(lx, ly, lx + w, ly + h, alpha(0x091622, hud.opacity * 0.88));
        g.fill(lx, ly, lx + 2, ly + h, alpha(accent, hud.opacity));
        g.fill(lx, ly, lx + w, ly + 1, alpha(accent, hud.opacity * 0.45));
        g.drawString(font, hud.text, lx + pad, ly + 4, alpha(hud.nearby ? 0xffe97e : 0xe8fbff, hud.opacity), false);
    }

    private static Matrix4f at(Vec3 p) {
        return new Matrix4f().translation((float) (p.x - eye.x), (float) (p.y - eye.y), (float) (p.z - eye.z));
    }

    private static void lights(LightMesh mesh, Camera camera, boolean band, boolean emission) {
        if (BODIES.size() > 1) {
            Matrix4f plane = at(CENTER.add(0, -.36, 0)).rotateX((float) Math.PI / 2);
            for (double r : new double[]{1.36, 2.12, 2.74}) {
                int a = alpha(0x54cfff, emission ? .72 : .47);
                mesh.ring(plane, r - .009, r + .009, a, a, r > 2.4);
            }
            mesh.ring(at(CENTER.add(0, -1.79, 0)).rotateX((float) Math.PI / 2),
                    .2, 2.9, alpha(0x409ef0, .40), 0x000b4ede, false);
        }
        for (Body b : BODIES) {
            Vec3 direction = eye.subtract(b.center);
            double distance = direction.length(), r = b.radius;
            if (distance < r + .05) continue;
            direction = direction.normalize();
            Matrix4f rim = at(b.center.add(direction.scale(r * r / distance))).rotate(
                    new Quaternionf().rotationTo(0, 0, 1, (float) direction.x, (float) direction.y, (float) direction.z));
            double projected = r * Math.sqrt(1 - r * r / (distance * distance));
            mesh.ring(rim, projected * .99, projected * (emission ? 1.05 : 1.08),
                    alpha(tint(b.planet), emission ? .88 : .52), alpha(tint(b.planet), 0), false);
        }
        if (band) mesh.belt(at(CENTER).scale((float) GLOBE_RADIUS));
        for (Point point : POINTS) {
            if (point.slot >= 0) continue;
            int color = point.mission.status().equals("open") ? 0xfffee364 : 0xff93a9b0;
            Matrix4f marker = at(point.position).rotate(camera.rotation());
            mesh.ring(marker, emission ? 0 : .046, .078, color, color, false);
        }
    }

    static int tint(Planet p) {
        return switch (p.appearance()) {
            case "basalt", "ember" -> 0xff914e;
            case "gas" -> 0xc8a1ff;
            case "desert" -> 0xffd68b;
            case "ice" -> 0x94edff;
            default -> 0x57cfff;
        };
    }

    private static void markers(Planet planet, Quaternionf rotation, SectorGlobe sector) {
        if (sector != null) {
            Point center = pin(sector.entry, -1, sector.center, rotation, eye, VP, width, height, 0);
            if (center != null) sectorCenter = center.position;
            double hit = SectorGlobe.iconDiameter(MissionCards.centerWidth((int)width, (int)height), (int)height) * .58;
            for (int i = 0; i < SectorGlobe.COUNT; i++)
                visible(pin(sector.entry, i, sector.jobs[i], rotation, eye, VP, width, height, hit));
            return;
        }
        double hit = target == null ? 8 : Math.clamp(target.r()*.095,7,12);
        for (Mission mission : planet.missions()) {
            var n = StarMath.normal(mission.lat(), mission.lon());
            visible(pin(mission, -1, new Vec3(n.x(), n.y(), n.z()), rotation, eye, VP, width, height, hit));
        }
    }

    static Point pin(Mission mission, int slot, Vec3 unit, Quaternionf rotation, Vec3 camera,
                     float[] vp, double w, double h, double radius) {
        Vec3 normal = new Vec3(rotation.transform(unit.toVector3f()));
        double r = slot < 0 ? GLOBE_RADIUS + .025 : SectorGlobe.RADIUS;
        if (!StarMath.facing(normal.dot(camera.subtract(CENTER)), slot < 0 ? GLOBE_RADIUS : r)) return null;
        Vec3 pos = CENTER.add(normal.scale(r));
        Vec3 v = pos.subtract(camera);
        Disc pixel = StarMath.project(vp, v.x, v.y, v.z, w, h);
        if (pixel == null || pixel.x() < 0 || pixel.x() >= w || pixel.y() < 0 || pixel.y() >= h) return null;
        return new Point(mission, slot, new Disc(pixel.x(), pixel.y(), radius), pos);
    }

    private static boolean visible(Point pin) {
        if (pin == null) return false;
        var mc = Minecraft.getInstance();
        if (StarMapClient.active() != null || mc.level == null || mc.player == null) {
            POINTS.add(pin);
            return true;
        }
        if (mc.player.getBoundingBox().clip(eye, pin.position).isPresent()) return false;
        long tick = mc.level.getGameTime();
        VisibilityKey key = new VisibilityKey(
                (long) Math.floor(eye.x / 4.0), (long) Math.floor(eye.y / 4.0), (long) Math.floor(eye.z / 4.0),
                Math.round(pin.position.x * 2), Math.round(pin.position.y * 2), Math.round(pin.position.z * 2),
                pin.slot, pin.mission.id());
        VisibilityEntry cached = VISIBILITY_CACHE.get(key);
        if (cached != null && tick - cached.tick >= 0 && tick - cached.tick < VISIBILITY_TTL_TICKS) {
            if (cached.visible) POINTS.add(pin);
            return cached.visible;
        }
        boolean seen = mc.level.clip(new ClipContext(eye, pin.position, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, mc.player)).getType() == HitResult.Type.MISS;
        VISIBILITY_CACHE.put(key, new VisibilityEntry(seen, tick));
        if (seen) POINTS.add(pin);
        return seen;
    }

    static Point hit(List<Point> pins, double x, double y) {
        double best = Double.POSITIVE_INFINITY;
        Point result = null;
        for (var pin : pins) {
            if (!pin.pixel.contains(x, y)) continue;
            double d = Math.hypot(pin.pixel.x()-x, pin.pixel.y()-y);
            if (d < best) { best = d; result = pin; }
        }
        return result;
    }
}
