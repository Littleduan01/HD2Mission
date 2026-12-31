package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.HD2MissionConfig;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.network.StarMapStatePayload;
import com.myhd2.hd2mission.starmap.BoardingCopy;
import com.myhd2.hd2mission.starmap.OrbitNav;
import com.myhd2.hd2mission.starmap.OrbitState;
import com.myhd2.hd2mission.starmap.StarCatalog;
import com.myhd2.hd2mission.starmap.StarSession;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

import java.util.UUID;

/**
 * Client-side orbital clock, voyage state, camera shake, and preview coordinator.
 * Interpolates strictly from server epoch timestamps; never mutates server authority.
 */
@EventBusSubscriber(modid = com.myhd2.hd2mission.HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class OrbitClient {
    private static OrbitState state = OrbitState.DEFAULT_EARTH;
    private static long clockOffsetMs;
    private static boolean offsetSynced;
    private static UUID lastVoyageId = StarSession.NONE;
    private static long nearbyPulseStartMs;
    private static long arrivalFadeStartMs;
    private static boolean wasCruising;
    private static double shakeScale = readInitialShake();
    private static double previewTimeOverride = Double.NaN;
    private static OrbitState previewStateOverride;
    private static boolean previewHideHud;

    private OrbitClient() {}

    private static double readInitialShake() {
        String prop = System.getProperty("hd2mission.orbit.shake");
        if (prop != null) {
            try { return Math.clamp(Double.parseDouble(prop), 0.0, 1.0); }
            catch (NumberFormatException ignored) {}
        }
        return 1.0;
    }

    public static boolean inDeckWorld() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.level.dimension().location().getPath().startsWith("hd2deck_r31_");
    }

    public static long serverNowMs() {
        if (previewStateOverride != null && Double.isFinite(previewTimeOverride)) {
            return previewStateOverride.startEpochMs() + Math.round(previewTimeOverride * 1000.0);
        }
        long local = Util.getMillis();
        return offsetSynced ? local + clockOffsetMs : System.currentTimeMillis();
    }

    public static OrbitState orbit() {
        return previewStateOverride != null ? previewStateOverride : state;
    }

    public static double shakeScale() {
        double cfg = HD2MissionConfig.orbitShakeScale();
        return Math.clamp(Math.min(shakeScale, cfg), 0.0, 1.0);
    }

    public static void setShakeScale(double scale) {
        shakeScale = Math.clamp(scale, 0.0, 1.0);
    }

    public static boolean previewActive() { return previewStateOverride != null; }
    public static boolean previewHideHud() { return previewHideHud; }

    /** Isolated QA/preview override. Never sends packets or touches server state. */
    public static void setPreview(OrbitState override, double secondsSinceStart, boolean hideHud) {
        previewStateOverride = override;
        previewTimeOverride = secondsSinceStart;
        previewHideHud = hideHud;
        if (override != null && override.voyageKind() == OrbitState.WARP) {
            WarpCinema.previewAt(override, secondsSinceStart);
        } else if (override == null) {
            WarpCinema.stop();
        }
    }

    public static void clearPreview() {
        previewStateOverride = null;
        previewTimeOverride = Double.NaN;
        previewHideHud = false;
        WarpCinema.stop();
    }

    public static void accept(StarMapStatePayload payload) {
        BoardingCopy.setLegacy(HD2MissionConfig.legacyBoardingCopy());
        long local = Util.getMillis();
        if (payload.serverEpochMs() > 0) {
            long sampleOffset = payload.serverEpochMs() - local;
            clockOffsetMs = offsetSynced ? (clockOffsetMs * 3 + sampleOffset) / 4 : sampleOffset;
            offsetSynced = true;
        }
        OrbitState next = payload.orbit();
        if (next == null) return;
        if (payload.missionId().isEmpty()) nearbyPulseStartMs = 0L;
        UUID prevId = lastVoyageId;
        state = next;
        long nowMs = serverNowMs();
        boolean newVoyage = !next.voyageId().equals(StarSession.NONE) && !next.voyageId().equals(prevId);
        if (newVoyage) {
            lastVoyageId = next.voyageId();
            if (next.voyageKind() == OrbitState.NEARBY) {
                nearbyPulseStartMs = local;
                wasCruising = false;
                OrbitSound.playCruiseArrive(true);
            } else if (next.voyageKind() == OrbitState.CRUISE && next.inTransit(nowMs)) {
                wasCruising = true;
                arrivalFadeStartMs = 0L;
                OrbitSound.startCruise();
            } else if (next.voyageKind() == OrbitState.WARP && next.inTransit(nowMs)) {
                wasCruising = false;
                arrivalFadeStartMs = 0L;
                // Pre-warm destination textures before the 4.1s warp cut.
                BridgeSpaceRenderer.prewarm(next.planetId(), payload.catalog());
                WarpCinema.begin(next, payload.catalog(), nowMs);
            }
        } else if (next.voyageKind() == OrbitState.WARP && next.inTransit(nowMs) && !WarpCinema.active()) {
            // Reconnected mid-warp: resume smoothly at current server progress.
            BridgeSpaceRenderer.prewarm(next.planetId(), payload.catalog());
            WarpCinema.begin(next, payload.catalog(), nowMs);
        } else if (next.voyageKind() == OrbitState.CRUISE && next.inTransit(nowMs)) {
            // Reconnected mid-cruise: smoothly resume thruster loop without replaying engage ping.
            wasCruising = true;
            OrbitSound.ensureCruiseLoop();
        }
    }

    public static void reset() {
        state = OrbitState.DEFAULT_EARTH;
        offsetSynced = false;
        lastVoyageId = StarSession.NONE;
        nearbyPulseStartMs = 0L;
        arrivalFadeStartMs = 0L;
        wasCruising = false;
        OrbitSound.stopAll();
        WarpCinema.stop();
        HoloShipRenderer.release();
        BridgeSpaceRenderer.release();
    }

    public static boolean inTransit() {
        return orbit().inTransit(serverNowMs()) || WarpCinema.active();
    }

    public static boolean isCruising() {
        OrbitState o = orbit();
        return o.voyageKind() == OrbitState.CRUISE && o.inTransit(serverNowMs());
    }

    /** Brief post-arrival fade window (0..1) so the mini holo ship smoothly fades as the yellow belt opens. */
    public static float arrivalFade() {
        if (previewStateOverride != null && previewStateOverride.voyageKind() == OrbitState.CRUISE) {
            double p = previewStateOverride.progress(serverNowMs());
            return p >= 1.0 ? 0.0f : 1.0f;
        }
        if (isCruising()) return 1.0f;
        if (arrivalFadeStartMs == 0L) return 0.0f;
        double age = (Util.getMillis() - arrivalFadeStartMs) * 0.001;
        return age >= 0.75 ? 0.0f : (float) (1.0 - age / 0.75);
    }

    /** Nearby-ready pulse intensity in [0, 1] over 1.6s when skipping long cruise. */
    public static float nearbyPulseProgress() {
        if (nearbyPulseStartMs == 0L) return -1f;
        double age = (Util.getMillis() - nearbyPulseStartMs) * 0.001;
        if (age < 0 || age > 1.8) return -1f;
        return (float) (age / 1.8);
    }

    /**
     * Authoritative client-side boarding gate:
     * true iff a mission is selected, server orbital clock has arrived for that revision,
     * AND local warp camera has already returned control to the bridge.
     */
    public static boolean boardingAllowed() {
        if (WarpCinema.active()) return false;
        var st = StarMapClient.state();
        if (st == null || st.planetId().isEmpty() || st.missionId().isEmpty()) return false;
        OrbitState o = orbit();
        var sel = new StarSession.Selection(st.planetId(), st.missionId(), st.revision(), st.startedAt());
        return o.arrivedForSelection(sel, serverNowMs());
    }

    public static StarCatalog.Planet activePlanet() {
        var st = StarMapClient.state();
        StarCatalog cat = st != null ? st.catalog() : null;
        OrbitState o = orbit();
        String id = o.planetId();
        if (o.voyageKind() == OrbitState.WARP && o.inTransit(serverNowMs()) && o.progress(serverNowMs()) < 0.455) {
            id = o.fromPlanetId();
        }
        if (cat != null) {
            StarCatalog.Planet p = cat.planet(id);
            if (p != null) return p;
        }
        return null;
    }

    public static String activeAppearance() {
        StarCatalog.Planet p = activePlanet();
        if (p != null) return p.appearance();
        String id = orbit().planetId();
        return switch (id) {
            case "cinder" -> "basalt";
            case "flare" -> "ember";
            case "frost" -> "ice";
            case "dune" -> "desert";
            case "storm" -> "gas";
            default -> "earth";
        };
    }

    public static double activeRadiusKm() {
        StarCatalog.Planet p = activePlanet();
        if (p != null) return p.radiusKm();
        return StarCatalog.Planet.defaultRadiusKm(orbit().planetId(), activeAppearance());
    }

    /** Computes the exact cruise motion sample for the current frame. */
    public static OrbitNav.CruiseSample currentCruiseSample() {
        OrbitState o = orbit();
        long nowMs = serverNowMs();
        if (o.voyageKind() == OrbitState.CRUISE) {
            double u = o.progress(nowMs);
            return OrbitNav.sampleCruise(o.fromLat(), o.fromLon(), o.fromHeading(),
                    o.lat(), o.lon(), activeRadiusKm(), u);
        }
        OrbitNav.Vec3d pos = OrbitNav.unitFromLatLon(o.lat(), o.lon());
        return new OrbitNav.CruiseSample(pos, o.lat(), o.lon(), o.heading(),
                1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, true);
    }

    private static final float[] ZERO_SHAKE = {0f, 0f, 0f};
    private static final float[] SHAKE_OUT = new float[3];

    /** Smooth multi-harmonic inertial micro-shake (degrees: yaw, pitch, roll). Never random white noise. */
    public static float[] inertialShakeAngles() {
        double scale = shakeScale();
        if (scale <= 1e-4 || !inDeckWorld() || WarpCinema.active() || LaunchClient.departing()) {
            return ZERO_SHAKE;
        }
        OrbitState o = orbit();
        if (o.voyageKind() != OrbitState.CRUISE || !o.inTransit(serverNowMs())) {
            return ZERO_SHAKE;
        }
        OrbitNav.CruiseSample s = currentCruiseSample();
        double intensity = s.shakeIntensity() * scale;
        if (intensity <= 1e-4) return ZERO_SHAKE;
        double t = Util.getMillis() * 0.001;
        // Smooth low-frequency filtered harmonics (feels like heavy hull thrust/thruster shudder).
        double nx = Math.sin(t * 17.3) * 0.55 + Math.sin(t * 29.1 + 1.4) * 0.30 + Math.cos(t * 7.8) * 0.15;
        double ny = Math.cos(t * 15.7 + 0.7) * 0.55 + Math.sin(t * 24.6 + 2.1) * 0.30 + Math.sin(t * 9.2) * 0.15;
        double nr = Math.sin(t * 11.4 + 2.6) * 0.65 + Math.cos(t * 21.8) * 0.35;
        SHAKE_OUT[0] = (float) (nx * 0.24 * intensity);
        SHAKE_OUT[1] = (float) (ny * 0.30 * intensity);
        SHAKE_OUT[2] = (float) (nr * 0.36 * intensity);
        return SHAKE_OUT;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (!inDeckWorld()) {
            if (WarpCinema.active()) WarpCinema.stop();
            OrbitSound.stopAll();
            wasCruising = false;
            return;
        }
        OrbitState o = orbit();
        long nowMs = serverNowMs();
        boolean cruisingNow = o.voyageKind() == OrbitState.CRUISE && o.inTransit(nowMs);
        if (wasCruising && !cruisingNow) {
            arrivalFadeStartMs = Util.getMillis();
            if (!WarpCinema.active()) {
                OrbitSound.playCruiseArrive(false);
            }
        }
        wasCruising = cruisingNow;
        WarpCinema.tick();
    }

    @SubscribeEvent
    public static void fog(ViewportEvent.RenderFog event) {
        // Keep interior armored stained glass free from milky overworld horizon fog washout.
        if (inDeckWorld()) {
            event.setNearPlaneDistance(256f);
            event.setFarPlaneDistance(512f);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void cameraAngles(ViewportEvent.ComputeCameraAngles event) {
        float[] shake = inertialShakeAngles();
        if (shake[0] != 0f || shake[1] != 0f || shake[2] != 0f) {
            event.setYaw(event.getYaw() + shake[0]);
            event.setPitch(event.getPitch() + shake[1]);
            event.setRoll(event.getRoll() + shake[2]);
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }
}
