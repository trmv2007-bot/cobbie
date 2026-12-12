package com.rishi.cobbie.presence;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.monster.Enemy;

/**
 * The wolf rule: a hostile already on the owner is answered now, with no question to anything.
 *
 * <p>The 0.126.0 night measured the defect this class exists to remove. A zombie had the owner as its
 * target, he had the zombie as his, and his first blow landed eighty-five ticks after the first bite;
 * the model's {@code protect} choice spent 1,973 ms on the way. The warning had been right, and the
 * reflex was not there.
 *
 * <p><b>What is in the reflex, and what is not.</b> A hostile whose own AI has chosen the owner and
 * is already inside the game's own melee reach is on them; so is one that has just taken the owner's
 * health and is still inside {@link #RADIUS} of the same fight. Nothing else is. A hostile walking
 * toward the owner from further out, a mob that has not chosen them, a cow, a second attacker while
 * the first is being answered — all of those are decisions, and the model owns them.
 *
 * <p><b>The targeting half is the game's melee test, not a radius of ours.</b> The first measurement
 * with a wider targeting radius (eight blocks) acquired four ticks earlier and saved a bite, but the
 * bound this slice states is melee reach, so that is not what ships. The radius is for the blow that
 * has already landed, not for a mob that has not reached them.
 *
 * <p><b>The radius is eight blocks, chosen from the numbers already in the mod.</b> The attack verb's
 * own scan has a floor of eight ({@code CobbieEntity.threatRange} is {@code max(8, navigation_range)}),
 * so the reflex may not reach further than the model's own attack; the warning radius is sixteen, so
 * the reflex answers only the nearer half of what the owner is warned about; and a sword's reach is
 * three, so eight is five blocks beyond the reach that has to be walked anyway. Eight blocks is about
 * two seconds of a zombie's walk — the same fight, not a hunt.
 *
 * <p><b>Every read is the game's.</b> "Chosen the owner" is the mob's own {@code getTarget}; "on
 * them" is {@link Mob#isWithinMeleeAttackRange}, the same test the bite itself uses; "just took the
 * owner's health" is {@code getLastHurtByMob} and its own tick stamp, not a remembered list. A
 * hostile is {@link Enemy}; a tamed pet is never one, and a passive animal cannot be one however
 * close it stands.
 *
 * <p>Pure rule, no entity state: the caller keeps the one target and does the swinging.
 */
public final class DefenceReflex {

	/**
	 * How far from the owner an attacker that has just hurt them still belongs to the fight.
	 *
	 * <p>Eight blocks: the attack verb's own scan floor, half the warning radius, and five blocks past a
	 * sword's reach. The targeting half does not use it — that is the game's melee test; this is the
	 * radius that keeps a mob which has just bitten the owner from being lost to a step back.
	 */
	public static final double RADIUS = 8.0;

	/**
	 * How long a blow keeps its attacker in the reflex: one second, one zombie bite cycle.
	 *
	 * <p>A mob that hit the owner and ran four blocks away is still the one that hurt them; a mob that
	 * hit them three seconds ago and is now across the field is a decision. The game's own
	 * {@code getLastHurtByMobTimestamp} answers when, so this is the only number here.
	 */
	public static final int HURT_MEMORY_TICKS = 20;

	private DefenceReflex() {}

	/**
	 * Whether this living thing is an attacker the reflex must answer right now.
	 *
	 * @param attacker  the candidate, already read off the world
	 * @param owner     the owner, or null when they are offline or elsewhere
	 * @param companion the body doing the answering
	 */
	public static boolean answers(LivingEntity attacker, ServerPlayer owner, CobbieEntity companion) {
		if (!(attacker instanceof Enemy) || !attacker.isAlive() || attacker.isRemoved()) return false;
		// A pet belongs to someone: the game's own rule, and the same one the attack verb applies.
		if (attacker instanceof OwnableEntity pet && pet.getOwner() != null) return false;

		if (owner != null && owner.isAlive() && attacker.level() == owner.level()
				&& attacker.distanceToSqr(owner) <= RADIUS * RADIUS) {
			// On them: its own AI has chosen the owner and the game says a bite can land now. This is
			// the bound the brief states; a wider radius acquired earlier but is not shipped.
			if (attacker instanceof Mob mob && mob.getTarget() == owner
					&& mob.isWithinMeleeAttackRange(owner)) {
				return true;
			}
			// Just hurt them: the blow is the fact, not a guess about the mob's intentions.
			if (owner.getLastHurtByMob() == attacker
					&& owner.tickCount - owner.getLastHurtByMobTimestamp() <= HURT_MEMORY_TICKS) {
				return true;
			}
		}

		if (attacker.distanceToSqr(companion) <= RADIUS * RADIUS) {
			if (attacker instanceof Mob mob && mob.getTarget() == companion
					&& mob.isWithinMeleeAttackRange(companion)) {
				return true;
			}
			if (companion.getLastHurtByMob() == attacker
					&& companion.tickCount - companion.getLastHurtByMobTimestamp() <= HURT_MEMORY_TICKS) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the reflex keeps the attacker it already owns: identity and proximity, not the acquisition rule again.
	 *
	 * <p>The first strict run is why this is separate. He answered a zombie on the owner, landed one blow,
	 * and the zombie did what a hurt mob does: turned on the body that hit it. {@link #answers} then read
	 * "no longer on the owner, not in reach of me" and released, and a walk carried him off while the
	 * zombie stood at fourteen health. A fight he started is his to finish: the release is death, removal,
	 * or leaving eight blocks of <b>both</b> bodies — not a change of the mob's mind about which of them
	 * it wants.
	 *
	 * @param attacker  the attacker he is holding
	 * @param owner     the owner, or null when they are offline or elsewhere
	 * @param companion the body doing the answering
	 */
	public static boolean holds(LivingEntity attacker, ServerPlayer owner, CobbieEntity companion) {
		if (!(attacker instanceof Enemy) || !attacker.isAlive() || attacker.isRemoved()) return false;
		if (attacker instanceof OwnableEntity pet && pet.getOwner() != null) return false;
		if (attacker.distanceToSqr(companion) <= RADIUS * RADIUS) return true;
		return owner != null && owner.isAlive() && attacker.level() == owner.level()
				&& attacker.distanceToSqr(owner) <= RADIUS * RADIUS;
	}

	/** Whether the attacker is the owner's, for a log line that names the body it chose. */
	public static boolean onOwner(LivingEntity attacker, ServerPlayer owner) {
		return owner != null && attacker instanceof Mob mob && mob.getTarget() == owner;
	}
}
