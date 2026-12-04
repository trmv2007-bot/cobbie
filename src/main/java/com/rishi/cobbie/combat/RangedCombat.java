package com.rishi.cobbie.combat;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Fighting at range: the bow, the crossbow and the thrown trident, and the one rule that says when a
 * shot is the right answer instead of a swing.
 *
 * <h2>The game owns the shot</h2>
 * Every projectile here is the game's own. A bow shot is {@link BowItem#releaseUsing} on a real
 * {@code Player} — the actor {@link FakeActor} already stands in for the one thing a
 * {@code PathfinderMob} cannot be — at the game's own full-charge point, so the arrow's speed, damage,
 * crit and enchantments are the ones a player's shot carries. The crossbow is charged by
 * {@link CrossbowItem#onUseTick} on Cobbie himself: the item loads its own ammunition from
 * {@link CobbieEntity#getProjectile} and the charged payload lives in the stack's
 * {@code CHARGED_PROJECTILES} component, so a loaded crossbow survives a walk. The trident is the
 * game's {@link ThrownTrident}, owned by Cobbie, with Loyalty's own return flight. Nothing in this
 * class computes an arrow's damage or invents a projectile.
 *
 * <h2>What the actor is for, and what is written back</h2>
 * The lease is one call long, never held across ticks. The game changes the borrowed stack — a bow
 * loses durability, a trident is consumed — and the stack that comes back is written into Cobbie's
 * hand. Arrows are drawn by the game's own ammo search; the count the actor lost is the count taken
 * out of Cobbie's bag, in the same order the game searched it (offhand first, then the bag). A
 * projectile the actor spawned is re-owned to Cobbie by {@code Projectile#setOwner}, so the hit is
 * credited to him, his own arrow cannot hit him on the way out, and a Loyalty trident flies back to
 * him rather than to the actor.
 *
 * <h2>The rule</h2>
 * {@link #decide} is the only place that answers "shoot or swing", and it answers in this order: a
 * legal, living hostile he can see; a weapon with ammunition whose game-given range covers the
 * distance; then the two reasons not to shoot — it is close enough to hit, or the pathfinder can
 * walk him to it. A target he can reach is walked to and hit; a target he cannot reach, can see, and
 * has a shot at is shot. Animals are never shot: one he cannot reach is meat he cannot collect.
 */
public final class RangedCombat {

	/**
	 * The distance a thrown trident is worth throwing from.
	 *
	 * <p>The bow and the crossbow answer with their own {@code getDefaultProjectileRange} (15 and 8);
	 * the trident is not a {@code ProjectileWeaponItem}, so this is the one number stated here. It is
	 * thrown at 2.5 blocks a tick against the bow's 3.0 and has no sight to aim with, so it is given
	 * less than the bow's range rather than more.
	 */
	private static final int TRIDENT_RANGE = 10;

	/** How long a "shoot or swing" answer is reused before the pathfinder is asked again. */
	private static final int DECISION_TICKS = 20;

	/** How long a draw may overrun its charge before it is treated as stuck and dropped. */
	private static final int DRAW_GRACE_TICKS = 40;

	/** The whole rule: which weapon, if any, and the sentence saying why. */
	public record Decision(Weapon weapon, String why) {
		public boolean ranged() {
			return weapon != null;
		}
	}

	/** The three ranged weapons, in the order a player reaches for them. */
	public enum Weapon {
		BOW, CROSSBOW, TRIDENT
	}

	/** A look direction in Minecraft's own degrees. */
	public record Aim(float yaw, float pitch) {}

	/**
	 * One body's ranged state: the draw in progress, the last cached answer, and the tridents that
	 * have to come home.
	 */
	public static final class State {
		private Weapon weapon;
		private UUID target;
		private int readyTick;
		private int timeoutTick;
		private Decision decision;
		private UUID decisionTarget;
		private int decisionTick;
		private final Map<UUID, ItemStack> tridents = new LinkedHashMap<>();

		public boolean drawing() {
			return weapon != null;
		}

		public Weapon weapon() {
			return weapon;
		}

		public Set<UUID> trackedTridents() {
			return new LinkedHashSet<>(tridents.keySet());
		}

		public void track(UUID id, ItemStack pickup) {
			if (id != null) tridents.put(id, pickup == null ? ItemStack.EMPTY : pickup.copy());
		}

		private void clearDraw() {
			weapon = null;
			target = null;
			readyTick = 0;
			timeoutTick = 0;
		}

		private void forgetDecision() {
			decision = null;
			decisionTarget = null;
			decisionTick = 0;
		}
	}

	private RangedCombat() {}

	// ------------------------------------------------------------------
	// The rule
	// ------------------------------------------------------------------

	/**
	 * Whether he should shoot this target, and with what.
	 *
	 * <p>The expensive part is the pathfinder: a target he can walk to is a target he hits, so the
	 * question "is there a real path to it" is asked before any weapon is chosen. {@link #decideCached}
	 * reuses the answer for {@link #DECISION_TICKS} so a fight does not search the world twice a tick.
	 */
	public static Decision decide(CobbieEntity body, LivingEntity target) {
		if (body == null || target == null || !target.isAlive()) return new Decision(null, "nothing to shoot");
		if (!CobbieConfig.isCombatAllowed()) return new Decision(null, "combat is switched off");
		if (body.isRetreating()) return new Decision(null, "a retreat outranks a shot");
		if (!body.isLegalTarget(target)) return new Decision(null, "that target is off-limits");
		if (!(target instanceof Enemy)) {
			// A hunted animal has to be walked to and collected; a shot at one across a gap is meat
			// left on the far side.
			return new Decision(null, "an animal has to be reachable to be collected");
		}
		if (!body.hasLineOfSight(target)) return new Decision(null, "no line of fire");
		double distance = Math.sqrt(body.distanceToSqr(target));
		Weapon weapon = chooseWeapon(body, distance);
		if (weapon == null) return new Decision(null, "no ranged weapon with ammunition in range");
		if (body.isWithinMeleeAttackRange(target)) return new Decision(null, "close enough to hit");
		if (canWalkTo(body, target)) return new Decision(null, "a path to it exists, so he walks");
		return new Decision(weapon, weapon.name().toLowerCase(Locale.ROOT) + " at " + Math.round(distance) + " blocks");
	}

	/** The same answer, reused for {@link #DECISION_TICKS}. */
	public static Decision decideCached(CobbieEntity body, LivingEntity target) {
		State state = body.rangedState();
		if (target == null) return new Decision(null, "nothing to shoot");
		if (state.decision != null && target.getUUID().equals(state.decisionTarget)
				&& body.tickCount - state.decisionTick < DECISION_TICKS) {
			return state.decision;
		}
		Decision answer = decide(body, target);
		state.decision = answer;
		state.decisionTarget = target.getUUID();
		state.decisionTick = body.tickCount;
		return answer;
	}

	/**
	 * Whether walking gets him into the game's own attack range.
	 *
	 * <p>A path that merely exists is not enough: a path can end at the foot of a wall while the target
	 * stands on top of it, and the first version of this rule called that reachable and walked him into
	 * the wall. So the path's end node is the stance, and the question is whether the game's
	 * {@code AttackRange} for the item in his hand reaches the target from there — the same figure
	 * {@link #trySwingAt} will use when he arrives.
	 */
	private static boolean canWalkTo(CobbieEntity body, LivingEntity target) {
		Path path;
		try {
			path = body.getNavigation().createPath(target, 1);
		} catch (RuntimeException ignored) {
			// An unloaded target or a level without a navigator is not "unreachable"; it is "not yet".
			return false;
		}
		if (path == null) return false;
		Node end = path.getEndNode();
		if (end == null) return false;
		double eyeHeight = body.getEyeY() - body.getY();
		Vec3 eye = new Vec3(end.x + 0.5, end.y + eyeHeight, end.z + 0.5);
		AttackRange range = body.getAttackRangeWith(body.getMainHandItem());
		double reach = range.effectiveMaxRange(body) + range.hitboxMargin();
		return Math.sqrt(target.getBoundingBox().distanceToSqr(eye)) <= reach;
	}

	/**
	 * The weapon he would use at this distance: a loaded crossbow first (it is a shot already paid
	 * for), then a bow, then an unloaded crossbow, then a loyal trident. The bow outranks an unloaded
	 * crossbow because the game's draw is 20 ticks against the crossbow's 25, and a trident is last
	 * because it leaves his hand.
	 */
	private static Weapon chooseWeapon(CobbieEntity body, double distance) {
		if (distance > BowItem.DEFAULT_RANGE && distance > CrossbowItem.DEFAULT_RANGE && distance > TRIDENT_RANGE) {
			return null;
		}
		if (distance <= CrossbowItem.DEFAULT_RANGE && hasCrossbow(body, true)) return Weapon.CROSSBOW;
		if (distance <= BowItem.DEFAULT_RANGE && hasBowWithAmmo(body)) return Weapon.BOW;
		if (distance <= CrossbowItem.DEFAULT_RANGE && hasCrossbow(body, false)) return Weapon.CROSSBOW;
		if (distance <= TRIDENT_RANGE && hasThrowableTrident(body)) return Weapon.TRIDENT;
		return null;
	}

	private static boolean hasBowWithAmmo(CobbieEntity body) {
		return !findWeapon(body, Weapon.BOW).isEmpty();
	}

	private static boolean hasCrossbow(CobbieEntity body, boolean charged) {
		for (ItemStack stack : everyStack(body)) {
			if (!(stack.getItem() instanceof CrossbowItem)) continue;
			if (charged && CrossbowItem.isCharged(stack)) return true;
			if (!charged && !CrossbowItem.isCharged(stack) && !body.getProjectile(stack).isEmpty()) return true;
		}
		return false;
	}

	private static boolean hasThrowableTrident(CobbieEntity body) {
		return !findWeapon(body, Weapon.TRIDENT).isEmpty();
	}

	/**
	 * Why this trident cannot be thrown, or null when it can.
	 *
	 * <p>Two refusals, both the game's: a thrown trident without Loyalty is a weapon a mob can never
	 * pick back up ({@code AbstractArrow.playerTouch} is a {@code Player} method), and a Riptide trident
	 * is never thrown at all — the game's only Riptide path is a player's spin attack, which is
	 * {@code Player#startAutoSpinAttack}. The dry case is the one a person notices: the game refuses
	 * Riptide unless the thrower is in water or rain, and so does this.
	 */
	public static String tridentRefusal(CobbieEntity body, ItemStack stack) {
		if (stack == null || !(stack.getItem() instanceof TridentItem)) return "that is not a trident";
		float riptide = EnchantmentHelper.getTridentSpinAttackStrength(stack, body);
		if (riptide > 0.0f) {
			return body.isInWaterOrRain()
					? "a riptide trident's only use is a player's spin attack, and I am not one"
					: "the game refuses a riptide trident unless I am wet, and I am not";
		}
		int loyalty = loyaltyOf(body, stack);
		if (loyalty <= 0) return "thrown without loyalty, I would never get it back";
		return null;
	}

	private static int loyaltyOf(CobbieEntity body, ItemStack stack) {
		if (!(body.level() instanceof ServerLevel level)) return 0;
		return EnchantmentHelper.getTridentReturnToOwnerAcceleration(level, stack, body);
	}

	/** Whether a release at this many ticks is the game's full charge for this bow. */
	public static boolean chargeIsFull(ItemStack bow, int ticksHeld) {
		return bow != null && !bow.isEmpty() && ticksHeld >= fullDrawTicks(bow);
	}

	/**
	 * The game's own charge time: the first tick at which {@link BowItem#getPowerForTime} reaches 1.0.
	 *
	 * <p>Twenty ticks in 26.3, but it is read from the curve rather than written here, so a bow whose
	 * draw the game changes is drawn for the game's new time. Power changes the arrow's damage through
	 * the weapon, not this curve.
	 */
	public static int fullDrawTicks(ItemStack bow) {
		for (int ticks = 1; ticks <= 200; ticks++) {
			if (BowItem.getPowerForTime(ticks) >= 1.0f) return ticks;
		}
		return BowItem.MAX_DRAW_DURATION;
	}

	/** The ticks the game needs to charge this weapon for this body. */
	private static int chargeTicks(ItemStack stack, CobbieEntity body) {
		if (stack.getItem() instanceof CrossbowItem) return CrossbowItem.getChargeDuration(stack, body);
		if (stack.getItem() instanceof TridentItem) return TridentItem.THROW_THRESHOLD_TIME;
		return fullDrawTicks(stack);
	}

	// ------------------------------------------------------------------
	// The draw
	// ------------------------------------------------------------------

	/**
	 * One tick of a ranged attack. Starts a draw if none is running and the rule says to, and fires
	 * when the game's own charge is complete.
	 *
	 * @return whether a shot left his hands this tick
	 */
	public static boolean tick(CobbieEntity body, LivingEntity target) {
		if (!(body.level() instanceof ServerLevel level) || target == null) return false;
		State state = body.rangedState();
		if (!state.drawing()) {
			Decision decision = decideCached(body, target);
			if (!decision.ranged() || !begin(body, target, decision.weapon())) {
				state.forgetDecision();
				return false;
			}
		}
		if (!target.getUUID().equals(state.target) || !target.isAlive()
				|| !body.isLegalTarget(target) || body.isRetreating() || !body.hasLineOfSight(target)) {
			cancel(body);
			return false;
		}
		// The head follows what the body is about to shoot; the arrow leaves from the aimed actor.
		body.getLookControl().setLookAt(target, 30.0f, 30.0f);
		// A crossbow is ready when the item says it is charged, not when the tick count says so: the
		// game's own tick loads it on the first update after the charge duration, one tick past the
		// figure {@link CrossbowItem#getChargeDuration} returns.
		if (state.weapon == Weapon.CROSSBOW) {
			if (!CrossbowItem.isCharged(body.getMainHandItem())) {
				if (body.tickCount > state.timeoutTick) cancel(body);
				return false;
			}
		} else if (body.tickCount < state.readyTick) {
			return false;
		}
		if (body.tickCount > state.timeoutTick) {
			cancel(body);
			return false;
		}
		return release(body, level, target, state);
	}

	/** Start drawing the chosen weapon: the game's use animation on his own body, then the charge. */
	private static boolean begin(CobbieEntity body, LivingEntity target, Weapon weapon) {
		ItemStack stack = holdWeapon(body, weapon);
		if (stack.isEmpty()) return false;
		State state = body.rangedState();
		if (weapon == Weapon.TRIDENT) {
			if (tridentRefusal(body, stack) != null) return false;
		} else if (weapon == Weapon.BOW) {
			if (body.getProjectile(stack).isEmpty()) return false;
		} else if (!CrossbowItem.isCharged(stack) && body.getProjectile(stack).isEmpty()) {
			return false;
		}
		// The game fires a loaded crossbow from a fresh use, not from the end of its charge. A charge
		// already in the stack is a shot waiting on the decision, so it skips the twenty-five ticks.
		if (weapon == Weapon.CROSSBOW && CrossbowItem.isCharged(stack)) {
			state.weapon = weapon;
			state.target = target.getUUID();
			state.readyTick = body.tickCount;
			state.timeoutTick = body.tickCount + DRAW_GRACE_TICKS;
			return true;
		}
		// A raised shield is a use of its own: the game's one-use-at-a-time rule means the bow has to
		// wait. The ranged target is, by the rule above, one he cannot walk to, so the shield goes down.
		if (body.isUsingItem()) body.stopUsingItem();
		body.startUsingItem(InteractionHand.MAIN_HAND);
		if (!body.isUsingItem()) return false;   // the item refused the use (a breaking trident, a modded gate)
		state.weapon = weapon;
		state.target = target.getUUID();
		state.readyTick = body.tickCount + chargeTicks(stack, body);
		state.timeoutTick = state.readyTick + DRAW_GRACE_TICKS;
		return true;
	}

	/** Fire (or throw) once the charge is complete, through the game's own release path. */
	private static boolean release(CobbieEntity body, ServerLevel level, LivingEntity target, State state) {
		ItemStack stack = body.getMainHandItem();
		if (stack.isEmpty()) {
			cancel(body);
			return false;
		}
		if (state.weapon == Weapon.BOW && !chargeIsFull(stack, body.getTicksUsingItem())) {
			cancel(body);
			return false;
		}
		if (state.weapon == Weapon.CROSSBOW) {
			// onUseTick loaded it; ending the load must not fire it through his own body, because the
			// shot leaves through the aimed actor instead. The charge lives in the stack, not the use.
			body.stopUsingItem();
			stack = body.getMainHandItem();
			if (!CrossbowItem.isCharged(stack)) {
				cancel(body);
				return false;
			}
		} else {
			body.stopUsingItem();
			stack = body.getMainHandItem();
		}
		boolean fired = state.weapon == Weapon.TRIDENT
				? throwTrident(body, level, target, stack, state)
				: shoot(body, level, target, stack, state.weapon, state);
		state.clearDraw();
		state.forgetDecision();
		return fired;
	}

	/** A bow shot or a crossbow shot: the actor's hand, the game's release, the game's arrow. */
	private static boolean shoot(CobbieEntity body, ServerLevel level, LivingEntity target,
			ItemStack weapon, Weapon kind, State state) {
		Predicate<ItemStack> ammo = null;
		if (kind == Weapon.BOW && weapon.getItem() instanceof ProjectileWeaponItem pw) {
			ammo = pw.getAllSupportedProjectiles();
		}
		ItemStack off = body.getOffhandItem();
		try (FakeActor.Lease lease = FakeActor.lease(body, level, weapon, off, null)) {
			FakePlayer actor = lease.actor();
			// The stack the game changes must be the one in the borrowed hand, not a second copy: the
			// durability a shot costs and the trident a throw consumes are written back from there.
			ItemStack held = actor.getMainHandItem();
			Aim aim = aimAt(actor.getEyePosition(), aimPoint(target), speedOf(kind, held), gravityOf(held));
			lease.aim(aim.yaw(), aim.pitch());
			if (kind == Weapon.BOW && ammo != null) {
				List<ItemStack> staged = new java.util.ArrayList<>();
				for (ItemStack stack : bagStacks(body)) {
					if (staged.size() >= 3) break;
					if (!stack.isEmpty() && ammo.test(stack)) staged.add(stack.copy());
				}
				lease.stageAmmo(staged);
				if (lease.ammoCount(ammo) == 0) return false;
			}
			int ammoBefore = ammo == null ? 0 : lease.ammoCount(ammo);
			Set<UUID> before = projectileIds(level);
			boolean released;
			if (kind == Weapon.BOW) {
				int remaining = held.getUseDuration(actor) - fullDrawTicks(held);
				released = held.getItem().releaseUsing(held, level, actor, remaining);
			} else {
				float power = crossbowPower(held);
				CrossbowItem performer = (CrossbowItem) held.getItem();
				performer.performShooting(level, actor, InteractionHand.MAIN_HAND, held, power, 1.0f, null);
				released = true;
			}
			ItemStack remaining = lease.remainingMainHand();
			int consumed = ammo == null ? 0 : Math.max(0, ammoBefore - lease.ammoCount(ammo));
			if (!released) return false;
			List<Projectile> spawned = newProjectiles(level, before, body);
			if (spawned.isEmpty()) return false;
			for (Projectile projectile : spawned) projectile.setOwner(body);
			body.setItemInHand(InteractionHand.MAIN_HAND, remaining);
			if (consumed > 0) takeAmmo(body, ammo, consumed);
			Cobbie.LOGGER.info("Cobbie shot {} projectile(s) with a {} at {} blocks ({} ammunition)",
					spawned.size(), kind, Math.round(Math.sqrt(body.distanceToSqr(target))), consumed);
			return true;
		} catch (RuntimeException failure) {
			Cobbie.LOGGER.warn("Cobbie's {} shot went wrong: {}", kind, failure.toString());
			return false;
		}
	}

	/** The trident: the game's {@link ThrownTrident}, owned by Cobbie so Loyalty returns to him. */
	private static boolean throwTrident(CobbieEntity body, ServerLevel level, LivingEntity target,
			ItemStack weapon, State state) {
		String refusal = tridentRefusal(body, weapon);
		if (refusal != null) return false;
		ItemStack off = body.getOffhandItem();
		try (FakeActor.Lease lease = FakeActor.lease(body, level, weapon, off, null)) {
			FakePlayer actor = lease.actor();
			ItemStack held = actor.getMainHandItem();
			Aim aim = aimAt(actor.getEyePosition(), aimPoint(target), 2.5, 0.05);
			lease.aim(aim.yaw(), aim.pitch());
			Set<UUID> before = projectileIds(level);
			int remaining = held.getUseDuration(actor) - TridentItem.THROW_THRESHOLD_TIME;
			boolean released = held.getItem().releaseUsing(held, level, actor, remaining);
			ItemStack left = lease.remainingMainHand();
			if (!released) return false;
			List<Projectile> spawned = newProjectiles(level, before, body);
			if (spawned.isEmpty()) return false;
			for (Projectile projectile : spawned) {
				projectile.setOwner(body);
				if (projectile instanceof ThrownTrident trident) {
					state.track(trident.getUUID(), trident.getPickupItemStackOrigin());
				}
			}
			body.setItemInHand(InteractionHand.MAIN_HAND, left);
			Cobbie.LOGGER.info("Cobbie threw a trident at {} blocks, {} projectile(s)",
					Math.round(Math.sqrt(body.distanceToSqr(target))), spawned.size());
			return true;
		} catch (RuntimeException failure) {
			Cobbie.LOGGER.warn("Cobbie's trident throw went wrong: {}", failure.toString());
			return false;
		}
	}

	/** Stop a draw without spending anything. A loaded crossbow stays loaded, as it does for a player. */
	public static void cancel(CobbieEntity body) {
		if (body == null) return;
		State state = body.rangedState();
		if (state.drawing() && body.isUsingItem() && body.getUsedItemHand() == InteractionHand.MAIN_HAND) {
			body.stopUsingItem();
		}
		state.clearDraw();
		state.forgetDecision();
	}

	/** Whether a ranged draw is in progress, so no swing may start. */
	public static boolean isDrawing(CobbieEntity body) {
		return body != null && body.rangedState().drawing();
	}

	// ------------------------------------------------------------------
	// The tridents that have to come home
	// ------------------------------------------------------------------

	/**
	 * Give a returned trident back into his bag.
	 *
	 * <p>The game returns a loyal trident to its owner and, when that owner is not a player, discards it
	 * at his body ({@code ThrownTrident#tick}'s non-player branch). Only a player would then find it in
	 * their inventory through {@code playerTouch}, so the item is put back here, where a companion's bag
	 * lives. The pickup stack is the one the game recorded on the trident, durability and enchantments
	 * included.
	 */
	public static void tickInFlight(CobbieEntity body) {
		State state = body.rangedState();
		if (state.tridents.isEmpty() || !(body.level() instanceof ServerLevel level)) return;
		Iterator<Map.Entry<UUID, ItemStack>> it = state.tridents.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, ItemStack> entry = it.next();
			Entity found = level.getEntity(entry.getKey());
			if (found == null) continue;   // its chunk is not loaded: it is not gone, and loyalty will still fly it home
			if (!(found instanceof ThrownTrident trident)) {
				it.remove();
				continue;
			}
			if (entry.getValue().isEmpty()) entry.setValue(trident.getPickupItemStackOrigin().copy());
			double distance = trident.distanceToSqr(body);
			boolean returned = trident.isRemoved() || (trident.isNoPhysics() && distance <= 4.0);
			if (!returned) continue;
			ItemStack stack = entry.getValue().isEmpty()
					? new ItemStack(Items.TRIDENT) : entry.getValue().copy();
			if (!trident.isRemoved()) trident.discard();
			if (!body.addItem(stack) && body.level() instanceof ServerLevel world) {
				body.spawnAtLocation(world, stack, 0.2f);
			}
			it.remove();
		}
	}

	// ------------------------------------------------------------------
	// Aim
	// ------------------------------------------------------------------

	/**
	 * The pitch that puts a projectile of this speed on that point, on the game's gravity.
	 *
	 * <p>The low arc, from the continuous solution; the game applies 0.05 a tick to an arrow and a
	 * trident, and the drag it also applies is small enough over these ranges that the difference is
	 * inside a body. A player aims by eye; this is the same correction a player learns.
	 */
	public static Aim aimAt(Vec3 from, Vec3 to, double speed, double gravity) {
		double dx = to.x - from.x;
		double dy = to.y - from.y;
		double dz = to.z - from.z;
		double flat = Math.sqrt(dx * dx + dz * dz);
		float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		if (flat < 1.0e-6) return new Aim(0.0f, (float) (dy >= 0.0 ? -90.0 : 90.0));
		if (gravity <= 1.0e-9 || speed <= 0.0) {
			return new Aim(yaw, (float) (-Math.toDegrees(Math.atan2(dy, flat))));
		}
		double v2 = speed * speed;
		double discriminant = v2 * v2 - gravity * (gravity * flat * flat + 2.0 * dy * v2);
		if (discriminant < 0.0) {
			return new Aim(yaw, (float) (-Math.toDegrees(Math.atan2(dy, flat))));
		}
		double tangent = (v2 - Math.sqrt(discriminant)) / (gravity * flat);
		return new Aim(yaw, (float) (-Math.toDegrees(Math.atan(tangent))));
	}

	/** Where a shot is aimed: the middle of what a body presents, not its eyes and not its feet. */
	private static Vec3 aimPoint(LivingEntity target) {
		return new Vec3(target.getX(), target.getY() + target.getBbHeight() * 0.55, target.getZ());
	}

	private static double speedOf(Weapon kind, ItemStack weapon) {
		return switch (kind) {
			case BOW -> 3.0 * BowItem.getPowerForTime(fullDrawTicks(weapon));
			case CROSSBOW -> crossbowPower(weapon);
			case TRIDENT -> 2.5;
		};
	}

	private static double gravityOf(ItemStack weapon) {
		if (weapon.getItem() instanceof CrossbowItem && chargedFirework(weapon)) return 0.0;
		return 0.05;
	}

	private static float crossbowPower(ItemStack weapon) {
		return chargedFirework(weapon) ? 1.6f : 3.15f;
	}

	private static boolean chargedFirework(ItemStack weapon) {
		ChargedProjectiles charged = weapon.getOrDefault(DataComponents.CHARGED_PROJECTILES,
				ChargedProjectiles.EMPTY);
		return charged.contains(Items.FIREWORK_ROCKET);
	}

	// ------------------------------------------------------------------
	// Stacks and ammunition
	// ------------------------------------------------------------------

	/** Every stack he can fire from: his hand, his offhand and his bag. */
	private static List<ItemStack> everyStack(CobbieEntity body) {
		List<ItemStack> stacks = new java.util.ArrayList<>();
		stacks.add(body.getMainHandItem());
		stacks.add(body.getOffhandItem());
		stacks.addAll(bagStacks(body));
		return stacks;
	}

	private static List<ItemStack> bagStacks(CobbieEntity body) {
		List<ItemStack> stacks = new java.util.ArrayList<>();
		for (int slot = 0; slot < body.getInventoryContainer().getContainerSize(); slot++) {
			stacks.add(body.getInventoryContainer().getItem(slot));
		}
		return stacks;
	}

	/** The stack he would fire this weapon with, or empty when he has none. */
	private static ItemStack findWeapon(CobbieEntity body, Weapon weapon) {
		for (ItemStack stack : everyStack(body)) {
			if (stack.isEmpty()) continue;
			switch (weapon) {
				case BOW -> {
					if (stack.getItem() instanceof BowItem && !body.getProjectile(stack).isEmpty()) return stack;
				}
				case CROSSBOW -> {
					if (stack.getItem() instanceof CrossbowItem
							&& (CrossbowItem.isCharged(stack) || !body.getProjectile(stack).isEmpty())) return stack;
				}
				case TRIDENT -> {
					if (stack.getItem() instanceof TridentItem && tridentRefusal(body, stack) == null) return stack;
				}
			}
		}
		return ItemStack.EMPTY;
	}

	/** Put the chosen weapon in his main hand, returning the stack that is there now to the bag. */
	private static ItemStack holdWeapon(CobbieEntity body, Weapon weapon) {
		ItemStack hand = body.getMainHandItem();
		if (!hand.isEmpty() && matches(body, weapon, hand)) return hand;
		for (int slot = 0; slot < body.getInventoryContainer().getContainerSize(); slot++) {
			ItemStack candidate = body.getInventoryContainer().getItem(slot);
			if (candidate.isEmpty() || !matches(body, weapon, candidate)) continue;
			ItemStack taken = candidate.copy();
			body.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
			body.setItemInHand(InteractionHand.MAIN_HAND, taken);
			if (!hand.isEmpty()) body.addItem(hand);
			return taken;
		}
		return ItemStack.EMPTY;
	}

	private static boolean matches(CobbieEntity body, Weapon weapon, ItemStack stack) {
		return switch (weapon) {
			case BOW -> stack.getItem() instanceof BowItem && !body.getProjectile(stack).isEmpty();
			case CROSSBOW -> stack.getItem() instanceof CrossbowItem
					&& (CrossbowItem.isCharged(stack) || !body.getProjectile(stack).isEmpty());
			case TRIDENT -> stack.getItem() instanceof TridentItem && tridentRefusal(body, stack) == null;
		};
	}

	/**
	 * Take the arrows the game says it used out of his bag, in the order the game searched: the offhand
	 * first, then the bag.
	 */
	private static void takeAmmo(CobbieEntity body, Predicate<ItemStack> filter, int amount) {
		if (filter == null || amount <= 0) return;
		int left = amount;
		ItemStack off = body.getOffhandItem();
		if (!off.isEmpty() && filter.test(off)) {
			int take = Math.min(off.getCount(), left);
			off.shrink(take);
			left -= take;
			if (off.isEmpty()) body.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
		}
		for (int slot = 0; slot < body.getInventoryContainer().getContainerSize() && left > 0; slot++) {
			ItemStack stack = body.getInventoryContainer().getItem(slot);
			if (stack.isEmpty() || !filter.test(stack)) continue;
			int take = Math.min(stack.getCount(), left);
			stack.shrink(take);
			left -= take;
			if (stack.isEmpty()) body.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
		}
		if (left > 0) {
			Cobbie.LOGGER.warn("Cobbie's shot used {} ammunition but only {} were found in his bag", amount, amount - left);
		}
	}

	// ------------------------------------------------------------------
	// Projectiles
	// ------------------------------------------------------------------

	private static Set<UUID> projectileIds(ServerLevel level) {
		Set<UUID> ids = new LinkedHashSet<>();
		for (Entity entity : level.getAllEntities()) {
			if (entity instanceof Projectile) ids.add(entity.getUUID());
		}
		return ids;
	}

	private static List<Projectile> newProjectiles(ServerLevel level, Set<UUID> before, CobbieEntity body) {
		List<Projectile> found = new java.util.ArrayList<>();
		for (Entity entity : level.getAllEntities()) {
			if (!(entity instanceof Projectile projectile)) continue;
			if (before.contains(entity.getUUID())) continue;
			if (entity.distanceToSqr(body) > 256.0) continue;
			found.add(projectile);
		}
		return found;
	}
}
