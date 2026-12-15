package com.rishi.cobbie.gametest;

import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.brain.Facts;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.WorldMemory;
import com.rishi.cobbie.metrics.Metrics;
import com.rishi.cobbie.presence.ActionTiming;
import com.rishi.cobbie.world.AreaScan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The answers that need no model.
 *
 * <p>A real session asked "what do u have?" and got "i couldn't turn that into a step". His bag is a
 * list in a container and his position is a vector; paying a 4B model to guess at either is how a
 * companion sounds stupid about facts he already holds. This class asks the questions a person
 * actually types, through the real chat channel, and checks three things about every answer:
 *
 * <ul>
 *   <li><b>it names a number the class reads from the world itself</b> — the item count in his
 *       container, his own block position, the distance the game computes; not a number the answer
 *       invented and the test then believed;</li>
 *   <li><b>nothing else happened</b> — no plan started, no model request went out, no failure line.
 *       Read from the recorders that already exist ({@link Metrics}, {@link ActionTiming},
 *       {@link CobbieBrain#inFlightCount()}), per answer, not argued in prose;</li>
 *   <li><b>it lands inside a tick</b> — the whole set of nine shapes is answered in one measured
 *       server-thread pass with a stopwatch on it, and every individual answer arrives long before a
 *       model round trip could have finished.</li>
 * </ul>
 *
 * <p>The window matters: a model round trip on this machine is measured in seconds and every answer
 * below must arrive within three. Anything that quietly fell through to the brain fails on the wait,
 * not on the wording.
 *
 * <p>The fixture holds him still on purpose. A body walking toward the owner while the test reads its
 * position would turn every number into a race, and a race that the answer wins by luck is not
 * evidence.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=CobbieFactsTest}.
 */
public final class CobbieFactsTest implements FabricClientGameTest {

    /** How long an answer is allowed to take. A model round trip is seconds; this is three of them. */
    private static final int ANSWER_TICKS = 60;

    /** One tick at twenty a second. The whole set has to compute inside one of these. */
    private static final long ONE_TICK_NANOS = 50_000_000L;

    /** How far out he is allowed to have been when he answered, in blocks. He is standing still. */
    private static final int DRIFT = 1;

    /** A summoned body that cannot move, despawn or talk: every number below is about a fixed thing. */
    private static final String STILL = "{NoAI:1b,PersistenceRequired:1b,Silent:1b}";

    /**
     * One representative question per shape, so the timed pass asks every shape its own question.
     *
     * <p>Before 0.142.0 the pass called {@code answer(body, asker, kind)} with no words, which was
     * fine while every kind could be answered from the body alone. Two of the new shapes need the
     * question — the clock answers a night question with yes or no, and the stored-thing shape needs
     * the noun — so the pass carries the words too and the map is asserted complete against the enum.
     */
    private static final Map<Facts.Kind, String> QUESTIONS = Map.ofEntries(
            Map.entry(Facts.Kind.ORE, "is there any ore nearby"),
            Map.entry(Facts.Kind.CAVE, "is there a cave nearby"),
            Map.entry(Facts.Kind.WATER, "any water around"),
            Map.entry(Facts.Kind.DISTANCE, "how far are you"),
            Map.entry(Facts.Kind.POSITION, "where are you"),
            Map.entry(Facts.Kind.INVENTORY, "what do you have"),
            Map.entry(Facts.Kind.DOING, "what are you doing"),
            Map.entry(Facts.Kind.HEALTH, "how are you feeling"),
            Map.entry(Facts.Kind.SURROUNDINGS, "what can you see"),
            Map.entry(Facts.Kind.TIME, "what time is it"),
            Map.entry(Facts.Kind.BIOME, "what biome is this"),
            Map.entry(Facts.Kind.MOBS, "are there mobs near"),
            Map.entry(Facts.Kind.THAT, "what is that"),
            Map.entry(Facts.Kind.LAVA, "is there lava near"),
            Map.entry(Facts.Kind.STORED, "where is my chest"),
            Map.entry(Facts.Kind.WHEREAMI, "where am i"),
            Map.entry(Facts.Kind.MYHEALTH, "how many hearts"));

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            // ---- a known body: a known bag, a known stance, a known distance ----
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.cancelTask("facts test: stand still");
                cobbie.stopFollowing();
                cobbie.interrupt();
                cobbie.addItem(new ItemStack(Items.OAK_LOG, 12));
                cobbie.addItem(new ItemStack(Items.COBBLESTONE, 11));
                cobbie.addItem(new ItemStack(Items.STONE_PICKAXE, 1));
                return null;
            });
            CobbieTestSupport.teleportOwner(server, 10, 0, 6);
            context.waitTicks(5);

            int total = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().inventoryTotal());
            if (total != 24) {
                throw new AssertionError("the fixture did not put 24 items in his bag, it put " + total
                        + " there; every count below would be measuring the fixture");
            }

            // ---- the four questions from the log, verbatim ----
            String bag = ask(context, server, "what do u have?", line -> line.contains("oak_log x12"));
            expectNumber(bag, total, "the item count in his container");
            require(!bag.contains("minecraft:"), "an item id was read out with its namespace: " + bag);
            System.out.println("[gametest] facts bag: \"" + bag + "\"");

            BlockPos at = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            String where = ask(context, server, "where are you?", line -> line.contains(coords(at)));
            BlockPos after = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            if (!after.equals(at)) {
                throw new AssertionError("he moved from " + coords(at) + " to " + coords(after) + " while the"
                        + " position question was asked, so the answer is not checkable");
            }
            System.out.println("[gametest] facts position: \"" + where + "\" (body at " + coords(at) + ")");

            long blocks = server.computeOnServer(s -> Math.round(Math.sqrt(
                    CobbieTestSupport.cobbie(s).orElseThrow().distanceToSqr(CobbieTestSupport.owner(s)))));
            String howFar = ask(context, server, "how far are you?", line -> namesNumber(line, blocks, DRIFT));
            long stillBlocks = server.computeOnServer(s -> Math.round(Math.sqrt(
                    CobbieTestSupport.cobbie(s).orElseThrow().distanceToSqr(CobbieTestSupport.owner(s)))));
            if (Math.abs(stillBlocks - blocks) > DRIFT) {
                throw new AssertionError("the distance moved from " + blocks + " to " + stillBlocks
                        + " blocks while the question was asked");
            }
            System.out.println("[gametest] facts distance: \"" + howFar + "\" (world says " + blocks + " blocks)");

            // ---- what he is doing, idle, and then with a real plan behind the number ----
            String idle = ask(context, server, "what are you doing?", line -> line.contains("(0 steps)"));
            String idleTruth = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .currentTaskDescription());
            if (!"none".equals(idleTruth)) {
                throw new AssertionError("the idle answer said 0 steps but the runner says \"" + idleTruth
                        + "\": the fixture is not idle, so the number proves nothing");
            }
            System.out.println("[gametest] facts idle: \"" + idle + "\"");

            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().moveTo(at.offset(16, 0, 0));
                return null;
            });
            context.waitTicks(2);
            String working = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .currentTaskDescription());
            String progress = progressNumbers(working);
            if (progress == null) {
                throw new AssertionError("the walk never became a plan: the runner says \"" + working
                        + "\", so the busy answer has no number to be right about");
            }
            String doing = ask(context, server, "what are you doing?", line -> line.contains(progress));
            System.out.println("[gametest] facts doing: \"" + doing + "\" (runner says \"" + working + "\")");
            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.cancelTask("facts test: done walking");
                cobbie.stopFollowing();
                return null;
            });
            context.waitTicks(5);

            // ---- the rest of the shipped vocabulary, through the same channel ----
            expectAnswered(context, server, "what do you have", "carrying");
            expectAnswered(context, server, "where r u", "i am at ");
            expectAnswered(context, server, "what are u doing", "i am ");
            expectAnswered(context, server, "how far r u", "from you");
            expectAnswered(context, server, "how are you feeling", "my health is");
            expectAnswered(context, server, "what can you see", null);

            // ---- the world questions, against blocks this class placed ----
            server.computeOnServer(s -> {
                BlockPos feet = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                s.overworld().setBlockAndUpdate(feet.offset(3, -2, 0), Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(2, -2, 2), Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(-2, -3, 1), Blocks.IRON_ORE.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(4, -1, -3), Blocks.COAL_ORE.defaultBlockState());
                // Sealed in the dirt two layers down, so a source block cannot spread to his feet.
                s.overworld().setBlockAndUpdate(feet.offset(5, -2, 0), Blocks.WATER.defaultBlockState());
                return null;
            });
            String ore = ask(context, server, "is there any ore nearby", line -> line.contains("iron ore"));
            require(ore.contains("3 iron ore"), "three iron ore were placed and the answer says \"" + ore + "\"");
            require(ore.contains("1 coal ore"), "one coal ore was placed and the answer says \"" + ore + "\"");
            System.out.println("[gametest] facts ore: \"" + ore + "\"");

            String water = ask(context, server, "any water around", line -> line.contains("water"));
            System.out.println("[gametest] facts water: \"" + water + "\"");

            // Caves come from the scan now, so the answer is a count and a place rather than a remark
            // about the sky above him — and "below" has to mean below. The order matters: two identical
            // lines in a row cannot be told apart through the one channel this class reads, so the case
            // that answers "no" comes first and the case that answers "one" second.
            server.computeOnServer(s -> {
                BlockPos feet = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        s.overworld().setBlockAndUpdate(feet.offset(dx, 3, dz), Blocks.STONE.defaultBlockState());
                    }
                }
                return null;
            });
            context.waitTicks(2);
            String caveRoofed = ask(context, server, "is there a cave nearby", line -> line.contains("open space"));
            require(caveRoofed.startsWith("no open space below within " + AreaScan.DOWN + " blocks"),
                    "a roof over his head is not a cave under his feet and the answer says \"" + caveRoofed + "\"");
            require(caveRoofed.contains("chunks scanned"), "an absence has to say what it looked at: \""
                    + caveRoofed + "\"");
            // Two layers of dirt under his feet become a pocket: bedrock under it, grass above it.
            BlockPos pocket = server.computeOnServer(s -> {
                BlockPos feet = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        s.overworld().setBlockAndUpdate(feet.offset(dx, 3, dz), Blocks.AIR.defaultBlockState());
                    }
                }
                s.overworld().setBlockAndUpdate(feet.offset(0, -2, 0), Blocks.AIR.defaultBlockState());
                s.overworld().setBlockAndUpdate(feet.offset(0, -3, 0), Blocks.AIR.defaultBlockState());
                require(!s.overworld().getBlockState(feet.offset(0, -4, 0)).isAir()
                                && !s.overworld().getBlockState(feet.offset(0, -1, 0)).isAir(),
                        "the pocket under his feet has no rock above or below it, so it is not a cave");
                BlockPos top = feet.offset(0, -2, 0);
                System.out.println("[gametest] facts cave fixture: pocket at " + coords(top) + ", the scan says \""
                        + AreaScan.caves(s.overworld(), feet).line() + "\"");
                return top;
            });
            context.waitTicks(2);
            String caveDug = ask(context, server, "any caves nearby",
                    line -> line.contains("open space") && !line.startsWith("no open space"));
            require(caveDug.startsWith("1 open space below within " + AreaScan.DOWN + " blocks"),
                    "the dug pocket is the only open space under him and the answer says \"" + caveDug + "\"");
            require(caveDug.contains(coords(pocket)),
                    "the pocket is at " + coords(pocket) + " and the answer says \"" + caveDug + "\"");
            System.out.println("[gametest] facts cave: \"" + caveRoofed + "\" then \"" + caveDug + "\"");
            // ---- the world's clock, read back from the game around the question ----
            CobbieTestSupport.command(server, "time set midnight");
            context.waitTicks(2);
            long nightBefore = clock(server);
            String night = ask(context, server, "is it night",
                    line -> line.startsWith("yes") && line.contains("night"));
            long nightAfter = clock(server);
            boolean dark = server.computeOnServer(s -> s.overworld().isDarkOutside());
            require(dark, "the game says the sky is bright at midnight, so the fixture did not set the night");
            require(namesNumberIn(night, nightBefore, nightAfter),
                    "the answer \"" + night + "\" does not name the clock between " + nightBefore
                            + " and " + nightAfter + " (the game's own reading either side of the question)");
            System.out.println("[gametest] facts night: \"" + night + "\" (clock " + nightBefore + ".."
                    + nightAfter + ", isDarkOutside=" + dark + ")");

            CobbieTestSupport.command(server, "time set noon");
            context.waitTicks(2);
            long dayBefore = clock(server);
            String time = ask(context, server, "what time is it", line -> line.contains("on the world clock"));
            long dayAfter = clock(server);
            require(namesNumberIn(time, dayBefore, dayAfter),
                    "the answer \"" + time + "\" does not name the clock between " + dayBefore
                            + " and " + dayAfter);
            require(time.contains("day"), "noon is day and the answer says \"" + time + "\"");
            System.out.println("[gametest] facts time: \"" + time + "\" (clock " + dayBefore + ".."
                    + dayAfter + ")");

            // ---- the biome, read from the level rather than from his own perception ----
            String biome = server.computeOnServer(s -> {
                BlockPos feet = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition();
                return s.overworld().getBiome(feet).unwrapKey()
                        .map(key -> key.identifier().getPath()).orElse("?");
            });
            require(!"?".equals(biome), "the level could not name the biome he is standing in");
            String biomeLine = ask(context, server, "what biome is this", line -> line.contains("standing in"));
            require(biomeLine.contains(biome.replace('_', ' ')),
                    "the level says the biome is \"" + biome + "\" and the answer says \"" + biomeLine + "\"");
            System.out.println("[gametest] facts biome: \"" + biomeLine + "\" (level says " + biome + ")");

            // ---- creatures: a husk that cannot burn by day, and a cow further out ----
            CobbieTestSupport.command(server, "difficulty normal");
            BlockPos mobAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            var husk = CobbieTestSupport.summon(server, "husk", mobAt.offset(6, 0, 0), STILL);
            var cow = CobbieTestSupport.summon(server, "cow", mobAt.offset(-9, 0, 2), STILL);
            context.waitTicks(2);
            double huskDistance = server.computeOnServer(s -> {
                Entity body = s.overworld().getEntity(husk);
                require(body != null, "the summoned husk is not in the world");
                return Math.sqrt(body.distanceToSqr(CobbieTestSupport.cobbie(s).orElseThrow()));
            });
            String huskType = server.computeOnServer(s ->
                    EntityType.getKey(s.overworld().getEntity(husk).getType()).getPath());
            require("husk".equals(huskType), "the world calls the summoned mob \"" + huskType + "\"");
            require(server.computeOnServer(s -> s.overworld().getEntity(cow)) != null,
                    "the summoned cow is not in the world");

            String mobs = ask(context, server, "are there mobs near",
                    line -> line.startsWith("the nearest is a "));
            require(mobs.contains("husk"), "the nearest mob is the husk and the answer says \"" + mobs + "\"");
            require(mobs.contains("1 hostile"), "one husk is hostile and the answer says \"" + mobs + "\"");
            require(Math.abs(firstDistance(mobs) - Math.round(huskDistance)) <= 1,
                    "the husk is " + Math.round(huskDistance) + " blocks out and the answer says \""
                            + mobs + "\"");
            System.out.println("[gametest] facts mobs: \"" + mobs + "\" (husk at " + Math.round(huskDistance)
                    + " blocks, type " + huskType + ")");

            String that = ask(context, server, "what is that",
                    line -> line.startsWith("a ") && line.contains(" from me"));
            require(that.contains("husk"), "the nearest body is the husk and the answer says \"" + that + "\"");
            require(Math.abs(firstDistance(that) - Math.round(huskDistance)) <= 1,
                    "the husk is " + Math.round(huskDistance) + " blocks out and the answer says \""
                            + that + "\"");
            System.out.println("[gametest] facts that: \"" + that + "\"");

            // ---- lava, sealed in the dirt like the water fixture ----
            double lavaDistance = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos feet = cobbie.blockPosition();
                BlockPos under = feet.offset(-5, -2, 0);
                s.overworld().setBlockAndUpdate(under, Blocks.LAVA.defaultBlockState());
                // Block square to block square, which is how Nearby states its own distance: the
                // answer is a block reading, not a hitbox reading.
                return Math.sqrt(feet.distSqr(under));
            });
            String lava = ask(context, server, "is there lava near",
                    line -> line.startsWith("lava ") || line.startsWith("no lava ") || line.startsWith("i am standing in lava"));
            require(!lava.startsWith("no lava"), "lava was placed " + Math.round(lavaDistance)
                    + " blocks away and the answer says \"" + lava + "\"");
            require(Math.abs(firstDistance(lava) - Math.round(lavaDistance)) <= 1,
                    "the lava is " + Math.round(lavaDistance) + " blocks out and the answer says \""
                            + lava + "\"");
            System.out.println("[gametest] facts lava: \"" + lava + "\" (lava at "
                    + Math.round(lavaDistance) + " blocks)");

            // ---- a container the memory knows about, holding one named thing ----
            BlockPos chest = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos pos = cobbie.blockPosition().offset(4, 0, 4);
                s.overworld().setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
                Container container = (Container) s.overworld().getBlockEntity(pos);
                require(container != null, "the chest has no container behind it");
                container.setItem(0, new ItemStack(Items.OAK_WOOD, 7));
                WorldMemory.observeContainer(cobbie, pos);
                return pos;
            });
            int woodInChest = server.computeOnServer(s ->
                    ((Container) s.overworld().getBlockEntity(chest)).getItem(0).getCount());
            require(woodInChest == 7, "the chest does not hold the seven oak wood the answer will claim: "
                    + woodInChest);
            // The wood question first: both questions name the same chest, and two identical lines
            // in a row cannot be told apart by the one channel this class reads (lastSpokenLine).
            String whereWood = ask(context, server, "where did you put the wood",
                    line -> line.contains("oak_wood"));
            require(whereWood.contains(coords(chest)), "the wood is in the chest at " + coords(chest)
                    + " and the answer says \"" + whereWood + "\"");
            // A second stack, so the next answer is a different sentence about the same container.
            server.computeOnServer(s -> {
                Container container = (Container) s.overworld().getBlockEntity(chest);
                container.setItem(1, new ItemStack(Items.TORCH, 3));
                return null;
            });
            String whereChest = ask(context, server, "where is my chest", line -> line.contains(" chest at "));
            require(whereChest.contains(coords(chest)), "the chest is at " + coords(chest)
                    + " and the answer says \"" + whereChest + "\"");
            require(whereChest.contains(woodInChest + " oak_wood"), "the chest holds " + woodInChest
                    + " oak_wood and the answer says \"" + whereChest + "\"");
            require(whereChest.contains("3 torch"), "the second stack is in the chest and the answer says \""
                    + whereChest + "\"");
            System.out.println("[gametest] facts stored: \"" + whereWood + "\" then \"" + whereChest + "\"");

            // ---- the asker's own square and bar, which are the asker's and not his ----
            BlockPos ownerBefore = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            String whereAmI = ask(context, server, "where am i", line -> line.startsWith("you are at "));
            BlockPos ownerAfter = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            require(ownerBefore.equals(ownerAfter), "the owner moved from " + coords(ownerBefore) + " to "
                    + coords(ownerAfter) + " while the question was asked");
            require(whereAmI.contains(coords(ownerBefore)), "the owner is at " + coords(ownerBefore)
                    + " and the answer says \"" + whereAmI + "\"");
            System.out.println("[gametest] facts whereami: \"" + whereAmI + "\" (owner at "
                    + coords(ownerBefore) + ")");

            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).setHealth(14.0f);
                return null;
            });
            float ownerHealth = server.computeOnServer(s -> CobbieTestSupport.owner(s).getHealth());
            require(ownerHealth == 14.0f, "the fixture did not put the owner on 14 health: " + ownerHealth);
            String hearts = ask(context, server, "how many hearts", line -> line.startsWith("you are on "));
            require(hearts.contains("14/20 health"), "the owner is on 14/20 health and the answer says \""
                    + hearts + "\"");
            require(hearts.contains("7 of 10 hearts"), "14 health is 7 hearts and the answer says \""
                    + hearts + "\"");
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).setHealth(20.0f);
                return null;
            });
            System.out.println("[gametest] facts hearts: \"" + hearts + "\" (owner on " + ownerHealth + ")");

            // ---- nothing else happened ----
            int fastAnswers = Metrics.fastAnswers();
            int fastPasses = Metrics.fastPasses();
            if (fastPasses != 0) {
                throw new AssertionError(fastPasses + " line(s) were recorded as going to the brain; every"
                        + " line this class typed is a fact question");
            }
            if (fastAnswers < 25) {
                throw new AssertionError("only " + fastAnswers + " answers were recorded; every question above"
                        + " should have been one");
            }
            ActionTiming.Timings last = ActionTiming.last();
            if (last.modelCalls() != 0) {
                throw new AssertionError("an answer carried " + last.modelCalls() + " model call(s): " + last);
            }
            if (CobbieBrain.inFlightCount() != 0) {
                throw new AssertionError("a model request was in flight after the answers: "
                        + CobbieBrain.inFlightCount());
            }
            System.out.println("[gametest] facts metrics: " + fastAnswers + " answered from the game, "
                    + fastPasses + " passed to the brain, last timing " + last);

            // ---- the whole set, timed on the server thread ----
            long nanos = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                Facts.Kind[] kinds = Facts.Kind.values();
                if (QUESTIONS.size() != kinds.length) {
                    throw new AssertionError("the question table has " + QUESTIONS.size()
                            + " entries for " + kinds.length + " shapes, so one shape would be timed"
                            + " without being asked");
                }
                long started = System.nanoTime();
                int answered = 0;
                StringBuilder said = new StringBuilder();
                for (Facts.Kind kind : kinds) {
                    Facts.Answer answer = Facts.answer(cobbie, CobbieTestSupport.owner(s), kind,
                            QUESTIONS.get(kind));
                    if (answer == null) continue;
                    answered++;
                    if (said.length() > 0) said.append(" | ");
                    said.append(answer.line());
                }
                long took = System.nanoTime() - started;
                System.out.println("[gametest] facts set: " + answered + " of " + kinds.length
                        + " shapes answered in " + (took / 1000)
                        + " us, one tick is " + (ONE_TICK_NANOS / 1000) + " us: " + said);
                if (answered != kinds.length) {
                    throw new AssertionError("only " + answered + " of " + kinds.length
                            + " shapes could be answered from the world");
                }
                return took;
            });
            if (nanos >= ONE_TICK_NANOS) {
                throw new AssertionError("the whole set took " + (nanos / 1000) + " us, which is more than"
                        + " the " + (ONE_TICK_NANOS / 1000) + " us in one tick");
            }
            System.out.println("[gametest] facts ok: " + fastAnswers + " answers from the game, no plan, "
                    + "no model call, whole set in " + (nanos / 1000) + " us");
        }
    }

    /**
     * The overworld clock as the game holds it, in the day's own ticks (0 = sunrise, 18000 = midnight).
     */
    private static long clock(TestServerContext server) {
        return server.computeOnServer(s -> Math.floorMod(s.overworld().getOverworldClockTime(), 24000L));
    }

    /** Some number in the line is a clock reading the game gave between these two readings. */
    private static boolean namesNumberIn(String line, long before, long after) {
        Matcher matcher = Pattern.compile("-?\\d+").matcher(line);
        while (matcher.find()) {
            long value = Long.parseLong(matcher.group());
            boolean inside = before <= after
                    ? value >= before && value <= after
                    : value >= before || value <= after;   // the clock wrapped past 24000
            if (inside) return true;
        }
        return false;
    }

    /** The first "n block(s)" in the line: the distance the answer claims, in blocks. */
    private static long firstDistance(String line) {
        Matcher matcher = Pattern.compile("(\\d+) blocks? ").matcher(line);
        return matcher.find() ? Long.parseLong(matcher.group(1)) : -1;
    }

    /**
     * Ask one question through the real chat channel and answer the line that came back.
     *
     * <p>A line that merely matches is not an answer to this question: an earlier answer can match the
     * same words, and reading it back would credit the fast path with a reply it never gave. So the
     * wait needs a line that is both new and right, and the no-plan and no-model-call checks happen
     * here, once per answer, rather than in a summary at the end.
     */
    private static String ask(ClientGameTestContext context, TestServerContext server, String words,
            Predicate<String> expected) {
        long planBefore = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        int sentAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().tickCount);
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
            throw new AssertionError("no answer to \"" + words + "\" within " + ANSWER_TICKS
                    + " ticks. He said " + said + "; brain state " + CobbieBrain.lastState()
                    + " (" + CobbieBrain.lastStateDetail() + "), in flight "
                    + CobbieBrain.inFlightCount(), t);
        }
        int answeredAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().tickCount);
        String line = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().lastSpokenLine());
        long planAfter = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        if (planAfter != planBefore) {
            throw new AssertionError("answering \"" + words + "\" created plan " + planAfter
                    + " (was " + planBefore + "): a fact answer must not queue work");
        }
        if (ActionTiming.last().modelCalls() != 0) {
            throw new AssertionError("answering \"" + words + "\" made a model call: " + ActionTiming.last());
        }
        System.out.println("[gametest] facts asked \"" + words + "\" -> " + (answeredAt - sentAt)
                + " tick(s): \"" + line + "\"");
        return line;
    }

    /** The same, for a line whose only requirement is that it is an answer rather than a failure. */
    private static void expectAnswered(ClientGameTestContext context, TestServerContext server, String words,
            String contains) {
        String line = ask(context, server, words, said -> !said.isBlank()
                && !said.contains("couldn't turn that into a step")
                && !said.contains("my brain is not configured")
                && (contains == null || said.contains(contains)));
    }

    private static void expectNumber(String line, int number, String what) {
        if (!line.contains(String.valueOf(number))) {
            throw new AssertionError("the answer \"" + line + "\" does not name " + number + ", which is "
                    + what);
        }
    }

    /** Some number in the line agrees with the world's own reading, to within {@code tolerance}. */
    private static boolean namesNumber(String line, long truth, int tolerance) {
        Matcher matcher = Pattern.compile("-?\\d+").matcher(line);
        while (matcher.find()) {
            try {
                if (Math.abs(Long.parseLong(matcher.group()) - truth) <= tolerance) return true;
            } catch (NumberFormatException tooLong) {
                return false;
            }
        }
        return false;
    }

    /** "x y z" the way the answer prints a block position. */
    private static String coords(BlockPos at) {
        return at.getX() + " " + at.getY() + " " + at.getZ();
    }

    /** The "n/m done" out of the runner's own progress line, or null when no plan is running. */
    private static String progressNumbers(String description) {
        if (description == null) return null;
        Matcher matcher = Pattern.compile("\\((\\d+)/(\\d+) done").matcher(description);
        return matcher.find() ? matcher.group(1) + "/" + matcher.group(2) : null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
