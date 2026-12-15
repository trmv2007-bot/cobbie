package com.rishi.cobbie.world;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wording of a scan's answer, held still without a world.
 *
 * <p>Every number in these lines is a claim the owner will read as a fact, so three things have to be
 * true of each: the count is the count, the absence says "none", and the sentence names the radius and
 * the chunks it covers. A scan that finds nothing is the case worth the most care — an absence with no
 * boundary is the lie this whole slice exists to remove — so it is tested first and most.
 */
class AreaScanReadingTest {

    private static final AreaScan.Chunks NO_CHUNKS_MISSING = new AreaScan.Chunks(9, 0);

    private static AreaScan.Reading blocks(int count, AreaScan.Found nearest, Map<String, Integer> kinds) {
        return new AreaScan.Reading(AreaScan.RADIUS, AreaScan.DOWN, AreaScan.UP, NO_CHUNKS_MISSING, 44825,
                2_100_000L, new AreaScan.BlockFind("iron ore", count, kinds, nearest), null, null);
    }

    private static AreaScan.Reading mobs(int count, AreaScan.Found nearest, boolean hostile) {
        return new AreaScan.Reading(AreaScan.RADIUS, AreaScan.DOWN, AreaScan.UP, NO_CHUNKS_MISSING, 0, 200_000L,
                null, new AreaScan.MobFind("husk", count, hostile ? count : 0, nearest, hostile), null);
    }

    private static AreaScan.Reading caves(int pockets, AreaScan.Found nearest) {
        return new AreaScan.Reading(AreaScan.RADIUS, AreaScan.DOWN, AreaScan.UP, NO_CHUNKS_MISSING, 44825,
                2_100_000L, null, null, new AreaScan.CaveFind(pockets, nearest));
    }

    @Test
    void anAbsenceNamesItsRadiusAndWhatItCouldNotSee() {
        String line = blocks(0, null, Map.of()).blocksLine();
        assertEquals("no iron ore within 24 blocks of me, 16 down and 8 up - 9 chunks scanned,"
                + " 0 unloaded skipped", line);
    }

    @Test
    void anAbsenceWithUnloadedChunksSaysSoInsteadOfClaimingTheWorld() {
        AreaScan.Reading blind = new AreaScan.Reading(AreaScan.RADIUS, AreaScan.DOWN, AreaScan.UP,
                new AreaScan.Chunks(6, 3), 20000, 1_000_000L,
                new AreaScan.BlockFind("ore", 0, Map.of(), null), null, null);
        assertTrue(blind.blocksLine().contains("6 chunks scanned, 3 unloaded skipped"), blind.blocksLine());
        assertTrue(blind.sawAnyChunk());
    }

    @Test
    void aFindNamesTheCountTheDistanceAndThePlace() {
        String line = blocks(3, new AreaScan.Found("iron_ore", 12, 64, -5, 9.4), Map.of("iron ore", 3))
                .blocksLine();
        assertEquals("3 iron ore within 24 blocks of me, 16 down and 8 up, nearest 9 blocks out at"
                + " 12 64 -5 - 9 chunks scanned, 0 unloaded skipped", line);
    }

    @Test
    void severalKindsAreListedInsideTheCount() {
        Map<String, Integer> kinds = new LinkedHashMap<>();
        kinds.put("iron ore", 3);
        kinds.put("coal ore", 2);
        String line = blocks(5, new AreaScan.Found("iron_ore", 12, 64, -5, 9.4), kinds).blocksLine();
        assertTrue(line.startsWith("5 iron ore within 24 blocks of me"), line);
        assertTrue(line.contains("(3 iron ore, 2 coal ore)"), line);
    }

    @Test
    void aCreatureLineNamesTheKindTheDistanceAndWhetherItIsHostile() {
        String line = mobs(2, new AreaScan.Found("husk", 5, 64, -3, 11.2), true).mobsLine();
        assertTrue(line.startsWith("2 husks within 24 blocks"), line);
        assertTrue(line.contains("nearest husk 11 blocks out at 5 64 -3"), line);
        assertTrue(line.contains("and it is hostile"), line);
    }

    @Test
    void noCreatureIsAnAnswerToo() {
        assertEquals("no husks within 24 blocks - 9 chunks scanned, 0 unloaded skipped",
                mobs(0, null, false).mobsLine());
    }

    @Test
    void aCaveIsPlacedByHowFarDownItIs() {
        String line = caves(1, new AreaScan.Found("cave", 12, 52, -3, 7.1)).cavesLine();
        assertEquals("1 open space below within 16 blocks, nearest 7 blocks down at 12 52 -3 -"
                + " 9 chunks scanned, 0 unloaded skipped", line);
    }

    @Test
    void noOpenSpaceIsTheExplicitNo() {
        assertEquals("no open space below within 16 blocks - 24 blocks around me, 16 down and 8 up,"
                + " 9 chunks scanned, 0 unloaded skipped", caves(0, null).cavesLine());
    }

    @Test
    void aScanThatSawNoChunkIsARefusalRatherThanAnAbsence() {
        AreaScan.Reading blind = new AreaScan.Reading(AreaScan.RADIUS, AreaScan.DOWN, AreaScan.UP,
                new AreaScan.Chunks(0, 9), 0, 500_000L,
                new AreaScan.BlockFind("ore", 0, Map.of(), null), null, null);
        assertFalse(blind.sawAnyChunk());
        assertEquals("i cannot see that far: 9 of the 9 chunks around me are not loaded", blind.blindLine());
    }

    @Test
    void theCostIsQuotedInPositionsAndMilliseconds() {
        assertEquals("visited 44825 block positions in 9 chunks (0 unloaded skipped) in 2.1 ms",
                blocks(0, null, Map.of()).cost());
    }

    @Test
    void theBandIsTheStatedOne() {
        // 49 x 49 square, rounded to the circle, times the 25 layers of the band. The number the scan
        // reports at a fully loaded radius is this one, so it is asserted rather than described.
        assertEquals(1793 * 25, AreaScan.squaresInBand());
    }
}
