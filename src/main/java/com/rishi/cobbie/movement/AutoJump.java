package com.rishi.cobbie.movement;

/**
 * Whether he jumps a step instead of letting his feet climb it.
 *
 * <p>A player's auto-jump is a client option ({@code Options.autoJump}) read by {@code LocalPlayer},
 * and the game has no server-side flag for it: an exhaustive read of every class in 26.3 finds
 * auto-jump in {@code Options}, {@code LocalPlayer} and the controls screen, and nowhere else. A mob
 * cannot borrow it, so this is the same decision stated for a mob, on the mob's own jump control.
 *
 * <p>The conditions are the game's own, from {@code LocalPlayer.canAutoJump}: it must be switched on,
 * he must be on the ground, he must not be staying on the ground surface (which is what the sneak flag
 * means), he must not be riding anything, he must not be in water, and he must be moving. The last is
 * the one that makes this a prediction rather than a reaction: the game's own version asks whether a
 * jump would carry the player over what is in front of them before they hit it, which is why auto-jump
 * looks like a hop rather than a stumble. So the rise is read one square ahead of his feet, and the
 * step has to be one a jump can take — one block up, with room for a body on top of it.
 *
 * <p>Off by default, and the reason is in the same list: a body that jumps a step it could have walked
 * up leaves the ground where a player would not, which is exactly what people dislike about auto-jump.
 */
public final class AutoJump {

	/** Everything the answer depends on. A record rather than a handful of parameters so a test reads as a row. */
	public record State(
			boolean enabled,
			boolean sneaking,
			boolean onGround,
			boolean passenger,
			boolean inWater,
			boolean movingForward,
			boolean oneBlockRise) {}

	private AutoJump() {}

	public static boolean wanted(State state) {
		return state.enabled()
				&& !state.sneaking()
				&& state.onGround()
				&& !state.passenger()
				&& !state.inWater()
				&& state.movingForward()
				&& state.oneBlockRise();
	}
}
