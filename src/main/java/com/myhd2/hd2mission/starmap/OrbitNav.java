package com.myhd2.hd2mission.starmap;

/**
 * Shared spherical great-circle navigation and voyage motion math.
 * Coordinates match StarMath.normal / PlanetMesh: +Y north, +Z lon 0, +X lon +90E.
 * Guarantees finite unit vectors, shortest arc <= pi, zero NaN/negative distances,
 * and deterministic handling of identical points, +/-180 deg seam, poles, and antipodes.
 */
public final class OrbitNav {
    public static final double DEFAULT_NEARBY_KM = 50.0;
    public static final int DEFAULT_CRUISE_MIN_MS = 4500;
    public static final int DEFAULT_CRUISE_MAX_MS = 11500;
    public static final int DEFAULT_WARP_MS = 9000;
    /** Low-orbit bridge altitude (~127 km on Earth): -11.37 deg tangent limb; combined with 16 deg bow pitch places the horizon at +4.63 deg in the front viewport. */
    public static final float BRIDGE_ORBIT_RADIUS = 1.020f;
    /** Gentle rest bow-down pitch (degrees) so the curved planet & atmosphere frame cleanly behind the starmap table without diving vertically. */
    public static final double BRIDGE_REST_BOW_PITCH_DEG = 16.0;
    /** Default rest bow-down pitch in radians. */
    public static final double BRIDGE_REST_BOW_PITCH_RAD = Math.toRadians(BRIDGE_REST_BOW_PITCH_DEG);
    private static final double EPS = 1e-9;

    /** Effective rest bow-down pitch (radians), supporting live JVM tuning via {@code -Dhd2mission.bridge.pitchDeg=<0..30>}. */
    public static double restBowPitchRad() {
        String raw = System.getProperty("hd2mission.bridge.pitchDeg");
        if (raw == null || raw.isBlank()) {
            return BRIDGE_REST_BOW_PITCH_RAD;
        }
        try {
            double deg = Double.parseDouble(raw.trim());
            if (Double.isFinite(deg)) {
                return Math.toRadians(Math.clamp(deg, 0.0, 30.0));
            }
        } catch (NumberFormatException ignored) {
        }
        return BRIDGE_REST_BOW_PITCH_RAD;
    }

    /** Effective low-orbit bridge radius, supporting live JVM tuning via {@code -Dhd2mission.bridge.orbitRadius=<1.01..1.18>}. */
    public static float bridgeOrbitRadius() {
        String raw = System.getProperty("hd2mission.bridge.orbitRadius");
        if (raw == null || raw.isBlank()) {
            return BRIDGE_ORBIT_RADIUS;
        }
        try {
            float r = Float.parseFloat(raw.trim());
            if (Float.isFinite(r)) {
                return Math.clamp(r, 1.010f, 1.180f);
            }
        } catch (NumberFormatException ignored) {
        }
        return BRIDGE_ORBIT_RADIUS;
    }

    public record BridgeFrame(Vec3d right, Vec3d up, Vec3d forward) {}

    public record Vec3d(double x, double y, double z) {
        public double dot(Vec3d o) { return x * o.x + y * o.y + z * o.z; }
        public Vec3d cross(Vec3d o) {
            return new Vec3d(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
        }
        public Vec3d add(Vec3d o) { return new Vec3d(x + o.x, y + o.y, z + o.z); }
        public Vec3d sub(Vec3d o) { return new Vec3d(x - o.x, y - o.y, z - o.z); }
        public Vec3d scale(double s) { return new Vec3d(x * s, y * s, z * s); }
        public double len() { return Math.sqrt(x * x + y * y + z * z); }
        public Vec3d normalize() {
            double l = len();
            return l > 1e-12 ? new Vec3d(x / l, y / l, z / l) : new Vec3d(0, 0, 1);
        }
    }

    public record LatLon(double lat, double lon) {}

    public record DistanceResult(boolean valid, double angleRad, double km, String fallbackReason) {
        public static DistanceResult invalid(String reason) {
            return new DistanceResult(false, 0.0, 0.0, reason);
        }
    }

