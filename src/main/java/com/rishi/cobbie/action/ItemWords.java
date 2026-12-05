package com.rishi.cobbie.action;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the owner called a thing, matched against what the game calls it.
 *
 * <p>This exists because "bring me 16 iron" has to become {@code minecraft:iron_ingot} without anybody
 * writing down that iron is the ingot. <b>There is no alias table here.</b> The candidates are registry
 * ids — the game's own names — and the rules only say how a word relates to a name: the same word, the
 * same word with its plural, every word of the ask inside the name, or the ask inside the name.
 *
 * <p>The order of the rules is the order of how sure a match is, and a rule that finds <i>several</i>
 * candidates stops there rather than falling through to a looser one. Several equally good answers are a
 * question, never a pick: handing over the wrong iron because one guess was convenient is exactly the
 * failure this file is written against. {@link Result#ambiguous()} is the caller's cue to say which.
 *
 * <p>Pure on purpose — the list of names is passed in — so the unit tier can hold every rule still
 * without a game, and the entity decides which names are worth offering (his bag, the boxes he remembers,
 * what he can see). The same list is what makes "iron" unambiguous when the only iron thing he knows about
 * is the ingot in a chest.
 */
public final class ItemWords {

	/**
	 * The answer: one name, or the ones that matched equally well.
	 *
	 * @param id         the chosen registry id, or null when nothing or too many things matched
	 * @param candidates everything that matched at the winning strength, empty when nothing did
	 */
	public record Result(String id, List<String> candidates) {

		public Result {
			candidates = candidates == null ? List.of() : List.copyOf(candidates);
		}

		public boolean ok() {
			return id != null;
		}

		/** Several things match, so the owner has to say which. The caller phrases the question. */
		public boolean ambiguous() {
			return id == null && candidates.size() > 1;
		}

		static Result chosen(String id) {
			return new Result(id, List.of(id));
		}

		static Result none() {
			return new Result(null, List.of());
		}
	}

	private ItemWords() {}

	/**
	 * The owner's words as a registry path: lower case, spaces and runs of punctuation become one
	 * underscore, and a namespace they typed is dropped because a person says "minecraft:iron_ingot"
	 * the same way they say "iron_ingot".
	 */
	public static String normalise(String raw) {
		if (raw == null) return "";
		String s = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
		StringBuilder out = new StringBuilder(s.length());
		boolean gap = false;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			boolean keep = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == ':';
			if (keep) {
				out.append(c);
				gap = false;
			} else if (!gap && out.length() > 0) {
				out.append('_');
				gap = true;
			}
		}
		String v = out.toString();
		while (v.endsWith("_")) v = v.substring(0, v.length() - 1);
		int colon = v.indexOf(':');
		if (colon >= 0) v = v.substring(colon + 1);
		return v;
	}

	/** A word without its plural: "ingots" is "ingot". Words that end in "ss" and the short ones keep their s. */
	public static String singular(String word) {
		if (word == null) return "";
		String w = word.trim().toLowerCase(Locale.ROOT);
		if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us")) {
			return w.substring(0, w.length() - 1);
		}
		return w;
	}

	/** The bare name of a registry id: "minecraft:oak_planks" is "oak_planks". */
	public static String path(String id) {
		if (id == null) return "";
		String v = id.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
		int colon = v.indexOf(':');
		return colon < 0 ? v : v.substring(colon + 1);
	}

	/**
	 * Match the owner's words against the names offered.
	 *
	 * <p>Rules, strongest first: the same name; the same name with or without its plural; every word of
	 * the ask is a word of the name; the ask appears inside the name. Nothing matches, or several match at
	 * the same strength, and the answer says so.
	 */
	public static Result resolve(String words, Collection<String> ids) {
		String ask = normalise(words);
		if (ask.isEmpty() || ids == null || ids.isEmpty()) return Result.none();

		List<String> names = new ArrayList<>(new LinkedHashSet<>(ids));
		names.removeIf(id -> id == null || id.isBlank());

		List<String> exact = new ArrayList<>();
		for (String id : names) {
			if (path(id).equals(ask)) exact.add(id);
		}
		Result result = decide(exact);
		if (result != null) return result;

		String askSingular = singular(ask);
		List<String> byPlural = new ArrayList<>();
		for (String id : names) {
			String p = path(id);
			if (askSingular.equals(p) || askSingular.equals(singular(p))
					|| singular(ask).equals(p) || singular(ask).equals(singular(p))) {
				byPlural.add(id);
			}
		}
		result = decide(byPlural);
		if (result != null) return result;

		Set<String> askWords = new LinkedHashSet<>();
		for (String word : ask.split("_")) {
			if (!word.isBlank()) askWords.add(singular(word));
		}
		List<String> byWords = new ArrayList<>();
		for (String id : names) {
			Set<String> nameWords = new LinkedHashSet<>();
			for (String word : path(id).split("_")) {
				if (!word.isBlank()) nameWords.add(singular(word));
			}
			if (nameWords.containsAll(askWords)) byWords.add(id);
		}
		result = decide(byWords);
		if (result != null) return result;

		List<String> byPiece = new ArrayList<>();
		for (String id : names) {
			if (path(id).contains(askSingular)) byPiece.add(id);
		}
		result = decide(byPiece);
		return result == null ? Result.none() : result;
	}

	/** One match is an answer; several at the same strength are a question; none means try the next rule. */
	private static Result decide(List<String> matches) {
		if (matches.isEmpty()) return null;
		if (matches.size() == 1) return Result.chosen(matches.get(0));
		List<String> sorted = new ArrayList<>(matches);
		sorted.sort(String::compareTo);
		return new Result(null, sorted);
	}

	/** The ids one remembered container's fact names, in the order the fact names them. */
	public static List<String> idsNamedIn(String fact, Collection<String> known) {
		List<String> out = new ArrayList<>();
		if (fact == null || fact.isBlank() || known == null || known.isEmpty()) return out;
		Set<String> names = new LinkedHashSet<>();
		for (String id : known) {
			if (id != null && !id.isBlank()) names.add(path(id));
		}
		for (String token : fact.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+")) {
			if (token.length() < 3) continue;
			if (names.contains(token)) {
				String match = null;
				for (String id : known) {
					if (path(id).equals(token)) {
						match = id;
						break;
					}
				}
				if (match != null && !out.contains(match)) out.add(match);
			}
		}
		return out;
	}
}
