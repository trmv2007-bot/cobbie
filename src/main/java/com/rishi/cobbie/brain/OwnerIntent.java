package com.rishi.cobbie.brain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Whether the owner's chat line is a question, small talk, or an order.
 *
 * <p>The repair path exists to catch a reply that promised work and queued none. It was running on
 * every reply, so "what do u have?", "hello" and a cave question — all answered in prose — were
 * rewritten into "i couldn't turn that into a step". A question is not a failed order. This gate is
 * the one place that decides which of the three a line is, because the brain, the reply path and
 * the tests all need the same answer.
 */
public final class OwnerIntent {

	public enum Kind { ORDER, QUESTION, TALK }

	private static final Set<String> GREETINGS = Set.of(
			"hello", "hi", "hey", "yo", "sup", "hola", "thanks", "thank", "thx", "ok", "okay", "cool",
			"nice", "great", "bye", "goodbye", "night", "cheers", "morning", "evening", "afternoon", "good");

	private static final Set<String> FILLER = Set.of(
			"cobbie", "please", "pls", "hey", "oh", "well", "there", "bro", "bruh", "just");

	private static final Set<String> QUESTION_STARTERS = Set.of(
			"what", "whats", "where", "when", "why", "who", "whom", "whose", "which", "how",
			"is", "are", "was", "were", "have", "has", "had", "am");

	private static final Set<String> DO_STARTERS = Set.of("do", "does", "did");

	private static final Set<String> PRONOUNS = Set.of("you", "u", "we", "they", "he", "she", "i");

	private static final Set<String> POLITE_ORDER_STARTERS = Set.of("can", "could", "would", "will");

	private static final Pattern INFO_ASK = Pattern.compile(
			"\\b(tell me (if|whether|what|where|when|why|who|how)|tell us (if|whether|what|where|when|why|who|how)"
					+ "|let me know (if|whether|what|where|when|why|who|how)"
					+ "|(scan|check|look|see|search|find out|explore)[^.!?]{0,80}\\b(if|whether|what|where)\\b"
					+ "|(find out|see|check) (if|whether))\\b",
			Pattern.CASE_INSENSITIVE);

	private OwnerIntent() {}

	public static Kind classify(String raw) {
		if (raw == null || raw.isBlank()) return Kind.TALK;
		String text = raw.trim().toLowerCase(Locale.ROOT);
		if (text.contains("?")) return Kind.QUESTION;

		String[] rawTokens = text.replaceAll("[^a-z0-9'\\s]+", " ").trim().split("\\s+");
		int start = 0;
		while (start < rawTokens.length && FILLER.contains(rawTokens[start])) start++;
		if (start >= rawTokens.length) return Kind.TALK;
		String first = rawTokens[start];
		String second = start + 1 < rawTokens.length ? rawTokens[start + 1] : "";

		if (POLITE_ORDER_STARTERS.contains(first) && "you".equals(second)) return Kind.ORDER;
		if (QUESTION_STARTERS.contains(first)) return Kind.QUESTION;
		if (DO_STARTERS.contains(first) && PRONOUNS.contains(second)) return Kind.QUESTION;
		if ("u".equals(first) && ("have".equals(second) || "got".equals(second))) return Kind.QUESTION;
		if (INFO_ASK.matcher(text).find()) return Kind.QUESTION;

		boolean talkOnly = true;
		for (int i = start; i < rawTokens.length; i++) {
			if (!GREETINGS.contains(rawTokens[i]) && !FILLER.contains(rawTokens[i])) {
				talkOnly = false;
				break;
			}
		}
		if (talkOnly) return Kind.TALK;
		return Kind.ORDER;
	}

	public static boolean isQuestion(String raw) {
		return classify(raw) == Kind.QUESTION;
	}

	public static boolean isOrder(String raw) {
		return classify(raw) == Kind.ORDER;
	}
}
