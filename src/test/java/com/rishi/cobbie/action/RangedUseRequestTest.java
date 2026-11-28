package com.rishi.cobbie.action;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RangedUseRequestTest {

    @Test
    void absentTokensMeanFullChargeAndBodyFacing() {
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, ""));

        assertEquals(0, request.chargeTicks());
        assertNull(request.entityUuid());
        assertFalse(request.hasBlockAim());
    }

    @Test
    void explicitChargeAndEntityAreParsedExactlyOnce() {
        UUID target = UUID.fromString("11111111-2222-3333-4444-555555555555");
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:crossbow", 3, 4, 5,
                "charge=12;entity=" + target));

        assertEquals(12, request.chargeTicks());
        assertEquals(target, request.entityUuid());
        assertTrue(request.hasBlockAim());
        assertEquals(3, request.x());
        assertEquals(4, request.y());
        assertEquals(5, request.z());
    }

    @Test
    void duplicateChargeAndEntityKeysAreRejected() {
        UUID target = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID other = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "charge=12;charge=12")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "charge=12,charge=20")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "entity=" + target + ";entity=" + target)));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "entity=" + target + ",entity=" + other)));
    }

    @Test
    void unrelatedTokensRemainCompatibleAroundRangedKeys() {
        UUID target = UUID.fromString("11111111-2222-3333-4444-555555555555");
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:crossbow", 3, 4, 5,
                "ranged;note=entity=ignored,charge=12;target=sheep,entity=" + target));

        assertEquals(12, request.chargeTicks());
        assertEquals(target, request.entityUuid());
        assertTrue(request.hasBlockAim());
    }

    @Test
    void malformedChargeAndEntityTokensAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "charge=abc")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "charge=0")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "charge=72001")));
        assertThrows(IllegalArgumentException.class, () -> RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:bow", 0, 0, 0, "entity=not-a-uuid")));
    }

    @Test
    void unrelatedDataRemainsCompatibleWithEntityInteraction() {
        RangedUseRequest request = RangedUseRequest.parse(new ActionIntent(
                ActionVocabulary.USE, "minecraft:shears", 0, 0, 0, "sheep"));

        assertEquals(0, request.chargeTicks());
        assertNull(request.entityUuid());
        assertFalse(request.hasBlockAim());
    }
}
