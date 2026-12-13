package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.opportunity.OpportunityAssessor;
import com.rishi.cobbie.opportunity.OpportunityCycle;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.UUID;

/**
 * The half of protection that must not depend on the model: something hostile is hitting his owner, and
 * the 0.84.0 defensive goal has to take it whatever the model chose.
 *
 * <p>The 0.100.0 live session measured what the model picks. It said nothing about the path that exists
 * so the answer does not have to be right: a hostile whose own AI has chosen the owner is a threat the
 * target selector can see, and the melee goal is already registered to answer it. Five cases, because a
 * path can be right in one state and wrong in another:
 *
 * <ol>
 *   <li><b>idle</b> — nothing else running, the goal must acquire the attacker;</li>
 *   <li><b>mid-plan</b> — he is walking somewhere on his own, and a plan drives his feet every tick;
 *       the attacker must still be fought, or "the plan owns his feet" is a safety hole;</li>
 *   <li><b>walking away</b> — the plan carries him off in the opposite direction, so a radius that ends
 *       before the attack verb's does not merely react late: it never reacts, and the owner is hit to
 *       death while he walks;</li>
 *   <li><b>beyond the bubble</b> — the owner is further out still and the attacker is on them, so the
 *       case isolates the scan from the movement of the fight;</li>
 *   <li><b>after a WAIT</b> — the model is handed the question, rejects everything, and the owner is
 *       still hit; the rejection must change nothing about the defence.</li>
 * </ol>
 *
 * <p>Every case asserts the two facts that matter rather than the mechanism: the attacker stops
 * attacking, and the body that stopped it is his.
 */
public final class CobbieDefenceTest implements FabricClientGameTest {

