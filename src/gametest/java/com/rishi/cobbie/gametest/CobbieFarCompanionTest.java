package com.rishi.cobbie.gametest;

import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.entity.CrossDimensionFollow;
import com.rishi.cobbie.metrics.Metrics;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A companion five hundred blocks away is still a companion: he ticks, he keeps his distance
 * samples, the separation episode opens and closes with a tick count, and "come here" is answered
 * by a walk instead of "spawn me with /spawncobbie first".
 *
 * <p>The bug this class is the evidence for (RIS-198) had one cause: past the owner's entity-ticking
 * distance his chunk is loaded without being simulated, so nothing in his own tick ran — follow,
 * separation return and recall all died at once, and the owner's chat answered as though he did not
 * exist. The fix is a chunk ticket at the level that makes a body tick, held only while a return is
 * owed, and an owner-keyed lookup that does not depend on where the search box happens to be.
 *
 * <p>Three claims, each able to fail on its own:
 *
 * <ol>
 *   <li><b>the crossing</b> — the owner moves 500 blocks in one move. His own {@code tickCount} keeps
 *       advancing, {@link Metrics#distanceSamples()} keeps growing, and exactly one separation episode
 *       opens and closes with its length in ticks read out of the journal;</li>
 *   <li><b>the corridor, as the session measured it</b> — the same move with a force-loaded corridor,
 *       the setup the reporting run used. The world's own verdict on a forced chunk is printed, because
 *       the jar's ticket level for it is a question this class answers rather than assumes;</li>
 *   <li><b>the word</b> — "come here" from the owner's chat is answered "following you" and not with a
 *       spawn hint, and the answer is the one his client actually received;</li>
 *   <li><b>nothing held</b> — {@link CrossDimensionFollow#pending()} is back to its pre-move count
 *       after the whole cycle, and the 60-block and 100-block separations still close.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=FarCompanion}.
 */
public final class CobbieFarCompanionTest implements FabricClientGameTest {

    /** Everything the owner's client was shown, in arrival order: the chat half is a sentence. */
    private static final List<String> SAID = new CopyOnWriteArrayList<>();
    private static boolean listening;

    private static int limit() {
        return CobbieConfig.getSeparationLimitBlocks();
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!listening) {
            listening = true;
            ClientReceiveMessageEvents.GAME.register((message, overlay) -> SAID.add(message.getString()));
        }
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            // Every plan in this class is the owner's word, never his own cycle's; combat and
            // exploration off so nothing he chose gets in the way of the walk home.
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "combat", false);
            CobbieTestSupport.permit(server, "exploration", false);
            CobbieTestSupport.command(server, "time set noon");

            // The recorder's sample throttle is a tick number from whatever world ran last, so a class
            // that reads samples in a fresh world after another one has to start it from zero. Reset is
            // the suite's own instrument for that (CobbieMetricsGateTest uses it the same way).
            server.computeOnServer(s -> {
                Metrics.reset();
                return null;
            });

            int ticketsBefore = held(server);
            int samplesBefore = samples(server);
            int gapsBefore = gaps(server);

            theFiveHundredBlockCrossing(context, server, samplesBefore, gapsBefore);
            theSameCrossingInTheCorridor(server);
            theShortSeparationsStillClose(server);
            nothingIsStillHeld(server, ticketsBefore);
        }
    }

    // ------------------------------------------------------------------
    // 1: five hundred blocks, no force-load: the fix has to carry this alone
    // ------------------------------------------------------------------

    private static void theFiveHundredBlockCrossing(ClientGameTestContext context, TestServerContext server,
                                                    int samplesBefore, int gapsBefore) {
        int linesBefore = lines(server).size();
        int ticksBefore = tickCount(server);
        int interventionsBefore = interventions(server);

        CobbieTestSupport.teleportOwner(server, 500.0, 0.0, 0.0);
        CobbieTestSupport.elapsed(server, 60);

        double away = distance(server);
        int advanced = tickCount(server) - ticksBefore;
        int samples = samples(server) - samplesBefore;
        int held = held(server);
        System.out.println("[far] crossing: " + Math.round(away) + " blocks, his tick advanced " + advanced
                + " in 60 ticks, " + samples + " new distance sample(s), " + held
                + " chunk(s) held, simulated=" + simulated(server));

        if (away <= limit()) {
            throw new AssertionError("the setup did not separate them: " + Math.round(away)
                    + " blocks against a " + limit() + "-block limit");
        }
        if (advanced < 20) {
            throw new AssertionError("his tick stopped " + Math.round(away) + " blocks away: " + advanced
                    + " ticks in 60, held=" + held + ", simulated=" + simulated(server) + " — " + state(server));
        }
        if (samples < 2) {
            throw new AssertionError("the distance recorder wrote " + samples + " sample(s) in 60 ticks at "
                    + Math.round(away) + " blocks; his tick is not running: " + state(server));
        }
        if (held != 1) {
            throw new AssertionError("he is ticking " + Math.round(away) + " blocks away with " + held
                    + " ticket(s) held; a body that far out needs exactly one: " + state(server));
        }


        // The word, through the client's own chat, and the answer read from what that client received.
        int saidBefore = SAID.size();
        context.runOnClient(mc -> mc.getConnection().sendChat("cobbie come here"));
        try {
            server.waitFor(s -> SAID.size() > saidBefore, 400);
        } catch (Throwable t) {
            throw new AssertionError("the owner's word got no answer at all: " + state(server), t);
        }
        List<String> replies = new ArrayList<>(SAID.subList(saidBefore, SAID.size()));
        if (replies.stream().anyMatch(line -> line.contains("spawn me with"))) {
            throw new AssertionError("a living companion " + Math.round(away)
                    + " blocks away was answered as though he does not exist: " + replies);
        }
        if (replies.stream().noneMatch(line -> line.contains("following you"))) {
            throw new AssertionError("the word did not reach him, the owner was told: " + replies);
        }
        if (interventions(server) <= interventionsBefore) {
            throw new AssertionError("the owner's word was answered without reaching the body; the journal "
                    + "recorded no follow intervention: " + state(server));
        }
        System.out.println("[far] crossing: the owner said 'come here' and his client read " + replies);

        // Home by walking, not by a teleport: the whole point of the ticket.
        try {
            server.waitFor(s -> distance(s) >= 0 && distance(s) <= 6.0
                    && Metrics.gapsPastLimit() > gapsBefore, 12000);
        } catch (Throwable t) {
            throw new AssertionError("he never walked home from " + Math.round(away) + " blocks: "
                    + state(server), t);
        }

        List<String> journal = journalSince(server, linesBefore);
        List<String> ends = journal.stream().filter(line -> line.contains("gap end length=")).toList();
        int closed = gaps(server) - gapsBefore;
        if (closed != 1) {
            throw new AssertionError("expected one separation episode for one separation, the journal "
                    + "recorded " + closed + ": " + journal);
        }
        if (ends.size() != 1) {
            throw new AssertionError("the episode opened but its end is not in the journal: " + journal);
        }
        System.out.println("[far] crossing: walked home; " + ends.get(0));
        if (held(server) != 0) {
            throw new AssertionError("the ticket outlived the return: " + held(server) + " still held at "
                    + Math.round(distance(server)) + " blocks");
        }
    }

    // ------------------------------------------------------------------
    // 2: the corridor the session measured, and what a forced chunk really is
    // ------------------------------------------------------------------

    private static void theSameCrossingInTheCorridor(TestServerContext server) {
        // What a forced chunk is in this version, read off a chunk nobody is standing in: a forced
        // chunk is loaded here and the jar says its ticket level is ENTITY_TICKING, so this is the
        // version's answer to "does a body tick in a forced chunk", not a comment's.
        boolean forcedTicks = server.computeOnServer(s -> {
            s.overworld().setChunkForced(56, 0, true);
            return null;
        }) == null;
        CobbieTestSupport.elapsed(server, 10);
        forcedTicks = server.computeOnServer(s -> s.overworld().isPositionEntityTicking(new BlockPos(900, 0, 0)));
        server.computeOnServer(s -> {
            s.overworld().setChunkForced(56, 0, false);
            return null;
        });
        System.out.println("[far] corridor: a body entity-ticks in a force-loaded chunk: " + forcedTicks);

        BlockPos start = owner(server);
        server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "forceload add " + start.getX() + " " + (start.getZ() - 16) + " "
                    + (start.getX() + 560) + " " + (start.getZ() + 32));
            return null;
        });

        int linesBefore = lines(server).size();
        int gapsBefore = gaps(server);
        int samplesBefore = samples(server);
        int ticksBefore = tickCount(server);

        CobbieTestSupport.teleportOwner(server, 500.0, 0.0, 0.0);
        CobbieTestSupport.elapsed(server, 200);

        int advanced = tickCount(server) - ticksBefore;
        int samples = samples(server) - samplesBefore;
        System.out.println("[far] corridor: " + Math.round(distance(server)) + " blocks, tick advanced "
                + advanced + " in 200, " + samples + " sample(s), held=" + held(server)
                + ", simulated=" + simulated(server));
        if (advanced < 100) {
            throw new AssertionError("in the force-loaded corridor his tick advanced " + advanced
                    + " in 200 ticks; the corridor case the session measured is still frozen: " + state(server));
        }
        if (samples < 5) {
            throw new AssertionError("only " + samples + " distance sample(s) in 200 ticks in the corridor: "
                    + state(server));
        }

        // Close it the way an owner who went back to him does: the owner is put back on top of him, so
        // what closes the episode is the owner's return and not another five hundred block walk.
        server.computeOnServer(s -> {
            CobbieEntity him = any(s);
            if (him != null && him.level() instanceof ServerLevel where) {
                CobbieTestSupport.owner(s).teleportTo(where, him.getX() + 2.0, him.getY(), him.getZ() + 2.0,
                        java.util.Set.of(), 0.0F, 0.0F, true);
            }
            return null;
        });
        try {
            // The journal closes a gap on the next distance sample, and a sample is every twenty
            // ticks: waiting on the distance alone races the recorder and reads zero.
            server.waitFor(s -> Metrics.gapsPastLimit() > gapsBefore, 200);
        } catch (Throwable t) {
            throw new AssertionError("the owner came back and the episode did not close: " + state(server), t);
        }
        int closed = gaps(server) - gapsBefore;
        List<String> ends = journalSince(server, linesBefore).stream()
                .filter(line -> line.contains("gap end length=")).toList();
        if (closed != 1 || ends.size() != 1) {
            throw new AssertionError("the corridor episode did not close once: closed=" + closed + " ends="
                    + ends + " journal=" + journalSince(server, linesBefore));
        }
        System.out.println("[far] corridor: " + ends.get(0));
        if (held(server) != 0) {
            throw new AssertionError("the corridor ticket outlived the return: " + held(server) + " held");
        }
        server.computeOnServer(s -> {
            CobbieTestSupport.command(s, "forceload remove all");
            return null;
        });
        CobbieTestSupport.elapsed(server, 5);
    }

    // ------------------------------------------------------------------
    // 3: the two shorter separations still close
    // ------------------------------------------------------------------

    private static void theShortSeparationsStillClose(TestServerContext server) {
        for (int blocks : new int[]{60, 100}) {
            int gapsBefore = gaps(server);
            int linesBefore = lines(server).size();
            // An exact distance from the body, not a relative hop from wherever the last case left the
            // owner: a case labelled 100 blocks has to have measured a hundred.
            putOwnerBeside(server, blocks);
            CobbieTestSupport.elapsed(server, 5);
            double away = distance(server);
            if (away < blocks - 10) {
                throw new AssertionError("the " + blocks + "-block setup put the owner " + Math.round(away)
                        + " blocks out");
            }
            try {
                server.waitFor(s -> distance(s) >= 0 && distance(s) <= limit()
                        && Metrics.gapsPastLimit() > gapsBefore, 3000);
            } catch (Throwable t) {
                throw new AssertionError("the " + blocks + "-block separation never closed: "
                        + state(server), t);
            }
            List<String> ends = journalSince(server, linesBefore).stream()
                    .filter(line -> line.contains("gap end length=")).toList();
            if (gaps(server) - gapsBefore != 1 || ends.size() != 1) {
                throw new AssertionError("the " + blocks + "-block separation closed "
                        + (gaps(server) - gapsBefore) + " time(s) with " + ends.size() + " end(s): "
                        + journalSince(server, linesBefore));
            }
            System.out.println("[far] " + blocks + " blocks: measured " + Math.round(away) + ", "
                    + ends.get(0));
            putOwnerBeside(server, 2);
            CobbieTestSupport.elapsed(server, 5);
        }
    }

    /** The owner an exact distance east of the body, so a case measures the separation it names. */
    private static void putOwnerBeside(TestServerContext server, int blocks) {
        server.computeOnServer(s -> {
            CobbieEntity him = any(s);
            if (him != null && him.level() instanceof ServerLevel where) {
                CobbieTestSupport.owner(s).teleportTo(where, him.getX() + blocks, him.getY(), him.getZ(),
                        java.util.Set.of(), 0.0F, 0.0F, true);
            }
            return null;
        });
    }

    // ------------------------------------------------------------------
    // 4: nothing left open
    // ------------------------------------------------------------------

    private static void nothingIsStillHeld(TestServerContext server, int ticketsBefore) {
        int held = held(server);
        List<String> watched = server.computeOnServer(s -> {
            CobbieEntity cobbie = any(s);
            if (cobbie == null) return List.of("no companion in a loaded level");
            List<String> out = new ArrayList<>();
            out.add("heldChunk=" + CrossDimensionFollow.heldChunk(cobbie.getUUID()));
            return out;
        });
        System.out.println("[far] end: held=" + held + " before=" + ticketsBefore + " " + watched);
        if (held != ticketsBefore) {
            throw new AssertionError("a chunk ticket leaked: " + held + " held against " + ticketsBefore
                    + " before the moves");
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** The companion in any dimension: the ordinary helper searches near the owner, which is the bug. */
    private static CobbieEntity any(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof CobbieEntity cobbie && cobbie.isAlive() && !cobbie.isRemoved()) {
                    return cobbie;
                }
            }
        }
        return null;
    }

    private static double distance(MinecraftServer server) {
        CobbieEntity cobbie = any(server);
        ServerPlayer owner = CobbieTestSupport.owner(server);
        if (cobbie != null) return Math.sqrt(cobbie.distanceToSqr(owner));
        return -1;
    }

    private static double distance(TestServerContext server) {
        return server.computeOnServer(CobbieFarCompanionTest::distance);
    }

    private static int tickCount(MinecraftServer server) {
        CobbieEntity cobbie = any(server);
        return cobbie == null ? -1 : cobbie.tickCount;
    }

    private static int tickCount(TestServerContext server) {
        return server.computeOnServer(CobbieFarCompanionTest::tickCount);
    }

    private static boolean simulated(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = any(s);
            return cobbie != null && cobbie.level() instanceof ServerLevel level
                    && level.isPositionEntityTicking(cobbie.blockPosition());
        });
    }

    private static int held(TestServerContext server) {
        return server.computeOnServer(s -> CrossDimensionFollow.pending());
    }

    private static int samples(TestServerContext server) {
        return server.computeOnServer(s -> Metrics.distanceSamples());
    }

    private static int gaps(TestServerContext server) {
        return server.computeOnServer(s -> Metrics.gapsPastLimit());
    }

    private static int interventions(TestServerContext server) {
        return server.computeOnServer(s -> Metrics.interventions());
    }

    private static List<String> lines(TestServerContext server) {
        return server.computeOnServer(s -> Metrics.lines());
    }

    private static List<String> journalSince(TestServerContext server, int from) {
        List<String> all = lines(server);
        return from >= all.size() ? List.of() : new ArrayList<>(all.subList(from, all.size()));
    }

    private static BlockPos owner(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().immutable());
    }

    private static String state(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = any(s);
            ServerPlayer owner = CobbieTestSupport.owner(s);
            String where = cobbie == null ? "not in any loaded level"
                    : (cobbie.level().dimension() == Level.OVERWORLD ? "overworld " : "other dimension ")
                    + cobbie.blockPosition().toShortString()
                    + " tick=" + cobbie.tickCount
                    + " following=" + cobbie.isFollowing()
                    + " simulated=" + (cobbie.level() instanceof ServerLevel level
                            && level.isPositionEntityTicking(cobbie.blockPosition()));
            return "t=" + s.getTickCount() + " owner=" + owner.blockPosition().toShortString()
                    + " him=" + where + " dist=" + Math.round(distance(s))
                    + " held=" + CrossDimensionFollow.pending()
                    + " samples=" + Metrics.distanceSamples()
                    + " gaps=" + Metrics.gapsPastLimit();
        });
    }
}
