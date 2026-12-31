package com.myhd2.hd2mission.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Deterministic FIFO with duplicate suppression. */
public final class DeadQueue {
    private final ArrayDeque<UUID> queue = new ArrayDeque<>();
    private final Set<UUID> members = new HashSet<>();

    public boolean offer(UUID id) {
        if (id == null || !members.add(id)) return false;
        queue.addLast(id);
        return true;
    }

    public UUID peek() { return queue.peekFirst(); }

    public UUID poll() {
        UUID id = queue.pollFirst();
        if (id != null) members.remove(id);
        return id;
    }

    public boolean remove(UUID id) {
        if (id == null || !members.remove(id)) return false;
        return queue.remove(id);
    }

    public boolean contains(UUID id) { return members.contains(id); }
    public int size() { return queue.size(); }
    public boolean isEmpty() { return queue.isEmpty(); }
    public List<UUID> snapshot() { return List.copyOf(new ArrayList<>(queue)); }
    public void clear() { queue.clear(); members.clear(); }
}
