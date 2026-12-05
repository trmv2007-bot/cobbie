package com.rishi.cobbie.lifecycle;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompanionRegistryTest {
    @Test
    void unloadedCompanionRemainsRegistered() {
        CompanionRegistry registry = new CompanionRegistry();
        UUID owner = UUID.randomUUID();
        UUID companion = UUID.randomUUID();

        registry.register(owner, companion);

        assertTrue(registry.hasLiving(owner), "an unloaded living companion must still block a duplicate");
    }

    @Test
    void removedCompanionReleasesOnlyItsOwnRegistration() {
        CompanionRegistry registry = new CompanionRegistry();
        UUID owner = UUID.randomUUID();
        UUID removed = UUID.randomUUID();
        UUID remaining = UUID.randomUUID();
        registry.register(owner, removed);
        registry.register(owner, remaining);

        registry.unregister(owner, removed);

        assertTrue(registry.hasLiving(owner));
        registry.unregister(owner, remaining);
        assertFalse(registry.hasLiving(owner));
    }

    @Test
    void clearingAServerSessionDropsEveryOwner() {
        CompanionRegistry registry = new CompanionRegistry();
        UUID owner = UUID.randomUUID();
        registry.register(owner, UUID.randomUUID());

        registry.clear();

        assertFalse(registry.hasLiving(owner));
    }
}