    public record Config(double nearbyThresholdKm, int cruiseMinMs, int cruiseMaxMs, int warpDurationMs) {
        public static final Config DEFAULT = new Config(
                DEFAULT_NEARBY_KM, DEFAULT_CRUISE_MIN_MS, DEFAULT_CRUISE_MAX_MS, DEFAULT_WARP_MS);

        public Config {
            if (!Double.isFinite(nearbyThresholdKm) || nearbyThresholdKm < 0) nearbyThresholdKm = DEFAULT_NEARBY_KM;
            cruiseMinMs = Math.clamp(cruiseMinMs, 2000, 20000);
            cruiseMaxMs = Math.clamp(cruiseMaxMs, cruiseMinMs, 30000);
            warpDurationMs = Math.clamp(warpDurationMs, 4000, 20000);
        }
    }

    public record CruiseSample(Vec3d subsat, double lat, double lon, double headingDeg,
                               double arcProgress, double remainingKm, double totalKm,
                               double speedNorm, double yawRateNorm, double bankRad,
                               double pitchTrimRad, double shakeIntensity, boolean arrived) {
        public long displayRemainingKm() {
            if (arrived || remainingKm <= 0.0) return 0L;
            return Math.max(1L, Math.round(remainingKm));
        }
    }

    private OrbitNav() {}

    public static double wrapLon(double lonDeg) {
        if (!Double.isFinite(lonDeg)) return 0.0;
        double r = Math.IEEEremainder(lonDeg, 360.0);
        return r == -180.0 ? 180.0 : r;
    }

    public static double wrapHeading(double headingDeg) {
        if (!Double.isFinite(headingDeg)) return 0.0;
        double r = Math.IEEEremainder(headingDeg, 360.0);
        return r == -180.0 ? 180.0 : r;
    }

    public static double shortestAngleDeltaDeg(double fromDeg, double toDeg) {
        return Math.IEEEremainder(toDeg - fromDeg, 360.0);
    }

    public static boolean validLatLon(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0;
    }

    public static Vec3d unitFromLatLon(double latDeg, double lonDeg) {
        double lat = Math.toRadians(Math.clamp(latDeg, -90.0, 90.0));
        double lon = Math.toRadians(wrapLon(lonDeg));
        double c = Math.cos(lat);
        return new Vec3d(Math.sin(lon) * c, Math.sin(lat), Math.cos(lon) * c).normalize();
    }

    public static LatLon latLonFromUnit(Vec3d u) {
        Vec3d n = u.normalize();
        double lat = Math.toDegrees(Math.asin(Math.clamp(n.y(), -1.0, 1.0)));
        double horiz = Math.hypot(n.x(), n.z());
        double lon = horiz < 1e-10 ? 0.0 : Math.toDegrees(Math.atan2(n.x(), n.z()));
        return new LatLon(lat, wrapLon(lon));
    }

    /** Exact great-circle central angle in [0, pi], numerically stable near 0 and near pi. */
    public static double centralAngle(Vec3d a, Vec3d b) {
        Vec3d ua = a.normalize(), ub = b.normalize();
        double diff = ua.sub(ub).len();
        double sum = ua.add(ub).len();
        return Math.clamp(2.0 * Math.atan2(diff, sum), 0.0, Math.PI);
    }

    public static DistanceResult distance(double fromLat, double fromLon,
                                          double toLat, double toLon, double radiusKm) {
        if (!validLatLon(fromLat, fromLon) || !validLatLon(toLat, toLon)) {
            return DistanceResult.invalid("星下点或任务点经纬度无效，已回退至安全轨道");
        }
        if (!Double.isFinite(radiusKm) || radiusKm <= 0.0) {
            return DistanceResult.invalid("行星物理半径配置无效，无法计算轨道里程");
        }
        double angle = centralAngle(unitFromLatLon(fromLat, fromLon), unitFromLatLon(toLat, toLon));
        double km = radiusKm * angle;
        if (!Double.isFinite(km) || km < 0.0) {
            return DistanceResult.invalid("轨道弧长计算异常，已启用安全降级");
        }
        return new DistanceResult(true, angle, km, "");
    }

