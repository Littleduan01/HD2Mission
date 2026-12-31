package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.starmap.StarVisit;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import com.myhd2.hd2core.bridge.PdcBridgeClient;
import java.lang.reflect.Method;

/** No Paper linkage on a pure NeoForge server. Cache the accessors, never a world or its PDC. */
final class StarDeckBridge {
    private static final String KEY = "hd2deck:starmap_visit";
    private static final Access ACCESS = lookup();
    private static boolean readError;

    private record Access(Method world, Method container, Method get, Object string, Object bytes, Object key,
                          Method set, Method remove, Method parse) {}

    private StarDeckBridge() {}

    private static Access lookup() {
        try {
            Method world = ServerLevel.class.getMethod("getWorld");
            ClassLoader loader = world.getReturnType().getClassLoader();
            Class<?> key = Class.forName("org.bukkit.NamespacedKey", false, loader);
            Class<?> type = Class.forName("org.bukkit.persistence.PersistentDataType", false, loader);
            Class<?> container = Class.forName("org.bukkit.persistence.PersistentDataContainer", false, loader);
            return new Access(world, world.getReturnType().getMethod("getPersistentDataContainer"),
                    container.getMethod("get", key, type), type.getField("STRING").get(null), type.getField("BYTE_ARRAY").get(null),
                    key.getMethod("fromString", String.class).invoke(null, KEY),
                    container.getMethod("set", key, type, Object.class), container.getMethod("remove", key),
                    key.getMethod("fromString", String.class));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            HD2Mission.logger().warn("[StarMap] Youer world PDC unavailable, terminal disabled: {}", ex.toString());
            return null;
        }
    }

    private static final Method BUKKIT = bukkit();
    static boolean pdcAvailable() { return PdcBridgeClient.available() || (ACCESS != null && BUKKIT != null); }
    private static Method bukkit() {
        try { return ServerPlayer.class.getMethod("getBukkitEntity"); }
        catch (ReflectiveOperationException e) { return null; }
    }
    /** Player PDC, intentionally distinct from the launch world's PDC. */
    static String profile(ServerPlayer p,String field,String set) {
        if (PdcBridgeClient.available()) {
            return set != null ? PdcBridgeClient.playerSet(p.getUUID(), "hd2game:" + field, set)
                    : PdcBridgeClient.playerGet(p.getUUID(), "hd2game:" + field);
        }
        if (ACCESS==null || BUKKIT==null) return null;
        try {
            Object entity=BUKKIT.invoke(p);
            Object data=PlayerAccess.CONTAINER.invoke(entity);
            Object key=ACCESS.parse.invoke(null,"hd2game:"+field);
            if(set!=null) ACCESS.set.invoke(data,key,ACCESS.string,set);
            return (String)ACCESS.get.invoke(data,key,ACCESS.string);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            if(!readError) HD2Mission.logger().warn("[Armory] Cannot access player profile",ex);
            readError=true;
            return null;
        }
    }

