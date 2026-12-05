package com.rishi.cobbie.opportunity;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What an owner can forbid, and what a sentence that forbids nothing must leave alone.
 *
 * <p>The parser is the risky half: it reads the owner's own words, and a parser that guesses would
 * quietly cancel work nobody asked to lose. So most of this file is the negative cases — a wish, an
 * instruction, a plain statement — each of which must come back null and change nothing.
 */
class OwnerVetoTest {

    private static Opportunity of(Opportunity.Kind kind, ActionIntent... steps) {
        return new Opportunity(null, kind, "because", "it helps", List.of(), 60, Opportunity.Risk.LOW, 1,
                List.of(), "doing it", List.of(steps));
    }

    private static ActionIntent mine(String target, int x) {
        return new ActionIntent(ActionVocabulary.MINE, target, x, 64, 0, "");
    }

    @Test
    void aFamilyWithNoObjectIsAWholeFamily() {
        OwnerVeto.Veto veto = OwnerVeto.parse("never mine");
        assertNotNull(veto);
        assertEquals("mine", veto.family());
        assertTrue(veto.target().isEmpty());
        assertEquals("never mine", veto.describe());
    }

    @Test
    void theObjectIsKeptAndNormalised() {
        assertEquals("oak_log", OwnerVeto.parse("never mine oak_log").target());
        assertEquals("oak_log", OwnerVeto.parse("dont mine the oak logs").target());
        assertEquals("oak_log", OwnerVeto.parse("Do not mine my Oak Log").target());
    }

    @Test
    void politenessAndSynonymsAreRead() {
        assertEquals("mine", OwnerVeto.parse("please never dig").family());
        assertEquals("build", OwnerVeto.parse("don't place torches").family());
        assertEquals("collect", OwnerVeto.parse("never pick up the iron").family());
        assertEquals("hunt", OwnerVeto.parse("stop killing animals").family());
        assertEquals("farm", OwnerVeto.parse("never harvest").family());
        assertEquals("fight", OwnerVeto.parse("never fight").family());
        assertEquals("explore", OwnerVeto.parse("never wander off").family());
    }

    @Test
    void aWishIsNotAProhibition() {
        assertNull(OwnerVeto.parse("I like oak floors"));
        assertNull(OwnerVeto.parse("mine more stone"));
        assertNull(OwnerVeto.parse("the roof is at 4 90 0"));
        assertNull(OwnerVeto.parse("stop"));
        assertNull(OwnerVeto.parse(""));
        assertNull(OwnerVeto.parse(null));
        // A word the vocabulary does not hold is not guessed at, however forbidding it sounds.
        assertNull(OwnerVeto.parse("never cook my beef"));
    }

    @Test
    void theFamilyMatchesItsOwnKindAndStep() {
        OwnerVeto.Veto veto = OwnerVeto.parse("never mine");
        Opportunity logs = of(Opportunity.Kind.MINE, mine("minecraft:oak_log", 1));
        Opportunity cairn = of(Opportunity.Kind.BUILD,
                new ActionIntent(ActionVocabulary.PLACE, "minecraft:cobblestone", 1, 64, 0, ""));
        assertNotNull(OwnerVeto.forbidding(List.of(veto), logs));
        assertNull(OwnerVeto.forbidding(List.of(veto), cairn));
    }

    @Test
    void theObjectNarrowsItToThatMaterial() {
        OwnerVeto.Veto veto = OwnerVeto.parse("never mine oak_log");
        Opportunity oak = of(Opportunity.Kind.MINE, mine("minecraft:oak_log", 1));
        Opportunity stone = of(Opportunity.Kind.MINE, mine("minecraft:stone", 2));
        assertNotNull(OwnerVeto.forbidding(List.of(veto), oak));
        assertNull(OwnerVeto.forbidding(List.of(veto), stone),
                "a veto on oak logs is not a veto on mining");
    }

    @Test
    void aNameThatMatchesNothingVetosNothingBeyondItsFamily() {
        OwnerVeto.Veto veto = OwnerVeto.parse("never mine diamonds");
        Opportunity stone = of(Opportunity.Kind.MINE, mine("minecraft:stone", 2));
        assertNull(OwnerVeto.forbidding(List.of(veto), stone));
        assertTrue(OwnerVeto.names("minecraft:oak_log", "oak_log"));
        assertTrue(OwnerVeto.names("minecraft:oak_log", "oak_logs"));
        assertFalse(OwnerVeto.names("minecraft:stone", "oak_log"));
    }

    @Test
    void keepingCandidatesRemovesOnlyWhatTheOwnerNamed() {
        List<Opportunity> offered = List.of(
                of(Opportunity.Kind.MINE, mine("minecraft:oak_log", 1)),
                of(Opportunity.Kind.BUILD,
                        new ActionIntent(ActionVocabulary.PLACE, "minecraft:cobblestone", 1, 64, 0, "")));
        OwnerVeto.Veto veto = OwnerVeto.parse("never mine oak_log");
        List<Opportunity> kept = offered.stream()
                .filter(o -> OwnerVeto.forbidding(List.of(veto), o) == null)
                .toList();
        assertEquals(1, kept.size());
        assertEquals(Opportunity.Kind.BUILD, kept.get(0).kind());
    }
}
