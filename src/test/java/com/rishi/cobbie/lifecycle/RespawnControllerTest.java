package com.rishi.cobbie.lifecycle;

import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RespawnControllerTest {
    @Test
    void nonterminalUnloadsKeepTheCompanionRegistered() {
        assertFalse(RespawnController.isTerminalRemoval(Entity.RemovalReason.UNLOADED_TO_CHUNK));
        assertFalse(RespawnController.isTerminalRemoval(Entity.RemovalReason.UNLOADED_WITH_PLAYER));
        assertFalse(RespawnController.isTerminalRemoval(Entity.RemovalReason.CHANGED_DIMENSION));
        assertFalse(RespawnController.isTerminalRemoval(null));
    }

    @Test
    void deathAndDiscardReleaseTheCompanionRegistration() {
        assertTrue(RespawnController.isTerminalRemoval(Entity.RemovalReason.KILLED));
        assertTrue(RespawnController.isTerminalRemoval(Entity.RemovalReason.DISCARDED));
    }
}
