package com.rishi.cobbie.gametest;

import com.rishi.cobbie.combat.RangedCombat;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/**
 * The one rule that decides ranged against melee, asked directly and then watched in the world.
 *
 * <p>Four cases, one per clause of the rule: three blocks on flat ground is a swing; twelve blocks on
 * the air — visible, no path — is a shot; the same air behind a wall is nothing, because a shot
 * through a wall is the flailing the line-of-fire test exists to stop; and no ammunition is no shot,
 * however good the angle. The thresholds are the game's own weapon ranges (bow 15, crossbow 8), and
 * melee is the game's own attack range or a path the level's own pathfinder returns.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=RangedRule}.
 */
public final class CobbieRangedRuleTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);
			CobbieTestSupport.command(server, "cobbie stay");
			CobbieTestSupport.permit(server, "combat", true);
			CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
			CobbieTestSupport.command(server, "time set midnight");
			CobbieTestSupport.command(server, "effect give @p minecraft:resistance 1200 4 true");
			CobbieTestSupport.command(server, "effect give @p minecraft:regeneration 1200 2 true");

			BlockPos lane = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
			meleeAtThreeBlocks(server, lane);
			rangedAtTwelveWithNoPath(server, lane);
			noShotThroughAWall(server, lane);
			noShotWithoutAmmo(server, lane);
		}
	}

	/** Three blocks on the flat: the game's own reach says swing, and no arrow is ever drawn. */
	private static void meleeAtThreeBlocks(TestServerContext server, BlockPos lane) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.BOW));
		CobbieRangedSupport.give(server, new ItemStack(Items.ARROW, 10));
		CobbieRangedSupport.give(server, new ItemStack(Items.IRON_SWORD));
		BlockPos targetAt = lane.east(3);
		UUID target = CobbieRangedSupport.zombie(server, targetAt);
		float before = CobbieRangedSupport.health(server, target);

		RangedCombat.Decision decision = server.computeOnServer(s -> RangedCombat.decide(
				CobbieRangedSupport.body(s), living(s, target)));
		if (decision.ranged()) {
			throw new AssertionError("three blocks on flat ground was called a shot ("
					+ decision.weapon() + "), and he could simply hit it");
		}
		CobbieRangedSupport.attack(server, targetAt);
		CobbieRangedSupport.awaitDrop(server, target, before, 100);
		CobbieRangedSupport.stopFighting(server);
		if (CobbieRangedSupport.cobbieArrow(server, lane) != null) {
			throw new AssertionError("he shot at a zombie three blocks away instead of hitting it");
		}
		System.out.println("[ranged] rule: 3 blocks flat -> melee (" + decision.why() + ")");
	}

	/** Twelve blocks, visible, no path: the shot is the only way to reach it, and it lands. */
	private static void rangedAtTwelveWithNoPath(TestServerContext server, BlockPos lane) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.BOW));
		CobbieRangedSupport.give(server, new ItemStack(Items.ARROW, 20));
		BlockPos top = CobbieRangedSupport.perch(lane.east(12), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);

		RangedCombat.Decision decision = server.computeOnServer(s -> RangedCombat.decide(
				CobbieRangedSupport.body(s), living(s, target)));
		if (!decision.ranged() || decision.weapon() != RangedCombat.Weapon.BOW) {
			throw new AssertionError("twelve blocks with no path was not a bow shot: " + decision.why());
		}
		CobbieRangedSupport.attack(server, top);
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				return s.overworld().getEntitiesOfClass(AbstractArrow.class, new AABB(top).inflate(32),
						a -> a.getOwner() == cobbie).stream().findAny().isPresent();
			}, 120);
		} catch (Throwable failure) {
			throw new AssertionError("the rule chose the bow and no arrow followed; "
					+ CobbieTestSupport.lastReport(server), failure);
		}
		CobbieRangedSupport.awaitDrop(server, target, before, 400);
		CobbieRangedSupport.stopFighting(server);
		System.out.println("[ranged] rule: 12 blocks, no path -> bow (" + decision.why() + ")");
	}

	/** The same target behind a wall: no line of fire, so no shot — and no walking into the wall either. */
	private static void noShotThroughAWall(TestServerContext server, BlockPos lane) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.BOW));
		CobbieRangedSupport.give(server, new ItemStack(Items.ARROW, 10));
		BlockPos top = CobbieRangedSupport.perch(lane.east(12), 6);
		CobbieRangedSupport.wall(server, lane.east(6), 5, 3);
		UUID target = CobbieRangedSupport.zombie(server, top);

		RangedCombat.Decision decision = server.computeOnServer(s -> RangedCombat.decide(
				CobbieRangedSupport.body(s), living(s, target)));
		if (decision.ranged()) {
			throw new AssertionError("he had a shot through a wall: " + decision.why());
		}
		CobbieRangedSupport.attack(server, top);
		CobbieTestSupport.elapsed(server, 40);
		CobbieRangedSupport.stopFighting(server);
		if (CobbieRangedSupport.cobbieArrow(server, lane) != null) {
			throw new AssertionError("an arrow was fired at a target with no line of fire");
		}
		System.out.println("[ranged] rule: 12 blocks behind a wall -> no shot (" + decision.why() + ")");
		CobbieRangedSupport.clearWall(server, lane.east(6), 5, 3);
	}

	/** A good angle with an empty bag is not a shot. */
	private static void noShotWithoutAmmo(TestServerContext server, BlockPos lane) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.BOW));
		BlockPos top = CobbieRangedSupport.perch(lane.east(12), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);

		RangedCombat.Decision decision = server.computeOnServer(s -> RangedCombat.decide(
				CobbieRangedSupport.body(s), living(s, target)));
		if (decision.ranged()) {
			throw new AssertionError("he chose a shot with no arrows: " + decision.why()
					+ "; " + CobbieRangedSupport.bag(server));
		}
		if (!decision.why().toLowerCase(java.util.Locale.ROOT).contains("ammunition")) {
			throw new AssertionError("the no-ammo case was refused for the wrong reason: " + decision.why());
		}
		CobbieRangedSupport.attack(server, top);
		CobbieTestSupport.elapsed(server, 40);
		CobbieRangedSupport.stopFighting(server);
		if (CobbieRangedSupport.cobbieArrow(server, lane) != null) {
			throw new AssertionError("an arrow appeared from an empty bag");
		}
		System.out.println("[ranged] rule: 12 blocks, no arrows -> no shot (" + decision.why() + ")");
	}

	/** A live target from an id, on the server thread. */
	private static LivingEntity living(net.minecraft.server.MinecraftServer server, UUID id) {
		Entity found = server.overworld().getEntity(id);
		if (!(found instanceof LivingEntity living) || !living.isAlive()) {
			throw new AssertionError("the target is gone");
		}
		return living;
	}
}
