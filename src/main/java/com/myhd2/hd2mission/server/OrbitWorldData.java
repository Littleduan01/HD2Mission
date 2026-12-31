package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.starmap.OrbitState;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Fallback per-player orbital persistence stored in overworld SavedData when
 * running outside the full HD2Proxy MySQL network (e.g. standalone/isolated Destroyer).
 */
final class OrbitWorldData extends SavedData {
    private static final String NAME = "hd2mission_player_orbit";
    private final Map<UUID, String> records = new HashMap<>();

    static OrbitWorldData get(MinecraftServer server) {
        if (server == null || server.overworld() == null) return null;
        return server.overworld().getDataStorage().computeIfAbsent(
                new Factory<>(OrbitWorldData::new, OrbitWorldData::load, null), NAME);
    }

    OrbitState read(UUID playerId) {
        return OrbitState.decode(records.get(playerId));
    }

    void write(UUID playerId, OrbitState state) {
        if (playerId == null || state == null) return;
        String encoded = state.encode();
        if (!encoded.equals(records.put(playerId, encoded))) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        CompoundTag map = new CompoundTag();
        records.forEach((id, raw) -> map.putString(id.toString(), raw));
        tag.put("players", map);
        return tag;
    }

    private static OrbitWorldData load(CompoundTag tag, HolderLookup.Provider provider) {
        OrbitWorldData data = new OrbitWorldData();
        CompoundTag map = tag.getCompound("players");
        for (String key : map.getAllKeys()) {
            try {
                UUID id = UUID.fromString(key);
                String raw = map.getString(key);
                if (OrbitState.decode(raw) != null) data.records.put(id, raw);
            } catch (IllegalArgumentException ignored) {}
        }
        return data;
    }
}
