package com.rishi.cobbie.world;

import com.rishi.cobbie.action.BlockWords;
import com.rishi.cobbie.action.EntityWords;
import com.rishi.cobbie.action.ItemWords;
import com.rishi.cobbie.presence.Sight;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A scan of the ground around him that can say "no" — and can say how much of the world the no covers.
 *
 * <p>Asked "scan the location and tell me if u find any caves", the companion of 0.142.0 answered "let
 * me take a look" and nothing looked. This is the thing that looks: it walks the chunks within
 * {@link #RADIUS} of him, reads the squares of the band below and above him, queries the loaded
 * entities once over the same box, and answers with a count, a distance, a place, or an explicit
 * "none within N blocks".
 *
 * <p><b>It never loads a chunk.</b> Every chunk is asked for with
 * {@code getChunk(x, z, ChunkStatus.FULL, false)}, and a null answer means "not in memory" — that
 * chunk is counted as skipped and stepped over, never fetched. That one choice is what makes an
 * absence honest: the answer says how many chunks it saw and how many it could not, so "no iron
 * within 24 blocks" is a claim about the world that was loaded rather than a claim about the world.
 *
 * <p><b>The shapes are the game's, not a guess.</b> A named block matches through {@link BlockWords},
 * the same words the mine and place orders already resolve; a block tag is the tag the game itself
 * names ("iron ore" is {@code #minecraft:iron_ores}, "logs" is {@code #minecraft:logs}) rather than a
 * list kept here; a mob is a {@link Mob}, hostile is {@link Enemy} or a mob that has taken him as prey;
 * "underground" is the game's own motion-blocking-no-leaves heightmap, so a space under a tree is not a
 * cave and a space under rock is. A cave is at least two squares of air with rock above and below it,
 * which is the shortest space he could crawl through — a one-square gap in the rock is a gap, not
 * somewhere to go.
 *
 * <p><b>Bounded and measured.</b> {@link #RADIUS}, {@link #DOWN} and {@link #UP} are stated in the
 * answer rather than hidden, and the reading carries what the scan cost — positions visited, chunks
 * walked, chunks skipped, wall time — so the numbers can be quoted instead of asserted. Each column is
 * one downward walk with the block state read straight out of the section palette: no {@code BlockPos}
 * allocation per square, no level lookup per square, no chunk tickets.
 */
public final class AreaScan {

	/**
	 * How far out he looks, in blocks. It appears in every answer, so it is not a hidden constant.
	 *
	 * <p>Twenty-four is one and a half chunks: far enough to see the cave he is standing over or the
	 * ore seam he just broke into, near enough that the whole scan is a few tens of thousands of palette
	 * reads instead of a stall. Its measured cost is in {@link Reading#cost()} and is reported by
	 * {@code CobbieScanTest}.
	 */
	public static final int RADIUS = 24;

	/** How far below his feet the band reaches: ore, tunnels and caves are under him. */
	public static final int DOWN = 16;

	/** How far above: a ledge or a cave mouth a few blocks up is still worth seeing. */
	public static final int UP = 8;

	/** The shortest open space worth calling a cave: the height he can crawl through. */
	private static final int MIN_POCKET = 2;

	/**
	 * What counts as rock for a roof or a floor.
	 *
	 * <p>The game's own predicate, borrowed from the heightmap that decides what the surface is: a block
	 * that blocks motion and is not a leaf. Using the same notion for "underground" and for "the rock
	 * above the pocket" is what makes the two halves of the cave rule agree — and it is why a floor of
	 * bedrock and a roof of grass are rock, which a legacy {@code isSolid} flag does not promise.
	 */
	private static final java.util.function.Predicate<BlockState> GROUND =
			Heightmap.Types.MOTION_BLOCKING_NO_LEAVES.isOpaque();

	/** What the owner can call a cave. Anything else is read as a block or a creature. */
	private static final List<String> CAVE_WORDS = List.of("cave", "cavern", "tunnel", "underground", "hollow");

	/** Filling words that say nothing about what was asked for. */
	private static final List<String> FILLER = List.of(
			"any", "some", "all", "the", "a", "an", "for", "around", "near", "nearby", "here", "there",
			"of", "in", "at", "on", "to", "look", "search", "find", "check", "scan");

	private static volatile List<String> entityPaths;

	private AreaScan() {}

	// ==================================================================
	// The ask
	// ==================================================================

	/**
	 * What one scan is for: one block kind, one creature, or the caves.
	 *
	 * <p>Exactly one of the three is asked at a time, because the answer is one sentence about one
	 * question. A scan that answered three things would read like a status report and the owner would
	 * have to pick the number out of it.
	 */
	public record Ask(String blockWords, String mobWords, boolean caves) {

		public static Ask blocks(String words) {
			return new Ask(words == null ? "" : words.trim(), null, false);
		}

		public static Ask mobs(String words) {
			return new Ask(null, words == null ? "" : words.trim(), false);
		}

		public static Ask underground() {
			return new Ask(null, null, true);
		}
	}

	/**
	 * Read the owner's (or the model's) word for what to look for.
	 *
	 * <p>The order is the order a person means it in: "caves" is the underground, "mobs"/"the hostile
	 * ones" is a group of creatures, a creature the game has a type for is that creature, and anything
	 * else is read as a block kind through the same words the orders use. A word that names none of
	 * those returns null, so the caller can say it does not know that kind of thing instead of scanning
	 * for it and reporting an absence that would mean nothing.
	 */
	public static Ask target(String raw) {
		String words = raw == null ? "" : raw.trim();
		if (words.isEmpty()) return Ask.underground();
		List<String> tokens = new ArrayList<>();
		for (String word : words.toLowerCase(Locale.ROOT).replace('_', ' ').split("\\s+")) {
			String singular = ItemWords.singular(word);
			if (singular.isBlank() || FILLER.contains(singular)) continue;
			tokens.add(singular);
		}
		if (!tokens.isEmpty() && CAVE_WORDS.containsAll(tokens)) return Ask.underground();
		if (EntityWords.hostile(words)) return Ask.mobs(words);
		if (EntityWords.any(words)) return Ask.mobs(words);
		if (EntityWords.named(words, entityTypePaths()) != null) return Ask.mobs(words);
		if (namesBlockKind(words)) return Ask.blocks(words);
		return null;
	}

	/** Whether those words name any block the game has, or a tag of blocks it has. */
	public static boolean namesBlockKind(String words) {
		BlockWords.Ask ask = BlockWords.Ask.of(words);
		if (ask.empty()) return false;
		if (tagFor(ask) != null) return true;
		for (Block block : BuiltInRegistries.BLOCK) {
			String path = ItemWords.path(BuiltInRegistries.BLOCK.getKey(block).toString());
			if (ask.matches(path, block.defaultBlockState().is(BlockTags.LOGS), false)) return true;
		}
		return false;
	}

	/** The game's entity types as bare names, resolved once — the registry does not change at runtime. */
	static List<String> entityTypePaths() {
		List<String> paths = entityPaths;
		if (paths != null) return paths;
		List<String> made = new ArrayList<>();
		for (Identifier id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
			made.add(id.getPath());
		}
		entityPaths = List.copyOf(made);
		return entityPaths;
	}

	// ==================================================================
	// The reading
	// ==================================================================

	/** How much of the world the answer covers: the chunks walked and the ones that were not loaded. */
	public record Chunks(int scanned, int skipped) {

		public int walked() {
			return scanned + skipped;
		}

		/** The half of every answer that makes an absence a bounded claim rather than a boast. */
		public String line() {
			return scanned + (scanned == 1 ? " chunk" : " chunks") + " scanned, " + skipped
					+ " unloaded skipped";
		}
	}

	/** Something found, where it is, and how far out it is from where he stands. */
	public record Found(String id, int x, int y, int z, double distance) {

		public String where() {
			return x + " " + y + " " + z;
		}
	}

	/** The blocks of the asked kind: how many, of which kinds, and the closest one. */
	public record BlockFind(String asked, int count, Map<String, Integer> kinds, Found nearest) {

		public BlockFind {
			// Insertion order is the ranking (most common first), so it is kept rather than
			// normalised away: the sentence reads the kinds in the order they were found.
			kinds = kinds == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(kinds));
			asked = asked == null ? "" : asked;
		}
	}

	/** The creatures of the asked kind: how many, how many of them hostile, and the closest. */
	public record MobFind(String asked, int count, int hostiles, Found nearest, boolean nearestHostile) {}

	/** The open spaces under a roof below him: how many, and the closest. */
	public record CaveFind(int pockets, Found nearest) {}

	/**
	 * One scan's answer, with the cost of having asked.
	 *
	 * <p>The line is what he says and what goes into a step's evidence; {@link #cost()} is what a
	 * reader needs to judge whether the scan was cheap enough to keep. Both are arithmetic over the
	 * fields, so the unit tier can hold the wording still without a world.
	 */
	public record Reading(int radius, int down, int up, Chunks chunks, int visited, long nanos,
			BlockFind blocks, MobFind mobs, CaveFind caves) {

		/** The one line this scan has to say, or null when it asked for nothing. */
		public String line() {
			if (blocks != null) return blocksLine();
			if (mobs != null) return mobsLine();
			if (caves != null) return cavesLine();
			return null;
		}

		/** Whether the scan saw any of the world at all. Zero means the absence is not an answer. */
		public boolean sawAnyChunk() {
			return chunks.scanned() > 0;
		}

		/** What he says when every chunk in range was out of memory: a refusal, not an absence. */
		public String blindLine() {
			return "i cannot see that far: " + chunks.skipped() + " of the " + chunks.walked()
					+ " chunks around me are not loaded";
		}

		public String blocksLine() {
			if (blocks == null) return null;
			String asked = blocks.asked().isBlank() ? "blocks" : blocks.asked();
			String band = ", " + down + " down and " + up + " up";
			if (blocks.count() == 0) {
				return "no " + asked + " within " + radius + " blocks of me" + band + " - " + chunks.line();
			}
			StringBuilder sb = new StringBuilder().append(blocks.count()).append(' ').append(asked)
					.append(" within ").append(radius).append(" blocks of me").append(band);
			if (blocks.kinds().size() > 1) {
				sb.append(" (");
				boolean first = true;
				for (Map.Entry<String, Integer> kind : blocks.kinds().entrySet()) {
					if (!first) sb.append(", ");
					first = false;
					sb.append(kind.getValue()).append(' ').append(kind.getKey());
				}
				sb.append(')');
			}
			Found nearest = blocks.nearest();
			if (nearest != null) {
				sb.append(", nearest ").append(distanceWords(nearest.distance())).append(" out at ")
						.append(nearest.where());
			}
			return sb.append(" - ").append(chunks.line()).toString();
		}

		public String mobsLine() {
			if (mobs == null) return null;
			String asked = mobs.asked() == null || mobs.asked().isBlank() ? "mob" : mobs.asked();
			String plural = plural(asked, mobs.count());
			if (mobs.count() == 0) {
				return "no " + plural + " within " + radius + " blocks - " + chunks.line();
			}
			StringBuilder sb = new StringBuilder().append(mobs.count()).append(' ').append(plural)
					.append(" within ").append(radius).append(" blocks");
			Found nearest = mobs.nearest();
			if (nearest != null) {
				sb.append(", nearest ").append(Sight.creatureName(nearest.id())).append(' ')
						.append(distanceWords(nearest.distance())).append(" out at ")
						.append(nearest.where());
				if (mobs.nearestHostile()) sb.append(", and it is hostile");
			}
			return sb.append(" - ").append(chunks.line()).toString();
		}

		public String cavesLine() {
			if (caves == null) return null;
			String band = ", " + down + " down and " + up + " up";
			if (caves.pockets() == 0) {
				return "no open space below within " + down + " blocks - " + radius + " blocks around me"
						+ band + ", " + chunks.line();
			}
			Found nearest = caves.nearest();
			String where = nearest == null ? "" : ", nearest " + distanceWords(nearest.distance())
					+ " down at " + nearest.where();
			return caves.pockets() + (caves.pockets() == 1 ? " open space" : " open spaces")
					+ " below within " + down + " blocks" + where + " - " + chunks.line();
		}

		/** What the scan cost, for the report rather than for the owner. */
		public String cost() {
			return "visited " + visited + " block positions in " + chunks.walked() + " chunk"
					+ (chunks.walked() == 1 ? "" : "s") + " (" + chunks.skipped() + " unloaded skipped) in "
					+ millis() + " ms";
		}

		public String millis() {
			return Double.toString(Math.round(nanos / 100000.0) / 10.0);
		}

		/** "9 blocks": a distance as the game's block count, never a decimal. */
		static String distanceWords(double distance) {
			long rounded = Math.round(distance);
			if (rounded <= 1) return "1 block";
			return rounded + " blocks";
		}

		private static String plural(String word, int count) {
			if (count == 1) return word;
			if (word.endsWith("s") || word.endsWith("sh") || word.endsWith("ch")) return word;
			return word + "s";
		}
	}

	// ==================================================================
	// The scan
	// ==================================================================

	/** How many columns of the circle one scan reads: the horizontal half of its cost. */
	public static int columnsInBand() {
		int columns = 0;
		for (int dx = -RADIUS; dx <= RADIUS; dx++) {
			for (int dz = -RADIUS; dz <= RADIUS; dz++) {
				if (dx * dx + dz * dz <= RADIUS * RADIUS) columns++;
			}
		}
		return columns;
	}

	/**
	 * Every square one scan can claim anything about when every chunk in range is loaded and the whole
	 * band is inside the world. A scan near the world floor visits fewer, and says how many it visited.
	 */
	public static int squaresInBand() {
		return columnsInBand() * (DOWN + UP + 1);
	}

	/** Scan the band around him for blocks of that kind. */
	public static Reading blocks(Level level, BlockPos centre, String words) {
		return scan(level, null, centre, Ask.blocks(words));
	}

	/** Scan the band around him for the open spaces below him. */
	public static Reading caves(Level level, BlockPos centre) {
		return scan(level, null, centre, Ask.underground());
	}

	/** Scan the box around him for creatures of that kind. */
	public static Reading mobs(Level level, Entity self, BlockPos centre, String words) {
		return scan(level, self, centre, Ask.mobs(words));
	}

	public static Reading scan(Level level, Entity self, BlockPos centre, Ask ask) {
		long started = System.nanoTime();
		if (level == null || centre == null || ask == null) return empty();
		try {
			return run(level, self, centre, ask, started);
		} catch (Throwable t) {
			// A scan that cannot be made is an absence of a reading, never a crash in the chat path.
			return empty();
		}
	}

	private static Reading empty() {
		return new Reading(RADIUS, DOWN, UP, new Chunks(0, 0), 0, 0L, null, null, null);
	}

	private static Reading run(Level level, Entity self, BlockPos centre, Ask ask, long started) {
		int radiusSqr = RADIUS * RADIUS;
		int top = Math.min(level.getMaxY(), centre.getY() + UP);
		int bottom = Math.max(level.getMinY(), centre.getY() - DOWN);

		BlockMatcher matcher = ask.blockWords() == null ? null : new BlockMatcher(ask.blockWords());
		int visited = 0;
		int scannedChunks = 0;
		int skippedChunks = 0;
		int blockCount = 0;
		IdentityHashMap<Block, int[]> tally = new IdentityHashMap<>();
		Found nearestBlock = null;
		double nearestBlockSqr = -1;
		int pockets = 0;
		Found nearestCave = null;
		double nearestCaveSqr = -1;

		int minChunkX = SectionPos.blockToSectionCoord(centre.getX() - RADIUS);
		int maxChunkX = SectionPos.blockToSectionCoord(centre.getX() + RADIUS);
		int minChunkZ = SectionPos.blockToSectionCoord(centre.getZ() - RADIUS);
		int maxChunkZ = SectionPos.blockToSectionCoord(centre.getZ() + RADIUS);

		boolean readBlocks = matcher != null || ask.caves();
		for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
			for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
				// false: never generate, never load, never ticket. A chunk that is not in memory is a
				// chunk this scan does not know about, and it says so in its own count.
				ChunkAccess access = level.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
				if (!(access instanceof LevelChunk chunk)) {
					skippedChunks++;
					continue;
				}
				scannedChunks++;
				if (!readBlocks) continue;

				LevelChunkSection[] sections = chunk.getSections();
				int baseX = chunkX << 4;
				int baseZ = chunkZ << 4;
				for (int localX = 0; localX < 16; localX++) {
					int x = baseX + localX;
					int dx = x - centre.getX();
					if (dx * dx > radiusSqr) continue;
					for (int localZ = 0; localZ < 16; localZ++) {
						int z = baseZ + localZ;
						int dz = z - centre.getZ();
						if (dx * dx + dz * dz > radiusSqr) continue;
						int surface = ask.caves()
								? chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, localX, localZ)
								: 0;
						boolean solidAbove = false;      // was the square above this one solid?
						int runTop = Integer.MIN_VALUE;  // top square of the run of air being walked
						boolean runRoofed = false;       // is there rock directly above that run?
						for (int y = top; y >= bottom; y--) {
							LevelChunkSection section = sections[chunk.getSectionIndex(y)];
							if (section == null) {
								runTop = Integer.MIN_VALUE;
								solidAbove = true;
								continue;
							}
							BlockState state = section.getBlockState(localX, y & 15, localZ);
							visited++;
							boolean air = state.isAir();

							if (matcher != null && !air && matcher.matches(state)) {
								blockCount++;
								int[] count = tally.get(state.getBlock());
								if (count == null) tally.put(state.getBlock(), count = new int[1]);
								count[0]++;
								int dy = y - centre.getY();
								double distanceSqr = (double) dx * dx + (double) dy * dy + (double) dz * dz;
								if (nearestBlockSqr < 0 || distanceSqr < nearestBlockSqr) {
									nearestBlockSqr = distanceSqr;
									nearestBlock = new Found(path(state.getBlock()), x, y, z,
											Math.sqrt(distanceSqr));
								}
							}

							if (ask.caves()) {
								if (air) {
									if (runTop == Integer.MIN_VALUE) {
										runTop = y;
										runRoofed = solidAbove;
									}
								} else if (runTop != Integer.MIN_VALUE) {
									// The run ended at y+1, so this square is what stands under it.
									int height = runTop - y;
									// "surface" is the y of the topmost ground block in this column, read
									// from the game's own heightmap for the same predicate GROUND uses. A
									// pocket has to sit under it: a covered space inside a house is a room,
									// and the room he is standing in is not a cave under him.
									if (runRoofed && GROUND.test(state) && height >= MIN_POCKET
											&& runTop < centre.getY() && runTop < surface) {
										pockets++;
										int dy = runTop - centre.getY();
										double distanceSqr = (double) dx * dx + (double) dy * dy
												+ (double) dz * dz;
										if (nearestCaveSqr < 0 || distanceSqr < nearestCaveSqr) {
											nearestCaveSqr = distanceSqr;
											nearestCave = new Found("cave", x, runTop, z,
													Math.sqrt(distanceSqr));
										}
									}
									runTop = Integer.MIN_VALUE;
								}
							}
							solidAbove = GROUND.test(state);
						}
					}
				}
			}
		}

		Chunks chunks = new Chunks(scannedChunks, skippedChunks);
		BlockFind found = matcher == null ? null
				: new BlockFind(ask.blockWords().trim(), blockCount, kinds(tally), nearestBlock);
		MobFind mobs = ask.mobWords() == null ? null : findMobs(level, self, centre, ask.mobWords());
		CaveFind caveFind = ask.caves() ? new CaveFind(pockets, nearestCave) : null;
		return new Reading(RADIUS, DOWN, UP, chunks, visited, System.nanoTime() - started,
				found, mobs, caveFind);
	}

	/**
	 * One entity query over the box, then the game's own distances to keep what is inside the radius.
	 *
	 * <p>The entity index only holds loaded chunks, so this count is a count of the world in memory —
	 * the same bound the block half states, and the line says so in the same words.
	 */
	private static MobFind findMobs(Level level, Entity self, BlockPos centre, String words) {
		String asked = words == null ? "" : words.trim();
		boolean any = asked.isEmpty() || EntityWords.any(asked);
		boolean onlyHostile = !any && EntityWords.hostile(asked);
		String named = any || onlyHostile ? null : EntityWords.named(asked, entityTypePaths());
		String label = any ? "mob" : onlyHostile ? "hostile mob" : named == null ? asked : named.replace('_', ' ');

		double limit = (double) RADIUS * RADIUS;
		AABB box = new AABB(centre).inflate(RADIUS + 1.0);
		List<Entity> seen = level.getEntities(self, box,
				candidate -> candidate instanceof Mob mob && !mob.isRemoved() && mob.isAlive());
		int count = 0;
		int hostiles = 0;
		Found nearest = null;
		boolean nearestHostile = false;
		double nearestSqr = -1;
		for (Entity entity : seen) {
			if (entity == self) continue;
			boolean isHostile = isHostile(entity, self);
			double distanceSqr = self != null
					? entity.distanceToSqr(self)
					: entity.distanceToSqr(centre.getX() + 0.5, centre.getY() + 0.5, centre.getZ() + 0.5);
			if (distanceSqr > limit) continue;                              // a box is not a radius
			String typePath = typePath(entity);
			if (onlyHostile) {
				if (!isHostile) continue;
			} else if (!any && (named == null || !named.equals(typePath))) {
				continue;
			}
			count++;
			if (isHostile) hostiles++;
			if (nearestSqr < 0 || distanceSqr < nearestSqr) {
				nearestSqr = distanceSqr;
				nearest = new Found(typePath, entity.blockPosition().getX(), entity.blockPosition().getY(),
						entity.blockPosition().getZ(), Math.sqrt(distanceSqr));
				nearestHostile = isHostile;
			}
		}
		return new MobFind(label, count, hostiles, nearest, nearestHostile);
	}

	/** The game's answer to "is this dangerous": a monster, or a mob that has decided he is prey. */
	private static boolean isHostile(Entity entity, Entity self) {
		if (entity instanceof Enemy) return true;
		return self != null && entity instanceof Mob mob && mob.getTarget() == self;
	}

	private static String typePath(Entity entity) {
		try {
			return EntityType.getKey(entity.getType()).getPath();
		} catch (Throwable t) {
			return entity.getName().getString();
		}
	}

	/** The kinds found, most common first, with the names a person would say out loud. */
	private static Map<String, Integer> kinds(IdentityHashMap<Block, int[]> tally) {
		List<Map.Entry<Block, int[]>> ranked = new ArrayList<>(tally.entrySet());
		ranked.sort(Comparator.<Map.Entry<Block, int[]>>comparingInt(e -> e.getValue()[0]).reversed()
				.thenComparing(e -> path(e.getKey())));
		Map<String, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<Block, int[]> entry : ranked) {
			out.put(path(entry.getKey()).replace('_', ' '), entry.getValue()[0]);
		}
		return out;
	}

	private static String path(Block block) {
		try {
			return ItemWords.path(BuiltInRegistries.BLOCK.getKey(block).toString());
		} catch (Throwable t) {
			return "unknown";
		}
	}

	/** The game's own collective name for the owner's words, or null when the game has no such tag. */
	public static TagKey<Block> tagFor(BlockWords.Ask ask) {
		if (ask == null || ask.empty()) return null;
		for (HolderSet.Named<Block> tag : BuiltInRegistries.BLOCK.getTags().toList()) {
			TagKey<Block> key = tag.key();
			if (ask.namesTag(key.location().getPath())) return key;
		}
		return null;
	}

	/**
	 * The owner's words resolved against the game's blocks, decided once per block state.
	 *
	 * <p>A chunk section holds a handful of distinct states, so a scan of sixty thousand squares asks
	 * the registry a few hundred questions instead of sixty thousand: the state is the cache key and the
	 * answer is a boolean. The tag the words named is resolved once, out of the registry's own tags.
	 */
	private static final class BlockMatcher {

		private final BlockWords.Ask ask;
		private final TagKey<Block> tag;
		private final Map<BlockState, String> paths = new HashMap<>();
		private final Map<BlockState, Boolean> decided = new HashMap<>();

		private BlockMatcher(String words) {
			this.ask = BlockWords.Ask.of(words);
			this.tag = tagFor(ask);
		}

		private boolean matches(BlockState state) {
			Boolean known = decided.get(state);
			if (known != null) return known;
			String path = pathOf(state);
			boolean inTag = tag != null && state.is(tag);
			boolean answer = ask.matches(path, state.is(BlockTags.LOGS), inTag);
			decided.put(state, answer);
			return answer;
		}

		private String pathOf(BlockState state) {
			String known = paths.get(state);
			if (known != null) return known;
			String path = path(state.getBlock());
			paths.put(state, path);
			return path;
		}
	}
}
