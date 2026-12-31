package com.myhd2.hd2mission.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2core.bridge.PdcBridgeClient;
import com.myhd2.hd2mission.core.ExtractionResult;
import com.myhd2.hd2mission.core.MissionLifeSnapshot;
import net.minecraft.server.level.ServerLevel;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Reflection keeps the mod loadable on NeoForge without Bukkit. Access only on the server thread. */
final class ExtractionWorldData {
    private static final int LIST_LIMIT = 16;
    private static final class Bukkit {
        private static final Access ACCESS = lookup();
    }

    private record Access(Method world, Method container, Method get, Method set, Object identity,
                          Object terminal, Object stringType) {
        Object data(ServerLevel level) throws ReflectiveOperationException {
            return container.invoke(world.invoke(level));
        }

        String read(Object data, Object key) throws ReflectiveOperationException {
            return (String) get.invoke(data, key, stringType);
        }
    }

    private static Access lookup() {
        try {
            Method world = ServerLevel.class.getMethod("getWorld");
            Class<?> worldType = world.getReturnType();
            ClassLoader loader = worldType.getClassLoader();
            Class<?> key = Class.forName("org.bukkit.NamespacedKey", false, loader);
            Class<?> type = Class.forName("org.bukkit.persistence.PersistentDataType", false, loader);
            Class<?> container = Class.forName("org.bukkit.persistence.PersistentDataContainer", false, loader);
            Method fromString = key.getMethod("fromString", String.class);
            return new Access(world, worldType.getMethod("getPersistentDataContainer"),
                    container.getMethod("get", key, type), container.getMethod("set", key, type, Object.class),
                    fromString.invoke(null, "hd2game:mission_identity"),
                    fromString.invoke(null, "hd2mission:extraction_terminal"), type.getField("STRING").get(null));
        } catch (ReflectiveOperationException | LinkageError e) {
            HD2Mission.logger().warn("[Extraction] Bukkit world PDC unavailable. Terminal publication disabled.", e);
            return null;
        }
    }

    static String identity(ServerLevel level) {
        if (PdcBridgeClient.available()) return PdcBridgeClient.worldGet(level, "hd2game:mission_identity");
        var access = Bukkit.ACCESS;
        if (access == null) return null;
        try {
            return access.read(access.data(level), access.identity);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    static void publish(ServerLevel level, String outcome, UUID attempt, long tick,
                        ExtractionResult result, MissionLifeSnapshot life) {
        var access = Bukkit.ACCESS;
        if (access == null && !PdcBridgeClient.available()) return;
        try {
            String terminal;
            String encoded;
            if (PdcBridgeClient.available()) {
                if (PdcBridgeClient.worldGet(level, "hd2mission:extraction_terminal") != null) return;
                encoded = PdcBridgeClient.worldGet(level, "hd2game:mission_identity");
                if (encoded == null || ExtractionLaunchOrigin.parseCreator(level, encoded) == null) {
                    throw new IllegalArgumentException("Missing or invalid Worker mission identity");
                }
                terminal = encode(UUID.fromString(encoded.substring(0, 36)), outcome, attempt, tick, result, life);
                if (result != null && "EXTRACTED".equals(outcome)) HomecomingServer.capture(level, result);
                if (!PdcBridgeClient.worldSet(level, "hd2mission:extraction_terminal", terminal))
                    throw new IllegalStateException("terminal PDC write failed");
            } else {
                Object data = access.data(level);
                if (access.read(data, access.terminal) != null) return;
                encoded = access.read(data, access.identity);
                if (encoded == null || ExtractionLaunchOrigin.parseCreator(level, encoded) == null) {
                    throw new IllegalArgumentException("Missing or invalid Worker mission identity");
                }
                terminal = encode(UUID.fromString(encoded.substring(0, 36)), outcome, attempt, tick, result, life);
                if (result != null && "EXTRACTED".equals(outcome)) HomecomingServer.capture(level, result);
                access.set.invoke(data, access.terminal, access.stringType, terminal);
            }
            // Send before Worker moves the squad to its base world and Velocity reconfigures the client.
            if (result != null && "EXTRACTED".equals(outcome)) {
                UUID mission = UUID.fromString(encoded.substring(0, 36));
                for (var player : level.players()) {
                    if (result.extracted().contains(player.getUUID()))
                        com.myhd2.hd2mission.network.TransferPayload.send(player, mission, true);
                }
            }
            HD2Mission.logger().info("[Extraction] Published terminal world={} attempt={} outcome={}",
                    level.dimension().location(), attempt, outcome);
        } catch (ReflectiveOperationException | RuntimeException e) {
            HD2Mission.logger().error("[Extraction] Failed to publish terminal world={} attempt={} outcome={}",
                    level.dimension().location(), attempt, outcome, e);
        }
    }

    static String encode(UUID mission, String outcome, UUID attempt, long tick,
                         ExtractionResult result, MissionLifeSnapshot life) {
        var root = new JsonObject();
        root.addProperty("schema", 1);
        root.addProperty("missionId", mission.toString());
        root.addProperty("outcome", outcome);
        root.addProperty("attemptId", attempt.toString());
        root.addProperty("completionTick", tick);
        root.add("extracted", members(result == null ? List.of() : result.extracted()));
        root.add("leftBehind", members(result != null ? result.leftBehind() : life == null ? List.of()
                : life.players().stream().map(MissionLifeSnapshot.Player::playerId).toList()));
        var objectives = result == null ? null : result.objectives();
        var summary = new JsonObject();
        summary.addProperty("primary", objectives == null ? "0/0" : objectives.primaryComplete() + "/" + objectives.primaryTotal());
        summary.addProperty("secondary", objectives == null ? "0/0" : objectives.secondaryComplete() + "/" + objectives.secondaryTotal());
        summary.addProperty("anyFailed", objectives != null && objectives.anyFailed());
        var entries = new JsonArray();
        if (objectives != null) {
            for (var objective : objectives.summaries().stream().limit(LIST_LIMIT).toList()) {
                var entry = new JsonObject();
                entry.addProperty("id", objective.definitionId());
                entry.addProperty("state", objective.state());
                entries.add(entry);
            }
        }
        summary.add("summaries", entries);
        summary.addProperty("truncated", objectives != null && objectives.summaries().size() > LIST_LIMIT);
        root.add("objectives", summary);
        var status = new JsonObject();
        status.addProperty("living", life == null ? 0 : life.livingCount());
        status.addProperty("waiting", life == null ? 0 : life.waitingCount());
        status.addProperty("podsInbound", life == null ? 0 : life.podInboundCount());
        status.addProperty("wiped", life != null && life.wiped());
        status.addProperty("reinforcements", life == null ? 0 : life.reinforcementRemaining());
        root.add("life", status);
        String json = root.toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > 8192) {
            throw new IllegalArgumentException("Terminal exceeds 8192 bytes");
        }
        return json;
    }

    private static JsonArray members(Collection<UUID> ids) {
        if (ids.size() > LIST_LIMIT) throw new IllegalArgumentException("Terminal exceeds participant limit");
        var array = new JsonArray();
        ids.stream().sorted().forEach(id -> array.add(id.toString()));
        return array;
    }

    private ExtractionWorldData() {}
}
