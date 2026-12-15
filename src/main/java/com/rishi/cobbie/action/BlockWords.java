package com.rishi.cobbie.action;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What the owner called a block kind, matched against the game's own block names.
 *
 * <p>Pure on purpose: the entity supplies the block id and whether the game tags it as a log, so the
 * matching rules can be held still by the unit tier without a world. "logs" and "wood" are the
 * owner's collective words for any log; "oak logs", "iron ore", "stone" and any block name match
 * their own registry id.
 */
public final class BlockWords {

	private static final Set<String> LOG_WORDS = Set.of("log", "logs", "wood", "woods", "tree", "trees", "timber");

	private static final Set<String> FILLER = Set.of(
			"some", "any", "the", "a", "an", "all", "my", "your", "of", "those", "that", "this", "these", "it");

	private BlockWords() {}

	/**
	 * One owner ask, parsed once — the same words the mine and place orders already resolve, held still.
	 *
	 * <p>The scan visits tens of thousands of squares, so the ask is parsed at the door instead of on
	 * every block: {@link #matches} is then one set test per block, and the words are normalised once.
	 * {@code tagPath} is the game's own collective name for a kind of block — there is no list of tags
	 * in this file, the caller offers the tags the game actually has and {@link #namesTag} answers
	 * whether one of them is what the owner said ("iron ore" is {@code minecraft:iron_ores}).
	 *
	 * @param words    the owner's words, for saying back
	 * @param asked    the words with fillers, plurals and case taken out
	 * @param logKind  whether the words mean "any log" rather than one kind of log
	 * @param tagPath  the game tag the words named, or null when they named none
	 */
	public record Ask(String words, Set<String> asked, boolean logKind, String tagPath) {

		public Ask {
			asked = asked == null ? Set.of() : Set.copyOf(asked);
		}

		/** Parse an ask out of the owner's words. Pure: no registry, no game. */
		public static Ask of(String words) {
			String ask = ItemWords.normalise(words);
			return new Ask(words == null ? "" : words.trim(), wordsOf(ask), isLogKind(ask), null);
		}

		/** The same ask, with the game tag it names. */
		public Ask withTag(String tagPath) {
			return new Ask(words, asked, logKind, tagPath);
		}

		public boolean empty() {
			return asked.isEmpty();
		}

		/** Does {@code tagPath} name this ask? "iron ore" and {@code iron_ores} are the same words. */
		public boolean namesTag(String tagPath) {
			if (asked.isEmpty() || tagPath == null || tagPath.isBlank()) return false;
			return wordsOf(tagPath).equals(asked);
		}

		/**
		 * Is this block one the owner asked about?
		 *
		 * @param blockPath the block's own registry path, no namespace
		 * @param blockIsLog whether the game tags the block as a log
		 * @param inNamedTag whether the block is in the tag {@link #tagPath} names
		 */
		public boolean matches(String blockPath, boolean blockIsLog, boolean inNamedTag) {
			if (asked.isEmpty() || blockPath == null || blockPath.isBlank()) return false;
			if (logKind) return blockIsLog || inNamedTag;
			if (inNamedTag) return true;
			Set<String> named = wordsOf(ItemWords.path(blockPath));
			return !named.isEmpty() && named.containsAll(asked);
		}
	}

	/** True when the words mean "any log" rather than one named kind of log. */
	public static boolean isLogKind(String words) {
		String ask = ItemWords.normalise(words);
		if (ask.isEmpty()) return false;
		Set<String> tokens = wordsOf(ask);
		if (tokens.isEmpty()) return false;
		for (String token : tokens) {
			if (!LOG_WORDS.contains(token)) return false;
		}
		return true;
	}

	/** True when {@code words} names the block whose registry path is {@code blockPath}. */
	public static boolean matches(String words, String blockPath, boolean blockIsLog) {
		String ask = ItemWords.normalise(words);
		if (ask.isEmpty() || blockPath == null || blockPath.isBlank()) return false;
		if (isLogKind(ask)) return blockIsLog;
		String path = ItemWords.path(blockPath);
		Set<String> asked = wordsOf(ask);
		Set<String> named = wordsOf(path);
		if (asked.isEmpty() || named.isEmpty()) return false;
		return named.containsAll(asked);
	}

	private static Set<String> wordsOf(String underscore) {
		Set<String> out = new LinkedHashSet<>();
		for (String word : underscore.toLowerCase(Locale.ROOT).split("_")) {
			String singular = ItemWords.singular(word);
			if (singular.isBlank() || FILLER.contains(singular)) continue;
			out.add(singular);
		}
		return out;
	}
}
