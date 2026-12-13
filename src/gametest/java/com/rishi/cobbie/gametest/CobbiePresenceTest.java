package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunityAssessor;
import com.rishi.cobbie.opportunity.OpportunityCycle;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import com.rishi.cobbie.presence.NightLight;
import com.rishi.cobbie.safety.Hazards;
import com.rishi.cobbie.world.SpawnLight;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Presence, in a live world: he sees what his owner does not, and he lights what his owner cannot.
 *
 * <p>Four things the brief asks for, each measured rather than asserted:
 *
 * <ol>
 *   <li><b>a zombie behind the owner produces exactly one warning</b> — and the words name it and the side
 *       it is on. The owner faces east on flat ground, so the game's own line of sight to the zombie is
 *       clear; only their look vector says it is unseen. That is the pair the feature rests on, and the
 *       next case proves the other half is not being ignored;</li>
 *   <li><b>the same zombie in front produces none</b> — same distance, same clear ground, same target;
 *       the only difference is which side of the owner it stands on;</li>
 *   <li><b>a dark square with torches in his bag gets lit, and the light is read back above the ceiling
 *       the game spawns at</b> — the darkness before the placement and the light after it are both read
 *       from the world, so a torch that changed nothing would fail here;</li>
 *   <li><b>a lit square gets nothing, and the per-night cap holds</b> — after the torch the same square is
 *       no longer offered, and after {@link NightLight#PER_NIGHT} torches a fifth dark square beside the
 *       owner is offered nothing at all, even though the game's own reading says it can spawn there.</li>
 * </ol>
 *
 * <p><b>What the harness cannot drive honestly, and what stands in for it.</b> The model: an 8B model is
 * not deterministic enough to choose the torch because a test wants it, and this suite runs with nothing
 * listening at 11434. So the choice goes through the shipped parser and dispatcher
 * ({@link OpportunitySelector#parse} then {@link OpportunityCycle#apply}) with the JSON text a model
 * would have sent. Everything after the socket is the shipped code. What that leaves unproven is stated
 * plainly: that a live model, handed this shortlist, prefers the torch when the ground is dark. That
 * needs a played session and is measured by nothing here.
 *
 * <p>Two preconditions are read back rather than assumed, because a test that quietly measured the wrong
 * thing would prove the opposite of what it claims. <b>The owner's facing:</b> {@code getViewVector} is
 * read from the server after turning them, and nothing is measured unless they face the way the case
 * requires. <b>The zombie's own target:</b> the game refuses to let a mob target a creative player
 * ({@code Mob.setTarget} drops one), so the world is survival and the target is read straight back — the
 * first run of this class failed with zero warnings for exactly that reason.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Presence}.
 */
public final class CobbiePresenceTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            // Assistive: his own cycle stands down, so every plan in this class is one the test started.
            // The warning is not gated on initiative — it is speech, and it runs in every mode but off.
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "combat", false);
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            // Night is the scene, not the supplier: a natural spawn would be a second hostile walking
            // into a warning count that is meant to be one.
            CobbieTestSupport.rule(server, GameRules.SPAWN_MONSTERS, false);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.command(server, "time set midnight");

            warningAboutWhatTheOwnerCannotSee(server);
            lightingWhatIsDark(server);
            aSolidSquareBeyondReachIsNotFreeToBuildOn(server);
        }
    }

    /**
     * The reach shortcut is not a licence to skip the facts that do not depend on reach.
     *
     * <p>0.125.0's night day offered three torches on grass blocks a few blocks out, walked to each,
     * and failed each with "minecraft:grass_block now, where i was going to build": the companion was
     * beyond arm's length when the assessor asked, and {@code placementRefusal} answered "yes" because
     * reach is not a refusal. A square being occupied has nothing to do with how far it is.
     */
    private static void aSolidSquareBeyondReachIsNotFreeToBuildOn(TestServerContext server) {
        String line = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos far = cobbie.blockPosition().offset(8, -1, 0);
            var state = s.overworld().getBlockState(far);
            return "eight blocks out at " + far.toShortString() + " is " + state
                    + "; canPlace(torch)=" + cobbie.canPlace("minecraft:torch", far);
        });
        boolean free = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos far = cobbie.blockPosition().offset(8, -1, 0);
            return !s.overworld().getBlockState(far).isAir() && cobbie.canPlace("minecraft:torch", far);
        });
        if (free) {
            throw new AssertionError("an occupied square eight blocks away was reported free to build on,"
                    + " which is the offer that walks him over and then refuses: " + line);
        }
        System.out.println("[presence] beyond reach: " + line);
    }

    // ------------------------------------------------------------------
    // 1 and 2: the warning, and the negative that makes it mean something
    // ------------------------------------------------------------------

    private static void warningAboutWhatTheOwnerCannotSee(TestServerContext server) {
        // Face the owner east. A flat world means the game's line of sight to either zombie is clear, so
        // the only variable between the two cases is the side of the owner the zombie is on.
        server.computeOnServer(s -> {
            ServerPlayer owner = CobbieTestSupport.owner(s);
            owner.teleportTo(s.overworld(), owner.getX(), owner.getY(), owner.getZ(), Set.of(), -90.0F, 0.0F, true);
            return null;
        });
        CobbieTestSupport.elapsed(server, 20);
        Vec3 look = server.computeOnServer(s -> CobbieTestSupport.owner(s).getViewVector(1.0F));
        if (look.x < 0.9) {
            throw new AssertionError("the owner is not facing east, so neither half of this case would mean"
                    + " anything: their view vector reads " + look + ". The turn did not reach the client.");
        }

        List<String> before = lines(server);
        zombieHuntingTheOwner(server, -6.0, 0.0);
        CobbieTestSupport.elapsed(server, 40);
        List<String> warned = warningsIn(newLines(before, lines(server)));
        if (warned.size() != 1) {
            throw new AssertionError("a zombie six blocks behind the owner, on clear ground, produced "
                    + warned.size() + " warning(s) in 40 ticks instead of exactly one: " + warned
                    + " — all of his lines were " + lines(server));
        }
        String line = warned.get(0);
        if (!line.contains("zombie") || !line.contains("behind you")) {
            throw new AssertionError("the warning must name the thing and the side it is on, and said \"" + line + "\"");
        }
        System.out.println("[presence] behind: \"" + line + "\" once, and 40 ticks of the same zombie produced no repeat");

        // The negative: the same zombie, the same open ground, the owner facing it.
        CobbieTestSupport.command(server, "kill @e[type=minecraft:zombie]");
        CobbieTestSupport.elapsed(server, 10);
        List<String> beforeFront = lines(server);
        zombieHuntingTheOwner(server, 6.0, 0.0);
        CobbieTestSupport.elapsed(server, 40);
        List<String> further = warningsIn(newLines(beforeFront, lines(server)));
        if (!further.isEmpty()) {
            throw new AssertionError("a zombie six blocks in front of an owner who is facing it produced a warning: "
                    + further + " — the two cases differ only in which side it is on");
        }
        System.out.println("[presence] in front: no warning in 40 ticks; the owner's own look vector had it");
        CobbieTestSupport.command(server, "kill @e[type=minecraft:zombie]");
    }

    // ------------------------------------------------------------------
    // 3 and 4: lighting what is dark, and stopping at the night's cap
    // ------------------------------------------------------------------

    private static void lightingWhatIsDark(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.TORCH, 12));
            return null;
        });
        CobbieTestSupport.elapsed(server, 10);

        List<BlockPos> lit = new ArrayList<>();
        for (int torch = 0; torch < NightLight.PER_NIGHT; torch++) {
            if (torch > 0) {
                moveOn(server, 40.0);
                // The cooldown is the shipped rule, so the test waits it out instead of shortening it.
                CobbieTestSupport.elapsed(server, NightLight.COOLDOWN_TICKS + 5);
            }
            Shortlist list = assess(server);
            Opportunity help = firstOfKind(list, Opportunity.Kind.HELP);
            if (help == null) {
                throw new AssertionError("torch " + (torch + 1) + " of a dark night beside the owner was not"
                        + " offered at all; the shortlist was " + list.describe());
            }
            BlockPos square = squareOf(help);
            SpawnLight.Reading before = assertItIsOnlyADarkSquare(server, square);
            lightIt(server, list, help.id());
            SpawnLight.Reading after = waitForTheLight(server, square);
            if (after.canSpawn()) {
                throw new AssertionError("a torch was placed at " + square.toShortString()
                        + " and the game still says it could spawn there: " + after.text());
            }
            lit.add(square);
            System.out.println("[presence] torch " + (torch + 1) + " at " + square.toShortString()
                    + ": the game read " + before.text() + " before, and " + after.text() + " after");

            if (torch == 0) {
                // A lit square gets nothing: one torch lights the whole six-block radius, so the very
                // next assessment finds nothing left to fix. This is checked here, not after the night,
                // because that is the moment the brief describes.
                Shortlist afterOne = assess(server);
                Opportunity repeat = firstOfKind(afterOne, Opportunity.Kind.HELP);
                if (repeat != null) {
                    throw new AssertionError("the ground around the owner was already lit and he still offered "
                            + squareOf(repeat).toShortString() + " — a lit square must get nothing");
                }
            }
        }

        // The cap: a fifth dark square, past the cooldown, and nothing offered. The darkness is read
        // first, so this can only pass because of the cap.
        moveOn(server, 40.0);
        CobbieTestSupport.elapsed(server, NightLight.COOLDOWN_TICKS + 5);
        BlockPos beside = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().east());
        SpawnLight.Reading dark = server.computeOnServer(s -> SpawnLight.read(s.overworld(), beside));
        if (!dark.canSpawn()) {
            throw new AssertionError("the cap check would be meaningless: the square beside the owner is already"
                    + " too light for the game to spawn on (" + dark.text() + ")");
        }
        Shortlist fifth = assess(server);
        Opportunity extra = firstOfKind(fifth, Opportunity.Kind.HELP);
        if (extra != null) {
            throw new AssertionError("a fifth torch was offered on a night whose cap is " + NightLight.PER_NIGHT
                    + ", on ground the game says can spawn hostiles (" + dark.text() + "); shortlist: "
                    + fifth.describe());
        }
        int left = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .countItem("minecraft:torch"));
        if (left != 12 - NightLight.PER_NIGHT) {
            throw new AssertionError("he was given 12 torches and should hold " + (12 - NightLight.PER_NIGHT)
                    + " after the night's cap of " + NightLight.PER_NIGHT + ", and holds " + left);
        }
        System.out.println("[presence] " + lit.size() + " torches lit tonight; the fifth dark square, past the"
                + " cooldown and dark enough to spawn on, was offered nothing (" + left + " left in the bag)");
    }

    /**
     * The offer is what it claims: inside the lighting radius, inside the shipped hazard radius, and on a
     * square the game's own spawning numbers say is dangerous as it stands.
     */
    private static SpawnLight.Reading assertItIsOnlyADarkSquare(TestServerContext server, BlockPos square) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            double away = Math.sqrt(owner.blockPosition().distSqr(square));
            if (away > OpportunityAssessor.LIGHT_RADIUS) {
                throw new AssertionError("the torch was offered " + (int) Math.ceil(away)
                        + " blocks from the owner, outside the " + OpportunityAssessor.LIGHT_RADIUS + "-block radius");
            }
            if (!Hazards.within(Hazards.anchors(cobbie), square, Hazards.RADIUS)) {
                throw new AssertionError("the torch was offered outside the hazard radius that protects the"
                        + " owner's things: " + square.toShortString());
            }
            SpawnLight.Reading before = SpawnLight.read(s.overworld(), square);
            if (!before.canSpawn()) {
                throw new AssertionError("he offered to light a square that is already too light to spawn on: "
                        + before.text());
            }
            return before;
        });
    }

    /** Take the offer through the shipped parser and dispatcher, and wait for the plan the way a person would. */
    private static void lightIt(TestServerContext server, Shortlist list, String id) {
        String refusal = server.computeOnServer(s -> OpportunityCycle.apply(CobbieTestSupport.cobbie(s).orElseThrow(),
                list, OpportunitySelector.parse(list, "{\"choice\":\"" + id + "\"}")));
        if (refusal != null) {
            throw new AssertionError("the torch plan did not start: " + refusal);
        }
        try {
            CobbieTestSupport.awaitPlanSettled(server, 400);
        } catch (Throwable t) {
            throw new AssertionError("the torch plan never settled: " + lastReport(server), t);
        }
    }

    /**
     * The light, read back from the world once the light engine has caught up with the placement. The
     * reading is the whole claim: a torch that changed it not at all would fail here.
     */
    private static SpawnLight.Reading waitForTheLight(TestServerContext server, BlockPos square) {
        try {
            server.waitFor(s -> {
                SpawnLight.Reading reading = SpawnLight.read(s.overworld(), square);
                return reading.blockLight() > reading.blockLightLimit();
            }, 60);
        } catch (Throwable ignored) {
            // the assertion at the call site names the square and the reading that was actually found
        }
        SpawnLight.Reading after = server.computeOnServer(s -> SpawnLight.read(s.overworld(), square));
        boolean torch = server.computeOnServer(s -> s.overworld().getBlockState(square).is(Blocks.TORCH));
        if (!torch) {
            throw new AssertionError("nothing was placed at " + square.toShortString() + " — the square holds "
                    + server.computeOnServer(s -> s.overworld().getBlockState(square)) + "; " + lastReport(server));
        }
        return after;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Move the owner and the companion together, far enough that the last torch's light cannot reach. */
    private static void moveOn(TestServerContext server, double dx) {
        CobbieTestSupport.teleportOwner(server, dx, 0, 0);
        CobbieTestSupport.elapsed(server, 5);
        BlockPos feet = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition().offset(2, 0, 0));
        CobbieTestSupport.stand(server, feet);
        CobbieTestSupport.elapsed(server, 15);
        boolean loaded = server.computeOnServer(s -> s.overworld().isLoaded(feet)
                && s.overworld().isLoaded(CobbieTestSupport.owner(s).blockPosition()));
        if (!loaded) {
            throw new AssertionError("the ground he was moved to is not loaded: " + feet.toShortString());
        }
    }

    /**
     * A zombie that has taken the owner as its target, {@code dx,dz} from them.
     *
     * <p>The body is named by the summon, not by the closest zombie after it: two of them a block
     * apart used to answer with the previous one, and the case then measured one body against itself.
     * The target is read back, because the game silently drops one against a creative player — a
     * refusal there would look like a warning that never fires.
     */
    private static UUID zombieHuntingTheOwner(TestServerContext server, double dx, double dz) {
        BlockPos at = server.computeOnServer(s -> BlockPos.containing(
                CobbieTestSupport.owner(s).getX() + dx, CobbieTestSupport.owner(s).getY(),
                CobbieTestSupport.owner(s).getZ() + dz));
        UUID id = CobbieTestSupport.summon(server, "zombie", at, "{NoAI:1b,PersistenceRequired:1b}");
        boolean armed = server.computeOnServer(s -> {
            Entity found = s.overworld().getEntityInAnyDimension(id);
            if (!(found instanceof Zombie zombie)) return false;
            ServerPlayer owner = CobbieTestSupport.owner(s);
            zombie.setTarget(owner);
            return zombie.getTarget() == owner;
        });
        if (!armed) {
            throw new AssertionError("a zombie summoned " + dx + "," + dz + " from the owner did not take them"
                    + " as its target — the game allows this only against a survival player, so a creative"
                    + " world would produce this and prove nothing");
        }
        return id;
    }

    private static Shortlist assess(TestServerContext server) {
        return server.computeOnServer(s -> OpportunityAssessor.assess(CobbieTestSupport.cobbie(s).orElseThrow()));
    }

    private static Opportunity firstOfKind(Shortlist list, Opportunity.Kind kind) {
        for (Opportunity o : list.items()) {
            if (o.kind() == kind) return o;
        }
        return null;
    }

    private static BlockPos squareOf(Opportunity opportunity) {
        var step = opportunity.steps().get(0);
        return new BlockPos(step.x(), step.y(), step.z());
    }

    private static List<String> lines(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::recentLines).orElse(List.of()));
    }

    /** The lines that are not in {@code before}, in order. A window of eight means eviction must not win. */
    private static List<String> newLines(List<String> before, List<String> after) {
        List<String> remaining = new ArrayList<>(before);
        List<String> fresh = new ArrayList<>();
        for (String line : after) {
            int at = remaining.indexOf(line);
            if (at >= 0) {
                remaining.remove(at);
                continue;
            }
            fresh.add(line);
        }
        return fresh;
    }

    /**
     * The phrases only a warning uses. {@code Sight}'s small talk says "a zombie close by", which is why
     * "close by" is deliberately not here: a test that counted it would pass on an observation.
     */
    private static List<String> warningsIn(List<String> lines) {
        List<String> found = new ArrayList<>();
        for (String line : lines) {
            if (line.contains("behind you") || line.contains("ahead of you")
                    || line.contains("on your left") || line.contains("on your right")) {
                found.add(line);
            }
        }
        return found;
    }

    private static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan)
                .map(plan -> plan.request() + " " + plan.status() + ": " + plan.report())
                .orElse("no plan"));
    }
}