    static void removeProfile(ServerPlayer p, String field) {
        if (PdcBridgeClient.available()) {
            PdcBridgeClient.playerRemove(p.getUUID(), "hd2game:" + field);
            return;
        }
        if (ACCESS == null || BUKKIT == null) return;
        try {
            Object entity = BUKKIT.invoke(p);
            Object data = PlayerAccess.CONTAINER.invoke(entity);
            Object key = ACCESS.parse.invoke(null, "hd2game:" + field);
            ACCESS.remove.invoke(data, key);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
    }

    static String rawWorld(ServerLevel level, String namespacedKey) {
        if (PdcBridgeClient.available()) return PdcBridgeClient.worldGet(level, namespacedKey);
        if (ACCESS == null || level == null) return null;
        try {
            Object pdc = ACCESS.container.invoke(ACCESS.world.invoke(level));
            Object key = ACCESS.parse.invoke(null, namespacedKey);
            return (String) ACCESS.get.invoke(pdc, key, ACCESS.string);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return null;
        }
    }
    private static final class PlayerAccess {
        private static final Method CONTAINER=container();
        private static Method container() {
            try {
                return Class.forName("org.bukkit.persistence.PersistentDataHolder",false,ACCESS.world.getReturnType().getClassLoader())
                        .getMethod("getPersistentDataContainer");
            } catch(ReflectiveOperationException e){return null;}
        }
    }

    enum Field { REQUEST, RESULT, MANIFEST, SURVEY, GRID, DEBRIEF, LIFT, LANDED, DROP_LANDED }

    static byte[] grid(ServerLevel level) {
        if (PdcBridgeClient.available()) return PdcBridgeClient.worldGetBytes(level, pdcKeyName(Field.GRID));
        if (ACCESS == null) return null;
        try {
            Object pdc = ACCESS.container.invoke(ACCESS.world.invoke(level));
            return (byte[]) ACCESS.get.invoke(pdc,key(Field.GRID),ACCESS.bytes);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return new byte[0];
        }
    }

    private static Object key(Field field) throws ReflectiveOperationException {
        return ACCESS.parse.invoke(null, "hd2game:launch_" + field.name().toLowerCase(java.util.Locale.ROOT));
    }

    static String value(ServerLevel level, Field field) {
        if (PdcBridgeClient.available()) return PdcBridgeClient.worldGet(level, pdcKeyName(field));
        if (ACCESS == null) return null;
        try {
            Object pdc = ACCESS.container.invoke(ACCESS.world.invoke(level));
            return (String) ACCESS.get.invoke(pdc, key(field), ACCESS.string);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            if (!readError) HD2Mission.logger().warn("[Launch] Cannot read {}",field,ex);
            readError = true;
            return null;
        }
    }

    static boolean write(ServerLevel level, Field field, String value) {
        if (field == Field.MANIFEST) return false;
        if (PdcBridgeClient.available()) return PdcBridgeClient.worldSet(level, pdcKeyName(field), value);
        if (ACCESS == null) return false;
        try {
            Object pdc = ACCESS.container.invoke(ACCESS.world.invoke(level));
            if (value == null) ACCESS.remove.invoke(pdc, key(field));
            else ACCESS.set.invoke(pdc, key(field), ACCESS.string, value);
            return true;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            HD2Mission.logger().warn("[Launch] Cannot write {}",field,ex);
            return false;
        }
    }

    private static String pdcKeyName(Field field) {
        return "hd2game:launch_" + field.name().toLowerCase(java.util.Locale.ROOT);
    }

    static StarVisit read(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (PdcBridgeClient.available()) {
            String value = PdcBridgeClient.worldGet(level, KEY);
            String members = PdcBridgeClient.worldGet(level, "hd2deck:members");
            return decodeVisit(level, value, members, player.getUUID());
        }
        if (ACCESS == null) return null;
        try {
            Object pdc = ACCESS.container.invoke(ACCESS.world.invoke(level));
            String value = (String) ACCESS.get.invoke(pdc, ACCESS.key, ACCESS.string);
            Object membersKey = ACCESS.parse.invoke(null, "hd2deck:members");
            String members = (String) ACCESS.get.invoke(pdc, membersKey, ACCESS.string);
            return decodeVisit(level, value, members, player.getUUID());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            if (!readError) HD2Mission.logger().warn("[StarMap] Cannot read {}: {}", KEY, ex.toString());
            readError = true;
            return null;
        }
    }

    private static StarVisit decodeVisit(ServerLevel level, String value, String members, java.util.UUID playerId) {
        try {
            StarVisit visit = StarVisit.read(level.dimension().location().getPath(), value, playerId, members);
            if (visit == null && !readError) {
                HD2Mission.logger().warn("[StarMap] Missing or invalid {} on {}, check HD2Deck and R3.1 anchors",
                        KEY, level.dimension().location());
                readError = true;
            }
            return visit;
        } catch (RuntimeException ex) {
            if (!readError) HD2Mission.logger().warn("[StarMap] Cannot read {}: {}", KEY, ex.toString());
            readError = true;
            return null;
        }
    }
}
