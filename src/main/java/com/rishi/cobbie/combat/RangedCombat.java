package com.rishi.cobbie.combat;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.throwableitemprojectile.AbstractThrownPotion;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEgg;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownLingeringPotion;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.EggItem;
import net.minecraft.world.item.EnderpearlItem;
import net.minecraft.world.item.ExperienceBottleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.LingeringPotionItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.SnowballItem;
import net.minecraft.world.item.SplashPotionItem;
import net.minecraft.world.item.ThrowablePotionItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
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
 *
 * <h2>Throwables are the same rule, not a second one</h2>
 * A snowball, an egg, a potion, an ender pearl and an experience bottle are thrown through the same
 * decision, the same {@link FakeActor} lease and the same projectile re-owning as the three weapons.
 * What they are not is a second ranged system: a throwable is chosen only when no bow, crossbow or
 * trident can take the shot, and each kind carries the one reason it is worth an item:
 *
 * <ul>
 *   <li><b>A snowball or an egg is a cheap knockback.</b> It is thrown at a hostile he cannot reach,
 *       within the half-second its own 1.5-blocks-a-tick flight takes, and only when no arrow weapon
 *       with ammunition covers the target. A knockback is the whole effect: an egg's chicken roll is a
 *       reminder that it is not a weapon.</li>
 *   <li><b>A splash or lingering potion is support, never an attack of opportunity.</b> A healing one
 *       goes at a hurt owner, before anything is thrown at a mob. A harming one goes at a hostile that
 *       the game's own splash radius cannot reach from him or the owner — the same refusal the hazard
 *       guard makes, because a harming potion hurts whoever stands in it, the owner included.</li>
 *   <li><b>An ender pearl is a way to move, not to hit.</b> He throws one only when the navigator's
 *       own path to his owner ends short of the owner — a way that does not exist — and the arc lands
 *       him at the owner's side. A pearl at a mob is not an attack; it would only put him inside it.</li>
 *   <li><b>An experience bottle is a gift with a use.</b> He throws one to the owner only when the
 *       owner carries damaged gear with Mending, because that is what the experience would mend.</li>
 * </ul>
 *
 * <p>The physics of each is the game's, read back from the projectile the item itself makes: the
 * spawn speed from that projectile's own velocity, the gravity from its own {@code getGravity}, the
 * drag from {@code ThrowableProjectile}. The arc is solved with {@link BallisticAim}, which simulates
 * that tick order; the closed form {@link #aimAt} is kept for the three weapons, where five ticks of
 * flight make drag irrelevant, and it was measured against the simulation before that split was made.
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

	/**
	 * How far a cheap knockback is still worth an item.
	 *
	 * <p>The game's own throw gives a snowball 1.5 blocks a tick, which carries it much further than
	 * this; the limit is not physics but the fight. Twelve blocks is under half a second of flight for
	 * the snowball and the egg, so the knockback lands while the body is still where it was aimed at.
	 * Past that he would be spending an item to be noticed.
	 */
	private static final int KNOCKBACK_RANGE = 12;

	/**
	 * The pace a person throws at: one item every half second, not one a tick.
	 *
	 * <p>A bow's draw is its own pace and a crossbow's charge is its own, but a throwable leaves on
	 * the click, so without this the first three snowballs were gone in three ticks. Ten ticks is the
	 * gap between two deliberate throws, and it also lets the last one land before the next decision
	 * is made about the same body.
	 */
	private static final int THROW_COOLDOWN_TICKS = 10;

	/** How long he waits before a second pearl for the same blocked way. */
	private static final int PEARL_COOLDOWN_TICKS = 100;

	/** How long he waits before offering the owner another experience bottle. */
	private static final int GIFT_COOLDOWN_TICKS = 200;

	/**
	 * How hurt the owner has to be before a splash healing potion outranks a shot.
	 *
	 * <p>Two fifths of his own maximum, which is the 8-of-20 line he uses before drinking one himself
	 * ({@code Hunger.DRINK_AT_HEALTH}). Expressed as a fraction so it is the same policy on a body
	 * whose maximum is not twenty.
	 */
	private static final float OWNER_HEAL_FRACTION = 0.4f;

	/**
	 * The game's own throw speed for an experience bottle.
	 *
	 * <p>The other five throwables expose their speed as a public {@code PROJECTILE_SHOOT_POWER};
	 * {@code ExperienceBottleItem.use} passes 0.7 as a literal. This is that literal, and the throw
	 * path re-reads the speed from the projectile the game makes, so a change there still wins.
	 */
	private static final double EXPERIENCE_BOTTLE_SPEED = 0.7;

	/** How long a "shoot or swing" answer is reused before the pathfinder is asked again. */
	private static final int DECISION_TICKS = 20;

	/** How long a draw may overrun its charge before it is treated as stuck and dropped. */
	private static final int DRAW_GRACE_TICKS = 40;

	/**
	 * The whole rule: which weapon or throwable, at what, and the sentence saying why.
	 *
	 * <p>{@code stack} is the exact item a throw would spend (a potion's contents decide whether it
	 * heals or harms, so the kind alone is not enough). It is empty for the three weapons, whose stack
	 * is found by kind. {@code aim} is set only when the throw is at the owner rather than at
	 * {@code target}: a hurt owner outranks a shot, and the aim is then not the thing being fought.
	 */
	public record Decision(Weapon weapon, Throwable throwable, ItemStack stack, UUID aim, String why) {
		public boolean ranged() {
			return weapon != null || throwable != null;
		}
	}

	/** The three ranged weapons, in the order a player reaches for them. */
	public enum Weapon {
		BOW, CROSSBOW, TRIDENT
	}

	/**
	 * The throwables, classified by the item the game says they are. Nothing is thrown by name here:
	 * the class is the game's own item class, so a modded item that is a {@code SnowballItem} throws
	 * like a snowball and a drinkable potion does not become a throwable one.
	 */
	public enum Throwable {
		SNOWBALL, EGG, ENDER_PEARL, SPLASH_POTION, LINGERING_POTION, EXPERIENCE_BOTTLE;

		public static Throwable of(ItemStack stack) {
			if (stack == null || stack.isEmpty()) return null;
			if (stack.getItem() instanceof SnowballItem) return SNOWBALL;
			if (stack.getItem() instanceof EggItem) return EGG;
			if (stack.getItem() instanceof EnderpearlItem) return ENDER_PEARL;
			if (stack.getItem() instanceof SplashPotionItem) return SPLASH_POTION;
			if (stack.getItem() instanceof LingeringPotionItem) return LINGERING_POTION;
			if (stack.getItem() instanceof ExperienceBottleItem) return EXPERIENCE_BOTTLE;
			return null;
		}

		/** Whether the item is a potion whose contents decide what it does. */
		public boolean potion() {
			return this == SPLASH_POTION || this == LINGERING_POTION;
		}
	}

	/** A look direction in Minecraft's own degrees. */
	public record Aim(float yaw, float pitch) {}

	/**
	 * One body's ranged state: the draw in progress, the last cached answer, and the tridents that
	 * have to come home.
	 */
	public static final class State {
		private Weapon weapon;
		private Throwable throwable;
		private ItemStack throwStack = ItemStack.EMPTY;
		private UUID target;
		private boolean support;
		private int readyTick;
		private int timeoutTick;
		private int nextThrowTick;
		private int nextPearlTick;
		private int nextGiftTick;
		private Decision decision;
		private UUID decisionTarget;
		private int decisionTick;
		private final Map<UUID, ItemStack> tridents = new LinkedHashMap<>();

		public boolean drawing() {
			return weapon != null || throwable != null;
		}

		public Weapon weapon() {
			return weapon;
		}

		public Throwable throwable() {
			return throwable;
		}

		public Set<UUID> trackedTridents() {
			return new LinkedHashSet<>(tridents.keySet());
		}

		public void track(UUID id, ItemStack pickup) {
			if (id != null) tridents.put(id, pickup == null ? ItemStack.EMPTY : pickup.copy());
		}

		private void clearDraw() {
			weapon = null;
			throwable = null;
			throwStack = ItemStack.EMPTY;
			target = null;
			support = false;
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
		if (body == null || target == null || !target.isAlive()) return none("nothing to shoot");
		if (!CobbieConfig.isCombatAllowed()) return none("combat is switched off");
		if (body.isRetreating()) return none("a retreat outranks a shot");
		if (!body.isLegalTarget(target)) return none("that target is off-limits");
		if (!(target instanceof Enemy)) {
			// A hunted animal has to be walked to and collected; a shot at one across a gap is meat
			// left on the far side.
			return none("an animal has to be reachable to be collected");
		}
		// A hurt owner outranks anything aimed at the mob: the potion is support, and it is thrown
		// before the fight continues. This is the same rule's first clause, not a separate behaviour.
		Decision support = healingForOwner(body);
		if (support != null) return support;
		if (!body.hasLineOfSight(target)) return none("no line of fire");
		double distance = Math.sqrt(body.distanceToSqr(target));
		// The reasons not to shoot are asked once, before either a weapon or a throwable is chosen:
		// close enough to hit, or a stance the pathfinder can actually reach.
		if (body.isWithinMeleeAttackRange(target)) return none("close enough to hit");
		if (canWalkTo(body, target)) return none("a path to it exists, so he walks");
		Weapon weapon = chooseWeapon(body, distance);
		if (weapon != null) {
			return new Decision(weapon, null, ItemStack.EMPTY, null,
					weapon.name().toLowerCase(Locale.ROOT) + " at " + Math.round(distance) + " blocks");
		}
		// No weapon can take it. A throwable can only be one of the four reasons above, and each one
		// is checked at the game's own reach rather than a table of ranges.
		Decision thrown = chooseThrowable(body, target, distance);
		return thrown != null ? thrown : none("no ranged weapon with ammunition in range");
	}

	private static Decision none(String why) {
		return new Decision(null, null, ItemStack.EMPTY, null, why);
	}

	/**
	 * A splash healing potion for a hurt owner, or null.
	 *
	 * <p>The potion is aimed at the owner, not thrown at his feet by guesswork: the same arc solver
	 * lands it on his body, and the game's own splash applies the effect to every living thing within
	 * four blocks of the break. A potion that would not reach him is not offered, and a healing potion
	 * is never thrown at a mob — a splash heals whoever it lands on, the zombie included.
	 */
	private static Decision healingForOwner(CobbieEntity body) {
		ServerPlayer owner = body.owner();
		if (owner == null || owner.level() != body.level() || !owner.isAlive()) return null;
		if (owner.getHealth() > owner.getMaxHealth() * OWNER_HEAL_FRACTION) return null;
		if (!body.hasLineOfSight(owner)) return null;
		ItemStack potion = findPotion(body, Throwable.SPLASH_POTION, true);
		if (potion.isEmpty()) return null;
		Vec3 at = aimPoint(owner);
		if (!canThrow(body, potion, Throwable.SPLASH_POTION, at)) return null;
		return new Decision(null, Throwable.SPLASH_POTION, potion.copy(), owner.getUUID(),
				"a splash healing potion for the owner at " + Math.round(owner.getHealth()) + " health");
	}

	/**
	 * The throwable worth spending on this hostile, in the order of what it costs: a snowball, then an
	 * egg, then a harming potion. A pearl and an experience bottle are never thrown at a mob — they are
	 * a way to move and a gift, and both are thrown elsewhere in this class.
	 */
	private static Decision chooseThrowable(CobbieEntity body, LivingEntity target, double distance) {
		if (!(body.level() instanceof ServerLevel)) return null;
		Vec3 at = aimPoint(target);
		if (distance <= KNOCKBACK_RANGE) {
			ItemStack snowball = findThrowable(body, Throwable.SNOWBALL);
			if (!snowball.isEmpty() && canThrow(body, snowball, Throwable.SNOWBALL, at)) {
				return new Decision(null, Throwable.SNOWBALL, snowball.copy(), null,
						"a snowball for the knockback at " + Math.round(distance) + " blocks");
			}
			ItemStack egg = findThrowable(body, Throwable.EGG);
			if (!egg.isEmpty() && canThrow(body, egg, Throwable.EGG, at)) {
				return new Decision(null, Throwable.EGG, egg.copy(), null,
						"an egg for the knockback at " + Math.round(distance) + " blocks");
			}
		}
		// The game's own inversion: instant damage heals the undead. A harming potion at a zombie is
		// an item spent making it healthier, so the whole potion branch is refused for one.
		if (target.isInvertedHealAndHarm()) return null;
		// A potion is the last throw he has, and the only one that can hurt him or the owner: the
		// splash radius is the game's own four blocks, and a landing inside it is refused outright.
		for (Throwable kind : List.of(Throwable.SPLASH_POTION, Throwable.LINGERING_POTION)) {
			ItemStack potion = findPotion(body, kind, false);
			if (potion.isEmpty()) continue;
			if (!canThrow(body, potion, kind, at)) continue;
			if (splashWouldCatch(body, at)) continue;
			return new Decision(null, kind, potion.copy(), null,
					"a harming " + (kind == Throwable.SPLASH_POTION ? "splash" : "lingering")
							+ " potion at " + Math.round(distance) + " blocks");
		}
		return null;
	}

	/**
	 * Whether a potion's landing would catch him or the owner in its own splash.
	 *
	 * <p>{@code AbstractThrownPotion.SPLASH_RANGE} is the game's 4.0 blocks: every living body within
	 * that distance of the break takes the potion's effects, instant damage included. A harming potion
	 * is therefore refused when either of them stands inside it — the same "never hurt what you are
	 * keeping" discipline as the hazard guard, applied to the item's own radius.
	 */
	private static boolean splashWouldCatch(CobbieEntity body, Vec3 landing) {
		double range = AbstractThrownPotion.SPLASH_RANGE;
		if (landing.distanceTo(body.position()) < range) return true;
		ServerPlayer owner = body.owner();
		return owner != null && owner.level() == body.level()
				&& landing.distanceTo(owner.position()) < range;
	}

	/** The same answer, reused for {@link #DECISION_TICKS}. */
	public static Decision decideCached(CobbieEntity body, LivingEntity target) {
		State state = body.rangedState();
		if (target == null) return none("nothing to shoot");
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

	// ------------------------------------------------------------------
	// Throwables: what he carries, and what the game says it does
	// ------------------------------------------------------------------

	/** The first stack of this throwable kind in his hand, offhand or bag, or empty. */
	private static ItemStack findThrowable(CobbieEntity body, Throwable kind) {
		for (ItemStack stack : everyStack(body)) {
			if (!stack.isEmpty() && Throwable.of(stack) == kind) return stack;
		}
		return ItemStack.EMPTY;
	}

	/**
	 * The first potion of this kind whose effects do what is asked, or empty.
	 *
	 * <p>A potion's item class says only splash or lingering. Whether it heals or harms lives in its
	 * {@code POTION_CONTENTS}, and the game's own effect list is the only honest source: instant health
	 * and regeneration are the healing ones, instant damage the harming one. A potion with neither —
	 * water, a mundane brew, an effect nobody asked for — is not offered for either job.
	 */
	private static ItemStack findPotion(CobbieEntity body, Throwable kind, boolean helpful) {
		for (ItemStack stack : everyStack(body)) {
			if (stack.isEmpty() || Throwable.of(stack) != kind) continue;
			PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
			if (contents == null) continue;
			if (potionDoes(contents, helpful)) return stack;
		}
		return ItemStack.EMPTY;
	}

	private static boolean potionDoes(PotionContents contents, boolean helpful) {
		for (MobEffectInstance effect : contents.getAllEffects()) {
			var type = effect.getEffect().value();
			if (helpful && (type == MobEffects.INSTANT_HEALTH.value()
					|| type == MobEffects.REGENERATION.value())) return true;
			if (!helpful && type == MobEffects.INSTANT_DAMAGE.value()) return true;
		}
		return false;
	}

	/**
	 * Whether the item's own throw can reach that point.
	 *
	 * <p>The answer is the tick simulation {@link BallisticAim} runs, fed with the speed the item's
	 * own {@code use} passes and the gravity of the projectile it would make. A false here is the
	 * whole point of the check: a potion that cannot get there is not thrown and not spent.
	 */
	private static boolean canThrow(CobbieEntity body, ItemStack stack, Throwable kind, Vec3 at) {
		if (!(body.level() instanceof ServerLevel level)) return false;
		double speed = throwSpeed(stack);
		if (speed <= 0.0) return false;
		Vec3 from = throwOrigin(body, level);
		return BallisticAim.between(at.x - from.x, at.y - from.y, at.z - from.z, speed,
				BallisticAim.MotionProfile.thrown(throwGravity(level, kind))) != null;
	}

	/**
	 * The speed the game gives this item, in blocks a tick.
	 *
	 * <p>Five of the six expose it as {@code PROJECTILE_SHOOT_POWER} on their own item class, which is
	 * the figure their {@code use} passes to {@code spawnProjectileFromRotation}. The experience
	 * bottle's is a literal in its {@code use} and is the one figure stated in this class. The throw
	 * itself re-reads the speed from the projectile the game made, so this is the decision's figure,
	 * not the shot's.
	 */
	private static double throwSpeed(ItemStack stack) {
		if (stack.getItem() instanceof SnowballItem) return SnowballItem.PROJECTILE_SHOOT_POWER;
		if (stack.getItem() instanceof EggItem) return EggItem.PROJECTILE_SHOOT_POWER;
		if (stack.getItem() instanceof EnderpearlItem) return EnderpearlItem.PROJECTILE_SHOOT_POWER;
		if (stack.getItem() instanceof ThrowablePotionItem) return ThrowablePotionItem.PROJECTILE_SHOOT_POWER;
		if (stack.getItem() instanceof ExperienceBottleItem) return EXPERIENCE_BOTTLE_SPEED;
		return 0.0;
	}

	/**
	 * The gravity the projectile itself carries.
	 *
	 * <p>{@code getDefaultGravity} is protected, but the concrete projectile classes are public and
	 * {@code Entity.getGravity} is public and final, so the item's own entity is made and asked. It is
	 * never added to the level. A snowball, an egg and a pearl answer 0.03; a potion 0.05; an
	 * experience bottle 0.07 — and if the game changes one, this changes with it.
	 */
	private static double throwGravity(ServerLevel level, Throwable kind) {
		Projectile made = switch (kind) {
			case SNOWBALL -> new Snowball(EntityTypes.SNOWBALL, level);
			case EGG -> new ThrownEgg(EntityTypes.EGG, level);
			case ENDER_PEARL -> new ThrownEnderpearl(EntityTypes.ENDER_PEARL, level);
			case SPLASH_POTION -> new ThrownSplashPotion(EntityTypes.SPLASH_POTION, level);
			case LINGERING_POTION -> new ThrownLingeringPotion(EntityTypes.LINGERING_POTION, level);
			case EXPERIENCE_BOTTLE -> new ThrownExperienceBottle(EntityTypes.EXPERIENCE_BOTTLE, level);
		};
		return made.getGravity();
	}

	/**
	 * Where the game spawns a thrown item: the actor's eye height less a tenth of a block, at Cobbie's
	 * own feet.
	 *
	 * <p>It has to be the actor's eye, not Cobbie's: the lease stands the fake player in his place,
	 * and a player's eye is 1.62 above the feet where a 1.2-block companion's is 1.02. The game
	 * spawns the item from the actor, so the decision has to solve from the same height or its
	 * reachability answer is six tenths of a block off.
	 */
	private static Vec3 throwOrigin(CobbieEntity body, ServerLevel level) {
		double eye = FakeActor.actorFor(level).getEyeHeight();
		return new Vec3(body.getX(), body.getY() + eye - 0.1, body.getZ());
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
			if (!decision.ranged() || !begin(body, target, decision)) {
				state.forgetDecision();
				return false;
			}
		}
		// What is being aimed at is the state's target, not always the caller's: a potion for the
		// owner is aimed at the owner while the fight is still about the mob.
		LivingEntity aimed = state.support ? living(level, state.target) : target;
		if (aimed == null || !aimed.isAlive() || body.isRetreating() || !body.hasLineOfSight(aimed)) {
			cancel(body);
			return false;
		}
		if (!state.support && (!target.getUUID().equals(state.target) || !body.isLegalTarget(target))) {
			cancel(body);
			return false;
		}
		// The head follows what the body is about to shoot; the arrow leaves from the aimed actor.
		body.getLookControl().setLookAt(aimed, 30.0f, 30.0f);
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
		return release(body, level, aimed, state);
	}

	private static LivingEntity living(ServerLevel level, UUID id) {
		if (id == null) return null;
		Entity found = level.getEntity(id);
		return found instanceof LivingEntity living ? living : null;
	}

	/** Start a draw, or take the throwable in hand: the decision names which of the two. */
	private static boolean begin(CobbieEntity body, LivingEntity target, Decision decision) {
		if (decision.throwable() != null) return beginThrow(body, target, decision);
		Weapon weapon = decision.weapon();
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

	/**
	 * Take the exact stack the decision named into his hand. A throwable is one click, so there is no
	 * charge to wait for: it is ready on this tick and leaves through {@link #release}.
	 */
	private static boolean beginThrow(CobbieEntity body, LivingEntity target, Decision decision) {
		State state = body.rangedState();
		if (body.tickCount < state.nextThrowTick) return false;
		ItemStack stack = holdStack(body, decision.stack());
		if (stack.isEmpty()) return false;
		if (Throwable.of(stack) != decision.throwable()) return false;
		state.weapon = null;
		state.throwable = decision.throwable();
		state.throwStack = stack.copy();
		state.target = decision.aim() != null ? decision.aim() : target.getUUID();
		state.support = decision.aim() != null;
		state.readyTick = body.tickCount;
		state.timeoutTick = body.tickCount + DRAW_GRACE_TICKS;
		return true;
	}

	/** Fire (or throw) once the charge is complete, through the game's own release path. */
	private static boolean release(CobbieEntity body, ServerLevel level, LivingEntity aimed, State state) {
		ItemStack stack = body.getMainHandItem();
		if (stack.isEmpty()) {
			cancel(body);
			return false;
		}
		if (state.throwable != null) {
			if (!sameItem(body.getMainHandItem(), state.throwStack)) {
				cancel(body);
				return false;
			}
			boolean thrown = throwItem(body, level, aimPoint(aimed), body.getMainHandItem(), state.throwable);
			state.clearDraw();
			state.forgetDecision();
			return thrown;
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
				? throwTrident(body, level, aimed, stack, state)
				: shoot(body, level, aimed, stack, state.weapon, state);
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

	/**
	 * Throw one item at a point, through the item's own {@code use}.
	 *
	 * <p>The click is the game's: {@code ItemStack.use} on the actor runs {@code SnowballItem.use} or
	 * its potion cousin, which spawns the game's own projectile at the game's own speed, plays the
	 * sound, spends the item and applies the item's launch offset. That spawn is then used as the
	 * measurement: its velocity length is the speed the game actually gave it and its
	 * {@code getGravity} is the gravity it will fall with, so the arc is solved against the projectile
	 * that exists rather than a table. Re-shooting that projectile with the solved angles is the
	 * thrower's aim, exactly what a player does with the mouse. Nothing about the item's own click is
	 * replaced.
	 */
	private static boolean throwItem(CobbieEntity body, ServerLevel level, Vec3 point, ItemStack stack,
			Throwable kind) {
		if (stack.isEmpty() || Throwable.of(stack) != kind) return false;
		ItemStack off = body.getOffhandItem();
		try (FakeActor.Lease lease = FakeActor.lease(body, level, stack, off, null)) {
			FakePlayer actor = lease.actor();
			// A first aim at the point, so the game's spawn is thrown somewhere sane before the
			// projectile's real speed and gravity are known. It is corrected below.
			Aim guess = aimAt(actor.getEyePosition(), point, throwSpeed(stack),
					throwGravity(level, kind));
			lease.aim(guess.yaw(), guess.pitch());
			Set<UUID> before = projectileIds(level);
			ItemStack held = actor.getMainHandItem();
			InteractionResult result = held.use(level, actor, InteractionHand.MAIN_HAND);
			ItemStack left = lease.remainingMainHand();
			body.setItemInHand(InteractionHand.MAIN_HAND, left);
			List<Projectile> spawned = newProjectiles(level, before, body);
			if (spawned.isEmpty()) {
				Cobbie.LOGGER.warn("Cobbie's {} throw did not make a projectile ({})", kind, result);
				return false;
			}
			for (Projectile projectile : spawned) {
				projectile.setOwner(body);
				double speed = projectile.getDeltaMovement().length();
				double gravity = projectile.getGravity();
				Aim aim = BallisticAim.between(point.x - projectile.getX(), point.y - projectile.getY(),
						point.z - projectile.getZ(), speed, BallisticAim.MotionProfile.thrown(gravity));
				if (aim != null) {
					projectile.shootFromRotation(actor, aim.pitch(), aim.yaw(), 0.0f, (float) speed, 0.0f);
				}
			}
			body.rangedState().nextThrowTick = body.tickCount + THROW_COOLDOWN_TICKS;
			Cobbie.LOGGER.info("Cobbie threw a {} at {} blocks, {} projectile(s)", kind,
					Math.round(Math.sqrt(body.distanceToSqr(point))), spawned.size());
			return true;
		} catch (RuntimeException failure) {
			Cobbie.LOGGER.warn("Cobbie's {} throw went wrong: {}", kind, failure.toString());
			return false;
		}
	}

	/**
	 * The pearl as a way back to his owner.
	 *
	 * <p>Called only when the navigator's own path ended short of the owner: a pearl is the one
	 * movement tool that ignores a missing path. It is aimed at the owner's chest, not their feet, so
	 * the arc clears the lip of whatever is in the way; the game teleports him to where the pearl was
	 * on the tick before it broke, which is his owner's side. Refused without a pearl, without sight
	 * of the owner, or when the arc does not reach.
	 */
	public static boolean pearlToOwner(CobbieEntity body, ServerPlayer owner) {
		if (body == null || owner == null || owner.level() != body.level()) return false;
		State state = body.rangedState();
		if (body.tickCount < state.nextPearlTick) return false;
		if (!body.hasLineOfSight(owner)) return false;
		ItemStack pearl = findThrowable(body, Throwable.ENDER_PEARL);
		if (pearl.isEmpty()) return false;
		if (!(body.level() instanceof ServerLevel level)) return false;
		Vec3 at = aimPoint(owner);
		if (!canThrow(body, pearl, Throwable.ENDER_PEARL, at)) return false;
		ItemStack held = holdStack(body, pearl);
		if (held.isEmpty()) return false;
		if (!throwItem(body, level, at, held, Throwable.ENDER_PEARL)) return false;
		state.nextPearlTick = body.tickCount + PEARL_COOLDOWN_TICKS;
		return true;
	}

	/**
	 * An experience bottle for an owner whose gear the experience would mend.
	 *
	 * <p>The condition is the game's own search when an orb is absorbed: a damaged item carrying
	 * {@code REPAIR_WITH_XP} (Mending). A bottle thrown at an owner with nothing to mend is experience
	 * scattered on the ground, so it is not thrown. The bottle is aimed at the owner's feet, and the
	 * orbs the game drops there are picked up by them.
	 */
	public static boolean giftExperience(CobbieEntity body, ServerPlayer owner) {
		if (body == null || owner == null || owner.level() != body.level()) return false;
		State state = body.rangedState();
		if (body.tickCount < state.nextGiftTick) return false;
		// Following calls this every tick while he is beside you; once a second is enough to notice
		// a mending item, and it keeps a bag scan out of the per-tick path.
		if (body.tickCount % 20 != 0) return false;
		ItemStack bottle = findThrowable(body, Throwable.EXPERIENCE_BOTTLE);
		if (bottle.isEmpty()) return false;
		if (!(body.level() instanceof ServerLevel level)) return false;
		if (!ownerHasMendingToDo(owner)) return false;
		Vec3 at = owner.position();
		if (!canThrow(body, bottle, Throwable.EXPERIENCE_BOTTLE, at)) return false;
		ItemStack held = holdStack(body, bottle);
		if (held.isEmpty()) return false;
		if (!throwItem(body, level, at, held, Throwable.EXPERIENCE_BOTTLE)) return false;
		state.nextGiftTick = body.tickCount + GIFT_COOLDOWN_TICKS;
		return true;
	}

	private static boolean ownerHasMendingToDo(ServerPlayer owner) {
		return EnchantmentHelper.getRandomItemWith(EnchantmentEffectComponents.REPAIR_WITH_XP, owner,
				ItemStack::isDamaged).isPresent();
	}

	/** The stack he already has in hand if it is the one asked for, else the bag's copy of it. */
	private static ItemStack holdStack(CobbieEntity body, ItemStack wanted) {
		if (wanted == null || wanted.isEmpty()) return ItemStack.EMPTY;
		ItemStack hand = body.getMainHandItem();
		if (sameItem(hand, wanted)) return hand;
		for (int slot = 0; slot < body.getInventoryContainer().getContainerSize(); slot++) {
			ItemStack candidate = body.getInventoryContainer().getItem(slot);
			if (!sameItem(candidate, wanted)) continue;
			ItemStack taken = candidate.copy();
			body.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
			body.setItemInHand(InteractionHand.MAIN_HAND, taken);
			if (!hand.isEmpty()) body.addItem(hand);
			return taken;
		}
		return ItemStack.EMPTY;
	}

	/** The game's own stack equality: same item, same components (a potion's contents included). */
	private static boolean sameItem(ItemStack a, ItemStack b) {
		return a != null && b != null && !a.isEmpty() && !b.isEmpty()
				&& ItemStack.isSameItemSameComponents(a, b);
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
