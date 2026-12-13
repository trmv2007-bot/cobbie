package com.rishi.cobbie.gametest;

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
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/**
 * The crossbow: charged by the game, fired by the game.
 *
 * <p>The charge is the item's own: {@code CrossbowItem.onUseTick} loads the arrows at
 * {@code getChargeDuration}, and the payload lives in the stack's {@code CHARGED_PROJECTILES}
 * component. That is what makes the claims testable — nothing leaves inside the charge, the shot
 * lands after it, and a crossbow handed to him already loaded fires at once because the charge is
 * in the stack rather than in his hands. Multishot is the game's own count, and the owner's
 * crossbow shot is the oracle for the damage.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=RangedCrossbow}.
 */
public final class CobbieRangedCrossbowTest implements FabricClientGameTest {

	private static final float CROSSBOW_BASE = 7.0f;   // ceil(3.15 blocks/tick × 2.0 base damage)
	private static final float CRIT_BONUS = 4.0f;      // nextInt(7 / 2 + 2) is 0–4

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
			theChargeIsTheGames(server, lane);
			aLoadedCrossbowFiresAtOnce(server, lane);
			multishotFiresWhatTheGameSays(server, lane);
			matchesTheOwnersShot(server, lane);
		}
	}

	/**
	 * The charge is the game's: nothing leaves before the game's 25 ticks, the shot appears after
	 * them, and it is paid for with the one arrow the game draws at load time.
	 */
	private static void theChargeIsTheGames(TestServerContext server, BlockPos lane) {
		prepare(server, lane, new ItemStack(Items.CROSSBOW), new ItemStack(Items.ARROW, 10), false);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(4), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		int started = server.computeOnServer(s -> CobbieRangedSupport.body(s).tickCount);
		CobbieRangedSupport.attack(server, top);

		// Five ticks in: the crossbow is the item he is using, and the game has not loaded it yet.
		CobbieTestSupport.elapsed(server, 5);
		boolean using = server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieRangedSupport.body(s);
			return cobbie.isUsingItem() && cobbie.getUseItem().is(Items.CROSSBOW);
		});
		boolean loadedEarly = server.computeOnServer(s ->
				CrossbowItem.isCharged(CobbieRangedSupport.body(s).getMainHandItem()));
		if (!using) {
			String why = server.computeOnServer(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				Entity z = s.overworld().getEntity(target);
				return (z instanceof LivingEntity living
						? com.rishi.cobbie.combat.RangedCombat.decide(cobbie, living).why() : "target gone")
						+ "; " + CobbieRangedSupport.bag(server) + "; plan=" + CobbieTestSupport.lastReport(server);
			});
			throw new AssertionError("the crossbow charge never started: " + why);
		}
		if (loadedEarly) throw new AssertionError("the crossbow was loaded five ticks into a 25-tick charge");
		if (CobbieRangedSupport.health(server, target) < before - 0.0001f) {
			throw new AssertionError("the crossbow fired during its charge");
		}

		int[] fired = {0};
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				boolean arrow = s.overworld().getEntitiesOfClass(AbstractArrow.class,
						new AABB(top).inflate(24), a -> a.getOwner() == cobbie).stream().findAny().isPresent();
				fired[0] = cobbie.tickCount - started;
				return arrow;
			}, 100);
		} catch (Throwable failure) {
			throw new AssertionError("the crossbow never fired after its charge; "
					+ CobbieTestSupport.lastReport(server), failure);
		}
		if (fired[0] < 20) {
			throw new AssertionError("the crossbow fired at tick " + fired[0] + ", inside the game's charge");
		}
		int arrows = CobbieRangedSupport.count(server, "minecraft:arrow");
		if (arrows != 9) throw new AssertionError("one crossbow shot should cost one arrow, not "
				+ (10 - arrows));
		CobbieRangedSupport.stopFighting(server);
		System.out.println("[ranged] crossbow: the game's charge fired at tick " + fired[0] + ", one arrow");
	}

	/**
	 * A crossbow the owner hands him already loaded is a shot he can take at once: the charge lives in
	 * the stack, so the game's own load path is the only thing that has to have happened.
	 */
	private static void aLoadedCrossbowFiresAtOnce(TestServerContext server, BlockPos lane) {
		prepare(server, lane, ItemStack.EMPTY, new ItemStack(Items.ARROW, 10), false);
		CobbieRangedSupport.hold(server, new ItemStack(Items.CROSSBOW));
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(4), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		boolean loaded = server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieRangedSupport.body(s);
			ItemStack crossbow = cobbie.getMainHandItem();
			if (!(crossbow.getItem() instanceof CrossbowItem item)) return false;
			item.onUseTick(s.overworld(), cobbie, crossbow,
					crossbow.getUseDuration(cobbie) - CrossbowItem.getChargeDuration(crossbow, cobbie));
			return CrossbowItem.isCharged(crossbow);
		});
		if (!loaded) throw new AssertionError("the game would not load the crossbow he was handed; "
				+ CobbieRangedSupport.bag(server));
		if (CobbieRangedSupport.count(server, "minecraft:arrow") != 9) {
			throw new AssertionError("loading the crossbow did not draw its one arrow");
		}
		int started = server.computeOnServer(s -> CobbieRangedSupport.body(s).tickCount);
		CobbieRangedSupport.attack(server, top);
		int[] fired = {0};
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				boolean arrow = s.overworld().getEntitiesOfClass(AbstractArrow.class,
						new AABB(top).inflate(24), a -> a.getOwner() == cobbie).stream().findAny().isPresent();
				fired[0] = cobbie.tickCount - started;
				return arrow;
			}, 20);
		} catch (Throwable failure) {
			throw new AssertionError("a loaded crossbow was not fired at once; "
					+ CobbieTestSupport.lastReport(server), failure);
		}
		if (fired[0] > 5) throw new AssertionError("the loaded crossbow took " + fired[0] + " ticks to fire");
		CobbieRangedSupport.stopFighting(server);
		System.out.println("[ranged] crossbow: a loaded crossbow fired at tick " + fired[0]);
	}

	/** Multishot is the game's own projectile count, and it is paid for with one arrow. */
	private static void multishotFiresWhatTheGameSays(TestServerContext server, BlockPos lane) {
		ItemStack bow = CobbieRangedSupport.enchanted(server, Items.CROSSBOW, 1, Enchantments.MULTISHOT, 1);
		prepare(server, lane, bow, new ItemStack(Items.ARROW, 10), false);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(4), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, top);
		int[] most = {0};
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				int count = s.overworld().getEntitiesOfClass(AbstractArrow.class,
						new AABB(top).inflate(24), a -> a.getOwner() == cobbie).size();
				most[0] = Math.max(most[0], count);
				return most[0] >= 3;
			}, 100);
		} catch (Throwable failure) {
			throw new AssertionError("Multishot I fired " + most[0] + " bolt(s), and the game says three",
					failure);
		}
		CobbieRangedSupport.stopFighting(server);
		CobbieRangedSupport.awaitDrop(server, target, before, 100);
		int arrows = CobbieRangedSupport.count(server, "minecraft:arrow");
		if (arrows != 9) throw new AssertionError("three bolts from Multishot should cost one arrow, not "
				+ (10 - arrows));
		System.out.println("[ranged] crossbow: Multishot I spawned " + most[0] + " bolts for one arrow");
	}

	/** The owner's crossbow, same target, same charge; the damage sits inside the game's crit roll. */
	private static void matchesTheOwnersShot(TestServerContext server, BlockPos lane) {
		prepare(server, lane, new ItemStack(Items.CROSSBOW), new ItemStack(Items.ARROW, 10), true);
		CobbieRangedSupport.standAt(server, lane.west(4));
		BlockPos top = CobbieRangedSupport.perch(lane.east(4), 6);
		UUID ownerTarget = CobbieRangedSupport.zombie(server, top);
		float ownerDrop = CobbieRangedSupport.ownerShot(server, lane, ownerTarget, new ItemStack(Items.CROSSBOW));
		CobbieRangedSupport.clearTargets(server, lane);

		prepare(server, lane, new ItemStack(Items.CROSSBOW), new ItemStack(Items.ARROW, 10), true);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		top = CobbieRangedSupport.perch(lane.east(4), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, top);
		float hisDrop = CobbieRangedSupport.awaitDrop(server, target, before, 200);
		CobbieRangedSupport.stopFighting(server);

		if (ownerDrop < CROSSBOW_BASE || ownerDrop > CROSSBOW_BASE + CRIT_BONUS) {
			throw new AssertionError("the owner's crossbow cost " + ownerDrop + ", outside the game's own "
					+ CROSSBOW_BASE + "–" + (CROSSBOW_BASE + CRIT_BONUS));
		}
		if (hisDrop < CROSSBOW_BASE || hisDrop > CROSSBOW_BASE + CRIT_BONUS) {
			throw new AssertionError("his crossbow cost " + hisDrop + ", outside the game's own "
					+ CROSSBOW_BASE + "–" + (CROSSBOW_BASE + CRIT_BONUS));
		}
		if (Math.abs(hisDrop - ownerDrop) > CRIT_BONUS) {
			throw new AssertionError("the owner's crossbow cost " + ownerDrop + " and his cost " + hisDrop
					+ ", further apart than the game's crit roll");
		}
		System.out.println("[ranged] crossbow: owner's shot cost " + ownerDrop + " health, his cost " + hisDrop);
	}

	private static void prepare(TestServerContext server, BlockPos lane, ItemStack weapon,
			ItemStack ammunition, boolean ownerFirst) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.give(server, weapon);
		if (!ammunition.isEmpty()) CobbieRangedSupport.give(server, ammunition);
		CobbieTestSupport.elapsed(server, 3);
	}
}