    /** Deterministic rotation axis orthogonal to a (and b when not collinear/antipodal). */
    public static Vec3d greatCircleAxis(Vec3d a, Vec3d b) {
        Vec3d ua = a.normalize(), ub = b.normalize();
        Vec3d c = ua.cross(ub);
        if (c.len() > 1e-6) return c.normalize();
        // Same point or antipodal: pick deterministic orthogonal meridian axis.
        Vec3d ref = Math.abs(ua.y()) < 0.9 ? new Vec3d(0, 1, 0) : new Vec3d(1, 0, 0);
        return ua.cross(ref).normalize();
    }

    /** Rotate vector v around unit axis k by angleRad (Rodrigues' formula). */
    public static Vec3d rotateAround(Vec3d v, Vec3d k, double angleRad) {
        double c = Math.cos(angleRad), s = Math.sin(angleRad);
        return v.scale(c).add(k.cross(v).scale(s)).add(k.scale(k.dot(v) * (1.0 - c)));
    }

    /** Shortest great-circle spherical interpolation between unit vectors a and b for f in [0, 1]. */
    public static Vec3d slerpUnit(Vec3d a, Vec3d b, double f) {
        double t = Math.clamp(f, 0.0, 1.0);
        Vec3d ua = a.normalize(), ub = b.normalize();
        double angle = centralAngle(ua, ub);
        if (angle < EPS) return ua;
        if (Math.PI - angle < 1e-4) {
            Vec3d axis = greatCircleAxis(ua, ub);
            return rotateAround(ua, axis, t * angle).normalize();
        }
        double sinA = Math.sin(angle);
        double w0 = Math.sin((1.0 - t) * angle) / sinA;
        double w1 = Math.sin(t * angle) / sinA;
        return ua.scale(w0).add(ub.scale(w1)).normalize();
    }

    /** Unit forward tangent along the shortest great circle from a to b at progress f in [0, 1]. */
    public static Vec3d tangentAt(Vec3d a, Vec3d b, double f) {
        Vec3d ua = a.normalize(), ub = b.normalize();
        double angle = centralAngle(ua, ub);
        Vec3d pos = slerpUnit(ua, ub, f);
        if (angle < EPS) return tangentFromHeading(pos, 0.0);
        Vec3d axis = greatCircleAxis(ua, ub);
        // Right-hand rotation around axis: d/dtheta = axis x pos
        return axis.cross(pos).normalize();
    }

    /** Local tangent basis (east, north) at unit position pos on the sphere. */
    public static Vec3d localEast(Vec3d pos) {
        Vec3d u = pos.normalize();
        if (Math.abs(u.y()) < 0.9999) {
            return new Vec3d(0, 1, 0).cross(u).normalize();
        }
        return new Vec3d(1, 0, 0);
    }

    public static Vec3d localNorth(Vec3d pos) {
        Vec3d u = pos.normalize();
        Vec3d e = localEast(u);
        return u.cross(e).normalize();
    }

    /** Heading azimuth in degrees: 0 = North, +90 = East, 180 = South, -90 = West. */
    public static double headingDeg(Vec3d pos, Vec3d tangent) {
        Vec3d u = pos.normalize();
        Vec3d t = tangent.sub(u.scale(tangent.dot(u))).normalize();
        Vec3d e = localEast(u);
        Vec3d n = localNorth(u);
        return wrapHeading(Math.toDegrees(Math.atan2(t.dot(e), t.dot(n))));
    }

    public static Vec3d tangentFromHeading(Vec3d pos, double headingDeg) {
        Vec3d u = pos.normalize();
        double rad = Math.toRadians(wrapHeading(headingDeg));
        return localNorth(u).scale(Math.cos(rad)).add(localEast(u).scale(Math.sin(rad))).normalize();
    }

    public static int cruiseDurationMs(double angleRad, Config cfg) {
        double frac = Math.clamp(angleRad / Math.PI, 0.0, 1.0);
        double shaped = Math.pow(frac, 0.62);
        return (int) Math.round(cfg.cruiseMinMs() + (cfg.cruiseMaxMs() - cfg.cruiseMinMs()) * shaped);
    }

