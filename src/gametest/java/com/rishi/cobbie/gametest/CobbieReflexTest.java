package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/**
 * The wolf half: an owner being bitten is answered by a swing, not by a question.
 *
 * <p>The night of 0.126.0 recorded the whole defect in one line: he had the zombie as his target
 * eighteen ticks before its first bite, and his first blow landed eighty-five ticks after that bite.
 * Five bites took the owner from 20.0 to 5.0 health. The interval is the thing this class measures,
 * in its own parts, and the parts are printed rather than assumed:
 *
 * <ul>
 *   <li><b>detection</b> — the bite to the tick he takes the attacker; the reflex answers a hostile
 *       that is already on the owner, so the target must exist on the same tick as the bite;</li>
 *   <li><b>the model</b> — the night spent 1,973 ms (about 39 ticks) on a {@code protect} choice.
 *       This class runs with autonomy assistive, so there is no model answer to spend it on: a pass
 *       here is a defence with the brain out of the loop;</li>
 *   <li><b>the approach</b> — the target to the first tick the game's own attack range reaches it,
 *       with line of sight;</li>
 *   <li><b>the cooldown</b> — the approach to the landed blow. A sword's own attack speed is the
 *       floor; the first blow from rest has nothing to fill, and no code can beat the figure.</li>
 * </ul>
 *
 * <p>Two bounds sit beside it, because a reflex that answers everything is worse than one that
 * answers the owner: a hostile twenty blocks from the owner is not his to attack without the model,
 * and a passive mob that wanders close is never a threat however close it stands.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Reflex}.
 */
public final class CobbieReflexTest implements FabricClientGameTest {

    /** The bound the reflex promises: one zombie bite's own cadence. */
    private static final int FIRST_BLOW_WITHIN = 20;

    private record Site(BlockPos cobbie, BlockPos owner) {}

