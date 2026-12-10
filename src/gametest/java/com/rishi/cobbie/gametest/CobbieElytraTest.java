package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The elytra, proved against a live server: a glide that starts from a tower, steers, boosts, lands, and
 * refuses to start on flat ground.
 *
 * <p>There is nothing of Cobbie's flight physics in this class. In 26.3 {@code LivingEntity.travel} sends
 * a fall-flying entity to {@code travelFallFlying}, which flies it from its look angle; every number below
 * is read back off the world the game moved (the quotes are in {@code docs/ELYTRAS-26.3.md}). What was
 * added is the flag, the rotation, the rocket and the plan, so what this class has to show is that those
 * four things produce flight and that the game is the one deciding each.
 *
 * <p>Six readings, each one a claim:
 * <ol>
 *   <li><b>flat ground never starts a glide</b> — {@code canGlide()} is false there and the take-off
 *       deadline says so instead of setting the flag;</li>
 *   <li><b>a tower does</b> — the game's own flag is set only after he is off the edge;</li>
 *   <li><b>the glide covers distance</b> — measured blocks over measured ticks, not a teleport;</li>
 *   <li><b>a rocket changes his speed</b> — for the firework's own lifetime, applied by its own tick;</li>
 *   <li><b>a landing costs what the game says</b> — the damage recorded inside
 *       {@code causeFallDamage} equals the game's own figure for the distance it used;</li>
 *   <li><b>the wing is spent, not the flight</b> — durability read back, and a wing that runs out
 *       mid-air ends the glide instead of leaving him flagged as flying.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Elytra}.
 */
public final class CobbieElytraTest implements FabricClientGameTest {

