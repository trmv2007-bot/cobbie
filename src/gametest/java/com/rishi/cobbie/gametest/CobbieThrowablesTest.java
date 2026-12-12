package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.combat.RangedCombat;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEgg;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * The throwables, each driven through the one ranged rule and read back from the game.
 *
 * <p>One case per item, because "it was thrown" is not evidence of anything. A snowball must move the
 * body it hits; an egg must spawn the game's own baby chicken on a seeded roll; a pearl must land him
 * where the game's teleport puts him; a splash potion must apply its instant effect to the body inside
 * its radius; a lingering one must leave the game's {@code AreaEffectCloud}; an experience bottle must
 * drop the orbs that mend the owner's gear. The last case is the preference rule: a bow outranks a
 * snowball while it has arrows, the snowball is only the throw once it does not, and a hurt owner
 * outranks both.
 *
 * <p>The geometry is deliberate. A hostile held six blocks up is visible, outside the game's melee
 * reach from any stance he can stand on, and has no path to it — the exact case the ranged rule
 * exists for. A four-block cliff with the target at its foot is the same case with a drop, which is
 * what a splash potion can fall into. A two-block trench across a walled corridor is a way that no
 * path exists for, which is the one case a pearl is for.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Throwables}.
 */
public final class CobbieThrowablesTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);
			CobbieTestSupport.permit(server, "combat", true);
			CobbieTestSupport.rule(server, GameRules.ADVANCE_TIME, false);
			CobbieTestSupport.command(server, "time set midnight");
			CobbieTestSupport.command(server, "effect give @p minecraft:resistance 2400 4 true");

			BlockPos lane = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());

			preferenceIsBowThenSnowball(server, lane);
			snowballKnocksBack(server, lane);
			secondThrowAtTheSameTarget(server, lane);
			eggSpawnsTheGamesChicken(server, lane);
			splashReachesBodiesThatWereNotTheTarget(server, lane);
			splashHealingGoesToTheHurtOwnerFirst(server, lane);
			harmingPotionIsRefusedByItsOwnSplashThenHits(server, lane);
			lingeringPotionLeavesTheGamesCloud(server, lane);
			pearlCarriesHimBackAcrossAGap(server, lane);
			experienceBottleMendsTheOwnersGear(server, lane);
		}
	}

	// ------------------------------------------------------------------
	// The preference rule: a bow first, a snowball only when the arrows are gone
	// ------------------------------------------------------------------

	private static void preferenceIsBowThenSnowball(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.BOW));
		CobbieRangedSupport.give(server, new ItemStack(Items.ARROW, 10));
		CobbieRangedSupport.give(server, new ItemStack(Items.SNOWBALL, 3));
		BlockPos top = CobbieRangedSupport.perch(lane.east(8), 6);
		UUID zombie = CobbieRangedSupport.zombie(server, top);

		RangedCombat.Decision withArrows = decideOn(server, zombie);
		require(withArrows.ranged() && withArrows.weapon() == RangedCombat.Weapon.BOW,
				"a bow with arrows at nine blocks should be the shot: " + withArrows.why());

		server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieRangedSupport.body(s);
			clearFrom(cobbie, Items.ARROW);
			return null;
		});
		RangedCombat.Decision noArrows = decideOn(server, zombie);
		require(noArrows.ranged() && noArrows.throwable() == RangedCombat.Throwable.SNOWBALL,
				"out of arrows, the snowball is the throw: " + noArrows.why());

		CobbieRangedSupport.stopFighting(server);
		System.out.println("[throwables] preference: bow with arrows = " + withArrows.why()
				+ "; without = " + noArrows.why());
	}

	// ------------------------------------------------------------------
	// A snowball is a knockback, and the game owns it
	// ------------------------------------------------------------------

	private static void snowballKnocksBack(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.SNOWBALL, 3));
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		Vec3 before = position(server, target);
		float healthBefore = CobbieRangedSupport.health(server, target);

		CobbieRangedSupport.attack(server, top);
		Snowball ball = await(server, Snowball.class, top, 80,
				"the snowball never left his hand; " + CobbieRangedSupport.bag(server));
		require(ball.getOwner() == server.computeOnServer(CobbieRangedSupport::body),
				"the snowball is owned by " + ball.getOwner() + ", not Cobbie");
		require(CobbieRangedSupport.count(server, "minecraft:snowball") == 2,
				"one throw must cost exactly one snowball, he holds "
						+ CobbieRangedSupport.count(server, "minecraft:snowball"));

		// The fixture is a NoAI body, and a NoAI mob does not call travel: the knockback is the
		// game's own velocity on it, not a position change. That is the effect a snowball has.
		try {
			server.waitFor(s -> {
				Entity found = s.overworld().getEntity(target);
				return found != null && found.getDeltaMovement().horizontalDistance() > 0.1;
			}, 40);
		} catch (Throwable failure) {
			throw new AssertionError("the snowball applied no knockback to the body it hit (it is at "
					+ position(server, target) + ", was " + before + ", snowball removed "
					+ ball.isRemoved() + ")", failure);
		}
		Vec3 knockback = server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(target);
			return found == null ? Vec3.ZERO : found.getDeltaMovement();
		});
		require(knockback.x > 0.1, "the knockback did not push it away from him: " + knockback);
		float healthAfter = CobbieRangedSupport.health(server, target);
		require(healthAfter == healthBefore,
				"a snowball did damage to a zombie (" + healthBefore + " -> " + healthAfter + ")");
		CobbieRangedSupport.stopFighting(server);
		System.out.println(String.format(java.util.Locale.ROOT,
				"[throwables] snowball: knockback %.2f blocks/tick away, spent one, health %.1f -> %.1f",
				knockback.horizontalDistance(), healthBefore, healthAfter));
	}

	// ------------------------------------------------------------------
	// A second throw at the same body: the cadence, not a per-target budget
	// ------------------------------------------------------------------

	/**
	 * Two snowballs at one zombie, because the first build's cadence was a bug in both directions.
	 *
	 * <p>The 0.112 follow-up note worried that a throw budget might refuse the second item at the same
	 * target. This case answers it with the game: three snowballs in the bag, one hostile on a perch,
	 * and two distinct projectiles must leave his hand — at least the ten-tick cadence apart, and
	 * costing exactly two items. A refusal here would have shown one ball and two left in the bag.
	 */
	private static void secondThrowAtTheSameTarget(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.SNOWBALL, 3));
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		CobbieRangedSupport.zombie(server, top);

		java.util.Set<UUID> seen = new java.util.HashSet<>();
		int[] firstTick = {-1};
		int[] secondTick = {-1};
		CobbieRangedSupport.attack(server, top);
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				for (Snowball ball : s.overworld().getEntitiesOfClass(Snowball.class,
						cobbie.getBoundingBox().inflate(48), p -> p.getOwner() == cobbie)) {
					if (!seen.add(ball.getUUID())) continue;
					if (firstTick[0] < 0) firstTick[0] = s.getTickCount();
					else if (secondTick[0] < 0) secondTick[0] = s.getTickCount();
				}
				return secondTick[0] >= 0;
			}, 100);
		} catch (Throwable failure) {
			throw new AssertionError("a second snowball at the same zombie never left his hand: "
					+ seen.size() + " thrown in 100 ticks, he holds "
					+ CobbieRangedSupport.count(server, "minecraft:snowball") + "; "
					+ CobbieRangedSupport.bag(server) + "; " + CobbieTestSupport.lastReport(server), failure);
		}
		int gap = secondTick[0] - firstTick[0];
		require(gap >= 10, "the two throws were " + gap + " ticks apart; the stated cadence is 10");
		require(CobbieRangedSupport.count(server, "minecraft:snowball") == 1,
				"two throws must cost two snowballs, he holds "
						+ CobbieRangedSupport.count(server, "minecraft:snowball"));
		CobbieRangedSupport.stopFighting(server);
		System.out.println("[throwables] second throw: two distinct snowballs at one zombie, "
				+ gap + " ticks apart, three in the bag became one");
	}

	// ------------------------------------------------------------------
	// An egg is the game's own egg: seeded chicken and all
	// ------------------------------------------------------------------

	private static void eggSpawnsTheGamesChicken(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, new ItemStack(Items.EGG, 3));
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);

		CobbieRangedSupport.attack(server, top);
		ThrownEgg egg = await(server, ThrownEgg.class, top, 80,
				"the egg never left his hand; " + CobbieRangedSupport.bag(server));
		// Force the game's own 1-in-8 roll rather than hoping for it: the seed is set on the egg the
		// item spawned, before its first tick, so the first number it draws is the one that decides.
		long seed = firstSeedThatSpawnsAChicken();
		server.computeOnServer(s -> {
			egg.getRandom().setSeed(seed);
			return null;
		});
		try {
			server.waitFor(s -> !s.overworld().getEntitiesOfClass(Chicken.class,
					new net.minecraft.world.phys.AABB(top).inflate(6)).isEmpty(), 80);
		} catch (Throwable failure) {
			throw new AssertionError("the egg hit nothing and hatched nothing (seed " + seed
					+ ", egg removed " + egg.isRemoved() + ")", failure);
		}
		Chicken chicken = server.computeOnServer(s -> s.overworld()
				.getEntitiesOfClass(Chicken.class, new net.minecraft.world.phys.AABB(top).inflate(6))
				.get(0));
		require(chicken.isBaby(), "the egg's chicken is an adult; the game spawns it at age -24000");
		require(CobbieRangedSupport.count(server, "minecraft:egg") == 2,
				"one throw must cost exactly one egg, he holds "
						+ CobbieRangedSupport.count(server, "minecraft:egg"));
		CobbieRangedSupport.stopFighting(server);
		System.out.println("[throwables] egg: one spent, the game's own baby chicken spawned (seed " + seed + ")");
	}

	/** A seed whose first draw is the egg's 1-in-8 chicken roll. */
	private static long firstSeedThatSpawnsAChicken() {
		for (long seed = 1; seed < 10_000; seed++) {
			if (RandomSource.create(seed).nextInt(8) == 0) return seed;
		}
		throw new AssertionError("no seed in range spawns a chicken");
	}

	// ------------------------------------------------------------------
	// A splash potion is an area: the body that was not the target is hit too
	// ------------------------------------------------------------------

	/**
	 * One splash, two spiders, and the second was never the target of the throw.
	 *
	 * <p>The brief's row is "the splash reaches entities that were not the target, through the game's
	 * own splash behaviour". The healing case proves a potion landing on the owner; this one proves
	 * the area half directly: a spider two blocks beside the aimed spider loses the same instant
	 * damage from the same break, and {@link AbstractThrownPotion} is the only thing that applied it.
	 * The bystander is asserted to be a different UUID from the body the plan targeted.
	 */
	private static void splashReachesBodiesThatWereNotTheTarget(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, splashOf(Potions.HARMING));
		BlockPos bottom = cliff(server, lane, 4);
		ownerAt(server, lane.west(10));
		UUID target = spiderOnGround(server, bottom);
		UUID bystander = spiderOnGround(server, bottom.east(2));
		require(!target.equals(bystander), "the two spiders are the same entity");
		float targetBefore = CobbieRangedSupport.health(server, target);
		float bystanderBefore = CobbieRangedSupport.health(server, bystander);

		attackMob(server, bottom, "minecraft:spider");
		await(server, ThrownSplashPotion.class, bottom, 80,
				"the splash potion never left his hand; " + CobbieRangedSupport.bag(server));
		UUID aimed = server.computeOnServer(s -> {
			LivingEntity found = CobbieRangedSupport.body(s).getTarget();
			return found == null ? null : found.getUUID();
		});
		require(target.equals(aimed),
				"the plan targeted " + aimed + ", not the spider the burst was aimed at (" + target + ")");
		try {
			server.waitFor(s -> {
				Entity first = s.overworld().getEntity(target);
				Entity second = s.overworld().getEntity(bystander);
				return first instanceof LivingEntity a && second instanceof LivingEntity b
						&& a.getHealth() < targetBefore - 1.0f && b.getHealth() < bystanderBefore - 1.0f;
			}, 120);
		} catch (Throwable failure) {
			throw new AssertionError("the splash did not reach both bodies (target "
					+ targetBefore + " -> " + CobbieRangedSupport.health(server, target) + ", bystander "
					+ bystanderBefore + " -> " + CobbieRangedSupport.health(server, bystander) + ")", failure);
		}
		float targetAfter = CobbieRangedSupport.health(server, target);
		float bystanderAfter = CobbieRangedSupport.health(server, bystander);
		require(CobbieRangedSupport.count(server, "minecraft:splash_potion") == 0,
				"the potion was applied but not spent");
		CobbieRangedSupport.stopFighting(server);
		server.computeOnServer(s -> {
			for (Entity found : s.overworld().getEntitiesOfClass(Entity.class,
					new net.minecraft.world.phys.AABB(bottom).inflate(8), e -> e instanceof Spider)) {
				found.discard();
			}
			return null;
		});
		System.out.println(String.format(java.util.Locale.ROOT,
				"[throwables] splash area: one break hit the aimed spider %.1f -> %.1f and the bystander "
						+ "%.1f -> %.1f two blocks away, which was never the target",
				targetBefore, targetAfter, bystanderBefore, bystanderAfter));
	}

	// ------------------------------------------------------------------
	// A splash healing potion goes to a hurt owner before anything at a mob
	// ------------------------------------------------------------------

	private static void splashHealingGoesToTheHurtOwnerFirst(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, splashOf(Potions.HEALING));
		CobbieRangedSupport.give(server, new ItemStack(Items.SNOWBALL, 3));
		BlockPos ownerAt = lane.east(2);
		ownerAt(server, ownerAt);
		server.computeOnServer(s -> {
			CobbieTestSupport.owner(s).setHealth(6.0f);
			return null;
		});
		BlockPos top = CobbieRangedSupport.perch(lane.east(8), 6);
		UUID zombie = CobbieRangedSupport.zombie(server, top);

		CobbieRangedSupport.attack(server, top);
		try {
			server.waitFor(s -> CobbieTestSupport.owner(s).getHealth() > 6.0f, 80);
		} catch (Throwable failure) {
			throw new AssertionError("the hurt owner was not healed (health "
					+ server.computeOnServer(s -> CobbieTestSupport.owner(s).getHealth())
					+ ", potions " + CobbieRangedSupport.count(server, "minecraft:splash_potion")
					+ "); " + CobbieTestSupport.lastReport(server), failure);
		}
		float healed = server.computeOnServer(s -> CobbieTestSupport.owner(s).getHealth());
		require(CobbieRangedSupport.count(server, "minecraft:splash_potion") == 0,
				"the healing potion was applied but not spent");
		require(CobbieRangedSupport.count(server, "minecraft:snowball") == 3,
				"a snowball was spent before the hurt owner was healed");

		// The fight continues afterwards: the next thing thrown is the snowball.
		await(server, Snowball.class, top, 120,
				"the snowball never followed the healing potion; " + CobbieRangedSupport.bag(server));
		CobbieRangedSupport.stopFighting(server);
		server.computeOnServer(s -> {
			CobbieTestSupport.owner(s).setHealth(CobbieTestSupport.owner(s).getMaxHealth());
			return null;
		});
		System.out.println(String.format(java.util.Locale.ROOT,
				"[throwables] splash healing: owner 6.0 -> %.1f health before a snowball was thrown", healed));
	}

	// ------------------------------------------------------------------
	// A harming potion, refused by its own splash and then thrown into a drop
	// ------------------------------------------------------------------

	private static void harmingPotionIsRefusedByItsOwnSplashThenHits(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, splashOf(Potions.HARMING));
		BlockPos bottom = cliff(server, lane, 4);
		ownerAt(server, lane.west(10));
		UUID spider = spiderOnGround(server, bottom);
		float before = CobbieRangedSupport.health(server, spider);

		// A zombie would be the wrong body for this: instant damage heals the undead, so the rule
		// refuses it there (the game's own isInvertedHealAndHarm). The spider is the honest target.
		UUID undead = zombieOnGround(server, bottom.east(2));
		RangedCombat.Decision undeadDecision = decideOn(server, undead);
		require(!undeadDecision.ranged(),
				"a harming potion was offered at an undead body, where it heals: " + undeadDecision.why());
		server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(undead);
			if (found != null) found.discard();
			return null;
		});

		// The refusal: with the owner standing in the splash, the potion is not offered.
		ownerAt(server, bottom.east(1));
		RangedCombat.Decision refused = decideOn(server, spider);
		require(!refused.ranged(),
				"a harming potion was offered with the owner inside its own four-block splash: "
						+ refused.why());
		ownerAt(server, lane.west(10));
		RangedCombat.Decision allowed = decideOn(server, spider);
		require(allowed.ranged() && allowed.throwable() == RangedCombat.Throwable.SPLASH_POTION,
				"with the owner clear, the harming potion is the throw: " + allowed.why());

		attackMob(server, bottom, "minecraft:spider");
		await(server, ThrownSplashPotion.class, bottom, 80,
				"the harming potion never left his hand; " + CobbieRangedSupport.bag(server));
		try {
			server.waitFor(s -> {
				Entity found = s.overworld().getEntity(spider);
				return found instanceof LivingEntity living && living.getHealth() < before - 1.0f;
			}, 80);
		} catch (Throwable failure) {
			throw new AssertionError("the harming potion did not hurt the spider at the cliff foot ("
					+ before + " -> " + CobbieRangedSupport.health(server, spider) + ")", failure);
		}
		require(cobbie(server).getHealth() == cobbie(server).getMaxHealth(),
				"the harming potion caught him in its own splash");
		CobbieRangedSupport.stopFighting(server);
		System.out.println(String.format(java.util.Locale.ROOT,
				"[throwables] harming potion: refused at an undead body and beside the owner, then spider %.1f -> %.1f",
				before, CobbieRangedSupport.health(server, spider)));
	}

	// ------------------------------------------------------------------
	// A lingering potion is the game's cloud
	// ------------------------------------------------------------------

	private static void lingeringPotionLeavesTheGamesCloud(TestServerContext server, BlockPos lane) {
		combatSetup(server, lane);
		CobbieRangedSupport.give(server, splashOfLingering(Potions.HARMING));
		BlockPos bottom = cliff(server, lane, 4);
		ownerAt(server, lane.west(10));
		UUID spider = spiderOnGround(server, bottom);
		float before = CobbieRangedSupport.health(server, spider);

		attackMob(server, bottom, "minecraft:spider");
		await(server, net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownLingeringPotion.class,
				bottom, 80, "the lingering potion never left his hand; " + CobbieRangedSupport.bag(server));
		try {
			server.waitFor(s -> !s.overworld().getEntitiesOfClass(AreaEffectCloud.class,
					new net.minecraft.world.phys.AABB(bottom).inflate(6)).isEmpty(), 80);
		} catch (Throwable failure) {
			throw new AssertionError("the lingering potion left no AreaEffectCloud at the cliff foot", failure);
		}
		AreaEffectCloud cloud = server.computeOnServer(s -> s.overworld()
				.getEntitiesOfClass(AreaEffectCloud.class, new net.minecraft.world.phys.AABB(bottom).inflate(6))
				.get(0));
		require(cloud.getRadius() > 0.5f, "the cloud has no radius: " + cloud.getRadius());
		require(cloud.getDuration() > 0, "the cloud is not lingering: duration " + cloud.getDuration());
		// A lingering potion does not splash on impact: the game leaves the cloud, and the cloud
		// applies its effects to the bodies inside it after its own ten-tick wait. The damage is the
		// cloud's, not the throw's, so the test waits for it.
		Vec3 spiderAt = position(server, spider);
		try {
			server.waitFor(s -> {
				Entity found = s.overworld().getEntity(spider);
				return found instanceof LivingEntity living && living.getHealth() < before - 1.0f;
			}, 120);
		} catch (Throwable failure) {
			throw new AssertionError("the cloud never applied its effect to the spider inside it (cloud at "
					+ cloud.position() + ", spider at " + spiderAt + ", distance "
					+ cloud.position().distanceTo(spiderAt) + ", health "
					+ CobbieRangedSupport.health(server, spider) + ")", failure);
		}
		CobbieRangedSupport.stopFighting(server);
		System.out.println(String.format(java.util.Locale.ROOT,
				"[throwables] lingering potion: cloud r=%.1f duration=%d, spider %.1f -> %.1f",
				cloud.getRadius(), cloud.getDuration(), before, CobbieRangedSupport.health(server, spider)));
	}

	// ------------------------------------------------------------------
	// A pearl is a way back, and the game lands him where it says
	// ------------------------------------------------------------------

	private static void pearlCarriesHimBackAcrossAGap(TestServerContext server, BlockPos lane) {
		CobbieTestSupport.command(server, "cobbie follow");
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		corridorWithATrench(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		BlockPos ownerAt = lane.east(12);
		ownerAt(server, ownerAt);
		CobbieRangedSupport.give(server, new ItemStack(Items.ENDER_PEARL, 2));
		CobbieTestSupport.elapsed(server, 5);

		Vec3 from = cobbie(server).position();
		UUID[] pearlId = {null};
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				for (ThrownEnderpearl p : s.overworld().getEntitiesOfClass(ThrownEnderpearl.class,
						cobbie.getBoundingBox().inflate(32), p -> p.getOwner() == cobbie)) {
					if (pearlId[0] == null) pearlId[0] = p.getUUID();
				}
				return pearlId[0] != null;
			}, 160);
		} catch (Throwable failure) {
			throw new AssertionError("no pearl was thrown across the gap (he is at "
					+ cobbie(server).blockPosition() + ", owner at " + ownerAt
					+ ", pearls " + CobbieRangedSupport.count(server, "minecraft:ender_pearl") + "); "
					+ CobbieTestSupport.lastReport(server), failure);
		}
		// The teleport is the game's, so it is measured as one: his body jumps further in a single
		// tick than any walk, and it ends where the pearl broke. A walk to the owner's side would
		// pass the distance check below and still be no proof of a pearl doing anything.
		double[] biggestStep = {0.0};
		Vec3[] lastBody = {cobbie(server).position()};
		Vec3[] lastPearl = {Vec3.ZERO};
		boolean[] sawPearl = {false};
		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				Entity pearl = s.overworld().getEntity(pearlId[0]);
				if (pearl != null) {
					lastPearl[0] = pearl.position();
					sawPearl[0] = true;
				}
				Vec3 now = cobbie.position();
				double step = now.distanceTo(lastBody[0]);
				if (step > biggestStep[0]) biggestStep[0] = step;
				lastBody[0] = now;
				return cobbie.distanceTo(CobbieTestSupport.owner(s)) < 3.0;
			}, 120);
		} catch (Throwable failure) {
			throw new AssertionError("the pearl did not land him at his owner's side (he is at "
					+ cobbie(server).position() + ", owner at "
					+ owner(server).position() + ")", failure);
		}
		Vec3 landed = cobbie(server).position();
		require(sawPearl[0], "the pearl was never seen in flight, so nothing was measured");
		require(biggestStep[0] > 2.0,
				"the whole trip moved him at most " + String.format(java.util.Locale.ROOT, "%.2f", biggestStep[0])
						+ " blocks in one tick — that is a walk, not ThrownEnderpearl's teleport");
		require(landed.distanceTo(from) > 2.0, "he never left the near side of the gap");
		require(landed.distanceTo(lastPearl[0]) < 2.5,
				"he landed " + String.format(java.util.Locale.ROOT, "%.2f", landed.distanceTo(lastPearl[0]))
						+ " blocks from where the pearl broke; the game teleports to its old position");
		require(server.computeOnServer(s -> s.overworld().getEntity(pearlId[0])) == null,
				"the pearl is still in the world after the teleport");
		float health = server.computeOnServer(s -> CobbieRangedSupport.body(s).getHealth());
		require(health == server.computeOnServer(s -> CobbieRangedSupport.body(s).getMaxHealth()),
				"the teleport cost him " + health + " health; ThrownEnderpearl's 5 damage is the "
						+ "ServerPlayer branch and a mob owns this pearl");
		require(CobbieRangedSupport.count(server, "minecraft:ender_pearl") == 1,
				"one pearl must be spent, he holds "
						+ CobbieRangedSupport.count(server, "minecraft:ender_pearl"));
		CobbieTestSupport.command(server, "cobbie stay");
		System.out.println(String.format(java.util.Locale.ROOT,
				"[throwables] pearl: one spent, the game moved him %.1f blocks in one tick and landed him "
						+ "%.1f blocks from the pearl's break, %.1f blocks from his owner, health %.1f",
				biggestStep[0], landed.distanceTo(lastPearl[0]),
				cobbie(server).distanceTo(owner(server)), health));
	}

	// ------------------------------------------------------------------
	// An experience bottle is a gift with the game's own mending behind it
	// ------------------------------------------------------------------

	private static void experienceBottleMendsTheOwnersGear(TestServerContext server, BlockPos lane) {
		CobbieTestSupport.command(server, "cobbie follow");
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.standAt(server, lane);
		ownerAt(server, lane.east(2));
		CobbieRangedSupport.give(server, new ItemStack(Items.EXPERIENCE_BOTTLE, 1));
		ItemStack pickaxe = CobbieRangedSupport.enchanted(server, Items.IRON_PICKAXE, 1,
				Enchantments.MENDING, 1);
		pickaxe.setDamageValue(40);
		server.computeOnServer(s -> {
			CobbieTestSupport.owner(s).setItemInHand(InteractionHand.MAIN_HAND, pickaxe.copy());
			return null;
		});
		CobbieTestSupport.elapsed(server, 10);

		// The durable evidence: the owner's mending pickaxe is repaired. The orb entities themselves
		// are transient — a bottle broken at the owner's feet is absorbed within a tick or two — so
		// watching for an orb in the world races the game.
		try {
			server.waitFor(s -> CobbieTestSupport.owner(s).getMainHandItem().getDamageValue() < 40, 160);
		} catch (Throwable failure) {
			throw new AssertionError("the owner's mending pickaxe was not repaired by the experience (damage "
					+ owner(server).getMainHandItem().getDamageValue() + ", bottles "
					+ CobbieRangedSupport.count(server, "minecraft:experience_bottle") + ", orbs near the owner "
					+ orbCount(server) + "); " + CobbieTestSupport.lastReport(server), failure);
		}
		require(CobbieRangedSupport.count(server, "minecraft:experience_bottle") == 0,
				"the bottle was not spent");
		int damageAfter = server.computeOnServer(s -> CobbieTestSupport.owner(s).getMainHandItem().getDamageValue());
		server.computeOnServer(s -> {
			CobbieTestSupport.owner(s).setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			return null;
		});
		CobbieTestSupport.command(server, "cobbie stay");
		System.out.println("[throwables] experience bottle: one spent, mending pickaxe damage 40 -> " + damageAfter);
	}

	// ------------------------------------------------------------------
	// Fixtures
	// ------------------------------------------------------------------

	/** One fight's starting state: quiet, empty-handed, free of targets, standing on the lane. */
	private static void combatSetup(TestServerContext server, BlockPos lane) {
		CobbieTestSupport.command(server, "cobbie stay");
		clearMobs(server, lane);
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
	}

	private static UUID zombieOnGround(TestServerContext server, BlockPos feet) {
		return spawnZombie(server, feet, false);
	}

	/** A non-undead hostile: the body a harming potion actually hurts. */
	private static UUID spiderOnGround(TestServerContext server, BlockPos feet) {
		return server.computeOnServer(s -> {
			java.util.Set<UUID> before = s.overworld().getEntitiesOfClass(Spider.class,
					new net.minecraft.world.phys.AABB(feet).inflate(16)).stream()
					.map(Entity::getUUID).collect(java.util.stream.Collectors.toSet());
			CobbieTestSupport.command(s, "summon minecraft:spider " + (feet.getX() + 0.5) + " "
					+ feet.getY() + " " + (feet.getZ() + 0.5)
					+ " {NoAI:1b,PersistenceRequired:1b,Silent:1b}");
			return s.overworld().getEntitiesOfClass(Spider.class,
							new net.minecraft.world.phys.AABB(feet).inflate(2)).stream()
					.filter(z -> z.isAlive() && !before.contains(z.getUUID())).findFirst()
					.orElseThrow(() -> new AssertionError("the spider never appeared at " + feet))
					.getUUID();
		});
	}

	private static void attackMob(TestServerContext server, BlockPos at, String entityId) {
		server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieRangedSupport.body(s);
			String refusal = cobbie.offerPlan("shoot the " + entityId, java.util.List.of(new ActionIntent(
					ActionVocabulary.ATTACK, entityId, at.getX(), at.getY(), at.getZ(), "")));
			if (refusal != null) throw new AssertionError("the attack was refused: " + refusal);
			return null;
		});
	}

	private static UUID spawnZombie(TestServerContext server, BlockPos feet, boolean noGravity) {
		// By id, like the spider helper above: the nearest zombie afterwards is the previous one when a
		// case places two, and then the throw is measured on a body the case never made.
		UUID id = CobbieTestSupport.summon(server, "zombie", feet, "{NoAI:1b,"
				+ (noGravity ? "NoGravity:1b," : "") + "PersistenceRequired:1b,Silent:1b}");
		server.computeOnServer(s -> {
			Entity found = s.overworld().getEntityInAnyDimension(id);
			if (!(found instanceof Zombie zombie)) {
				throw new AssertionError("the zombie " + id + " is not in the world");
			}
			if (zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR) != null) {
				zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR).setBaseValue(0.0);
			}
			for (EquipmentSlot slot : EquipmentSlot.values()) zombie.setItemSlot(slot, ItemStack.EMPTY);
			return null;
		});
		return id;
	}

	/**
	 * A four-block cliff with the target's feet at its foot, three blocks out from the edge.
	 *
	 * <p>This is the one geometry a splash potion can reach: out of melee (the eye-to-body distance is
	 * 5.4 blocks), no path down (the gametest pathfinder refuses a four-block fall), but a downward arc
	 * the potion's own 0.5 blocks a tick can fly.
	 */
	private static BlockPos cliff(TestServerContext server, BlockPos lane, int depth) {
		BlockPos bottom = lane.east(3).below(depth);
		server.computeOnServer(s -> {
			for (int x = 1; x <= 7; x++) {
				for (int z = -3; z <= 3; z++) {
					for (int y = 1; y <= depth; y++) {
						BlockPos at = lane.offset(x, -y, z);
						CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
								+ at.getZ() + " minecraft:air");
					}
					BlockPos floor = lane.offset(x, -depth - 1, z);
					CobbieTestSupport.command(s, "setblock " + floor.getX() + " " + floor.getY() + " "
							+ floor.getZ() + " minecraft:stone");
				}
			}
			return null;
		});
		return bottom;
	}

	/**
	 * A walled corridor two blocks wide with a two-block trench across it.
	 *
	 * <p>The walls are what make the gap a test: without them the pathfinder simply walks around the
	 * trench. With them the only way to the owner is across, and no path exists — the state a pearl is
	 * for.
	 */
	private static void corridorWithATrench(TestServerContext server, BlockPos lane) {
		server.computeOnServer(s -> {
			for (int x = -2; x <= 15; x++) {
				for (int z = -2; z <= 2; z++) {
					BlockPos floor = lane.offset(x, -1, z);
					CobbieTestSupport.command(s, "setblock " + floor.getX() + " " + floor.getY() + " "
							+ floor.getZ() + " minecraft:stone");
					for (int y = 0; y <= 3; y++) {
						BlockPos at = lane.offset(x, y, z);
						boolean wall = z == -2 || z == 2;
						boolean trench = x >= 4 && x <= 5 && z >= -1 && z <= 1;
						CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
								+ at.getZ() + " minecraft:" + (wall ? "stone" : "air"));
						if (trench) {
							for (int down = 1; down <= 8; down++) {
								BlockPos deep = at.below(down);
								CobbieTestSupport.command(s, "setblock " + deep.getX() + " " + deep.getY() + " "
										+ deep.getZ() + " minecraft:air");
							}
						}
					}
				}
			}
			return null;
		});
	}

	/** Every hostile a case can leave behind, including the spiders {@code clearTargets} misses. */
	private static void clearMobs(TestServerContext server, BlockPos around) {
		server.computeOnServer(s -> {
			for (Entity entity : s.overworld().getEntitiesOfClass(Entity.class,
					new net.minecraft.world.phys.AABB(around).inflate(48),
					e -> e instanceof Zombie || e instanceof Spider || e instanceof Projectile)) {
				entity.discard();
			}
			return null;
		});
	}

	private static void ownerAt(TestServerContext server, BlockPos feet) {
		server.computeOnServer(s -> {
			ServerPlayer owner = CobbieTestSupport.owner(s);
			owner.teleportTo(s.overworld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
					java.util.Set.of(), 0.0f, 0.0f, true);
			return null;
		});
		CobbieTestSupport.elapsed(server, 2);
	}

	private static RangedCombat.Decision decideOn(TestServerContext server, UUID target) {
		return server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(target);
			if (!(found instanceof LivingEntity living)) throw new AssertionError("the decision's target is gone");
			return RangedCombat.decide(CobbieRangedSupport.body(s), living);
		});
	}

	private static CobbieEntity cobbie(TestServerContext server) {
		return server.computeOnServer(CobbieRangedSupport::body);
	}

	private static ServerPlayer owner(TestServerContext server) {
		return server.computeOnServer(CobbieTestSupport::owner);
	}

	private static int orbCount(TestServerContext server) {
		return server.computeOnServer(s -> s.overworld().getEntitiesOfClass(ExperienceOrb.class,
				new net.minecraft.world.phys.AABB(CobbieTestSupport.owner(s).blockPosition()).inflate(6)).size());
	}

	private static Vec3 position(TestServerContext server, UUID id) {
		return server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(id);
			return found == null ? Vec3.ZERO : found.position();
		});
	}

	private static ItemStack splashOf(net.minecraft.core.Holder<net.minecraft.world.item.alchemy.Potion> potion) {
		ItemStack stack = new ItemStack(Items.SPLASH_POTION);
		stack.set(DataComponents.POTION_CONTENTS, new PotionContents(potion));
		return stack;
	}

	private static ItemStack splashOfLingering(net.minecraft.core.Holder<net.minecraft.world.item.alchemy.Potion> potion) {
		ItemStack stack = new ItemStack(Items.LINGERING_POTION);
		stack.set(DataComponents.POTION_CONTENTS, new PotionContents(potion));
		return stack;
	}

	private static void clearFrom(CobbieEntity cobbie, net.minecraft.world.item.Item item) {
		for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
			ItemStack stack = cobbie.getInventoryContainer().getItem(slot);
			if (!stack.isEmpty() && stack.is(item)) cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
		}
		ItemStack hand = cobbie.getMainHandItem();
		if (!hand.isEmpty() && hand.is(item)) cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
	}

	/** Wait for one of these projectiles, owned by him, anywhere near the target. */
	private static <T extends Projectile> T await(TestServerContext server, Class<T> type, BlockPos around,
			int ticks, String failure) {
		try {
			server.waitFor(s -> !s.overworld().getEntitiesOfClass(type,
					new net.minecraft.world.phys.AABB(around).inflate(48),
					p -> p.getOwner() instanceof CobbieEntity).isEmpty(), ticks);
		} catch (Throwable cause) {
			throw new AssertionError(failure, cause);
		}
		return server.computeOnServer(s -> s.overworld().getEntitiesOfClass(type,
				new net.minecraft.world.phys.AABB(around).inflate(48),
				p -> p.getOwner() instanceof CobbieEntity).get(0));
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