    private record Snap(int tick, int cobbieTick, double ownerHealth, float zombieHealth, double toCobbie,
                        double toOwner, String target, boolean lineOfSight, boolean inReach,
                        double cobbieX, double cobbieZ) {
        boolean targets(UUID id) {
            return id.toString().equals(target);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
             TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                     Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            // The brain is out of this on purpose: assistive never starts a project of its own, so a
            // defence here cannot be a model answer that happened to be quick.
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "combat", true);
            CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
            CobbieTestSupport.command(server, "time set midnight");
            CobbieTestSupport.rule(server, GameRules.SPAWN_MONSTERS, false);
            CobbieTestSupport.rule(server, GameRules.NATURAL_HEALTH_REGENERATION, false);

            // The night's steady geometry: the owner stands still, the zombie is put on them, and the
            // companion is four blocks off with the owner between the two.
            zombieOnTheOwner(server, 0, 4.0, 2.5, false, "four blocks off");
            // The headline: far enough that the first bite cannot be prevented, so the interval from
            // the bite to the first blow is measured rather than described.
            zombieOnTheOwner(server, 1, 4.0, 1.0, true, "four blocks off, the zombie on them");
            // The floor: standing beside the owner, the first blow cannot wait on an approach.
            zombieOnTheOwner(server, 2, 1.0, 2.5, false, "at the owner's side");
            // The owner's scripted walk in the night outran him by twenty-five blocks; the reflex must
            // acquire the attacker from there even though the old scan (around his own body) could not.
            ownerPulledAway(server);
            // The bounds.
            hostileTwentyBlocksAway(server);
            passiveMobCloseBy(server);
        }
    }

    // ------------------------------------------------------------------
    // The cases
    // ------------------------------------------------------------------

    private static void zombieOnTheOwner(TestServerContext server, int slot, double gap, double beyond,
                                         boolean requireBite, String what) {
        Site site = place(server, slot, gap);
        UUID zombie = spawnZombie(server, site, beyond);
        double healthBefore = ownerHealth(server);
        float zombieBefore = 20.0f;
        int start = ticks(server);
        int bite = -1, acquired = -1, inRange = -1, blow = -1, dead = -1;
        int biteCobbieTick = -1, acquireMark = -1, reachMark = -1, blowMark = -1, secondBlow = -1;
        float lastZombieHealth = zombieBefore;
        Snap last = null;
        int samples = 0;
        for (int i = 0; i < 240; i++) {
            Snap s = sample(server, zombie);
            last = s;
            samples++;
            if (bite < 0 && s.ownerHealth < healthBefore - 0.01) {
                bite = s.tick;
                biteCobbieTick = s.cobbieTick;
            }
            if (acquired < 0 && s.targets(zombie)) acquired = s.tick;
            if (acquired >= 0 && inRange < 0 && s.lineOfSight && s.inReach) inRange = s.tick;
            if (blow < 0 && s.zombieHealth >= 0 && s.zombieHealth < zombieBefore - 0.01) {
                blow = s.tick;
                int[] marks = reflexMarks(server);
                acquireMark = marks[0];
                reachMark = marks[1];
                blowMark = marks[2];
            } else if (blow >= 0 && secondBlow < 0 && s.zombieHealth >= 0
                    && s.zombieHealth < lastZombieHealth - 0.01) {
                secondBlow = s.tick;
            }
            lastZombieHealth = s.zombieHealth;
            if (i % 5 == 0) {
                System.out.println("[reflex] " + what + " +" + (s.tick - start) + "t: cobbie "
                        + Math.round(s.cobbieX) + "," + Math.round(s.cobbieZ)
                        + " zombie " + Math.round(s.toCobbie) + " from him, "
                        + Math.round(s.toOwner) + " from the owner; owner "
                        + s.ownerHealth + " health; target "
                        + (s.target.isEmpty() ? "none" : "taken") + "; zombie " + s.zombieHealth
                        + " health, sight=" + s.lineOfSight);
            }
            if (s.zombieHealth < 0 || !alive(server, zombie)) {
                dead = s.tick;
                break;
            }
            CobbieTestSupport.elapsed(server, 1);
        }
        double healthAfter = ownerHealth(server);
        int biteToBlow = bite < 0 || blow < 0 ? -1 : blow - bite;
        int detection = bite < 0 || acquired < 0 ? -1 : acquired - bite;
        int approach = acquired < 0 || inRange < 0 ? -1 : inRange - acquired;
        int cooldown = inRange < 0 || blow < 0 ? -1 : blow - inRange;
        int markDetection = biteCobbieTick < 0 || acquireMark < 0 ? -1 : acquireMark - biteCobbieTick;
        int markApproach = acquireMark < 0 || reachMark < 0 ? -1 : reachMark - acquireMark;
        int markCooldown = reachMark < 0 || blowMark < 0 ? -1 : blowMark - reachMark;
        int markBiteToBlow = biteCobbieTick < 0 || blowMark < 0 ? -1 : blowMark - biteCobbieTick;
        System.out.println("[reflex] " + what + ": bite=" + at(bite) + " target=" + at(acquired)
                + " in-range=" + at(inRange) + " first-blow=" + at(blow) + " dead=" + at(dead)
                + " | bite->blow=" + biteToBlow + "t (sampled detection " + detection + ", approach "
                + approach + ", cooldown " + cooldown + ")"
                + " | own marks: acquired=" + acquireMark + " reach=" + reachMark + " blow=" + blowMark
                + " -> bite->blow " + markBiteToBlow + "t (detection " + markDetection + ", approach "
                + markApproach + ", cooldown " + markCooldown + ")"
                + " | second blow +" + (secondBlow < 0 || blow < 0 ? "none" : (secondBlow - blow) + "t")
                + " | owner " + healthBefore + " -> " + healthAfter + " (" + (healthBefore - healthAfter)
                + " lost) | zombie " + zombieBefore + " -> "
                + (last == null ? "?" : last.zombieHealth) + " | samples=" + samples);
        if (blow < 0) {
            throw new AssertionError(what + ": no blow landed on the zombie in 240 ticks (owner "
                    + healthBefore + " -> " + healthAfter + ")");
        }
        if (dead < 0) {
            throw new AssertionError(what + ": the zombie was still alive at the end of the window");
        }
        if (bite < 0 && requireBite) {
            throw new AssertionError(what + ": the zombie never bit the owner in 240 ticks, so the"
                    + " bite-to-blow interval this case exists for was not measured");
        }
        if (bite < 0) {
            // The strongest answer: the attacker never got a bite at all.
            if (healthBefore - healthAfter > 0.01) {
                throw new AssertionError(what + ": no bite was recorded but the owner lost "
                        + (healthBefore - healthAfter) + " health");
            }
            System.out.println("[reflex] " + what + ": PASS (no bite landed)");
            return;
        }
        // The gate is the observed interval, not the entity mark alone: the melee goal can land the
        // first swing before the reflex's own engage() does, and a mark left at -1 must not turn a
        // late blow into a pass.
        if (biteToBlow < 0 || biteToBlow > FIRST_BLOW_WITHIN) {
            throw new AssertionError(what + ": the first blow was " + biteToBlow + " ticks after the"
                    + " bite by the per-tick sample, and the reflex promises " + FIRST_BLOW_WITHIN
                    + " (own marks " + markBiteToBlow + ": detection " + markDetection + ", approach "
                    + markApproach + ", cooldown " + markCooldown + ")");
        }
        if (healthBefore - healthAfter > 6.0) {
            throw new AssertionError(what + ": the owner lost " + (healthBefore - healthAfter)
                    + " health before the first blow; the bound is two bites");
        }
        System.out.println("[reflex] " + what + ": PASS");
    }

    /**
     * The owner's scripted walk in the night was five blocks every five ticks — faster than any mob —
     * and it left him twenty-five blocks behind with a zombie already on them. The old defensive scan
     * looked around his own body, so it could not acquire the attacker until it had run most of that
     * gap. The reflex looks around the owner, so detection is the same tick wherever he stands; the
     * approach is the physics he cannot beat, and this case quotes it rather than pretending otherwise.
     */
    private static void ownerPulledAway(TestServerContext server) {
        Site site = place(server, 3, 30.0);
        // The owner stands thirty blocks off with a zombie biting; without resistance this case would
        // measure a death, not a response. Amplifier 2 is Resistance III (60%), not 4 — 4 is Resistance V,
        // which is full immunity in this version and would have measured nothing.
        CobbieTestSupport.command(server, "effect give @p minecraft:resistance 400 2 true");
        double gapAtSpawn = server.computeOnServer(s -> {
            ServerPlayer owner = CobbieTestSupport.owner(s);
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 128).orElseThrow();
            return Math.sqrt(cobbie.distanceToSqr(owner));
        });
        UUID zombie = spawnZombie(server, site, 1.0);
        int spawn = ticks(server);
        double healthBefore = ownerHealth(server);
        int bite = -1, biteCobbieTick = -1, blowMark = -1;
        int acquired = -1, firstBlow = -1, dead = -1;
        float zombieBefore = 20.0f;
        Snap last = null;
        for (int i = 0; i < 400; i++) {
            Snap s = sample(server, zombie);
            last = s;
            if (bite < 0 && s.ownerHealth < healthBefore - 0.01) {
                bite = s.tick;
                biteCobbieTick = s.cobbieTick;
            }
            if (acquired < 0 && s.targets(zombie)) acquired = s.tick;
            if (firstBlow < 0 && s.zombieHealth >= 0 && s.zombieHealth < zombieBefore - 0.01) {
                firstBlow = s.tick;
                blowMark = reflexMarks(server)[2];
            }
            if (i % 20 == 0) {
                System.out.println("[reflex] pulled away +" + (s.tick - spawn) + "t: owner "
                        + Math.round(s.toOwner) + " from the zombie, cobbie " + Math.round(s.toCobbie)
                        + " from it, target " + (s.target.isBlank() ? "none" : "taken")
                        + ", zombie " + s.zombieHealth + " health");
            }
            if (s.zombieHealth < 0 || !alive(server, zombie)) {
                dead = s.tick;
                break;
            }
            CobbieTestSupport.elapsed(server, 1);
        }
        int detection = acquired < 0 ? -1 : acquired - spawn;
        int approach = acquired < 0 || firstBlow < 0 ? -1 : firstBlow - acquired;
        System.out.println("[reflex] pulled away: gap=" + round(gapAtSpawn) + " blocks, target=" + at(acquired)
                + " (" + detection + "t after the zombie appeared), first-blow=" + at(firstBlow)
                + " (" + approach + "t of approach), bite=" + at(bite) + ", bite->blow="
                + (bite < 0 || firstBlow < 0 ? "none" : (firstBlow - bite) + "t sampled")
                + (biteCobbieTick < 0 || blowMark < 0 ? "" : " / " + (blowMark - biteCobbieTick) + "t by his marks")
                + ", dead=" + at(dead) + ", owner health "
                + (last == null ? "?" : last.ownerHealth));
        if (gapAtSpawn < 24.0) {
            throw new AssertionError("the fixture gap is " + round(gapAtSpawn) + " blocks; the old scan"
                    + " would have seen the zombie, so this case cannot isolate detection");
        }
        if (acquired < 0) {
            throw new AssertionError("a zombie on the owner " + round(gapAtSpawn) + " blocks away was"
                    + " never taken; the reflex scans the wrong body");
        }
        if (detection > 10) {
            throw new AssertionError("detection took " + detection + " ticks with the owner "
                    + round(gapAtSpawn) + " blocks away; the reflex reads the owner's own position");
        }
        if (dead < 0) {
            throw new AssertionError("the zombie survived the whole window after the owner was pulled away");
        }
        System.out.println("[reflex] pulled away: PASS");
    }

    /**
     * A hostile twenty blocks from the owner, told to take them. It is a threat the model may choose
     * to go looking for; it is not an attacker in the reflex's reach, and the companion must not
     * leave the owner to meet it.
     */
    private static void hostileTwentyBlocksAway(TestServerContext server) {
        Site site = place(server, 4, 2.0);
        UUID zombie = spawnZombie(server, site, 20.0);
        // Its own AI is switched off so it stays twenty blocks out for the whole window. With a real
        // walk it would be in the owner's reach after four seconds and the reflex would be *right* to
        // answer it; the case is about the distance, not about a mob that closed it.
        server.computeOnServer(s -> {
            Entity e = s.overworld().getEntity(zombie);
            if (e instanceof Mob mob) mob.setNoAi(true);
            return null;
        });
        Snap start = sample(server, zombie);
        CobbieTestSupport.elapsed(server, 120);
        Snap end = sample(server, zombie);
        double moved = Math.hypot(end.cobbieX - start.cobbieX, end.cobbieZ - start.cobbieZ);
        boolean took = end.targets(zombie);
        boolean hurt = start.zombieHealth >= 0 && end.zombieHealth >= 0
                && end.zombieHealth < start.zombieHealth - 0.01;
        System.out.println("[reflex] twenty blocks away: target=" + took + ", zombie "
                + start.zombieHealth + " -> " + end.zombieHealth + " health, he moved " + round(moved)
                + " blocks in 120t");
        if (took) {
            throw new AssertionError("a hostile twenty blocks from the owner was taken as a reflex target");
        }
        if (hurt) {
            throw new AssertionError("he attacked a hostile twenty blocks from the owner");
        }
        if (moved > 2.0) {
            throw new AssertionError("he walked " + round(moved) + " blocks toward a hostile twenty blocks"
                    + " from the owner; the reflex is not a hunt");
        }
        System.out.println("[reflex] twenty blocks away: PASS");
    }

    /** A cow two blocks from the owner, in reach of a reflex that looked at every body. */
    private static void passiveMobCloseBy(TestServerContext server) {
        Site site = place(server, 5, 2.0);
        UUID cow = server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            Cow animal = new Cow(net.minecraft.world.entity.EntityTypes.COW, level);
            animal.setPos(owner.getX(), owner.getY(), owner.getZ() + 2.0);
            level.addFreshEntity(animal);
            return animal.getUUID();
        });
        CobbieTestSupport.elapsed(server, 100);
        String[] end = server.computeOnServer(s -> {
            Entity e = s.overworld().getEntity(cow);
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            return new String[]{
                    e instanceof LivingEntity animal ? String.valueOf(animal.getHealth()) : "gone",
                    cobbie.getTarget() == null ? "none" : cobbie.getTarget().getName().getString()};
        });
        System.out.println("[reflex] a cow at two blocks: cow health " + end[0] + ", his target " + end[1]);
        if (!"10.0".equals(end[0])) {
            throw new AssertionError("a passive mob at two blocks was attacked: its health reads " + end[0]);
        }
        if (!"none".equals(end[1])) {
            throw new AssertionError("a passive mob at two blocks became his target: " + end[1]);
        }
        System.out.println("[reflex] a cow at two blocks: PASS");
    }

    // ------------------------------------------------------------------
    // The world
    // ------------------------------------------------------------------

    private static Site place(TestServerContext server, int slot, double gap) {
        Site site = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            cobbie.cancelTask("reflex case reset");
            cobbie.setTarget(null);
            cobbie.getNavigation().stop();
            CobbieTestSupport.command(s, "effect clear @p");
            ServerLevel level = s.overworld();
            BlockPos home = cobbie.blockPosition().immutable();
            BlockPos at = new BlockPos(home.getX() + slot * 24, home.getY(), home.getZ());
            AABB box = new AABB(at).inflate(48, 32, 48);
            level.getEntitiesOfClass(Zombie.class, box).forEach(Entity::discard);
            level.getEntitiesOfClass(Cow.class, box).forEach(Entity::discard);
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-12, -1, -12), at.offset(45, -1, 12))) {
                level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            }
            for (BlockPos pos : BlockPos.betweenClosed(at.offset(-12, 0, -12), at.offset(45, 5, 12))) {
                if (!level.getBlockState(pos).isAir()) {
                    level.setBlockAndUpdate(pos,
                            net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                }
            }
            cobbie.teleportTo(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, java.util.Set.of(),
                    0.0f, 0.0f, true);
            cobbie.setHealth(cobbie.getMaxHealth());
            if (cobbie.countItem(Items.IRON_SWORD.toString()) == 0) {
                cobbie.addItem(new ItemStack(Items.IRON_SWORD));
            }
            ServerPlayer owner = CobbieTestSupport.owner(s);
            owner.teleportTo(level, at.getX() + 0.5 + gap, at.getY(), at.getZ() + 0.5, java.util.Set.of(),
                    90.0f, 0.0f, true);
            owner.setHealth(owner.getMaxHealth());
            owner.getFoodData().setFoodLevel(20);
            cobbie.getNavigation().stop();
            return new Site(at, owner.blockPosition().immutable());
        });
        CobbieTestSupport.elapsed(server, 10);
        return site;
    }

    private static UUID spawnZombie(TestServerContext server, Site site, double beyond) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            Zombie zombie = new Zombie(net.minecraft.world.entity.EntityTypes.ZOMBIE, level);
            zombie.setPos(owner.getX(), owner.getY(), owner.getZ() + beyond);
            zombie.setTarget(owner);
            zombie.addTag("reflexFixture");
            if (!level.addFreshEntity(zombie)) {
                throw new AssertionError("the game refused to place the reflex zombie " + beyond
                        + " blocks from the owner, so this case has no attacker");
            }
            return zombie.getUUID();
        });
    }

    private static Snap sample(TestServerContext server, UUID zombie) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 96).orElseThrow();
            Entity mob = s.overworld().getEntity(zombie);
            ServerPlayer owner = CobbieTestSupport.owner(s);
            LivingEntity target = cobbie.getTarget();
            double toCobbie = mob == null ? -1 : Math.sqrt(mob.distanceToSqr(cobbie));
            double toOwner = mob == null ? -1 : Math.sqrt(mob.distanceToSqr(owner));
            float health = mob instanceof LivingEntity living ? living.getHealth() : -1.0f;
            boolean sight = mob != null && cobbie.hasLineOfSight(mob);
            boolean inReach = mob instanceof LivingEntity living && cobbie
                    .getAttackRangeWith(cobbie.getMainHandItem())
                    .isInRange(cobbie, living.getBoundingBox(), 0.0);
            return new Snap(s.getTickCount(), cobbie.tickCount, owner.getHealth(), health, toCobbie,
                    toOwner, target == null ? "" : target.getUUID().toString(), sight, inReach,
                    cobbie.getX(), cobbie.getZ());
        });
    }

    private static boolean alive(TestServerContext server, UUID id) {
        return server.computeOnServer(s -> {
            Entity e = s.overworld().getEntity(id);
            return e != null && e.isAlive();
        });
    }

    /** The reflex's own marks, on the entity's tick clock, read in one server call. */
    private static int[] reflexMarks(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s, 128).orElseThrow();
            return new int[]{cobbie.reflexAcquiredTick(), cobbie.reflexReachTick(), cobbie.reflexBlowTick()};
        });
    }

    private static int ticks(TestServerContext server) {
        return server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
    }

    private static double ownerHealth(TestServerContext server) {
        return server.computeOnServer(s -> (double) CobbieTestSupport.owner(s).getHealth());
    }

    private static String at(int tick) {
        return tick < 0 ? "none" : "t=" + tick;
    }

    private static String round(double value) {
        return String.valueOf(Math.round(value * 10.0) / 10.0);
    }
}