	/** Tall enough that a glide has time to fly, and the aim band has a real angle. */
	private static final int TOWER = 24;
	/** A short tower for the dive: 24 blocks of fall damage would leave him one hit from death. */
	private static final int DIVE_TOWER = 9;
	/** The measured glide gets one minute; a glide that has not landed by then is not gliding. */
	private static final int GLIDE_BUDGET = 1200;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
			 TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
					 Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);

			BlockPos home = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
			int ground = home.getY();
			// He spawns a tick in the air; the game's check is about standing, so wait for the ground
			// and for his own feet to settle before asking it anything.
			try {
				server.waitFor(s -> find(s).map(CobbieEntity::onGround).orElse(false), 200);
			} catch (Throwable t) {
				throw new AssertionError("He never reached the ground after spawning; " + where(server), t);
			}
			context.waitTicks(5);

			// ---- 1. Flat ground: the game's own answer is no, and nothing pretends otherwise --------
			server.computeOnServer(s -> {
				CobbieEntity cobbie = find(s).orElseThrow();
				cobbie.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
				cobbie.setHealth(cobbie.getMaxHealth());
				return null;
			});
			boolean gameSaysNoOnTheGround = server.computeOnServer(s ->
					!find(s).orElseThrow().canGlideNow());
			if (!gameSaysNoOnTheGround) {
				throw new AssertionError("The game's own canGlide() was true while he stood on the ground; "
						+ "the rest of this test would be measuring a different rule");
			}
			String flatNote = server.computeOnServer(s ->
					find(s).orElseThrow().requestGlide(home));
			if (!flatNote.isBlank()) {
				throw new AssertionError("A glide asked for on flat ground was refused before it tried: "
						+ flatNote);
			}
			boolean[] everFlewOnTheFlat = {false};
			try {
				server.waitFor(s -> {
					CobbieEntity cobbie = find(s).orElseThrow();
					if (cobbie.isGliding()) everFlewOnTheFlat[0] = true;
					return cobbie.glideNote().contains("never left the ground");
				}, 400);
			} catch (Throwable t) {
				throw new AssertionError("On flat ground the take-off never reached its deadline; note was \""
						+ server.computeOnServer(s -> find(s).orElseThrow().glideNote())
						+ "\" at " + where(server), t);
			}
			if (everFlewOnTheFlat[0]) {
				throw new AssertionError("He was fall-flying on flat ground; the game's canGlide() was "
						+ "reproduced instead of asked");
			}
			System.out.println("[gametest] elytra flat ground: canGlide()=false, note=\""
					+ server.computeOnServer(s -> find(s).orElseThrow().glideNote())
					+ "\", never fall-flying over 120 ticks");

			// ---- 2. A tower, a measured glide, a rocket and a landing -------------------------------
			BlockPos tower = home.offset(28, 0, 0);
			buildTower(server, tower, TOWER);
			BlockPos top = tower.offset(0, TOWER + 1, 0);
			equipForFlight(server, top, 10);
			// Eighty blocks out: the aim line is a glide (17 degrees) instead of a plunge, which is the
			// case the capability exists for — following you off a height, not diving at your feet.
			BlockPos farOwner = tower.offset(-80, 0, 0);
			server.computeOnServer(s -> {
				CobbieTestSupport.owner(s).teleportTo(s.overworld(), farOwner.getX() + 0.5, ground,
						farOwner.getZ() + 0.5, Set.of(), 0.0f, 0.0f, true);
				return null;
			});
			String started = server.computeOnServer(s ->
					find(s).orElseThrow().requestGlide(farOwner));
			if (!started.isBlank()) {
				throw new AssertionError("The glide to the owner was refused on a " + TOWER
						+ "-block tower: " + started);
			}
			try {
				server.waitFor(s -> find(s).map(CobbieEntity::isGliding).orElse(false), 200);
			} catch (Throwable t) {
				throw new AssertionError("He never started a glide from the tower; note was \""
						+ server.computeOnServer(s -> find(s).orElseThrow().glideNote())
						+ "\" at " + where(server), t);
			}
			long glideStartTick = server.computeOnServer(MinecraftServer::getTickCount);
			double startX = server.computeOnServer(s -> (double) find(s).orElseThrow().getX());
			double startZ = server.computeOnServer(s -> (double) find(s).orElseThrow().getZ());
			double startY = server.computeOnServer(s -> (double) find(s).orElseThrow().getY());
			int durabilityStart = chestDamage(server);

			List<Double> speeds = new ArrayList<>();
			double[] speedBeforeBoost = {-1};
			double[] speedAfterBoost = {-1};
			int[] glideTicks = {0};
			int[] rocketTicks = {0};
			int[] boostTick = {-1};
			boolean[] sawRocket = {false};
			boolean[] boostAccepted = {false};
			try {
				server.waitFor(s -> {
					CobbieEntity cobbie = find(s).orElseThrow();
					if (!cobbie.isGliding()) return cobbie.onGround();
					glideTicks[0]++;
					speeds.add(cobbie.getDeltaMovement().horizontalDistance());
					if (rocketAttached(s, cobbie)) {
						sawRocket[0] = true;
						rocketTicks[0]++;
					}
					if (speedBeforeBoost[0] < 0 && glideTicks[0] >= 3) {
						speedBeforeBoost[0] = cobbie.getDeltaMovement().horizontalDistance();
						boostAccepted[0] = cobbie.glideBoost();
						boostTick[0] = s.getTickCount();
					} else if (speedBeforeBoost[0] >= 0 && speedAfterBoost[0] < 0
							&& s.getTickCount() - boostTick[0] >= 5) {
						speedAfterBoost[0] = cobbie.getDeltaMovement().horizontalDistance();
					}
					return false;
				}, GLIDE_BUDGET);
			} catch (Throwable t) {
				throw new AssertionError("The tower glide never landed; at " + where(server) + " with note \""
						+ server.computeOnServer(s -> find(s).orElseThrow().glideNote())
						+ "\", " + glideTicks[0] + " glide ticks, " + describe(server), t);
			}
			long landedTick = server.computeOnServer(MinecraftServer::getTickCount);
			double endX = server.computeOnServer(s -> (double) find(s).orElseThrow().getX());
			double endZ = server.computeOnServer(s -> (double) find(s).orElseThrow().getZ());
			int durabilityEnd = chestDamage(server);

			long ticks = landedTick - glideStartTick;
			double flown = Math.sqrt((endX - startX) * (endX - startX) + (endZ - startZ) * (endZ - startZ));
			double maxSpeed = speeds.stream().mapToDouble(Double::doubleValue).max().orElse(0);
			double averageSpeed = flown / Math.max(1, ticks);
			if (flown < 20.0) {
				throw new AssertionError("The glide covered only " + String.format("%.1f", flown)
						+ " blocks in " + ticks + " ticks; a tower start has to be flight, not a fall ("
						+ describe(server) + ")");
			}
			if (ticks < 40) {
				throw new AssertionError("The glide was over in " + ticks + " ticks for " + String.format("%.1f", flown)
						+ " blocks; that is a drop, not a glide");
			}
			if (averageSpeed > 1.6 || maxSpeed > 2.5) {
				throw new AssertionError("The glide averaged " + String.format("%.2f", averageSpeed)
						+ " and peaked at " + String.format("%.2f", maxSpeed)
						+ " blocks/tick: too fast for the elytra's own model, so this is displacement and "
						+ "not flight");
			}
			if (startY - server.computeOnServer(s -> (double) find(s)
					.orElseThrow().getY()) < 5) {
				throw new AssertionError("He was not more than five blocks below his start; the tower height "
						+ "did not become a descent");
			}
			if (speedBeforeBoost[0] < 0) {
				throw new AssertionError("The boost window never came: the glide was over before 25 ticks");
			}
			if (!boostAccepted[0]) {
				throw new AssertionError("glideBoost refused a rocket on a live glide: "
						+ server.computeOnServer(s -> find(s).orElseThrow().glideNote()));
			}
			if (speedAfterBoost[0] < speedBeforeBoost[0] + 0.10) {
				throw new AssertionError("The rocket did not change his speed: " + String.format("%.3f", speedBeforeBoost[0])
						+ " before it and " + String.format("%.3f", speedAfterBoost[0])
						+ " five ticks later");
			}
			if (!sawRocket[0] || rocketTicks[0] < 15 || rocketTicks[0] > 45) {
				throw new AssertionError("The rocket was attached for " + rocketTicks[0]
						+ " ticks; the constructor's own lifetime is 20-32 plus the boost's tail");
			}
			CobbieEntity.Landing landing = server.computeOnServer(s ->
					find(s).orElseThrow().lastLanding());
			if (landing == null) {
				throw new AssertionError("He landed from a glide and the game's causeFallDamage never ran");
			}
			int gameFigure = server.computeOnServer(s ->
					find(s).orElseThrow().fallDamageFor(landing.distance()));
			if (landing.damage() != gameFigure) {
				throw new AssertionError("The landing recorded " + landing.damage() + " damage for a "
						+ String.format("%.2f", landing.distance()) + "-block fall, and the game's own figure is "
						+ gameFigure);
			}
			if (Math.abs((landing.healthBefore() - landing.healthAfter()) - landing.damage()) > 1.0e-4) {
				throw new AssertionError("The game said " + landing.damage() + " damage and he lost "
						+ (landing.healthBefore() - landing.healthAfter()));
			}
			if (durabilityEnd <= durabilityStart) {
				throw new AssertionError("The elytra took no damage across " + glideTicks[0]
						+ " glide ticks: was " + durabilityStart + ", is " + durabilityEnd);
			}
			System.out.println("[gametest] elytra tower glide: " + String.format("%.1f", flown) + " blocks in "
					+ ticks + " ticks (" + String.format("%.3f", averageSpeed) + " blocks/tick average, "
					+ String.format("%.2f", maxSpeed) + " peak), start y=" + String.format("%.1f", startY)
					+ "; rocket " + String.format("%.3f", speedBeforeBoost[0]) + " -> "
					+ String.format("%.3f", speedAfterBoost[0]) + " blocks/tick, attached " + rocketTicks[0]
					+ " ticks; landing distance " + String.format("%.2f", landing.distance())
					+ " -> game figure " + gameFigure + " damage, health " + landing.healthBefore() + " -> "
					+ landing.healthAfter() + "; elytra damage " + durabilityStart + " -> " + durabilityEnd
					+ " of " + maxDurability(server));

			// ---- 3. A dive landing costs the game's own figure ---------------------------------------
			BlockPos diveTower = home.offset(-18, 0, 0);
			buildTower(server, diveTower, DIVE_TOWER);
			BlockPos diveTop = diveTower.offset(0, DIVE_TOWER + 1, 0);
			equipForFlight(server, diveTop, 2);
			// The owner stands at the base, so the aim line is steep and the arrival is a dive, not a flare.
			server.computeOnServer(s -> {
				CobbieTestSupport.owner(s).teleportTo(s.overworld(), diveTower.getX() + 2.5, ground,
						diveTower.getZ() + 0.5, Set.of(), 0.0f, 0.0f, true);
				return null;
			});
			server.computeOnServer(s -> {
				CobbieEntity cobbie = find(s).orElseThrow();
				return cobbie.requestGlide(CobbieTestSupport.owner(s).blockPosition());
			});
			try {
				server.waitFor(s -> {
					CobbieEntity cobbie = find(s).orElseThrow();
					return cobbie.lastLanding() != null && cobbie.onGround();
				}, GLIDE_BUDGET);
			} catch (Throwable t) {
				throw new AssertionError("The dive from the " + DIVE_TOWER + "-block tower never landed; "
						+ where(server) + ", note \"" + server.computeOnServer(s ->
						find(s).orElseThrow().glideNote()) + "\"", t);
			}
			CobbieEntity.Landing dive = server.computeOnServer(s ->
					find(s).orElseThrow().lastLanding());
			// A glide arrival is gentle by design: the game clamps the fall distance while the descent is
			// slower than -0.5/tick, so the honest figure here is usually zero. The non-zero fall is the
			// wing-gone case below, where the game charges a real distance.
			if (dive.distance() < 0.5) {
				throw new AssertionError("The second glide recorded no fall at all ("
						+ String.format("%.2f", dive.distance()) + " blocks); the landing proof needs a real one");
			}
			int diveFigure = server.computeOnServer(s ->
					find(s).orElseThrow().fallDamageFor(dive.distance()));
			if (dive.damage() != diveFigure
					|| Math.abs((dive.healthBefore() - dive.healthAfter()) - dive.damage()) > 1.0e-4) {
				throw new AssertionError("The dive recorded " + dive.damage() + " damage for "
						+ String.format("%.2f", dive.distance()) + " blocks, the game's figure is " + diveFigure
						+ ", and he lost " + (dive.healthBefore() - dive.healthAfter()));
			}
			System.out.println("[gametest] elytra second landing: " + String.format("%.2f", dive.distance())
					+ " blocks -> " + dive.damage() + " damage (game figure " + diveFigure + "), health "
					+ dive.healthBefore() + " -> " + dive.healthAfter());

			// ---- 4. A wing that runs out mid-air ends the glide, not the truth ------------------------
			equipForFlight(server, top, 2);
			server.computeOnServer(s -> {
				CobbieTestSupport.owner(s).teleportTo(s.overworld(), home.getX() + 0.5, ground,
						home.getZ() + 0.5, Set.of(), 0.0f, 0.0f, true);
				return null;
			});
			server.computeOnServer(s -> find(s).orElseThrow().requestGlide(home));
			try {
				server.waitFor(s -> find(s).map(CobbieEntity::isGliding).orElse(false), 200);
			} catch (Throwable t) {
				throw new AssertionError("The durability run never got off the tower; note \""
						+ server.computeOnServer(s -> find(s).orElseThrow().glideNote())
						+ "\" at " + where(server), t);
			}
			// One damage point is twenty glide ticks. Leave it two points so the game is the one that
			// decides the wing has gone, on its own updateFallFlying check.
			server.computeOnServer(s -> {
				CobbieEntity cobbie = find(s).orElseThrow();
				ItemStack wing = cobbie.getItemBySlot(EquipmentSlot.CHEST).copy();
				wing.setDamageValue(wing.getMaxDamage() - 2);
				cobbie.setItemSlot(EquipmentSlot.CHEST, wing);
				return null;
			});
			boolean[] endedMidAir = {false};
			try {
				server.waitFor(s -> {
					CobbieEntity cobbie = find(s).orElseThrow();
					if (!cobbie.isGliding() && !cobbie.onGround()) endedMidAir[0] = true;
					return cobbie.onGround();
				}, GLIDE_BUDGET);
			} catch (Throwable t) {
				throw new AssertionError("A wing that ran out mid-air never ended in a landing; "
						+ where(server) + ", note \""
						+ server.computeOnServer(s -> find(s).orElseThrow().glideNote())
						+ "\"", t);
			}
			int wornDamage = chestDamage(server);
			int wornMax = maxDurability(server);
			CobbieEntity.Landing wornLanding = server.computeOnServer(s ->
					find(s).orElseThrow().lastLanding());
			if (!endedMidAir[0]) {
				throw new AssertionError("The wing ran out and he was still flagged as gliding while airborne");
			}
			if (wornDamage != wornMax - 1) {
				throw new AssertionError("The elytra ended at " + wornDamage + " of " + wornMax
						+ "; the game's own stop is one point before it breaks");
			}
			if (wornLanding == null || wornLanding.damage() <= 0) {
				throw new AssertionError("The wing ran out mid-air and the fall charged nothing; the game's "
						+ "own fall damage is the figure this proof is about");
			}
			System.out.println("[gametest] elytra worn wing: flag cleared mid-air, elytra " + wornDamage + " of "
					+ wornMax + ", the fall charged " + wornLanding.damage() + " for "
					+ String.format("%.2f", wornLanding.distance()) + " blocks (game figure "
					+ server.computeOnServer(s -> find(s).orElseThrow()
							.fallDamageFor(wornLanding.distance())) + ")");

			System.out.println("[gametest] elytra ok: 4 scenarios, game's flag and damage figures read back from "
					+ "the world");
		}
	}

	private static void buildTower(TestServerContext server, BlockPos base, int height) {
		server.computeOnServer(s -> {
			ServerLevel level = s.overworld();
			for (int y = base.getY(); y < base.getY() + height; y++) {
				level.setBlockAndUpdate(base.atY(y), Blocks.STONE.defaultBlockState());
			}
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					level.setBlockAndUpdate(base.offset(dx, height, dz), Blocks.STONE.defaultBlockState());
				}
			}
			return null;
		});
	}

	/** A healthy wing, rockets in the bag, full health, standing on the tower's cap. */
	private static void equipForFlight(TestServerContext server, BlockPos feet, int rockets) {
		server.computeOnServer(s -> {
			CobbieEntity cobbie = find(s).orElseThrow();
			cobbie.cancelTask("elytra test reset");
			cobbie.getNavigation().stop();
			cobbie.teleportTo(s.overworld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
					Set.of(), 0.0f, 0.0f, true);
			cobbie.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
			cobbie.setHealth(cobbie.getMaxHealth());
			cobbie.setDeltaMovement(0, 0, 0);
			give(cobbie, new ItemStack(Items.FIREWORK_ROCKET, rockets));
			return null;
		});
		// A teleport leaves him a fraction above the block, and the game's own start check would then
		// be right to fly him off the spot he was put on. Wait for his feet before any launch.
		try {
			server.waitFor(s -> find(s).map(CobbieEntity::onGround).orElse(false), 200);
		} catch (Throwable t) {
			throw new AssertionError("He never settled on the tower cap at " + feet, t);
		}
	}

	private static void give(CobbieEntity cobbie, ItemStack stack) {
		for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
			if (cobbie.getInventoryContainer().getItem(slot).isEmpty()) {
				cobbie.getInventoryContainer().setItem(slot, stack);
				return;
			}
		}
		throw new AssertionError("No empty bag slot for " + stack);
	}

	/** The companion in a wide box: the far glide puts the owner eighty blocks from the tower. */
	private static java.util.Optional<CobbieEntity> find(MinecraftServer server) {
		return CobbieTestSupport.cobbie(server, 200);
	}

	private static boolean rocketAttached(MinecraftServer server, CobbieEntity cobbie) {
		return !server.overworld()
				.getEntitiesOfClass(FireworkRocketEntity.class, cobbie.getBoundingBox().inflate(6))
				.stream().filter(f -> f.getOwner() == cobbie).toList().isEmpty();
	}

	private static int chestDamage(TestServerContext server) {
		return server.computeOnServer(s -> find(s).orElseThrow()
				.getItemBySlot(EquipmentSlot.CHEST).getDamageValue());
	}

	private static int maxDurability(TestServerContext server) {
		return server.computeOnServer(s -> find(s).orElseThrow()
				.getItemBySlot(EquipmentSlot.CHEST).getMaxDamage());
	}

	private static String where(TestServerContext server) {
		return server.computeOnServer(s -> find(s)
				.map(c -> String.format("(%.1f, %.1f, %.1f)", c.getX(), c.getY(), c.getZ())
						+ (c.isGliding() ? " fall-flying" : " not fall-flying"))
				.orElse("no cobbie"));
	}

	private static String describe(TestServerContext server) {
		return server.computeOnServer(s -> find(s)
				.map(c -> "note \"" + c.glideNote() + "\", health " + c.getHealth() + "/" + c.getMaxHealth()
						+ ", onGround=" + c.onGround() + ", canGlide=" + c.canGlideNow()
						+ ", velocity " + String.format("%.2f/%.2f/%.2f", c.getDeltaMovement().x,
						c.getDeltaMovement().y, c.getDeltaMovement().z))
				.orElse("no cobbie"));
	}
}
