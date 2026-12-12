package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * The harness's own tests: the fixtures, not the mod.
 *
 * <p>Four arcs lost hours to this package rather than to Cobbie: a spawn helper that answered the
 * previous body because it searched by distance, a placement check that called an occupied square
 * beyond arm's length free, a recorder that sampled on the entity's own tick count and could not see
 * the twenty-four-minute hole, and a step line that timed a wait's return rather than the damage. Each
 * one made a case look like it passed or failed for a reason that was not the mod.
 *
 * <p>So the helpers get the same treatment as the mod: a premise they assert themselves, and a case
 * that fails when the premise is dropped. Nothing here needs the model, a live provider, or a plan —
 * these are four facts about the harness in a flat world.
 */
public final class CobbieHarnessTest implements FabricClientGameTest {

    private static final String STILL = "{NoAI:1b,PersistenceRequired:1b,Silent:1b}";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieEntity companion = CobbieTestSupport.spawn(context, server);
            // A night that does not move and mobs that do not arrive: every timer in this class is the
            // server's own, and a burning zombie or a wandering creeper would be a second fact in it.
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            CobbieTestSupport.timeTo(server, "midnight", 18000L);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MONSTERS, false);
            CobbieTestSupport.rule(server, GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
            // A one-heart drop that regenerates away before the wait sees it is not a fact this class
            // can measure; the rule is off so the scheduled damage stays a damage.
            CobbieTestSupport.rule(server, GameRules.NATURAL_HEALTH_REGENERATION, false);

            twoBodiesCloseTogether(server);
            twoCompanionsAreNeverOneAnswer(server, companion);
            theRecorderKeepsTheServerClock(server, companion);
            aStepLineNamesTheTickTheFactHappened(server);
            System.out.println("[harness] four cases held: identity, refusal, the recorder's clock, and the"
                    + " tick of a fact");
        }
    }

    /**
     * Two zombies a block apart, and the helper must answer each summon with the body that summon made.
     *
     * <p>This is the failure from 0.127's Threat run in miniature: the helper summoned, then asked
     * "which zombie is near that square", and got the previous one. Both variables named one body, the
     * second {@code setTarget} overwrote the first, and a priority case measured a single zombie against
     * itself. The two targets below are the assertion that could not pass on one body.
     */
    private static void twoBodiesCloseTogether(TestServerContext server) {
        BlockPos spot = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().offset(6, 0, 0));
        UUID first = CobbieTestSupport.summon(server, "zombie", spot, STILL);
        UUID second = CobbieTestSupport.summon(server, "zombie", spot.offset(1, 0, 0), STILL);
        if (first.equals(second)) {
            throw new AssertionError("two summons a block apart answered the same body (" + first
                    + "); every case built on them measures one zombie against itself");
        }
        UUID ownerId = server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID());
        UUID companionId = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getUUID());
        String geometry = server.computeOnServer(s -> {
            Mob a = mob(s, first);
            Mob b = mob(s, second);
            if (a == null || b == null) {
                throw new AssertionError("a summoned zombie is not in the world: " + first + "=" + (a != null)
                        + ", " + second + "=" + (b != null));
            }
            double apart = Math.sqrt(a.distanceToSqr(b));
            if (apart > 2.0) {
                throw new AssertionError("the two zombies are " + String.format(Locale.ROOT, "%.2f", apart)
                        + " blocks apart; this case needs them inside one old search box");
            }
            // Each body takes its own target. If the helper had named one body twice, the second call
            // would overwrite the first, and the first zombie's target would be his companion.
            a.setTarget(CobbieTestSupport.owner(s));
            b.setTarget(CobbieTestSupport.cobbie(s).orElseThrow());
            LivingEntity aTarget = a.getTarget();
            LivingEntity bTarget = b.getTarget();
            if (aTarget == null || !ownerId.equals(aTarget.getUUID())) {
                throw new AssertionError("the first zombie's target is "
                        + (aTarget == null ? "nothing" : aTarget.getName().getString())
                        + ", not the owner — one body answered both summons");
            }
            if (bTarget == null || !companionId.equals(bTarget.getUUID())) {
                throw new AssertionError("the second zombie's target is "
                        + (bTarget == null ? "nothing" : bTarget.getName().getString())
                        + ", not his companion — one body answered both summons");
            }
            return String.format(Locale.ROOT, "%.2f", apart);
        });
        int cleaned = CobbieTestSupport.removeAll(server, Zombie.class);
        System.out.println("[harness] identity: two zombies " + geometry + " blocks apart, ids " + first
                + " and " + second + ", each holding its own target; " + cleaned + " removed");
    }

    /**
     * Two of his companions at arm's length is an ambiguity the helper refuses, not a coin it flips.
     *
     * <p>The old lookup answered {@code getEntities(box).get(0)}: the level's own order. A second body
     * is not hypothetical (the limit is a config value), and a case that says "the companion" would
     * then measure whichever body the storage returned first.
     */
    private static void twoCompanionsAreNeverOneAnswer(TestServerContext server, CobbieEntity him) {
        UUID real = him.getUUID();
        UUID decoy = server.computeOnServer(s -> {
            CobbieEntity second = CobbieEntities.COBBIE.create(s.overworld(), EntitySpawnReason.COMMAND);
            if (second == null) {
                throw new AssertionError("the game refused to create a second companion body");
            }
            second.setOwner(CobbieTestSupport.owner(s).getUUID());
            second.setPos(him.getX() + 1.0, him.getY(), him.getZ());
            if (!s.overworld().addFreshEntity(second)) {
                throw new AssertionError("the game refused to put the second companion in the world");
            }
            return second.getUUID();
        });
        try {
            server.computeOnServer(CobbieTestSupport::cobbie).orElseThrow();
            throw new AssertionError("two bodies are his, and \"the companion\" came back as one of them"
                    + " without saying which");
        } catch (AssertionError ambiguous) {
            String said = String.valueOf(ambiguous.getMessage());
            if (!said.contains(real.toString()) || !said.contains(decoy.toString())) {
                throw new AssertionError("the ambiguity does not name both bodies, so nobody can fix the"
                        + " fixture from the message: " + said, ambiguous);
            }
        } finally {
            server.computeOnServer(s -> {
                Entity body = s.overworld().getEntity(decoy);
                if (body != null) body.discard();
                return null;
            });
            CobbieTestSupport.elapsed(server, 2);
        }
        UUID after = server.computeOnServer(CobbieTestSupport::cobbie)
                .orElseThrow(() -> new AssertionError("his companion is gone after the decoy left"))
                .getUUID();
        if (!after.equals(real)) {
            throw new AssertionError("after the decoy left the helper answers " + after + ", not " + real);
        }
        System.out.println("[harness] refusal: two owned bodies named both ids; with the decoy gone the"
                + " helper answers " + real + " again");
    }

    /**
     * The recorder's clock is the server's, read across a period in which his body does not tick.
     *
     * <p>This is the 24-minute hole from 0.124.0: the journal sampled on {@code cobbie.tickCount}, and
     * 500 blocks from the owner the body's tick count stopped while the server's did not. Two hundred
     * entity ticks across twenty-four wall minutes read as a quiet spell. The fix is one line — the
     * sample's clock is {@code MinecraftServer.getTickCount()} — and the regression is the period
     * itself: the body's own count must not advance, and the recorder must still report the ticks.
     */
    private static void theRecorderKeepsTheServerClock(TestServerContext server, CobbieEntity him) {
        SessionJournal journal = new SessionJournal(him.getUUID(), List.of());
        server.computeOnServer(s -> {
            Entity body = s.overworld().getEntity(him.getUUID());
            if (!(body instanceof CobbieEntity cobbie)) {
                throw new AssertionError("his body is not in the overworld before the far walk");
            }
            cobbie.getNavigation().stop();
            cobbie.teleportTo(s.overworld(), cobbie.getX() + 500.0, cobbie.getY(), cobbie.getZ(),
                    Set.of(), cobbie.getYRot(), 0.0f, true);
            return null;
        });
        CobbieTestSupport.elapsed(server, 5);
        int start = server.computeOnServer(MinecraftServer::getTickCount);
        int bodyBefore = bodyTicks(server, him.getUUID());
        int window = 200;
        int reached = CobbieTestSupport.tickWhen(server, start + 800, s -> {
            journal.sample(s);
            return s.getTickCount() >= start + window;
        });
        if (reached < 0) {
            throw new AssertionError("the " + window + "-tick window never elapsed");
        }
        int bodyAfter = bodyTicks(server, him.getUUID());
        int reported = journal.tick();
        if (bodyAfter >= 0 && bodyAfter != bodyBefore) {
            throw new AssertionError("his own tickCount advanced " + (bodyAfter - bodyBefore) + " during the"
                    + " window, so this world cannot measure a period without an entity tick");
        }
        if (reported - start < window) {
            throw new AssertionError("the recorder's clock moved " + (reported - start) + " ticks across a "
                    + window + "-tick window; it is following the body (" + bodyBefore + " -> " + bodyAfter
                    + ") and not the server, which is how a 24-minute hole reads as a quiet spell");
        }
        server.computeOnServer(s -> {
            Entity body = s.overworld().getEntity(him.getUUID());
            if (body instanceof CobbieEntity cobbie) {
                var owner = CobbieTestSupport.owner(s);
                cobbie.teleportTo(s.overworld(), owner.getX() + 2.0, owner.getY(), owner.getZ() + 2.0,
                        Set.of(), 0.0f, 0.0f, true);
            }
            return null;
        });
        CobbieTestSupport.elapsed(server, 10);
        System.out.println("[harness] recorder: his tickCount " + bodyBefore + " -> " + bodyAfter + " across "
                + window + " server ticks; the journal's clock advanced " + (reported - start)
                + " tick(s) and sampled the body " + journal.samples() + " time(s), missing "
                + journal.missingSamples() + " sample(s)");
    }

    /**
     * A step line built from the fact's tick reports the fact's offset, not the clock at print time.
     *
     * <p>The night day printed "0 ticks after the first damage" for a reaction eighty-five ticks later
     * because it read the clock after the wait returned. Here the fact is applied by the game's own
     * scheduler at a tick this test does not choose, the wait answers that tick, and the line is printed
     * a hundred ticks later: the offset has to be the eleven or so ticks to the fact, not the hundred
     * and eleven to the print.
     */
    private static void aStepLineNamesTheTickTheFactHappened(TestServerContext server) {
        int start = server.computeOnServer(MinecraftServer::getTickCount);
        float before = server.computeOnServer(s -> CobbieTestSupport.owner(s).getHealth());
        // The fact records its own tick. TickTask is a deadline, not an alarm: the server runs it as soon
        // as it has spare time, so a test that believes the number it scheduled would be inventing the
        // tick — the same class of error as reading the clock after a wait.
        final int[] applied = {-1};
        server.computeOnServer(s -> {
            s.schedule(new TickTask(start + 10, () -> {
                applied[0] = s.getTickCount();
                CobbieTestSupport.owner(s).setHealth(before - 1.0f);
            }));
            return null;
        });
        int factTick = CobbieTestSupport.tickWhen(server, start + 400,
                s -> CobbieTestSupport.owner(s).getHealth() < before - 0.5);
        if (factTick < 0) {
            throw new AssertionError("the scheduled 1-health drop never landed inside 400 ticks");
        }
        if (applied[0] < 0) {
            throw new AssertionError("the drop ran without recording a tick, so this case has no fact");
        }
        if (factTick < applied[0]) {
            throw new AssertionError("the wait answered t=" + factTick + " for damage the body took at t="
                    + applied[0] + "; a wait cannot see a fact before it happens");
        }
        if (factTick - applied[0] > 5) {
            throw new AssertionError("the damage landed at t=" + applied[0] + " and the wait only observed it"
                    + " at t=" + factTick + "; the number the step line gets is not the damage's tick");
        }
        // The line is printed late on purpose: this is the number the old shape would have printed.
        server.waitFor(s -> s.getTickCount() >= factTick + 100, 400);
        int printedAt = server.computeOnServer(MinecraftServer::getTickCount);
        int claimed = factTick - start;
        int postWait = printedAt - start;
        if (postWait - claimed < 90) {
            throw new AssertionError("the print is only " + (postWait - claimed) + " ticks after the fact, so"
                    + " this case cannot tell the two numbers apart");
        }
        System.out.println("[harness] step line: the damage landed at t=" + applied[0] + ", the wait observed"
                + " it at t=" + factTick + ", the line is built at t=" + printedAt + " and reads \"at +"
                + claimed + " ticks\" — a clock read at print time would say +" + postWait);
    }

    private static Mob mob(MinecraftServer server, UUID id) {
        Entity found = server.overworld().getEntityInAnyDimension(id);
        return found instanceof Mob mob ? mob : null;
    }

    /** His own tick count, or -1 when his chunk is not loaded enough to hold him. */
    private static int bodyTicks(TestServerContext server, UUID id) {
        return server.computeOnServer(s -> {
            Entity found = s.overworld().getEntity(id);
            return found instanceof CobbieEntity cobbie ? cobbie.tickCount : -1;
        });
    }
}
