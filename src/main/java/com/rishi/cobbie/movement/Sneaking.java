package com.rishi.cobbie.movement;

/**
 * When he sneaks.
 *
 * <p>The safety of sneaking is not in this class: it is the game's own rule that a body which is
 * staying on the ground surface does not walk off a lip, reproduced in {@code CobbieEntity} because
 * {@code Player} keeps it private to players. This is only the other half — <em>when</em> the body
 * takes the sneaking pose — kept as a truth table so the three stated conditions can be read in one
 * place and proved without a running game.
 *
 * <p>Three conditions, and no others:
 * <ul>
 *   <li><b>the owner asked</b>, by {@code /cobbie sneak on};</li>
 *   <li><b>a hazard is beside him</b> — lava, fire, a campfire or hot ground one square away, which is
 *       the square he would step into if the lip gave way;</li>
 *   <li><b>the drop ahead is lethal</b> — the game's own fall damage for the column in front of him is
 *       at least his health, asked through {@code world/Falls} so "lethal" means one thing in this body.</li>
 * </ul>
 *
 * <p>The order is the order the reasons are reported in when more than one holds: an instruction
 * outranks a hazard, and a hazard outranks a drop, because that is the order a person would say them.
 */
public final class Sneaking {

	/** Why he is sneaking. */
	public enum Why {
		/** The owner told him to stay low. */
		OWNER,
		/** Something beside him takes health: lava, fire, a campfire, hot ground. */
		HAZARD,
		/** The drop in front of him is one he would not walk away from. */
		DROP
	}

	/** What the owner and the world said about this tick. */
	public record Situation(boolean ownerAsked, boolean lethalDropAhead, boolean hazardBeside) {}

	/** The answer, carrying the reason so a caller that has to say why can. */
	public record Decision(boolean sneak, Why why) {
		/** Not sneaking, which is the answer almost every tick. */
		public static final Decision NO = new Decision(false, null);
	}

	private Sneaking() {}

	public static Decision decide(Situation situation) {
		if (situation.ownerAsked()) return new Decision(true, Why.OWNER);
		if (situation.hazardBeside()) return new Decision(true, Why.HAZARD);
		if (situation.lethalDropAhead()) return new Decision(true, Why.DROP);
		return Decision.NO;
	}
}
