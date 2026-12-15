package com.rishi.cobbie.brain;

import java.util.List;
import java.util.Locale;

/**
 * Short commands a player actually types, handled without asking the model.
 *
 * <p>The model is good at conversation and bad at "do exactly what I said": in a real session
 * "wave bruh" produced "Waving hello!" with no action behind it, and "come here" produced "Coming
 * right over!" without moving. Prompt rules did not fix that. This is the deterministic path for the
 * handful of imperatives that need no coordinates and no judgement — if one of these matches, the verb
 * runs, whatever the model would have said.
 *
 * <p>Deliberately conservative: only messages of a few words, only at the start of the message, and
 * only verbs the owner has permitted. Anything ambiguous goes to the model as before.
 */
final class Imperatives {

	/** A recognised command: the verb to queue, its target (item id, usually empty), and any count. */
	record Hit(String verb, String target, String data) {

		Hit(String verb, String target) {
			this(verb, target, "");
		}
	}

	/** Words that are noise around the verb, stripped before matching a target item. */
	private static final List<String> FILLER = List.of(
			"cobbie", "please", "pls", "bro", "bruh", "buddy", "man", "now", "quick", "quickly",
			"your", "ur", "youre", "the", "a", "an", "some", "all", "of", "those", "these", "that", "this", "it");

	private Imperatives() {}

	/** "diamonds" is "diamond": players pluralise, the registry does not. */
	private static String singular(String word) {
		if (word.length() > 4 && word.endsWith("s") && !word.endsWith("ss")) {
			return word.substring(0, word.length() - 1);
		}
		return word;
	}


	/**
	 * @return the command to run, or null when this is normal conversation.
	 */
	static Hit match(String raw) {
		if (raw == null) return null;
		String text = raw.toLowerCase(Locale.ROOT).replaceAll("[!.,?]+", " ").trim().replaceAll("\\s+", " ");
		if (text.isEmpty() || text.split(" ").length > 8) return null;

		List<String> words = List.of(text.split(" ")).stream()
				.filter(w -> !FILLER.contains(w))
				.toList();
		if (words.isEmpty()) return null;
		String head = words.get(0);
		// Matching happens on the words that are left, so "cobbie come" and "come" are the same request.
		String core = String.join(" ", words);

		if (head.equals("wave") || core.equals("wave hello") || core.equals("wave hi") || core.equals("say hi")) {
			return new Hit("wave", "");
		}
		if (head.equals("stay") || head.equals("stop") || core.equals("wait there") || head.equals("halt")) {
			return new Hit("stay", "");
		}
		if (core.equals("come") || core.equals("come here") || core.equals("come to me")
				|| core.equals("follow me") || core.equals("follow") || core.equals("come with me")) {
			return new Hit("follow", "");
		}
		if (head.equals("pick") && (text.contains("up") || text.contains("item") || text.contains("that"))) {
			return new Hit("collect", "");
		}
		if (head.equals("inventory") || head.equals("bag") || text.contains("what do you have")
				|| text.contains("what have you got") || text.contains("carrying")) {
			return new Hit("bag", "");
		}
		if (head.equals("drop") || core.equals("drop it") || head.equals("toss")) {
			String target = words.size() > 1 ? singular(String.join("_", words.subList(1, words.size()))) : "";
			return new Hit("drop", target);
		}
		if (head.equals("look") && words.contains("up")) {
			String query = text.substring(text.indexOf("up") + 2).trim();
			return query.isEmpty() ? null : new Hit("lookup", query);
		}
		// "scan for lava", "scan around for cows", "survey the ground": a look, not an errand. The words
		// left are the owner's name for the thing, read by the scan in the same vocabulary the orders
		// use. Only short lines match, which is what keeps a nine-word sentence that happens to open
		// with "scan" on the fact path, where it is answered as the question it is.
		if (head.equals("scan") || head.equals("survey") || head.equals("sweep") || head.equals("prospect")
				|| head.equals("scout")) {
			return new Hit("scan", scanTarget(words));
		}
		if (text.startsWith("search for ")) {
			return new Hit("lookup", text.substring("search for ".length()).trim());
		}
		// "bring me 16 iron" is four words and a count, and no coordinates at all: the whole errand is
		// finding where the thing is, which is exactly what the model cannot know and the world can.
		if (head.equals("fetch") || head.equals("bring") || core.startsWith("get me ")
				|| core.startsWith("grab me ") || core.startsWith("fetch me ")
				|| core.startsWith("bring me ")) {
			Hit errand = errand(words);
			if (errand != null) return errand;
		}
		return null;
	}

	/** Words that describe an errand rather than name a thing: "get me out of here" is not a fetch. */
	private static final List<String> NOT_A_THING = List.of(
			"out", "here", "there", "up", "down", "back", "over", "away", "around", "something",
			"anything", "help", "home", "rest", "food", "water", "it");

	/**
	 * "bring me 16 iron" reads as fetch, target iron, data 16 — the number is the count wherever it
	 * falls, and the words left over are the owner's name for the thing.
	 */
	private static Hit errand(List<String> words) {
		int count = 1;
		java.util.List<String> named = new java.util.ArrayList<>();
		for (String word : words) {
			if (word.equals("fetch") || word.equals("bring") || word.equals("get") || word.equals("grab")
					|| word.equals("me") || word.equals("for") || word.equals("to")) {
				continue;
			}
			if (!word.isEmpty() && word.chars().allMatch(Character::isDigit)) {
				try {
					count = Math.min(999, Math.max(1, Integer.parseInt(word)));
				} catch (NumberFormatException ignored) {
					// a number too long to read is no number
				}
				continue;
			}
			named.add(word);
		}
		if (named.isEmpty() || named.size() > 4) return null;
		for (String word : named) {
			if (NOT_A_THING.contains(word)) return null;
		}
		StringBuilder target = new StringBuilder();
		for (String word : named) {
			if (target.length() > 0) target.append('_');
			target.append(singular(word));
		}
		return new Hit("fetch", target.toString(), String.valueOf(count));
	}

	/** Words that say where to look rather than what to look for: "scan around for the ground". */
	private static final List<String> NOT_A_TARGET = List.of(
			"around", "about", "for", "the", "area", "place", "location", "ground", "here", "nearby",
			"near", "below", "under", "all", "some", "any", "scan", "survey", "sweep", "prospect", "scout");

	/** The thing a scan order asks about, in the words the scan reads; blank means the caves. */
	private static String scanTarget(List<String> words) {
		StringBuilder target = new StringBuilder();
		for (String word : words) {
			if (FILLER.contains(word) || NOT_A_TARGET.contains(word)) continue;
			if (target.length() > 0) target.append('_');
			target.append(singular(word));
		}
		return target.toString();
	}

}
