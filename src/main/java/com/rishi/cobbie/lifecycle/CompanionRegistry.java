package com.rishi.cobbie.lifecycle;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class CompanionRegistry {
    private final Map<UUID, Set<UUID>> living = new HashMap<>();

    void register(UUID owner, UUID companion) {
        living.computeIfAbsent(owner, ignored -> new HashSet<>()).add(companion);
    }

    void unregister(UUID owner, UUID companion) {
        Set<UUID> companions = living.get(owner);
        if (companions == null) return;
        companions.remove(companion);
        if (companions.isEmpty()) living.remove(owner);
    }

    boolean hasLiving(UUID owner) {
        return living.containsKey(owner);
    }

    void clear() {
        living.clear();
    }
}
