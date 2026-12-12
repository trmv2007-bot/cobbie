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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.UUID;

/**
 * The trident: thrown as the game's own {@link ThrownTrident}, returned by Loyalty, and Riptide
 * refused with the game's reason.
 *
 * <p>The owner's throw is the oracle because a trident's hit is deterministic — 8.0 damage, no crit
 * roll, no speed term — so the health deltas are compared exactly, unlike the bow's crit. The return
 * is measured as the item coming back into his bag, not as "the entity went away": the game returns a
 * loyal trident to a non-player owner and discards it at his body, and a companion's bag is where the
 * item has to land.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=RangedTrident}.
 */
public final class CobbieRangedTridentTest implements FabricClientGameTest {

	/** The game's trident damage before enchantments, from {@code ThrownTrident#onHitEntity}. */
	private static final float TRIDENT_DAMAGE = 8.0f;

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
			loyaltyReturnsTheTrident(server, lane);
			riptideIsRefusedDry(server, lane);
		}
	}

	/** Thrown, it costs exactly what the owner's does; then Loyalty puts it back in his bag. */
	private static void loyaltyReturnsTheTrident(TestServerContext server, BlockPos lane) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane.west(4));

		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID ownerTarget = CobbieRangedSupport.zombie(server, top);
		float ownerDrop = CobbieRangedSupport.ownerShot(server, lane, ownerTarget, new ItemStack(Items.TRIDENT));
		CobbieRangedSupport.clearTargets(server, lane);

		ItemStack loyal = CobbieRangedSupport.enchanted(server, Items.TRIDENT, 1, Enchantments.LOYALTY, 3);
		String loyalRefusal = server.computeOnServer(s ->
				RangedCombat.tridentRefusal(CobbieRangedSupport.body(s), loyal));
		if (loyalRefusal != null) {
			throw new AssertionError("a loyalty trident was refused: " + loyalRefusal);
		}
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.give(server, loyal);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);
		top = CobbieRangedSupport.perch(lane.east(6), 6);
		BlockPos targetAt = top;
		UUID target = CobbieRangedSupport.zombie(server, targetAt);
		float before = CobbieRangedSupport.health(server, target);
		CobbieRangedSupport.attack(server, targetAt);

		try {
			server.waitFor(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				return s.overworld().getEntitiesOfClass(ThrownTrident.class, new net.minecraft.world.phys.AABB(targetAt)
						.inflate(24), t -> t.getOwner() == cobbie).stream().findAny().isPresent();
			}, 120);
		} catch (Throwable failure) {
			String why = server.computeOnServer(s -> {
				CobbieEntity cobbie = CobbieRangedSupport.body(s);
				Entity z = s.overworld().getEntity(target);
				String decision = z instanceof LivingEntity living
						? com.rishi.cobbie.combat.RangedCombat.decide(cobbie, living).why() : "target gone";
				return decision + "; hand=" + cobbie.getMainHandItem() + "; using=" + cobbie.isUsingItem()
						+ "; plan=" + CobbieTestSupport.lastReport(server);
			});
			throw new AssertionError("no trident of his ever left his hand: " + why, failure);
		}
		float hisDrop = CobbieRangedSupport.awaitDrop(server, target, before, 100);
		CobbieRangedSupport.stopFighting(server);

		if (Math.abs(ownerDrop - TRIDENT_DAMAGE) > 0.001f) {
			throw new AssertionError("the owner's own trident cost " + ownerDrop
					+ " health, and the game's trident damage is " + TRIDENT_DAMAGE + "; the oracle is broken");
		}
		if (Math.abs(hisDrop - ownerDrop) > 0.001f) {
			throw new AssertionError("the owner's trident cost " + ownerDrop + " and his cost " + hisDrop
					+ "; a trident hit has no crit roll to explain a difference");
		}

		try {
			server.waitFor(s -> CobbieRangedSupport.body(s).countItem("minecraft:trident") == 1, 200);
		} catch (Throwable failure) {
			throw new AssertionError("Loyalty never put the trident back in his bag; he has "
					+ CobbieRangedSupport.count(server, "minecraft:trident")
					+ " and the entity is " + (CobbieRangedSupport.cobbieTrident(server, lane) == null
					? "gone" : "still in the world"), failure);
		}
		ItemStack returned = server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieRangedSupport.body(s);
			for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
				ItemStack stack = cobbie.getInventoryContainer().getItem(slot);
				if (stack.is(Items.TRIDENT)) return stack.copy();
			}
			return cobbie.getMainHandItem().is(Items.TRIDENT) ? cobbie.getMainHandItem().copy() : ItemStack.EMPTY;
		});
		int loyalty = server.computeOnServer(s -> returned.isEmpty() ? 0
				: EnchantmentHelper.getTridentReturnToOwnerAcceleration(
						s.overworld(), returned, CobbieRangedSupport.body(s)));
		if (loyalty <= 0) {
			throw new AssertionError("the trident came back without its Loyalty, so it was a plain copy"
					+ " rather than the game's own pickup stack");
		}
		if (CobbieRangedSupport.cobbieTrident(server, lane) != null) {
			throw new AssertionError("the trident is back in his bag and still in the world");
		}
		System.out.println("[ranged] trident: owner's throw cost " + ownerDrop + ", his cost " + hisDrop
				+ "; Loyalty III returned it with its enchantment");
	}

	/** Riptide is a player's spin attack; dry, the game refuses the item and so does he. */
	private static void riptideIsRefusedDry(TestServerContext server, BlockPos lane) {
		CobbieRangedSupport.clearTargets(server, lane);
		CobbieRangedSupport.reset(server);
		CobbieRangedSupport.ownerAside(server, lane);
		CobbieRangedSupport.standAt(server, lane);

		ItemStack riptide = CobbieRangedSupport.enchanted(server, Items.TRIDENT, 1, Enchantments.RIPTIDE, 3);
		CobbieRangedSupport.give(server, riptide);
		BlockPos top = CobbieRangedSupport.perch(lane.east(6), 6);
		UUID target = CobbieRangedSupport.zombie(server, top);
		float before = CobbieRangedSupport.health(server, target);

		String refusal = server.computeOnServer(s ->
				RangedCombat.tridentRefusal(CobbieRangedSupport.body(s), riptide));
		if (refusal == null) throw new AssertionError("a dry riptide trident was not refused");
		String lower = refusal.toLowerCase(java.util.Locale.ROOT);
		if (!lower.contains("wet") && !lower.contains("riptide")) {
			throw new AssertionError("the dry refusal does not name its cause: " + refusal);
		}
		CobbieRangedSupport.attack(server, top);
		CobbieTestSupport.elapsed(server, 40);
		CobbieRangedSupport.stopFighting(server);
		if (CobbieRangedSupport.cobbieTrident(server, lane) != null) {
			throw new AssertionError("a riptide trident was thrown, and the game never throws one");
		}
		if (CobbieRangedSupport.health(server, target) < before - 0.0001f) {
			throw new AssertionError("the riptide trident hurt the target without a throw");
		}
		System.out.println("[ranged] trident: dry Riptide refused — \"" + refusal + "\"");
	}
}