    /** Where the world for one case sits; each case gets its own cleared patch. */
    private record Site(BlockPos cobbie, BlockPos owner) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.rule(server, GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
            CobbieTestSupport.command(server, "time set midnight");
            CobbieTestSupport.permit(server, "combat", true);
            CobbieTestSupport.permit(server, "mining", true);

            idleDefence(server);
            defenceWhileWalking(server);
            defenceWhileWalkingAway(server);
            defenceBeyondTheOldBubble(server);
            defenceAfterTheModelWaits(server);
            System.out.println("[defence] all five cases held");
        }
    }

    // ---- 1. idle ----

    private static void idleDefence(TestServerContext server) {
        Site site = place(server, 0, 10.0);
        UUID zombie = zombieOnOwner(server, site, 2.0);
        double start = ownerHealth(server);
        UUID picked = waitForTarget(server, 200, "idle, a zombie on his owner 10 blocks away");
        if (!zombie.equals(picked)) {
            throw new AssertionError("idle: the defensive goal took " + picked + " instead of the zombie on"
                    + " his owner (" + zombie + ")");
        }
        diedWithin(server, zombie, 500, "idle");
        System.out.println("[defence] idle: owner " + (int) start + " -> " + (int) ownerHealth(server)
                + " health, attacker taken at 10 blocks and killed");
    }

    // ---- 2. mid-plan ----

    /**
     * A plan of his own is running when the owner is attacked. The walk is a real one (twenty blocks in
     * the wrong direction) and it re-issues its navigation every tick, which is exactly the pressure the
     * defensive goal has to win.
     */
    private static void defenceWhileWalking(TestServerContext server) {
        Site site = place(server, 1, 10.0);
        // Ten blocks north, not twenty west: the owner is ten east, so the threat stays inside every
        // radius while the walk runs and this case is about the plan, not about the bubble.
        BlockPos away = site.cobbie().offset(0, 0, -10);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 96).orElseThrow()
                .offerPlan("walking the far ridge", List.of(new ActionIntent(
                        ActionVocabulary.WALK_TO, "", away.getX(), away.getY(), away.getZ(), ""))));
        if (refusal != null) {
            throw new AssertionError("the walking plan was refused: " + refusal);
        }
        CobbieTestSupport.elapsed(server, 20);   // he is under way, not merely told to go
        UUID zombie = zombieOnOwner(server, site, 2.0);
        double start = ownerHealth(server);
        UUID picked = waitForTarget(server, 200, "walking away, a zombie on his owner 10 blocks away");
        if (!zombie.equals(picked)) {
            throw new AssertionError("mid-plan: the defensive goal took " + picked + " instead of the"
                    + " zombie on his owner (" + zombie + ")");
        }
        diedWithin(server, zombie, 500, "mid-plan");
        System.out.println("[defence] mid-plan: owner " + (int) start + " -> " + (int) ownerHealth(server)
                + " health, attacker taken while a walk was running and killed");
    }

    /**
     * The walk goes the other way: twenty blocks west while the owner is ten east and a zombie is on
     * them. On his own feet he is past the sixteen-block scan in a second and a half, so a radius that
     * ends before the attack verb's does not merely react late — it never reacts at all, and the walk
     * carries him further from the owner with every tick.
     */
    private static void defenceWhileWalkingAway(TestServerContext server) {
        Site site = place(server, 4, 10.0);
        BlockPos away = site.cobbie().offset(-20, 0, 0);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 96).orElseThrow()
                .offerPlan("walking away from the ridge", List.of(new ActionIntent(
                        ActionVocabulary.WALK_TO, "", away.getX(), away.getY(), away.getZ(), ""))));
        if (refusal != null) {
            throw new AssertionError("the walking-away plan was refused: " + refusal);
        }
        CobbieTestSupport.elapsed(server, 20);
        UUID zombie = zombieOnOwner(server, site, 2.0);
        double start = ownerHealth(server);
        UUID picked = tracedWait(server, zombie, 240, "walking away, a zombie on his owner 10 blocks behind");
        if (!zombie.equals(picked)) {
            throw new AssertionError("walking away: the defensive goal took " + picked + " instead of the"
                    + " zombie on his owner (" + zombie + ")");
        }
        diedWithin(server, zombie, 500, "walking away");
        System.out.println("[defence] walking away: owner " + (int) start + " -> " + (int) ownerHealth(server)
                + " health, attacker taken although the walk was carrying him off");
    }

    // ---- 3. beyond the old bubble ----

    /**
     * The owner is twenty blocks out and the zombie is at their back, twenty-two from him — and it walks
     * to them, so it never comes closer to Cobbie than twenty. That is outside the sixteen-block bubble
     * {@code findThreatToDefendAgainst} used to scan and inside the twenty-four the attack verb itself
     * scans, so this case isolates the disagreement between the offer and the first step: with the old
     * radius he never even acquires a target while his owner is being hit.
     */
    private static void defenceBeyondTheOldBubble(TestServerContext server) {
        Site site = place(server, 2, 20.0);
        // The wait is twelve seconds of a zombie hitting them, and a dead owner measures a respawn
        // instead of a defence. Regeneration keeps them standing; it does not stop the attack.
        CobbieTestSupport.command(server, "effect give @p minecraft:regeneration 300 2 true");
        UUID zombie = zombieOnOwner(server, site, 2.0);
        double gap = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            return Math.sqrt(cobbie.distanceToSqr(entity(s, zombie)));
        });
        double start = ownerHealth(server);
        UUID picked = tracedWait(server, zombie, 240, "a zombie on his owner " + (int) gap + " blocks away");
        double ownerNow = ownerHealth(server);
        if (!zombie.equals(picked)) {
            throw new AssertionError("beyond the old bubble: the defensive goal took " + picked
                    + " instead of the zombie on his owner at " + (int) gap + " blocks");
        }
        diedWithin(server, zombie, 600, "beyond the old bubble");
        System.out.println("[defence] beyond the old bubble: attacker at " + (int) gap + " blocks taken"
                + " after the owner was already being hit (" + (int) start + " -> " + (int) ownerNow
                + " health when he moved), owner " + (int) ownerHealth(server) + " at the end");
    }

    // ---- 4. after the model says WAIT ----

    /**
     * The whole autonomy loop with the model's answer scripted to WAIT. The point is not the script — it
     * is that the rejection is a decision about work, and the defence is not work he has to be told to do.
     */
    private static void defenceAfterTheModelWaits(TestServerContext server) {
        Site site = place(server, 3, 10.0);
        OpportunitySelector.setScript(cards -> "{\"choice\":\"WAIT\"}");
        try {
            // The order matters and is the point: the model is asked first and rejects, and only then
            // does the attacker arrive. The defence must not be something the rejection can switch off.
            CobbieTestSupport.command(server, "cobbie autonomy creative");
            String decision;
            try {
                server.waitFor(s -> OpportunityCycle.lastDecision().startsWith("offered")
                        && OpportunityCycle.lastDecision().contains("wait"), 500);
                decision = server.computeOnServer(s -> OpportunityCycle.lastDecision());
            } catch (Throwable none) {
                throw new AssertionError("autonomy never asked the model: "
                        + server.computeOnServer(s -> OpportunityCycle.lastDecision()), none);
            }
            UUID zombie = zombieOnOwner(server, site, 2.0);
            double start = ownerHealth(server);
            UUID picked = waitForTarget(server, 200, "the model said WAIT and then the owner was attacked");
            if (!zombie.equals(picked)) {
                throw new AssertionError("after a WAIT: the defensive goal took " + picked
                        + " instead of the zombie on his owner (" + zombie + "); decision was " + decision);
            }
            diedWithin(server, zombie, 500, "after a WAIT");
            System.out.println("[defence] after a WAIT (" + decision + "): owner " + (int) start + " -> "
                    + (int) ownerHealth(server) + " health, attacker killed anyway");
        } finally {
            OpportunitySelector.clearScript();
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
        }
    }

    // ==================================================================
    // The world
    // ==================================================================

    /**
     * A cleared patch with him at one end and his owner {@code gap} blocks east, both healed, every
     * zombie from the last case gone. A fixed layout per case so the only difference is the one named.
     */
    private static Site place(TestServerContext server, int slot, double gap) {
        Site site = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            cobbie.cancelTask("defence case reset");
            cobbie.setTarget(null);
            cobbie.getNavigation().stop();
            CobbieTestSupport.command(s, "effect clear @p");
            ServerLevel level = s.overworld();
            BlockPos home = cobbie.blockPosition().immutable();
            // Twenty-four blocks apart and never further: an arena past the loaded chunks is air, and
            // an owner falling into the void measures fall damage instead of a zombie.
            BlockPos at = new BlockPos(home.getX() + slot * 24, home.getY(), home.getZ());
            AABB box = new AABB(at).inflate(40, 24, 40);
            level.getEntitiesOfClass(Zombie.class, box).forEach(Entity::discard);
            // A stone floor, so "the square he was put on" is a square whatever the chunk streaming did.
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-10, -1, -10), at.offset(28, -1, 10))) {
                level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            }
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-10, 0, -10), at.offset(28, 5, 10))) {
                if (!level.getBlockState(pos).isAir()) level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            }
            cobbie.teleportTo(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, java.util.Set.of(),
                    0.0f, 0.0f, true);
            cobbie.setHealth(cobbie.getMaxHealth());
            if (cobbie.countItem(Items.IRON_SWORD.toString()) == 0) {
                cobbie.addItem(new ItemStack(Items.IRON_SWORD));
            }
            ServerPlayer owner = CobbieTestSupport.owner(s);
            owner.teleportTo(level, at.getX() + 0.5 + gap, at.getY(), at.getZ() + 0.5, java.util.Set.of(),
                    180.0f, 0.0f, true);
            owner.setHealth(owner.getMaxHealth());
            cobbie.getNavigation().stop();
            return new Site(at, owner.blockPosition().immutable());
        });
        // A body that was just moved is not standing on anything yet, and the pathfinder refuses to plan
        // from mid-air: without this every walk check in the next tick answers "no path".
        CobbieTestSupport.elapsed(server, 10);
        return site;
    }

    /** A zombie with its own AI, {@code beyond} blocks past the owner, told to take them. */
    private static UUID zombieOnOwner(TestServerContext server, Site site, double beyond) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            double x = site.owner().getX() + 0.5 + beyond;
            Zombie zombie = new Zombie(net.minecraft.world.entity.EntityTypes.ZOMBIE, level);
            zombie.setPos(x, site.owner().getY(), site.owner().getZ() + 0.5);
            zombie.setTarget(owner);
            if (!level.addFreshEntity(zombie)) {
                throw new AssertionError("the game refused to place the zombie " + beyond + " blocks from"
                        + " the owner, so this case has no attacker");
            }
            return zombie.getUUID();
        });
    }

    /**
     * The same wait with a trace: every twenty ticks it prints the two distances that decide the case and
     * what he is targeting, so a failure names the geometry instead of "it never happened".
     */
    private static UUID tracedWait(TestServerContext server, UUID zombie, int ticks, String what) {
        long deadline = ticks;
        for (long waited = 0; waited <= deadline; waited += 20) {
            String[] row = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElse(null);
                Entity mob = entity(s, zombie);
                ServerPlayer owner = CobbieTestSupport.owner(s);
                if (cobbie == null || mob == null) return new String[]{"he or it is gone", "", ""};
                return new String[]{
                        "zombie " + Math.round(Math.sqrt(mob.distanceToSqr(cobbie))) + " from him",
                        "zombie " + Math.round(Math.sqrt(mob.distanceToSqr(owner))) + " from the owner",
                        "owner " + (int) owner.getHealth() + " health, his target "
                                + (cobbie.getTarget() == null ? "none"
                                        : cobbie.getTarget().getName().getString())};
            });
            System.out.println("[defence] trace +" + waited + "t: " + String.join(", ", row));
            UUID taken = server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 96)
                    .filter(c -> c.getTarget() != null && c.getTarget().isAlive())
                    .map(c -> c.getTarget().getUUID()).orElse(null));
            if (taken != null) return taken;
            CobbieTestSupport.elapsed(server, 20);
        }
        throw new AssertionError("The defensive goal never took a target in " + ticks + " ticks with " + what);
    }

    private static UUID waitForTarget(TestServerContext server, int ticks, String what) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s, 96)
                    .map(c -> c.getTarget() != null && c.getTarget().isAlive())
                    .orElse(false), ticks);
        } catch (Throwable none) {
            throw new AssertionError("The defensive goal never took a target in " + ticks + " ticks with "
                    + what, none);
        }
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s, 96).orElseThrow().getTarget().getUUID());
    }

    private static void diedWithin(TestServerContext server, UUID zombie, int ticks, String what) {
        try {
            server.waitFor(s -> entity(s, zombie) == null || !entity(s, zombie).isAlive(), ticks);
        } catch (Throwable alive) {
            double health = server.computeOnServer(s -> {
                Entity e = entity(s, zombie);
                return e instanceof Zombie z ? (double) z.getHealth() : -1.0;
            });
            throw new AssertionError(what + ": the attacker was still alive after " + ticks + " ticks"
                    + " (health " + health + ")");
        }
    }

    private static double ownerHealth(TestServerContext server) {
        return server.computeOnServer(s -> (double) CobbieTestSupport.owner(s).getHealth());
    }

    private static Entity entity(net.minecraft.server.MinecraftServer server, UUID id) {
        return server.overworld().getEntity(id);
    }
}
