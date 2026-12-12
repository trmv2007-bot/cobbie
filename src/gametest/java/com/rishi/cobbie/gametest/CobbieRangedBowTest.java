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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.UUID;

/**
 * The bow, measured against the owner's own shot.
 *
 * <p>The oracle is the owner: the same bow, the same full charge, the same zombie on the same air,
 * and the first health drop off the world. A full-charge bow shot is a crit, and the game's own crit
 * roll adds 0–3 damage, so the two numbers are compared inside that roll while the launch itself
 * (crit flag and speed) is compared exactly. The rest of the class pins the things the brief names:
 * an arrow is consumed by the game's own ammo search, a half-drawn shot fires nothing, the offhand is
 * searched like a quiver, and a tipped arrow carries its effect.
 *
 * <p>The target stands on a six blocks up, out of a path: visible over the top, out of the pathfinder's reach —
 * the skeleton-on-a-ledge case the ranged rule is for. Run with
 * {@code ./gradlew runClientGameTest -PcobbieTests=RangedBow}.
 */
public final class CobbieRangedBowTest implements FabricClientGameTest {

	/** What a full-charge bow shot costs before the game's crit roll: speed 3.0 × base damage 2.0. */
	private static final float BOW_BASE = 6.0f;
	/** The largest crit bonus the game can roll on that base: nextInt(6 / 2 + 2) is 0–4. */
	private static final float CRIT_BONUS = 4.0f;

	/** The arrow's launch, read before it lands. */
	private record Launch(boolean crit, double speed, boolean ownedByCobbie) {}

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

