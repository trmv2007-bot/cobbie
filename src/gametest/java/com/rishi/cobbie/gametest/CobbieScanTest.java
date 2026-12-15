package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.presence.ActionTiming;
import com.rishi.cobbie.task.TaskPlan;
import com.rishi.cobbie.task.TaskStep;
import com.rishi.cobbie.world.AreaScan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The scan: can he look, and can he say what is <em>not</em> there?
 *
 * <p>This is the capability behind the sentence that had nothing behind it. Asked "scan the location and
 * tell me if u find any caves", the companion of 0.142.0 said "let me take a look" and no look happened.
 * The fixture below is the smallest world that can tell a real scan from a plausible sentence:
 *
 * <ul>
 *   <li><b>ore</b> at known squares, three of iron and one of coal, so a count of four is a fact about
 *       this world and not about ore in general;</li>
 *   <li><b>a cave</b> carved out of a block of stone he stands on: three by three by two of air with rock
 *       above it and rock under it, at squares this class can name;</li>
 *   <li><b>a mob</b> summoned at a known distance, so the number in the sentence is the game's number;</li>
 *   <li><b>a control</b> sixty blocks away with none of the three, where the only honest answer is "none
 *       within N blocks" — and the scan there proves the absence rather than promising it;</li>
 *   <li><b>a dimension with nothing loaded</b>, where the scan has to say how many chunks it could not
 *       see and must not load one of them to find out.</li>
 * </ul>
 *
 * <p>The flat world is four layers deep, which is nowhere to put a cave, so the fixture is a block of
 * stone this class fills and then stands him on. Every number the answer says is read back from the
 * world: the ore is recounted square by square, the distance is the game's own arithmetic, the cave is
 * checked to be the square that was carved. The class also quotes what a scan costs — squares visited
 * and wall time — because a scan that stalls a server would be worse than no scan at all.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Scan}.
 */
public final class CobbieScanTest implements FabricClientGameTest {

    /** How long a spoken answer may take. A model round trip is seconds; this is a few of them. */
    private static final int ANSWER_TICKS = 60;

    /** A summoned body that cannot move, despawn or talk: every number below is about a fixed thing. */
    private static final String STILL = "{NoAI:1b,PersistenceRequired:1b,Silent:1b}";

    /** The control and the corner probe are beyond twice the scan radius, so nothing can reach them. */
    private static final int CONTROL_OUT = 60;

