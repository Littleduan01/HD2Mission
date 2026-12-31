package com.myhd2.hd2mission.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Small factory registry; adding a payload does not add a type switch to movement or lifecycle. */
public final class HellpodPayloadRegistry {
    private final Map<String, Supplier<? extends HellpodPayload>> factories = new HashMap<>();
    public synchronized void register(String type, Supplier<? extends HellpodPayload> factory) {
        if (type == null || !type.matches("[a-z0-9_.-]+:[a-z0-9/_.-]+")) {
            throw new IllegalArgumentException("invalid payload type");
        }
        Objects.requireNonNull(factory);
        if (factories.size() >= 64 || factories.putIfAbsent(type, factory) != null) {
            throw new IllegalArgumentException("duplicate or excessive payload type: " + type);
        }
    }
    public synchronized HellpodPayload create(String type) {
        Supplier<? extends HellpodPayload> factory = factories.get(type);
        if (factory == null) throw new IllegalArgumentException("unknown payload: " + type);
        return Objects.requireNonNull(factory.get(), "payload factory returned null");
    }
}
