package com.rishi.cobbie.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The kind of thing an owner's mine-style order names, if it names one at all.
 *
 * <p>"mine some logs for me" and "mine wood for me" carry the block kind in the owner's words; the
 * model is not asked to do arithmetic on where that kind is. This parser only lifts the noun phrase
 * out of the order — the entity decides which block in the world matches it and where it stands.
 */
public final class MineOrder {

	private static final Set<String> VERBS = Set.of("mine", "dig", "chop", "cut", "break");

	private static final Set<String> LEAD = Set.of(
			"cobbie", "please", "pls", "can", "could", "would", "will", "you", "u", "just", "go", "and",
			"kindly", "bro", "bruh");

	private static final Set<String> SKIP = Set.of(
			"some", "a", "an", "the", "any", "all", "of", "those", "these", "that", "this", "my", "your",
			"more", "few");

	private static final Set<String> STOP = Set.of(
			"for", "please", "pls", "now", "here", "there", "thanks", "thank", "me", "us", "near", "by",
			"around", "in", "on", "at", "from", "under", "behind", "beside", "with", "to", "about",
			"quickly", "quick", "right", "away", "back", "over");

	private static final Set<String> GENERIC = Set.of(
			"block", "blocks", "thing", "things", "stuff", "it", "something", "anything");

	private MineOrder() {}

	/** The kind noun phrase, e.g. "logs", "wood", "oak logs", "iron ore", or null. */
	public static String kind(String raw) {
		if (raw == null) return null;
		String text = raw.toLowerCase(Locale.ROOT).replaceAll("[!?.,;:]+", " ").trim()
				.replaceAll("\\s+", " ");
		if (text.isEmpty()) return null;
		String[] tokens = text.split(" ");
		int i = 0;
		while (i < tokens.length && LEAD.contains(tokens[i]) && !VERBS.contains(tokens[i])) i++;
		if (i >= tokens.length || !VERBS.contains(tokens[i])) return null;

		List<String> kind = new ArrayList<>();
		for (int j = i + 1; j < tokens.length; j++) {
			String token = tokens[j];
			if (STOP.contains(token)) {
				if (!kind.isEmpty()) break;
				continue;
			}
			if (SKIP.contains(token)) continue;
			if (token.chars().allMatch(Character::isDigit)) continue;
			if (!token.matches("[a-z]+")) continue;
			kind.add(token);
			if (kind.size() >= 4) break;
		}
		if (kind.isEmpty()) return null;
		String phrase = String.join(" ", kind);
		if (GENERIC.contains(phrase)) return null;
		return phrase;
	}
}