    /** Half a tick is the budget: a scan slower than this is not a scan, it is a stall. */
    private static final long HALF_TICK_NANOS = 25_000_000L;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            stand(context, server);
            BlockPos ground = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());

            // ---- a block of stone to stand on and dig into, because the flat world is four layers deep ----
            BlockPos hill = ground.offset(10, 0, 0);
            CobbieTestSupport.command(server, "fill " + (hill.getX() - 5) + " " + (hill.getY() - 3) + " "
                    + (hill.getZ() - 5) + " " + (hill.getX() + 5) + " " + (hill.getY() + 4) + " "
                    + (hill.getZ() + 5) + " minecraft:stone");
            teleportBoth(server, hill.offset(0, 5, 0));
            context.waitTicks(5);

            BlockPos feet = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            require(server.computeOnServer(s -> s.overworld().getBlockState(feet.below()).is(Blocks.STONE)),
                    "he is not standing on the stone this test placed: the square under him is "
                            + server.computeOnServer(s -> s.overworld().getBlockState(feet.below()).toString()));
            System.out.println("[gametest] scan: standing on stone at " + coords(feet) + ", the world runs "
                    + server.computeOnServer(s -> s.overworld().getMinY() + ".." + s.overworld().getMaxY()));

            // ---- the fixture: three iron, one coal, and a dug cave under the stone ----
            BlockPos[] iron = {
                    feet.offset(3, -2, 0),
                    feet.offset(2, -2, 2),
                    feet.offset(-2, -3, 1)};
            BlockPos coal = feet.offset(4, -1, -3);
            BlockPos trenchTop = feet.offset(0, -4, 0);
            server.computeOnServer(s -> {
                for (BlockPos at : iron) s.overworld().setBlockAndUpdate(at, Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(coal, Blocks.COAL_ORE.defaultBlockState());
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        for (int dy = -5; dy <= -4; dy++) {
                            s.overworld().setBlockAndUpdate(feet.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                        }
                    }
                }
                return null;
            });
            context.waitTicks(3);

            // The fixture is read back before it is asked about, so a wrong answer is about the scan.
            int placedIron = server.computeOnServer(s -> countBlock(s.overworld(), feet, "iron_ore"));
            int placedCoal = server.computeOnServer(s -> countBlock(s.overworld(), feet, "coal_ore"));
            require(placedIron == 3, "the fixture placed " + placedIron + " iron ore, not three");
            require(placedCoal == 1, "the fixture placed " + placedCoal + " coal ore, not one");
            require(server.computeOnServer(s -> s.overworld().getBlockState(trenchTop).isAir()
                    && s.overworld().getBlockState(trenchTop.below()).isAir()
                    && !s.overworld().getBlockState(trenchTop.above()).isAir()
                    && !s.overworld().getBlockState(trenchTop.below(2)).isAir()),
                    "the trench is not two squares of air with rock above and below it at " + coords(trenchTop));

            // ---- the block question, answered by the scan, checked against the squares placed ----
            String ore = ask(context, server, "is there any ore nearby",
                    line -> line.contains("ore within " + AreaScan.RADIUS + " blocks"));
            require(ore.contains("4 ore within " + AreaScan.RADIUS + " blocks of me"),
                    "four ore were placed and the answer says \"" + ore + "\"");
            require(ore.contains("3 iron ore"), "three iron ore were placed and the answer says \"" + ore + "\"");
            require(ore.contains("1 coal ore"), "one coal ore was placed and the answer says \"" + ore + "\"");
            require(ore.contains(AreaScan.DOWN + " down and " + AreaScan.UP + " up"),
                    "the answer must name the band it looked through: \"" + ore + "\"");
            require(ore.contains("chunks scanned"), "the answer must name the chunks it saw: \"" + ore + "\"");
            double nearestOre = server.computeOnServer(s -> nearestOf(feet, iron));
            require(Math.abs(nearestDistance(ore) - Math.round(nearestOre)) <= 1,
                    "the nearest iron ore is " + Math.round(nearestOre) + " blocks out and the answer says \""
                            + ore + "\"");
            System.out.println("[gametest] scan ore: \"" + ore + "\" (placed " + placedIron + " iron at "
                    + coords(iron[0]) + ".. and " + placedCoal + " coal; nearest " + Math.round(nearestOre) + " blocks)");

            // ---- the cave question: the one that started this ----
            BlockPos nearestPocket = feet.offset(0, -4, 0);
            String caves = ask(context, server, "are there caves here", line -> line.contains("open space"));
            require(!caves.startsWith("no open space"), "a cave was dug under the stone and the answer says \""
                    + caves + "\"");
            require(caves.startsWith("9 open spaces"),
                    "the 3 x 3 x 2 trench is nine columns of air and the answer says \"" + caves + "\"");
            require(caves.contains(coords(nearestPocket)),
                    "the nearest open space is at " + coords(nearestPocket) + " and the answer says \"" + caves + "\"");
            long pocketDistance = Math.round(Math.sqrt(feet.distSqr(nearestPocket)));
            require(Math.abs(nearestDistance(caves) - pocketDistance) <= 1,
                    "that square is " + pocketDistance + " blocks away and the answer says \"" + caves + "\"");
            System.out.println("[gametest] scan caves: \"" + caves + "\" (nearest trench square "
                    + coords(nearestPocket) + ")");

            // ---- the control: sixty blocks from all of it, where the answer has to be "none" ----
            teleportBoth(server, feet.offset(0, -5, CONTROL_OUT));
            context.waitTicks(8);
            BlockPos control = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            require(server.computeOnServer(s -> countBlock(s.overworld(), control, "iron_ore")) == 0,
                    "the control area has iron ore in it, so its absence would prove nothing");
            String noOre = ask(context, server, "is there any iron ore near", line -> line.startsWith("no iron ore"));
            require(noOre.contains("no iron ore within " + AreaScan.RADIUS + " blocks"),
                    "the control has no iron ore and the answer says \"" + noOre + "\"");
            require(noOre.contains("unloaded skipped"), "an absence must say what it could not see: \"" + noOre + "\"");
            String noCaves = ask(context, server, "are there caves here", line -> line.startsWith("no open space"));
            require(noCaves.contains("no open space below within " + AreaScan.DOWN + " blocks"),
                    "the control has no cave under it and the answer says \"" + noCaves + "\"");
            String noMobs = ask(context, server, "are there mobs near", line -> line.startsWith("no mobs"));
            require(noMobs.contains("no mobs within"), "the control has no mobs and the answer says \"" + noMobs + "\"");
            System.out.println("[gametest] scan control: \"" + noOre + "\" | \"" + noCaves + "\" | \"" + noMobs + "\"");

            // ---- the mob question, and a scan order that finds it ----
            teleportBoth(server, feet);
            CobbieTestSupport.command(server, "difficulty normal");
            BlockPos huskAt = feet.offset(4, 0, 0);
            var husk = CobbieTestSupport.summon(server, "husk", huskAt, STILL);
            context.waitTicks(3);
            double huskDistance = server.computeOnServer(s -> {
                var body = s.overworld().getEntity(husk);
                require(body != null, "the summoned husk is not in the world");
                return Math.sqrt(body.distanceToSqr(CobbieTestSupport.cobbie(s).orElseThrow()));
            });
            System.out.println("[gametest] scan mob fixture: husk at " + coords(huskAt) + ", "
                    + Math.round(huskDistance) + " blocks out");

            // ---- the action path: a plain order becomes a plan whose step is a real scan ----
            String found = order(context, server, "cobbie scan around for the husk");
            require(found.contains("1 husk within " + AreaScan.RADIUS + " blocks"),
                    "the scan order did not find the husk in its report: " + found);
            require(namesNumber(found, Math.round(huskDistance)),
                    "the husk is " + Math.round(huskDistance) + " blocks out and the report says: " + found);
            System.out.println("[gametest] scan order (found): " + found);

            String nothing = order(context, server, "cobbie scan around for lava");
            require(nothing.contains("no lava within " + AreaScan.RADIUS + " blocks"),
                    "the flat world has no lava and the report says: " + nothing);
            require(nothing.contains("chunks scanned"),
                    "a scan that finds nothing still has to say how it looked: " + nothing);
            System.out.println("[gametest] scan order (absent): " + nothing);

            // ---- the corner of the radius: a circle, not the box it is walked through ----
            BlockPos corner = feet.offset(-140, -5, -140);
            teleportBoth(server, corner);
            context.waitTicks(8);
            BlockPos probe = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos[] onAndOff = {
                    probe.offset(AreaScan.RADIUS, 0, 0),            // on the circle: counted
                    probe.offset(0, 0, -AreaScan.RADIUS),           // on the circle: counted
                    probe.offset(16, 0, 16),                        // 22.6 out, inside: counted
                    probe.offset(17, 0, 17),                        // 24.04 out, the corner: not counted
                    probe.offset(18, 0, 18),                        // 25.5 out: not counted
                    probe.offset(0, 0, AreaScan.RADIUS + 1)};       // one past the circle: not counted
            server.computeOnServer(s -> {
                for (BlockPos at : onAndOff) s.overworld().setBlockAndUpdate(at, Blocks.IRON_ORE.defaultBlockState());
                return null;
            });
            String cornerLine = ask(context, server, "is there any iron ore near", line -> line.contains("iron ore"));
            require(cornerLine.contains("3 iron ore"), "three of those six ore are inside the radius and the"
                    + " answer says \"" + cornerLine + "\"");
            // The inside three are 24, 24 and sqrt(512)=22.6 out; the corner at sqrt(578)=24.04 and the
            // square corner at 25.5 are outside. The nearest is therefore the diagonal one at 23.
            long nearestInside = Math.round(Math.sqrt(16 * 16 + 16 * 16));
            require(Math.abs(nearestDistance(cornerLine) - nearestInside) <= 1,
                    "the nearest ore inside the circle is " + nearestInside + " blocks out and the answer says \""
                            + cornerLine + "\"");
            System.out.println("[gametest] scan corner: \"" + cornerLine + "\" (6 ore placed: 24, 24, 22.6 inside;"
                    + " 24.04 corner, 25.5 diagonal, 25 axis outside)");

            // ---- and a pocket in ordinary ground, where the rock above is grass and the floor is
            // bedrock rather than stone this test placed ----
            BlockPos shallow = probe.offset(6, -2, 0);
            server.computeOnServer(s -> {
                BlockPos under = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                s.overworld().setBlockAndUpdate(under.offset(6, -2, 0), Blocks.AIR.defaultBlockState());
                s.overworld().setBlockAndUpdate(under.offset(6, -3, 0), Blocks.AIR.defaultBlockState());
                return null;
            });
            String groundCave = ask(context, server, "are there caves here",
                    line -> line.contains("open space") && !line.startsWith("no open space"));
            require(groundCave.startsWith("1 open space below within " + AreaScan.DOWN + " blocks"),
                    "the pocket dug under the grass is the only one and the answer says \"" + groundCave + "\"");
            require(groundCave.contains(coords(shallow)),
                    "the pocket is at " + coords(shallow) + " and the answer says \"" + groundCave + "\"");
            System.out.println("[gametest] scan ordinary ground: \"" + groundCave + "\"");
            // ---- a dimension with nothing loaded: skipped, never loaded ----
            System.out.println("[gametest] scan unloaded: " + blindScan(server));

            // ---- what a scan costs, at the shipped radius ----
            System.out.println("[gametest] scan cost: " + cost(server));

            // ---- nothing here went to the model ----
            if (CobbieBrain.inFlightCount() != 0) {
                throw new AssertionError("a model request was in flight after the scan answers: "
                        + CobbieBrain.inFlightCount());
            }
            ActionTiming.Timings last = ActionTiming.last();
            if (last.modelCalls() != 0) {
                throw new AssertionError("a scan answer carried " + last.modelCalls() + " model call(s): " + last);
            }
            System.out.println("[gametest] scan ok: five fact answers, two scan orders, one unloaded dimension,"
                    + " measured at " + AreaScan.squaresInBand() + " squares per full-band scan");
        }
    }

    /** Stand him still with no task, so no plan or walk can change a number while it is read. */
    private static void stand(ClientGameTestContext context, TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.cancelTask("scan test: stand still");
            cobbie.stopFollowing();
            cobbie.interrupt();
            return null;
        });
        CobbieTestSupport.teleportOwner(server, 6, 0, 6);
        context.waitTicks(5);
    }

    /**
     * A scan of a place no player has been: not one chunk loaded, so the only honest answer is how many
     * it could not see — and the chunk table is read before and after to show none of them was loaded.
     */
    private static String blindScan(TestServerContext server) {
        return server.computeOnServer(s -> {
            Level nether = s.getLevel(Level.NETHER);
            if (nether == null) {
                throw new AssertionError("this server has no nether level to test the unloaded case in");
            }
            BlockPos far = new BlockPos(10000, 64, 10000);
            List<String> loadedBefore = loadedChunks(nether, far);
            AreaScan.Reading reading = AreaScan.scan(nether, null, far, AreaScan.Ask.blocks("stone"));
            List<String> loadedAfter = loadedChunks(nether, far);
            if (!loadedBefore.equals(loadedAfter)) {
                throw new AssertionError("the scan loaded chunks: loaded " + loadedBefore + " then "
                        + loadedAfter);
            }
            if (reading.sawAnyChunk()) {
                throw new AssertionError("a scan of an empty part of the nether saw " + reading.chunks()
                        + " chunks; the fixture cannot prove the skip from here");
            }
            if (reading.chunks().walked() != walkedChunks(far)) {
                throw new AssertionError("the scan walked " + reading.chunks().walked() + " of the "
                        + walkedChunks(far) + " chunks in the circle: it did not cover the radius");
            }
            if (reading.chunks().skipped() != walkedChunks(far)) {
                throw new AssertionError("the scan skipped " + reading.chunks().skipped() + " of "
                        + walkedChunks(far) + " chunks with no player in the dimension: something was loaded");
            }
            return "at 10000 64 10000 in the nether: " + reading.chunks().scanned() + " chunks scanned, "
                    + reading.chunks().skipped() + " unloaded skipped, said \"" + reading.line() + "\"";
        });
    }

    /** How many chunks the circle over a point touches: the whole of what a scan has to walk. */
    private static int walkedChunks(BlockPos centre) {
        int minX = Math.floorDiv(centre.getX() - AreaScan.RADIUS, 16);
        int maxX = Math.floorDiv(centre.getX() + AreaScan.RADIUS, 16);
        int minZ = Math.floorDiv(centre.getZ() - AreaScan.RADIUS, 16);
        int maxZ = Math.floorDiv(centre.getZ() + AreaScan.RADIUS, 16);
        return (maxX - minX + 1) * (maxZ - minZ + 1);
    }

    /** Which of the chunks around a point are in memory, as a list the caller can compare. */
    private static List<String> loadedChunks(Level level, BlockPos centre) {
        List<String> out = new ArrayList<>();
        int minX = Math.floorDiv(centre.getX() - AreaScan.RADIUS, 16);
        int maxX = Math.floorDiv(centre.getX() + AreaScan.RADIUS, 16);
        int minZ = Math.floorDiv(centre.getZ() - AreaScan.RADIUS, 16);
        int maxZ = Math.floorDiv(centre.getZ() + AreaScan.RADIUS, 16);
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (level.getChunk(cx, cz, ChunkStatus.FULL, false) != null) out.add(cx + "," + cz);
            }
        }
        Collections.sort(out);
        return out;
    }

    /**
     * Time the scan at the shipped radius, with the band clear of the world floor so the quote is the
     * full one. Twenty runs, because one run of anything can be the one that went well.
     */
    private static String cost(TestServerContext server) {
        return server.computeOnServer(s -> {
            Level level = s.overworld();
            BlockPos him = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
            BlockPos high = new BlockPos(him.getX(), 100, him.getZ());
            int expected = AreaScan.squaresInBand();
            List<Long> blockNanos = new ArrayList<>();
            AreaScan.Reading lastBlocks = null;
            for (int run = 0; run < 20; run++) {
                long started = System.nanoTime();
                lastBlocks = AreaScan.scan(level, null, high, AreaScan.Ask.blocks("stone"));
                blockNanos.add(System.nanoTime() - started);
            }
            if (lastBlocks == null || lastBlocks.visited() != expected) {
                throw new AssertionError("a full-band scan visited "
                        + (lastBlocks == null ? "nothing" : lastBlocks.visited()) + " squares, not the "
                        + expected + " it claims (" + AreaScan.columnsInBand() + " columns x "
                        + (AreaScan.DOWN + AreaScan.UP + 1) + " layers)");
            }
            List<Long> caveNanos = new ArrayList<>();
            AreaScan.Reading lastCaves = null;
            for (int run = 0; run < 10; run++) {
                long started = System.nanoTime();
                lastCaves = AreaScan.scan(level, null, high, AreaScan.Ask.underground());
                caveNanos.add(System.nanoTime() - started);
            }
            double blockMedian = median(blockNanos);
            if (blockMedian > HALF_TICK_NANOS / 1_000_000.0) {
                throw new AssertionError("the median of twenty scans was " + blockMedian + " ms, more than the "
                        + (HALF_TICK_NANOS / 1_000_000) + " ms in half a tick: the radius is too big to run"
                        + " inside a tick");
            }
            // The same scan where he is standing: a band in rock and air does more work per square than
            // one in open sky, so both are quoted rather than the flattering one.
            List<Long> inTerrain = new ArrayList<>();
            AreaScan.Reading onTheGround = null;
            for (int run = 0; run < 20; run++) {
                long started = System.nanoTime();
                onTheGround = AreaScan.scan(level, null, him, AreaScan.Ask.blocks("stone"));
                inTerrain.add(System.nanoTime() - started);
            }
            double terrainMedian = median(inTerrain);
            if (terrainMedian > HALF_TICK_NANOS / 1_000_000.0) {
                throw new AssertionError("the median of twenty scans in terrain was " + terrainMedian
                        + " ms, more than the " + (HALF_TICK_NANOS / 1_000_000) + " ms in half a tick");
            }
            return "block scan at a full band (y=100): " + lastBlocks.visited() + " squares in "
                    + lastBlocks.chunks().walked() + " chunks (" + lastBlocks.chunks().scanned() + " loaded),"
                    + " median " + blockMedian + " ms, worst " + Collections.max(blockNanos) / 1_000_000.0 + " ms"
                    + " | cave scan of the same band: median " + median(caveNanos) + " ms, worst "
                    + Collections.max(caveNanos) / 1_000_000.0 + " ms, " + lastCaves.visited() + " squares"
                    + " | block scan where he stands: " + onTheGround.visited() + " squares (band clipped by"
                    + " the world floor), median " + terrainMedian + " ms, worst "
                    + Collections.max(inTerrain) / 1_000_000.0 + " ms | one tick is 50 ms";
        });
    }

    private static double median(List<Long> nanos) {
        List<Long> sorted = new ArrayList<>(nanos);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2) / 1_000_000.0;
    }

    /**
     * Move both bodies to a square and let the world catch up; the scan only sees loaded chunks.
     *
     * <p>The companion is looked up <b>before</b> the owner moves: the harness finds him by his owner
     * and a distance, so a teleport that moves the owner first leaves the lookup with nothing to find.
     */
    private static void teleportBoth(TestServerContext server, BlockPos at) {
        server.computeOnServer(s -> {
            var cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.cancelTask("scan test: move");
            cobbie.stopFollowing();
            cobbie.interrupt();
            var owner = CobbieTestSupport.owner(s);
            owner.teleportTo(s.overworld(), at.getX() + 2.5, at.getY(), at.getZ() + 2.5,
                    java.util.Set.of(), owner.getYRot(), owner.getXRot(), true);
            cobbie.teleportTo(s.overworld(), at.getX() + 0.5, at.getY(), at.getZ() + 0.5,
                    java.util.Set.of(), cobbie.getYRot(), cobbie.getXRot(), true);
            return null;
        });
    }

    /**
     * Say something to him through the real chat channel and answer the line that came back, refusing
     * a line that is not new and refusing any answer that queued a plan.
     */
    private static String ask(ClientGameTestContext context, TestServerContext server, String words,
            Predicate<String> expected) {
        long planBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        String before = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().lastSpokenLine());
        context.runOnClient(mc -> mc.getConnection().sendChat("cobbie " + words));
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                String said = cobbie.lastSpokenLine();
                return !said.equals(before) && expected.test(said);
            }, ANSWER_TICKS);
        } catch (Throwable t) {
            String said = server.computeOnServer(s -> String.valueOf(
                    CobbieTestSupport.cobbie(s).orElseThrow().recentLines()));
            throw new AssertionError("no answer to \"" + words + "\" within " + ANSWER_TICKS + " ticks. He said "
                    + said + "; brain state " + CobbieBrain.lastState() + ", in flight "
                    + CobbieBrain.inFlightCount(), t);
        }
        String line = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().lastSpokenLine());
        long planAfter = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        if (planAfter != planBefore) {
            throw new AssertionError("answering \"" + words + "\" created plan " + planAfter + " (was "
                    + planBefore + "): a question must not queue work");
        }
        System.out.println("[gametest] scan asked \"" + words + "\" -> \"" + line + "\"");
        return line;
    }

    /**
     * Say an order and answer the first plan it produced whose step is a scan.
     *
     * <p>The plan is found by verb rather than by "the latest", because a follow-up plan can appear
     * behind the one that did the job; and the step's own evidence is asserted to be about the world,
     * which is what makes the count a claim rather than a sentence.
     */
    private static String order(ClientGameTestContext context, TestServerContext server, String words) {
        long before = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        context.runOnClient(mc -> mc.getConnection().sendChat(words));
        long[] found = {-1L};
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                for (long id = before + 1; id <= cobbie.latestPlanId(); id++) {
                    TaskPlan plan = cobbie.planById(id);
                    if (plan == null || !plan.isFinished() || plan.steps().isEmpty()) continue;
                    if (!ActionVocabulary.SCAN.equals(plan.steps().get(0).intent().action())) continue;
                    found[0] = id;
                    return true;
                }
                return false;
            }, ANSWER_TICKS);
        } catch (Throwable t) {
            String what = server.computeOnServer(s -> {
                TaskPlan plan = CobbieTestSupport.cobbie(s).orElseThrow().lastPlan();
                return plan == null ? "no plan at all" : plan.id() + " " + plan.status() + ": " + plan.report();
            });
            throw new AssertionError("the order \"" + words + "\" never became a finished scan plan; " + what, t);
        }
        TaskPlan plan = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().planById(found[0]));
        TaskStep step = plan.steps().get(0);
        if (plan.status() != TaskPlan.Status.COMPLETED) {
            throw new AssertionError("the order \"" + words + "\" ended " + plan.status() + ": " + plan.report());
        }
        if (step.evidence() == null || !step.evidence().aboutTheWorld()) {
            throw new AssertionError("the scan step completed without evidence about the world: " + plan.report());
        }
        return plan.report() + " — evidence: \"" + step.evidence().observed() + "\"";
    }

    /** Iron ore in the band around a point, counted the game's way rather than the scan's. */
    private static int countBlock(Level level, BlockPos centre, String id) {
        int count = 0;
        for (int dx = -AreaScan.RADIUS; dx <= AreaScan.RADIUS; dx++) {
            for (int dz = -AreaScan.RADIUS; dz <= AreaScan.RADIUS; dz++) {
                for (int dy = -AreaScan.DOWN; dy <= AreaScan.UP; dy++) {
                    BlockPos at = centre.offset(dx, dy, dz);
                    if (at.getY() < level.getMinY() || at.getY() > level.getMaxY()) continue;
                    if (!level.isLoaded(at)) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).getPath();
                    if (id.equals(path)) count++;
                }
            }
        }
        return count;
    }

    /** The nearest of a set of squares, by the same arithmetic the scan uses. */
    private static double nearestOf(BlockPos centre, BlockPos... squares) {
        double nearest = -1;
        for (BlockPos at : squares) {
            double distance = Math.sqrt(centre.distSqr(at));
            if (nearest < 0 || distance < nearest) nearest = distance;
        }
        return nearest;
    }

    /** The "nearest N blocks out/down" in the line: the distance the answer claims, in blocks. */
    private static long nearestDistance(String line) {
        Matcher matcher = Pattern.compile("nearest (\\d+) blocks? (?:out|down)").matcher(line);
        return matcher.find() ? Long.parseLong(matcher.group(1)) : -1;
    }

    /** Some number in the line agrees with the world's own reading, to within one block. */
    private static boolean namesNumber(String line, long truth) {
        Matcher matcher = Pattern.compile("-?\\d+").matcher(line);
        while (matcher.find()) {
            try {
                if (Math.abs(Long.parseLong(matcher.group()) - truth) <= 1) return true;
            } catch (NumberFormatException tooLong) {
                return false;
            }
        }
        return false;
    }

    private static String coords(BlockPos at) {
        return at.getX() + " " + at.getY() + " " + at.getZ();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