			matchesTheOwnersShot(server, lane);
			consumesOneArrow(server, lane);
			halfDrawnFiresNothing(server, lane);
			offhandIsTheGameSearch(server, lane);
			tippedArrowCarriesItsEffect(server, lane);
		}
	}

	/**
	 * The owner and the companion take the same shot at the same target, and the health deltas are
	 * compared inside the game's own crit roll.
	 */
	private static void matchesTheOwnersShot(TestServerContext server, BlockPos lane) {
		prepare(server, lane, Items.BOW, new ItemStack(Items.ARROW, 10));
		// The owner stands where the companion will stand; the companion is set back out of the lane.
		CobbieRangedSupport.standAt(server, lane.west(3));
		ItemStack bow = new ItemStack(Items.BOW);
		UUID ownerTarget = CobbieRangedSupport.zombie(server, CobbieRangedSupport.perch(lane.east(6), 6));
		float ownerDrop = CobbieRangedSupport.ownerShot(server, lane, ownerTarget, bow);
		CobbieRangedSupport.clearTargets(server, lane);

		prepare(server, lane, Items.BOW, new ItemStack(Items.ARROW, 10));
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, top);
		Launch[] launch = {null};
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				List<AbstractArrow> arrows = s.overworld().getEntitiesOfClass(AbstractArrow.class,
						new AABB(lane).inflate(48), a -> true);
				for (AbstractArrow arrow : arrows) {
					if (launch[0] == null && arrow.getOwner() == cobbie) {
						launch[0] = new Launch(arrow.isCritArrow(),
								arrow.getDeltaMovement().length(), true);
					}
				}
				Entity found = s.overworld().getEntity(target);
				return found instanceof LivingEntity living && living.getHealth() < before - 0.0001f;
			}, 200);
		} catch (Throwable failure) {
			throw new AssertionError("his arrow never hurt the zombie; "
					+ CobbieTestSupport.lastReport(server), failure);
		}
		float hisDrop = before - CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.stopFighting(server);

		if (launch[0] == null) {
			throw new AssertionError("the zombie was hurt but no arrow of his was ever in the world");
		}
		if (!launch[0].crit()) {
			throw new AssertionError("a full-charge bow shot is a crit, and his arrow was not");
		}
		// The game shoots a full-charge arrow at 3.0 blocks a tick and then adds its own inaccuracy
		// spread, so the magnitude is a band, not a number; the crit flag is the exact part.
		if (Math.abs(launch[0].speed() - 3.0) > 0.1) {
			throw new AssertionError("the game launches a full-charge arrow at 3.0 ± its inaccuracy; his left at "
					+ launch[0].speed());
		}
		if (!launch[0].ownedByCobbie()) {
			throw new AssertionError("the arrow was not his");
		}
		if (ownerDrop < BOW_BASE || ownerDrop > BOW_BASE + CRIT_BONUS) {
			throw new AssertionError("the owner's own shot cost " + ownerDrop
					+ " health, outside the game's own full-charge range " + BOW_BASE + "–"
					+ (BOW_BASE + CRIT_BONUS) + "; the oracle is broken");
		}
		if (hisDrop < BOW_BASE || hisDrop > BOW_BASE + CRIT_BONUS) {
			throw new AssertionError("his shot cost " + hisDrop + " health, outside the game's own range "
					+ BOW_BASE + "–" + (BOW_BASE + CRIT_BONUS));
		}
		if (Math.abs(hisDrop - ownerDrop) > CRIT_BONUS) {
			throw new AssertionError("the owner's shot cost " + ownerDrop + " and his cost " + hisDrop
					+ ", further apart than the game's own crit roll of 0–" + CRIT_BONUS);
		}
		System.out.println("[ranged] bow: owner's full-charge shot cost " + ownerDrop
				+ " health, his cost " + hisDrop + " (crit, speed " + launch[0].speed() + ")");
	}

	/** One shot costs exactly one arrow, and the count is the game's, not a number of ours. */
	private static void consumesOneArrow(TestServerContext server, BlockPos lane) {
		prepare(server, lane, Items.BOW, new ItemStack(Items.ARROW, 3));
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, top);
		CobbieRangedSupport.awaitDrop(server, target, before, 200);
		CobbieRangedSupport.stopFighting(server);
		int left = CobbieRangedSupport.count(server, "minecraft:arrow");
		if (left != 2) {
			throw new AssertionError("three arrows, one game-drawn shot, and he has " + left
					+ " left; the game's own ammo search was not what spent it");
		}
		System.out.println("[ranged] bow: 3 arrows before the shot, " + left + " after");
	}

	/** A half-drawn bow fires nothing and costs nothing: the release waits for the game's full charge. */
	private static void halfDrawnFiresNothing(TestServerContext server, BlockPos lane) {
		prepare(server, lane, Items.BOW, new ItemStack(Items.ARROW, 3));
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);

		ItemStack bow = new ItemStack(Items.BOW);
		if (RangedCombat.chargeIsFull(bow, 10)) {
			throw new AssertionError("ten ticks is not a full draw, and the gate says it is");
		}
		if (!RangedCombat.chargeIsFull(bow, 20)) {
			throw new AssertionError("twenty ticks is the game's full draw, and the gate says it is not");
		}

		CobbieRangedSupport.attack(server, top);
		try {
			server.waitFor(s -> CobbieRangedSupport.body(s).isUsingItem(), 60);
		} catch (Throwable failure) {
			throw new AssertionError("the bow draw never began", failure);
		}
		CobbieTestSupport.elapsed(server, 8);
		CobbieRangedSupport.stopFighting(server);
		CobbieTestSupport.elapsed(server, 20);

		if (CobbieRangedSupport.cobbieArrow(server, lane) != null) {
			throw new AssertionError("a bow released eight ticks into a twenty-tick draw fired an arrow");
		}
		if (CobbieRangedSupport.health(server, target) < before - 0.0001f) {
			throw new AssertionError("the target lost health without a shot");
		}
		int left = CobbieRangedSupport.count(server, "minecraft:arrow");
		if (left != 3) {
			throw new AssertionError("a cancelled draw spent an arrow: " + left + " of 3 left");
		}
		System.out.println("[ranged] bow: an eight-tick draw fired nothing and left all 3 arrows");
	}

	/** An arrow in the offhand is the game's first choice, exactly as it is for a player. */
	private static void offhandIsTheGameSearch(TestServerContext server, BlockPos lane) {
		prepare(server, lane, Items.BOW, ItemStack.EMPTY);
		server.computeOnServer(s -> {
			CobbieRangedSupport.body(s).setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,
					new ItemStack(Items.ARROW, 1));
			return null;
		});
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, top);
		CobbieRangedSupport.awaitDrop(server, target, before, 200);
		CobbieRangedSupport.stopFighting(server);
		int offhand = server.computeOnServer(s ->
				CobbieRangedSupport.body(s).getOffhandItem().getCount());
		int bag = CobbieRangedSupport.count(server, "minecraft:arrow");
		if (offhand != 0 || bag != 0) {
			throw new AssertionError("the offhand arrow was not the one the game used: offhand " + offhand
					+ ", bag " + bag);
		}
		System.out.println("[ranged] bow: the offhand arrow was drawn first, offhand now " + offhand);
	}

	/** A tipped arrow is an arrow: the game finds it and applies its own potion to what it hits. */
	private static void tippedArrowCarriesItsEffect(TestServerContext server, BlockPos lane) {
		ItemStack tipped = PotionContents.createItemStack(Items.TIPPED_ARROW, Potions.SLOWNESS);
		prepare(server, lane, Items.BOW, tipped);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, top);
		CobbieRangedSupport.awaitDrop(server, target, before, 200);
		try {
			server.waitFor(s -> {
				Entity found = s.overworld().getEntity(target);
				return found instanceof LivingEntity living && living.hasEffect(MobEffects.SLOWNESS);
			}, 60);
		} catch (Throwable failure) {
			throw new AssertionError("the tipped arrow hit but carried no slowness; the ammo search did not"
					+ " treat a tipped arrow as an arrow", failure);
		}
		CobbieRangedSupport.stopFighting(server);
		System.out.println("[ranged] bow: a tipped arrow of slowness was drawn and applied");
	}

	/** Clear the lane, put a bow and its ammunition on him, and stand him in the firing square. */
	private static void prepare(TestServerContext server, BlockPos lane, net.minecraft.world.item.Item bow,
			ItemStack ammunition) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.give(server, new ItemStack(bow));
		if (!ammunition.isEmpty()) CobbieRangedSupport.give(server, ammunition);
		CobbieTestSupport.elapsed(server, 3);
	}
}
