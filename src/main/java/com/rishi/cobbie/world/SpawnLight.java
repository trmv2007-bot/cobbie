package com.rishi.cobbie.world;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;

/**
 * The game's own answer to "would a hostile spawn here", read rather than retyped.
 *
 * <p>Two numbers decide it, and both belong to the dimension rather than to this mod: the block-light
 * ceiling above which the game refuses to spawn ({@code monster_spawn_block_light_limit}, which is 0 in
 * the overworld — any torch at all stops a spawn), and the raw-brightness test the game rolls against
 * ({@code monster_spawn_light_level}, uniform 0..7 there). A square is dark enough to spawn on when both
 * hold. {@link #read} reads them from the level's own dimension type, so a modded dimension is measured
 * by its own rules instead of by the overworld's.
 *
 * <p>{@code getMaxLocalRawBrightness} is the time-aware brightness: it has the sky's darken already
 * subtracted, so night on the surface and a cave at noon are one reading. That is why there is no
 * separate "is it night" question anywhere in the lighting behaviour — the game answers both at once.
 */
public final class SpawnLight {

	/**
	 * One square's spawning weather.
	 *
	 * @param blockLight      light placed by blocks (a torch is 14 at its own square)
	 * @param skyLight        the stored sky light: 15 outdoors even at midnight
	 * @param rawBrightness   the brightest of the two after the sky's darken, which is what the game rolls
	 * @param blockLightLimit the dimension's ceiling on block light for a spawn (0 in the overworld)
	 * @param lightTest       the highest raw brightness the dimension's own roll can accept
	 */
	public record Reading(int blockLight, int skyLight, int rawBrightness, int blockLightLimit, int lightTest) {

		/** Whether the game could put a hostile on this square as it stands. */
		public boolean canSpawn() {
			return blockLight <= blockLightLimit && rawBrightness <= lightTest;
		}

		/** The figures in a sentence, for an outcome, a reason line or a failure message. */
		public String text() {
			return "block light " + blockLight + " and raw brightness " + rawBrightness
					+ "; the game spawns at block light " + blockLightLimit + " or less and raw "
					+ lightTest + " or less";
		}
	}

	private SpawnLight() {}

	/** This square's reading, straight off the level. */
	public static Reading read(ServerLevel level, BlockPos pos) {
		var dimension = level.dimensionType();
		return new Reading(
				level.getBrightness(LightLayer.BLOCK, pos),
				level.getBrightness(LightLayer.SKY, pos),
				level.getMaxLocalRawBrightness(pos),
				dimension.monsterSpawnBlockLightLimit(),
				dimension.monsterSpawnLightTest().maxInclusive());
	}
}