    /**
     * Exact C2-smooth monotonic progress p(s) in [0, 1] for cruise phase s in [0, 1]:
     *   - ignition ramp: s in [0, A]  where v(s) = smoothstep(s/A)
     *   - steady cruise: s in [A, B]  where v(s) = 1
     *   - retro braking: s in [B, 1]  where v(s) = 1 - smoothstep((s-B)/(1-B))
     * Integral of 3x^2 - 2x^3 is x^3 - 0.5 x^4 (integral from 0..1 is 0.5).
     */
    private static final double ACCEL_END = 0.24;
    private static final double BRAKE_START = 0.66;
    private static final double TOTAL_AREA = 0.5 * ACCEL_END + (BRAKE_START - ACCEL_END) + 0.5 * (1.0 - BRAKE_START);

    public static double cruiseProgress(double s) {
        double x = Math.clamp(s, 0.0, 1.0);
        if (x <= 0.0) return 0.0;
        if (x >= 1.0) return 1.0;
        double area;
        if (x < ACCEL_END) {
            double q = x / ACCEL_END;
            area = ACCEL_END * (q * q * q - 0.5 * q * q * q * q);
        } else if (x <= BRAKE_START) {
            area = 0.5 * ACCEL_END + (x - ACCEL_END);
        } else {
            double q = (x - BRAKE_START) / (1.0 - BRAKE_START);
            area = 0.5 * ACCEL_END + (BRAKE_START - ACCEL_END)
                    + (1.0 - BRAKE_START) * (q - (q * q * q - 0.5 * q * q * q * q));
        }
        return Math.clamp(area / TOTAL_AREA, 0.0, 1.0);
    }

    public static double cruiseSpeedNorm(double s) {
        double x = Math.clamp(s, 0.0, 1.0);
        if (x <= 0.0 || x >= 1.0) return 0.0;
        if (x < ACCEL_END) {
            double q = x / ACCEL_END;
            return q * q * (3.0 - 2.0 * q);
        }
        if (x <= BRAKE_START) return 1.0;
        double q = (x - BRAKE_START) / (1.0 - BRAKE_START);
        return 1.0 - q * q * (3.0 - 2.0 * q);
    }

    public static double cruiseAccelNorm(double s) {
        double x = Math.clamp(s, 0.0, 1.0);
        if (x > 0.0 && x < ACCEL_END) {
            double q = x / ACCEL_END;
            return 6.0 * q * (1.0 - q) / 1.5; // peak 1.0
        }
        if (x > BRAKE_START && x < 1.0) {
            double q = (x - BRAKE_START) / (1.0 - BRAKE_START);
            return -6.0 * q * (1.0 - q) / 1.5; // peak -1.0 (retrograde brake)
        }
        return 0.0;
    }

    /**
     * Single source of truth for same-planet repositioning:
     * drives table miniature SS Liberty, route arc split, remaining km label,
     * exterior planet rotation, cloud streaming, and inertial camera vibration.
     */
    public static CruiseSample sampleCruise(double fromLat, double fromLon, double fromHeading,
                                            double toLat, double toLon, double radiusKm, double uRaw) {
        double u = Math.clamp(Double.isFinite(uRaw) ? uRaw : 1.0, 0.0, 1.0);
        Vec3d start = unitFromLatLon(fromLat, fromLon);
        Vec3d end = unitFromLatLon(toLat, toLon);
        DistanceResult dist = distance(fromLat, fromLon, toLat, toLon, radiusKm);
        double totalKm = dist.valid() ? dist.km() : 0.0;
        if (dist.angleRad() < EPS) {
            return new CruiseSample(end, toLat, wrapLon(toLon), wrapHeading(fromHeading),
                    1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, true);
        }
        double startCourse = headingDeg(start, tangentAt(start, end, 0.0));
        double yawDelta = shortestAngleDeltaDeg(fromHeading, startCourse);
        double alignFrac = Math.abs(yawDelta) > 4.0
                ? Math.clamp(0.10 + 0.12 * (Math.abs(yawDelta) / 180.0), 0.10, 0.22)
                : 0.05;

        if (u < alignFrac) {
            double q = u / alignFrac;
            double ease = q * q * (3.0 - 2.0 * q);
            double easeDeriv = 6.0 * q * (1.0 - q); // peak 1.5
            double curHeading = wrapHeading(fromHeading + yawDelta * ease);
            double yawRateNorm = Math.clamp((yawDelta / 90.0) * (easeDeriv / 1.5), -1.0, 1.0);
            double bank = -yawRateNorm * Math.toRadians(4.8);
            double shake = Math.abs(yawRateNorm) * 0.42;
            return new CruiseSample(start, fromLat, wrapLon(fromLon), curHeading,
                    0.0, totalKm, totalKm, 0.0, yawRateNorm, bank, 0.0, shake, false);
        }

        double s = (u - alignFrac) / (1.0 - alignFrac);
        boolean arrived = u >= 1.0;
        double progress = arrived ? 1.0 : cruiseProgress(s);
        double speed = arrived ? 0.0 : cruiseSpeedNorm(s);
        double accel = arrived ? 0.0 : cruiseAccelNorm(s);
        Vec3d pos = arrived ? end : slerpUnit(start, end, progress);
        Vec3d tan = tangentAt(start, end, progress);
        double heading = headingDeg(pos, tan);
        LatLon ll = latLonFromUnit(pos);
        double remKm = arrived ? 0.0 : Math.max(0.0, totalKm * (1.0 - progress));
        // Subtle pitch trim: nose dips slightly on ignition thrust, lifts/braces during retro-brake
        double pitchTrim = accel > 0 ? 0.018 * accel : 0.028 * accel;
        // Decaying inertial tremor only during ignition thrust & retro-braking (zero at steady cruise)
        double shake = 0.0;
        if (!arrived) {
            if (accel > 0.02) shake = accel * 0.62;
            else if (accel < -0.02) shake = (-accel) * 0.85;
        }
        return new CruiseSample(pos, ll.lat(), ll.lon(), heading, progress, remKm, totalKm,
                speed, 0.0, 0.0, pitchTrim, shake, arrived);
    }

