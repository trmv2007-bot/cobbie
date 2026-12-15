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
