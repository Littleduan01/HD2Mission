package com.myhd2.hd2mission.starmap;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Authoritative per-player orbital position & voyage clock state.
 * Separated from StarSession.Selection so personal voyage state never breaks
 * team mission equality or leaks stale boarding authorization across reconnects.
 */
public record OrbitState(String planetId, double lat, double lon, double heading,
                         int voyageKind, UUID voyageId,
                         String fromPlanetId, double fromLat, double fromLon, double fromHeading,
                         long startEpochMs, long endEpochMs,
                         String voyageMissionId, long selectionRevision) {
    public static final int IDLE = 0, NEARBY = 1, CRUISE = 2, WARP = 3;
    public static final String DEFAULT_PLANET = "earth";
    public static final double DEFAULT_LAT = 22.0, DEFAULT_LON = 12.0, DEFAULT_HEADING = 0.0;
    public static final int MAX_ENCODED = 240;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");

    public static final OrbitState DEFAULT_EARTH = new OrbitState(
            DEFAULT_PLANET, DEFAULT_LAT, DEFAULT_LON, DEFAULT_HEADING,
            IDLE, StarSession.NONE,
            DEFAULT_PLANET, DEFAULT_LAT, DEFAULT_LON, DEFAULT_HEADING,
            0L, 0L, "", 0L);

    public record Position(String planetId, double lat, double lon, double heading) {}

    public OrbitState {
        if (planetId == null || !ID.matcher(planetId).matches()) planetId = DEFAULT_PLANET;
        if (fromPlanetId == null || !ID.matcher(fromPlanetId).matches()) fromPlanetId = planetId;
        lat = Double.isFinite(lat) ? Math.clamp(lat, -90.0, 90.0) : DEFAULT_LAT;
        lon = OrbitNav.wrapLon(lon);
        heading = OrbitNav.wrapHeading(heading);
        fromLat = Double.isFinite(fromLat) ? Math.clamp(fromLat, -90.0, 90.0) : lat;
        fromLon = OrbitNav.wrapLon(fromLon);
        fromHeading = OrbitNav.wrapHeading(fromHeading);
        if (voyageKind < IDLE || voyageKind > WARP) voyageKind = IDLE;
        if (voyageId == null) voyageId = StarSession.NONE;
        if (startEpochMs < 0) startEpochMs = 0;
        if (endEpochMs < startEpochMs) endEpochMs = startEpochMs;
        if (voyageMissionId == null) voyageMissionId = "";
        if (selectionRevision < 0) selectionRevision = 0;
    }

    public boolean inTransit(long nowEpochMs) {
        return (voyageKind == CRUISE || voyageKind == WARP) && nowEpochMs < endEpochMs;
    }

    public boolean arrived(long nowEpochMs) {
        return !inTransit(nowEpochMs);
    }

    /** True iff this player's ship has arrived for the exact live visit selection revision. */
    public boolean arrivedForSelection(StarSession.Selection selection, long nowEpochMs) {
        if (selection == null || selection.planetId().isEmpty() || selection.missionId().isEmpty()) return false;
        if (selection.revision() <= 0 || selection.revision() != selectionRevision) return false;
        return planetId.equals(selection.planetId())
                && voyageMissionId.equals(selection.missionId())
                && arrived(nowEpochMs);
    }

    public double progress(long nowEpochMs) {
        if (voyageKind == IDLE || voyageKind == NEARBY) return 1.0;
        long span = endEpochMs - startEpochMs;
        if (span <= 0) return 1.0;
        return Math.clamp((double) (nowEpochMs - startEpochMs) / span, 0.0, 1.0);
    }

    public Position positionAt(StarCatalog catalog, long nowEpochMs) {
        if (voyageKind == CRUISE && nowEpochMs < endEpochMs) {
            StarCatalog.Planet p = catalog == null ? null : catalog.planet(planetId);
            double rKm = p == null ? StarCatalog.Planet.defaultRadiusKm(planetId, "basalt") : p.radiusKm();
            var sample = OrbitNav.sampleCruise(fromLat, fromLon, fromHeading, lat, lon, rKm, progress(nowEpochMs));
            return new Position(planetId, sample.lat(), sample.lon(), sample.headingDeg());
        }
        if (voyageKind == WARP && nowEpochMs < endEpochMs) {
            double u = progress(nowEpochMs);
            // Cut to destination planet happens at ~4.1/9.0 of the warp storyboard.
            if (u < 0.455) return new Position(fromPlanetId, fromLat, fromLon, fromHeading);
        }
        return new Position(planetId, lat, lon, heading);
    }

    /** Returns a copy with selectionRevision cleared (used when restoring persisted orbit without active session). */
    public OrbitState withoutSessionPermission() {
        return new OrbitState(planetId, lat, lon, heading, voyageKind, voyageId,
                fromPlanetId, fromLat, fromLon, fromHeading, startEpochMs, endEpochMs, "", 0L);
    }

    /** Reconciles persisted state against current wall clock and live catalog. */
    public OrbitState reconcile(StarCatalog catalog, long nowEpochMs) {
        String p = planetId;
        double la = lat, lo = lon, hd = heading;
        String fp = fromPlanetId;
        double fla = fromLat, flo = fromLon, fhd = fromHeading;
        if (catalog != null && catalog.planet(p) == null) {
            return DEFAULT_EARTH;
        }
        if (catalog != null && catalog.planet(fp) == null) {
            fp = p; fla = la; flo = lo; fhd = hd;
        }
        if (inTransit(nowEpochMs)) {
            return new OrbitState(p, la, lo, hd, voyageKind, voyageId,
                    fp, fla, flo, fhd, startEpochMs, endEpochMs, voyageMissionId, selectionRevision);
        }
        if (voyageKind == CRUISE || voyageKind == WARP) {
            // Arrived while offline or at completion tick: settle coordinates, keep revision if still live.
            return new OrbitState(p, la, lo, hd, IDLE, voyageId,
                    p, la, lo, hd, startEpochMs, endEpochMs, voyageMissionId, selectionRevision);
        }
        return this;
    }

    /** Plans the next voyage from this ship's authoritative position to the target mission. */
    public OrbitState startVoyage(StarCatalog catalog, String targetPlanetId, String targetMissionId,
                                  long revision, long nowEpochMs, OrbitNav.Config config) {
        if (catalog == null) throw new IllegalArgumentException("catalog required");
        StarCatalog.Planet targetPlanet = catalog.planet(targetPlanetId);
        if (targetPlanet == null) throw new IllegalArgumentException("unknown planet: " + targetPlanetId);
        StarCatalog.Mission mission = targetPlanet.mission(targetMissionId);
        if (mission == null) throw new IllegalArgumentException("unknown mission: " + targetMissionId);
        OrbitNav.Config cfg = config == null ? OrbitNav.Config.DEFAULT : config;

        Position cur = positionAt(catalog, nowEpochMs);
        UUID id = UUID.randomUUID();
        double toLat = mission.lat();
        double toLon = OrbitNav.wrapLon(mission.lon());

        if (!cur.planetId().equals(targetPlanetId)) {
            // Cross-planet FTL warp directly into orbit above the target mission zone.
            double arriveHeading = OrbitNav.wrapHeading(0.0);
            return new OrbitState(targetPlanetId, toLat, toLon, arriveHeading,
                    WARP, id,
                    cur.planetId(), cur.lat(), cur.lon(), cur.heading(),
                    nowEpochMs, nowEpochMs + cfg.warpDurationMs(),
                    targetMissionId, revision);
        }

        // Same planet: compute spherical great-circle arc length using configured physical radius.
        OrbitNav.DistanceResult dist = OrbitNav.distance(cur.lat(), cur.lon(), toLat, toLon, targetPlanet.radiusKm());
        if (!dist.valid() || dist.km() <= cfg.nearbyThresholdKm()) {
            // Nearby (or safe fallback if radius invalid): skip long cruise, allow immediate boarding.
            return new OrbitState(targetPlanetId, toLat, toLon, cur.heading(),
                    NEARBY, id,
                    cur.planetId(), cur.lat(), cur.lon(), cur.heading(),
                    nowEpochMs, nowEpochMs,
                    targetMissionId, revision);
        }

        // Distant same-planet cruise: arrive with natural final great-circle tangent heading.
        OrbitNav.Vec3d startU = OrbitNav.unitFromLatLon(cur.lat(), cur.lon());
        OrbitNav.Vec3d endU = OrbitNav.unitFromLatLon(toLat, toLon);
        double finalHeading = OrbitNav.headingDeg(endU, OrbitNav.tangentAt(startU, endU, 1.0));
        int durationMs = OrbitNav.cruiseDurationMs(dist.angleRad(), cfg);
        return new OrbitState(targetPlanetId, toLat, toLon, finalHeading,
                CRUISE, id,
                cur.planetId(), cur.lat(), cur.lon(), cur.heading(),
                nowEpochMs, nowEpochMs + durationMs,
                targetMissionId, revision);
    }

    /** Persistent wire/DB encoding (excludes transient session revision and mission permission). */
    public String encode() {
        return String.format(Locale.ROOT,
                "v1|%s|%.4f|%.4f|%.2f|%d|%s|%s|%.4f|%.4f|%.2f|%d|%d",
                planetId, lat, lon, heading,
                voyageKind == NEARBY ? IDLE : voyageKind,
                voyageId,
                fromPlanetId, fromLat, fromLon, fromHeading,
                startEpochMs, endEpochMs);
    }

    public static OrbitState decode(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_ENCODED) return null;
        String[] f = raw.split("[|]", -1);
        if (f.length != 13 || !"v1".equals(f[0])) return null;
        if (!ID.matcher(f[1]).matches() || !ID.matcher(f[7]).matches()) return null;
        try {
            double lat = Double.parseDouble(f[2]);
            double lon = Double.parseDouble(f[3]);
            double heading = Double.parseDouble(f[4]);
            int kind = Integer.parseInt(f[5]);
            UUID vid = UUID.fromString(f[6]);
            double flat = Double.parseDouble(f[8]);
            double flon = Double.parseDouble(f[9]);
            double fhead = Double.parseDouble(f[10]);
            long start = Long.parseLong(f[11]);
            long end = Long.parseLong(f[12]);
            if (!OrbitNav.validLatLon(lat, lon) || !OrbitNav.validLatLon(flat, flon)
                    || !Double.isFinite(heading) || !Double.isFinite(fhead)
                    || kind < IDLE || kind > WARP || start < 0 || end < start) return null;
            return new OrbitState(f[1], lat, lon, heading, kind, vid,
                    f[7], flat, flon, fhead, start, end, "", 0L);
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }
}