    /**
     * Orthonormal Super Destroyer deck frame in planet body space (+X right, +Y deck up, -Z bow forward).
     * At rest (bank = 0, pitchTrim = 0), the bow pitches gently down toward the planet by
     * {@link #restBowPitchRad()} (default 16 deg, strictly non-vertical) while starboard (+X) stays
     * strictly tangent (zero side roll), framing the curved planet and glowing atmosphere clearly
     * through the front viewport from the starmap table.
     */
    public static BridgeFrame bridgeFrame(Vec3d subsat, double headingDeg,
                                          double bankRad, double pitchTrimRad) {
        Vec3d u = subsat.normalize();
        Vec3d f0 = tangentFromHeading(u, headingDeg);
        Vec3d r0 = f0.cross(u).normalize();

        double cb = Math.cos(bankRad), sb = Math.sin(bankRad);
        Vec3d r1 = r0.scale(cb).add(u.scale(sb)).normalize();
        Vec3d u1 = u.scale(cb).sub(r0.scale(sb)).normalize();

        double pitch = restBowPitchRad() + pitchTrimRad;
        double cp = Math.cos(pitch), sp = Math.sin(pitch);
        Vec3d fShip = f0.scale(cp).sub(u1.scale(sp)).normalize();
        Vec3d uShip = u1.scale(cp).add(f0.scale(sp)).normalize();
        return new BridgeFrame(r1, uShip, fShip);
    }

    public static float bridgeAtmoRadius(float baseAtmoRadius) {
        float alt = bridgeOrbitRadius() - 1.0f;
        float baseH = Math.max(0.01f, baseAtmoRadius - 1.0f);
        return 1.0f + Math.clamp(baseH * (alt * 0.86f / 0.070f), 0.005f, alt - 0.0012f);
    }

    public static float bridgeCloudRadius(float baseCloudRadius, float bridgeAtmoRadius) {
        float alt = bridgeOrbitRadius() - 1.0f;
        float baseH = Math.max(0.002f, baseCloudRadius - 1.0f);
        float atmoH = Math.max(0.004f, bridgeAtmoRadius - 1.0f);
        return 1.0f + Math.clamp(baseH * (alt * 0.18f / 0.016f), 0.0015f, atmoH * 0.35f);
    }

    public static float bridgeAtmoDensityScale(float baseAtmoRadius, float bridgeAtmoRadius) {
        float baseH = Math.max(0.01f, baseAtmoRadius - 1.0f);
        float bridgeH = Math.max(0.002f, bridgeAtmoRadius - 1.0f);
        return (float) Math.sqrt(baseH / bridgeH);
    }
}
