package com.myhd2.hd2mission.core;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Server-created immutable payload metadata; never an input packet. */
public record HellpodPayloadDescriptor(String typeId, UUID claimId, Map<String, String> data) {
    public HellpodPayloadDescriptor {
        Objects.requireNonNull(claimId, "claimId");
        if (typeId == null || !typeId.matches("[a-z0-9_.-]+:[a-z0-9/_.-]+")) {
            throw new IllegalArgumentException("invalid payload type");
        }
        data = Map.copyOf(data);
        if (data.size() > 16 || data.entrySet().stream().anyMatch(e ->
                e.getKey().length() > 64 || e.getValue().length() > 256)) {
            throw new IllegalArgumentException("unbounded payload descriptor");
        }
    }
}
