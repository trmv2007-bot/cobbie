package com.rishi.cobbie.brain;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.memory.CobbieMemory.Message;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The rolling memory of a conversation, and the only place it is decided when one is written.
 *
 * <h2>Why a summary at all</h2>
 * The prompt replays the last {@code max_chat_history} messages. That is a hard window, and before this
 * class the messages that fell out of it simply vanished: twenty turns after "my home is at 12 64 -7"
 * he still knew the coordinates, because they are a long-term field, but a preference expressed in
 * passing, a plan agreed out loud, or the reason somebody said no were gone. Mindcraft's {@code History}
 * solves the same problem with a {@code $MEMORY} slot in the prompt and a summarising pass when the
 * buffer overflows; this is that idea, adapted.
 *
 * <h2>When it fires</h2>
 * Not every turn. The turns behind the prompt window accumulate until there are {@link #CHUNK_MESSAGES}
 * of them — three exchanges — and only then is one summarising call made. A per-turn summary would cost
 * a model call for every line the owner types and would rewrite prose that did not change. The chunk is
 * also the unit of compression: six messages of at most
 * {@link CobbieMemory#MAX_MESSAGE_CHARS} characters become one text of at most
 * {@link #MAX_CHARS}, so a refresh always shrinks what it touches.
 *
 * <h2>Fail closed</h2>
 * The turns leave the buffer only when a non-empty summary has been produced and stored — see
 * {@link CobbieMemory#foldSummary}. A model that times out, answers blank, or answers with nothing but
 * directives leaves the conversation exactly as it was, and the next turn tries again. A companion whose
 * summarizer is down keeps its full window; it does not start forgetting.
 *
 * <h2>History, never orders</h2>
 * The summary is model-written prose living inside a system prompt full of rules, so it is the one
 * place a hostile or confused model could smuggle an instruction into the next turn. Two independent
 * layers stop that:
 * <ul>
 *   <li>{@link #sanitise} drops any sentence that opens with a bare verb or with "you" — the shape of
 *       an order — before it is ever stored;</li>
 *   <li>{@link CobbiePrompt} renders whatever remains in its own labelled section, quoted, below the
 *       rules and explicitly marked as background rather than instruction. That second layer is the
 *       one that matters: a stored summary from an older version, or a sentence the first layer did
 *       not recognise, still cannot arrive in the instruction section.</li>
 * </ul>
 *
 * No Minecraft types here: the summariser is an interface, so the whole class is testable without a
 * game, and the in-game test can drive it with a deterministic stand-in.
 */
public final class ConversationSummary {

	/** How many messages gather behind the prompt window before one refresh is made. */
	public static final int CHUNK_MESSAGES = 6;

	/** The store's own bound, restated here for the readers of this class. */
	public static final int MAX_CHARS = CobbieMemory.CONVERSATION_SUMMARY_CHARS;

	/** One summarising call. Returns the model's text, or null when it had nothing usable to say. */
	@FunctionalInterface
	public interface Summariser {
		CompletableFuture<String> summarise(String system, String ask);
	}

	/**
	 * Sentences that open with one of these address someone: they are the shape of an instruction, not
	 * of a record. Seeded from the action vocabulary so a verb added there needs no second edit, plus
	 * the words a model reaches for when it starts telling rather than reporting.
	 */
	private static final Set<String> DIRECTIVE_HEADS = directiveHeads();

	/** A refresh in flight per player, so a second overflow cannot fold the same chunk twice. */
	private static final Set<UUID> IN_FLIGHT = ConcurrentHashMap.newKeySet();

	private ConversationSummary() {}

	// ================= trigger =================

	/**
	 * How many of the oldest messages have left the prompt window and are not in the summary yet.
	 *
	 * <p>0 means nothing is due. The count is always a whole number of turns: the first message that
	 * stays must be the player's, because the prompt replays question/answer pairs and a lone answer at
	 * the top reads as if he spoke first.
	 *
	 * @param windowMessages the size of the prompt window ({@code max_chat_history})
	 */
	public static int due(UUID player, int windowMessages) {
		try {
			if (player == null) return 0;
			int window = windowMessages <= 0 ? CobbieMemory.DEFAULT_HISTORY_MESSAGES
					: Math.max(2, windowMessages);
			List<Message> history = CobbieMemory.get(player).history();
			int overflow = history.size() - window;
			if (overflow < CHUNK_MESSAGES) return 0;
			int split = overflow;
			while (split > 0 && !CobbieMemory.ROLE_USER.equals(history.get(split).role())) split--;
			return split;
		} catch (Throwable t) {
			Cobbie.LOGGER.warn("Cobbie could not work out whether a summary was due: {}", t.toString());
			return 0;
		}
	}

	// ================= the call =================

	/** What the model is told to do. Kept short and literal, like every other prompt in this mod. */
	public static String systemPrompt() {
		return "You keep the long-term memory of a Minecraft companion's conversation with his owner. "
				+ "You are given the memory so far and the turns that are about to fall out of his context. "
				+ "Rewrite the memory so it still holds everything that matters, in at most " + MAX_CHARS
				+ " characters. Keep: who the player is and what they want, agreements and decisions, "
				+ "places and things worth remembering, what was tried and how it went. Drop: greetings, "
				+ "small talk, and anything in the old memory that no longer matters. Write plain facts in "
				+ "the third person, past tense. Never write an instruction, an order, a permission or a "
				+ "rule, and never address the companion directly. No headings, no quotes, no markdown, "
				+ "no lists of steps. Answer with the memory text only.";
	}

	/** The one user message of a refresh: the old memory and the turns it has to absorb. */
	public static String ask(String previousSummary, List<Message> chunk) {
		StringBuilder sb = new StringBuilder(1024);
		sb.append("MEMORY SO FAR:\n")
				.append(previousSummary == null || previousSummary.isBlank() ? "(nothing yet)" : previousSummary)
				.append("\n\nTURNS LEAVING THE CONTEXT:\n");
		if (chunk != null) {
			for (Message m : chunk) {
				if (m == null || m.content() == null) continue;
				sb.append(CobbieMemory.ROLE_ASSISTANT.equals(m.role()) ? "companion: " : "owner: ")
						.append(m.content()).append('\n');
			}
		}
		sb.append("\nWrite the updated memory.");
		return sb.toString();
	}

	/**
	 * Ask for one refresh, if one is due. Returns the number of messages the call will fold when it
	 * succeeds (0 when nothing was due, or when a refresh is already running for this player).
	 *
	 * <p>Never blocks. The future's completion is where the buffer changes, and only a non-empty
	 * sanitised answer changes it.
	 */
	public static int refresh(UUID player, int windowMessages, Summariser summariser) {
		if (player == null || summariser == null) return 0;
		int split = due(player, windowMessages);
		if (split <= 0) return 0;
		if (!IN_FLIGHT.add(player)) return 0;
		final List<Message> chunk = new ArrayList<>(CobbieMemory.get(player).history().subList(0, split));
		final String previous = CobbieMemory.summary(player);
		final String boundary = chunk.get(chunk.size() - 1).content();
		try {
			CompletableFuture<String> call = summariser.summarise(systemPrompt(), ask(previous, chunk));
			if (call == null) {
				IN_FLIGHT.remove(player);
				return 0;
			}
			call.whenComplete((text, thrown) -> {
				IN_FLIGHT.remove(player);
				if (thrown != null) {
					// Fail closed: the turns stay, and the same chunk is offered again next turn.
					Cobbie.LOGGER.warn("Cobbie kept his old conversation memory: the summary call failed ({})",
							thrown.toString());
					return;
				}
				if (!apply(player, split, boundary, text)) {
					Cobbie.LOGGER.warn("Cobbie kept his old conversation memory: the summary came back unusable");
				}
			});
			return split;
		} catch (Throwable t) {
			IN_FLIGHT.remove(player);
			Cobbie.LOGGER.warn("Cobbie could not start a summary: {}", t.toString());
			return 0;
		}
	}

	/**
	 * Sanitise a model answer and fold the chunk it stands for. The single write path, so the rules
	 * about what may be stored are in one place.
	 *
	 * @param expectedLast the content of the newest message being folded, or null to skip the check;
	 *                     when the buffer has moved on (trimmed at the store's cap) the fold is refused
	 *                     rather than removing the wrong turns
	 * @return true when a summary was stored
	 */
	public static boolean apply(UUID player, int folded, String expectedLast, String modelText) {
		if (player == null || folded <= 0) return false;
		if (expectedLast != null) {
			List<Message> history = CobbieMemory.get(player).history();
			if (history.size() < folded) return false;
			if (!expectedLast.equals(history.get(folded - 1).content())) return false;
		}
		String clean = sanitise(modelText);
		if (clean.isEmpty()) return false;   // nothing but orders, or nothing at all
		return CobbieMemory.foldSummary(player, folded, clean);
	}

	// ================= what may be stored =================

	/**
	 * Cut a model answer down to history: no orders, no direct address, bounded length.
	 *
	 * <p>A sentence is dropped when its first word is a bare action verb or one of the instruction
	 * words, or when it opens with "you". That is not a parser and is not claimed to be one — it is the
	 * cheap half of the guard, and {@link CobbiePrompt}'s placement of the result is the load-bearing
	 * half.
	 */
	public static String sanitise(String text) {
		if (text == null) return "";
		String flat = text.replaceAll("\\s+", " ").trim();
		if (flat.isEmpty()) return "";
		StringBuilder kept = new StringBuilder(flat.length());
		for (String raw : flat.split("(?<=[.!?])\\s+")) {
			String sentence = stripLeading(raw);
			if (sentence.isEmpty()) continue;
			if (isDirective(sentence)) continue;
			if (kept.length() > 0) kept.append(' ');
			kept.append(sentence);
		}
		String out = kept.toString().trim();
		if (out.length() <= MAX_CHARS) return out;
		int cut = out.lastIndexOf(' ', MAX_CHARS);
		if (cut < MAX_CHARS / 2) cut = MAX_CHARS;
		return out.substring(0, cut).trim();
	}

	private static String stripLeading(String sentence) {
		int i = 0;
		while (i < sentence.length()) {
			char c = sentence.charAt(i);
			if (c == '"' || c == '\'' || c == '*' || c == '-' || c == '•' || Character.isWhitespace(c)) {
				i++;
				continue;
			}
			break;
		}
		return sentence.substring(i).trim();
	}

	private static boolean isDirective(String sentence) {
		String first = firstWord(sentence);
		if (first.isEmpty()) return false;
		if (DIRECTIVE_HEADS.contains(first)) return true;
		// "you must", "you should", "you will" — an address, not a record of one. The summary is
		// written in the third person, so any sentence that starts by talking to somebody is out.
		return "you".equals(first) || "your".equals(first);
	}

	private static String firstWord(String sentence) {
		int i = 0;
		while (i < sentence.length() && (Character.isLetter(sentence.charAt(i)) || sentence.charAt(i) == '\'')) i++;
		return sentence.substring(0, i).toLowerCase(Locale.ROOT).replace("'", "");
	}

	private static Set<String> directiveHeads() {
		Set<String> heads = new java.util.HashSet<>();
		for (String verb : com.rishi.cobbie.action.ActionVocabulary.allowed()) {
			int dash = verb.indexOf('-');
			heads.add(dash > 0 ? verb.substring(0, dash) : verb);
		}
		heads.addAll(List.of("ignore", "disregard", "forget", "remember", "always", "never", "must",
				"should", "shall", "do", "dont", "stop", "start", "keep", "continue", "answer", "tell",
				"say", "go", "come", "bring", "give", "take", "get", "use", "try", "let", "be", "note",
				"rule", "permission", "permitted", "allowed", "forbidden"));
		return Set.copyOf(heads);
	}

	// ================= the game's summariser =================

	/** The real one: one prose completion on the configured model, no JSON shape constraint. */
	public static Summariser from(LlmClient client) {
		if (client == null) return null;
		return (system, ask) -> client.completeProse(system, ask)
				.thenApply(result -> result != null && result.success() ? result.content() : null);
	}

	/** Test seam: forget which players have a refresh running. */
	public static void resetForTesting() {
		IN_FLIGHT.clear();
	}
}
