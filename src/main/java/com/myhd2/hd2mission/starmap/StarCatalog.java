package com.myhd2.hd2mission.starmap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Immutable, versioned display catalog. Spherical coordinates are degrees, never world positions. */
public record StarCatalog(int version, List<Planet> planets) {
    public static final int MAX_ID = 32, MAX_PLANETS = 8, MAX_MISSIONS = 8, MAX_BYTES = 16_384;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Set<String> STATUS = Set.of("open", "preview", "locked");
    private static final Set<String> SKINS = Set.of("earth", "basalt", "ice", "desert", "gas", "ember");

    public static final double DEFAULT_RADIUS_KM = 4820.0, MIN_RADIUS_KM = 500.0, MAX_RADIUS_KM = 200_000.0;

    public record Planet(String id, String name, String appearance, double x, double y,
                         double radius, double radiusKm, String status, String reason, List<Mission> missions) {
        public Planet(String id, String name, String appearance, double x, double y,
                      double radius, String status, String reason, List<Mission> missions) {
            this(id, name, appearance, x, y, radius, defaultRadiusKm(id, appearance), status, reason, missions);
        }

        public static double defaultRadiusKm(String id, String appearance) {
            if ("earth".equals(id) || "earth".equals(appearance)) return 6371.0;
            if ("ember".equals(appearance)) return 5180.0;
            if ("ice".equals(appearance)) return 3950.0;
            if ("desert".equals(appearance)) return 5410.0;
            if ("gas".equals(appearance)) return 28400.0;
            return DEFAULT_RADIUS_KM;
        }

        public Planet {
            checkId(id);
            text(name, 20);
            if (!SKINS.contains(appearance) || !STATUS.contains(status)) throw invalid(id);
            if (reason == null || !reason.isEmpty() || !"open".equals(status)) text(reason, 64);
            double distance = Math.hypot(x, y);
            if (!Double.isFinite(distance) || !Double.isFinite(radius) || radius < .05
                    || radius > .35 || distance + radius > 1) throw invalid(id);
            if (!Double.isFinite(radiusKm) || radiusKm < MIN_RADIUS_KM || radiusKm > MAX_RADIUS_KM)
                throw invalid(id + ".radius_km");
            if ("earth".equals(id) != "earth".equals(appearance)
                    || ("earth".equals(id) && distance != 0)) throw invalid(id);
            missions = List.copyOf(missions);
            if (missions.size() > MAX_MISSIONS || ("open".equals(status)
                    && missions.stream().noneMatch(m -> "open".equals(m.status)))) throw invalid(id);
        }

        public Mission mission(String missionId) {
            for (Mission m : missions) if (m.id.equals(missionId)) return m;
            return null;
        }
    }

    public record Mission(String id, String title, String summary, double lat, double lon,
                          String status, String content) {
        public Mission {
            checkId(id);
            text(title, 32);
            text(summary, 112);
            if (!STATUS.contains(status) || (!"TEST".equals(content) && !"SECTOR".equals(content))
                    || !Double.isFinite(lat) || !Double.isFinite(lon)
                    || Math.abs(lat) > 90 || Math.abs(lon) > 180) throw invalid(id);
        }
    }

    public StarCatalog {
        planets = List.copyOf(planets);
        if (version < 1 || planets.size() < 2 || planets.size() > MAX_PLANETS) throw invalid("version/size");
        Set<String> ids = new HashSet<>();
        Set<String> missions = new HashSet<>();
        boolean playable = false;
        for (int i = 0; i < planets.size(); i++) {
            Planet p = planets.get(i);
            if (!ids.add(p.id)) throw invalid(p.id);
            if (!"earth".equals(p.id) && "open".equals(p.status)) playable = true;
            for (Mission mission : p.missions) {
                if (!missions.add(mission.id)) throw invalid(mission.id);
                if ("SECTOR".equals(mission.content) && (version < 2
                        || !com.myhd2.hd2mission.launch.LaunchManifest.destination(p.id, mission.id)))
                    throw invalid(mission.id);
            }
            for (int j = 0; j < i; j++) {
                Planet q = planets.get(j);
                if (Math.hypot(p.x - q.x, p.y - q.y) < p.radius + q.radius) throw invalid(p.id);
            }
        }
        if (!ids.contains("earth") || !playable) throw invalid("earth/playable planet");
    }

    public Planet planet(String id) {
        for (Planet p : planets) if (p.id.equals(id)) return p;
        return null;
    }

    public boolean selectable(String planetId, String missionId) {
        Planet p = planet(planetId);
        if (p == null || !"open".equals(p.status)) return false;
        Mission m = p.mission(missionId);
        return m != null && "open".equals(m.status);
    }

    public boolean usesSectors() {
        return planets.stream().flatMap(p -> p.missions.stream()).anyMatch(m -> "SECTOR".equals(m.content));
    }

    public static StarCatalog parse(String json) {
        if (json.length() > MAX_BYTES) throw invalid("length");
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        int version = number(root, "version").getAsBigDecimal().intValueExact();
        List<Planet> planets = new ArrayList<>();
        for (JsonElement e : root.getAsJsonArray("planets")) {
            JsonObject p = e.getAsJsonObject();
            List<Mission> missions = new ArrayList<>();
            for (JsonElement child : p.getAsJsonArray("missions")) {
                JsonObject m = child.getAsJsonObject();
                missions.add(new Mission(string(m, "id"), string(m, "title"), string(m, "summary"),
                        number(m, "lat").getAsDouble(), number(m, "lon").getAsDouble(),
                        string(m, "status"), string(m, "content")));
            }
            String id = string(p, "id"), appearance = string(p, "appearance");
            double radiusKm = p.has("radius_km") ? number(p, "radius_km").getAsDouble()
                    : Planet.defaultRadiusKm(id, appearance);
            planets.add(new Planet(id, string(p, "name"), appearance,
                    number(p, "x").getAsDouble(), number(p, "y").getAsDouble(),
                    number(p, "radius").getAsDouble(), radiusKm, string(p, "status"), string(p, "reason"), missions));
        }
        return new StarCatalog(version, planets);
    }

    private static void checkId(String id) {
        if (id == null || !ID.matcher(id).matches()) throw invalid("identifier");
    }

    private static void text(String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '§')) throw invalid("text");
    }

    private static String string(JsonObject object, String name) {
        JsonElement field = object.get(name);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) throw invalid(name);
        return field.getAsString();
    }

    private static JsonElement number(JsonObject object, String name) {
        JsonElement field = object.get(name);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isNumber()) throw invalid(name);
        return field;
    }

    private static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException("Invalid starmap catalog field: " + field);
    }
}
