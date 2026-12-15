package com.rishi.cobbie.opportunity;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.brain.LlmClient;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.presence.ActionTiming;
import com.rishi.cobbie.presence.ThreatWatch;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Asks the model which opportunity to take: one id, or a rejection that means WAIT.
 *
 * <p>This is the whole of the model's authority over what he does next. It is not asked to plan, to write
 * prose, or to describe the world; it is handed a shortlist of things he can start this second and
 * answers with a name from that list. The request goes out with the server's own JSON mode so the shape
 * is not a matter of obedience.
 *
 * <p><b>Every failure is WAIT.</b> No brain configured, a dead socket, an empty answer, prose instead of
 * an object, an id that was never offered: each becomes an explicit rejection carrying its reason, never
 * a quiet pick of the first candidate. The distinction matters because the alternative is invisible — a
 * fallback would look exactly like a model that chose, and the shortlist would be the old picker wearing
 * a new coat. {@link Origin} records which happened, so a session log can tell its own story.
 *
 * <p><b>Three ways to ask the same question.</b> {@link Style} exists because the format is itself a
 * hypothesis about a small model's judgement, and a hypothesis that is never measured is a preference.
 * {@code PROSE} is the format every earlier release shipped: sequential {@code op-N} ids, a sentence of
 * reason and benefit per candidate, a free-text reason allowed with WAIT. {@code OPAQUE} keeps the
 * question but makes the interface plain: four-character labels that carry no ranking, a presentation
 * order shuffled away from the assessor's kind order, every field bounded to a few words, and the answer
 * constrained by the server's own JSON schema. {@code SCORECARD} adds the one thing the design steer
 * asked for — a 0..2 score for benefit, urgency and burden on every candidate before the pick — so the
 * model commits to numbers before it commits to a name. The live session in
 * {@code metrics/live-model-*.md} measures all three; {@link #SHIPPED} names the one the game runs.
 */
public final class OpportunitySelector {

	/**
	 * Where a decision came from: the model's own words, the failure that stood in for them, or a script
	 * standing in for the model at the boundary.
	 *
	 * <p>{@code SCRIPTED} exists so a measurement can never be mistaken for a model's: the in-game gate
	 * injects its answers through exactly the socket the model would use, and the recorder has to be able
	 * to say so. A session where the model chose and a session where a test chose must not read the same.
	 */
	public enum Origin {
		MODEL, MODEL_REJECTED, FALLBACK_REJECTED, SCRIPTED;

		public String label() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/** How the shortlist is presented to the model, and what shape its answer must have. */
	public enum Style {
		PROSE, OPAQUE, SCORECARD;

		public String label() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/**
	 * The format the game itself uses. Chosen by the live measurement, not by taste: see
	 * {@code metrics/live-model-0.100.0.md} for the numbers and the losing format's results.
	 */
	public static final Style SHIPPED = Style.OPAQUE;

	/**
	 * One answer. {@code opportunityId} null means WAIT, and {@code why} always says something a person
	 * could read: for a model rejection it is the model's reason, for a fallback it is what went wrong.
	 */
	public record Decision(String opportunityId, String why, Origin origin) {
		public boolean isWait() {
			return opportunityId == null || opportunityId.isBlank();
		}

		public String describe() {
			return isWait() ? "wait (" + why + ")" : opportunityId;
		}

		public static Decision pick(String id) {
			return new Decision(id == null ? "" : id.trim(), "", Origin.MODEL);
		}

		public static Decision rejected(String why) {
			return new Decision(null, clean(why, "no reason given"), Origin.MODEL_REJECTED);
		}

		public static Decision failedClosed(String why) {
			return new Decision(null, clean(why, "no answer"), Origin.FALLBACK_REJECTED);
		}

		private static String clean(String why, String fallback) {
			if (why == null || why.isBlank()) return fallback;
			String v = why.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
			return v.length() <= 120 ? v : v.substring(0, 117) + "...";
		}
	}

	/**
	 * One candidate as the model sees it: the label it must name, and the opportunity that label stands
	 * for. The mapping never leaves deterministic code — the model is never asked to reconstruct it.
	 */
	public record Card(String id, Opportunity opportunity) {}

	/**
	 * One decision with the presentation that produced it. The cycle only needs {@link #decision}, but a
	 * measurement needs to know which slot the pick occupied and how the candidates were labelled, or
	 * "it chose the second one" cannot be told from "it chose the useful one".
	 */
	public record Ask(Style style, List<Card> presented, Decision decision, String detail) {

		public boolean isWait() {
			return decision.isWait();
		}

		/** Position of the pick in the presentation order, or -1 for WAIT. */
		public int chosenIndex() {
			if (isWait()) return -1;
			for (int i = 0; i < presented.size(); i++) {
				if (presented.get(i).opportunity().id().equals(decision.opportunityId())) return i;
			}
			return -1;
		}

		/** The label the model actually named, or null for WAIT. */
		public String chosenCardId() {
			if (isWait()) return null;
			for (Card card : presented) {
				if (card.opportunity().id().equals(decision.opportunityId())) return card.id();
			}
			return null;
		}

		public Opportunity chosen() {
			if (isWait()) return null;
			for (Card card : presented) {
				if (card.opportunity().id().equals(decision.opportunityId())) return card.opportunity();
			}
			return null;
		}
	}

	/**
	 * A stand-in for the model's text, set only by the in-game gate.
	 *
	 * <p>The gate cannot use a model: the suite runs with nothing listening at 11434, and an 8B model
	 * could not be made to answer "B" because a test wants B. So the answer is injected as the text the
	 * model would send, at the exact line it would arrive on, and everything after it — the parser, the
	 * decision gate, the plan runner — is the shipped code. Production never sets this, and
	 * {@link Origin#SCRIPTED} keeps the two apart in the session log.
	 *
	 * <p>The script sees the cards the model would see, not the assessor's list: if the shipped format
	 * labels a candidate {@code c4f2}, a scripted answer that names {@code op-2} would be testing a
	 * boundary that no longer exists.
	 */
	private static volatile java.util.function.Function<List<Card>, String> script;

	/** One question at a time: two in flight would race for the same body and the same plan runner. */
	private static final AtomicInteger inFlight = new AtomicInteger();

	private OpportunitySelector() {}

	/** Put a script at the model's boundary. Test-only; production leaves it null. */
	public static void setScript(java.util.function.Function<List<Card>, String> answerer) {
		script = answerer;
	}

	public static void clearScript() {
		script = null;
	}

	/**
	 * One real answer as it came off the wire: the prompts as sent, the model's own text, the decision the
	 * shipped parser read out of it, and how long it took.
	 *
	 * <p>The live session needs the raw answer, not a summary of it. A measurement that only kept the pick
	 * could not tell "the model chose the second candidate" from "the model wrote prose and the parser fell
	 * back", and those are opposite findings about the same session.
	 */
	public record Exchange(Style style, Ask ask, String systemPrompt, String userPrompt, String raw,
			long startedAtMillis, long finishedAtMillis) {

		public long millis() {
			return finishedAtMillis - startedAtMillis;
		}
	}

	/**
	 * A replacement system prompt for a measurement, per format; null where the shipped prompt stands.
	 * Set only by a live session, never by the game: a prompt is a hypothesis, and the session in
	 * {@code metrics/} measures one by leaving the deck, the schema and the parser alone and changing
	 * only the words the model is addressed in.
	 */
	private static volatile java.util.function.Function<Style, String> promptOverride;

	/** Ask with a different system prompt. Test-only, like {@link #setScript}. */
	public static void setPromptOverride(java.util.function.Function<Style, String> override) {
		promptOverride = override;
	}

	public static void clearPromptOverride() {
		promptOverride = null;
	}

	/** Where real answers are reported for measurement; null in a normal session. */
	private static volatile java.util.function.Consumer<Exchange> observer;

	/** Watch every answer the real model gives. Measurement only; never required for a decision. */
	public static void observe(java.util.function.Consumer<Exchange> sink) {
		observer = sink;
	}

	public static void stopObserving() {
		observer = null;
	}

	/** Show the answer to the observer without letting a broken sink change what the game does. */
	private static void notice(Exchange exchange) {
		java.util.function.Consumer<Exchange> sink = observer;
		if (sink == null) return;
		try {
			sink.accept(exchange);
		} catch (Throwable broken) {
			Cobbie.LOGGER.warn("Cobbie: a decision observer threw ({}); the decision stands",
					broken.toString());
		}
	}

	public static boolean scripted() {
		return script != null;
	}

	/** Whether a question is already out, so the tick does not stack a second one behind it. */
	public static boolean busy() {
		return inFlight.get() > 0;
	}

	// ------------------------------------------------------------------
	// The two parsers. Pure, and the seams every test drives.
	// ------------------------------------------------------------------

	/** How a card was named in the reply, or why it could not be read. Exactly one of these is set. */
	record Read(String id, boolean isWait, String why, String failure) {
		static Read picked(String id) {
			return new Read(id, false, "", null);
		}

		static Read waited(String why) {
			return new Read(null, true, why, null);
		}

		static Read failed(String why) {
			return new Read(null, false, null, why);
		}
	}

	/**
	 * The keys a model has been seen to name its answer under, the shipped one first.
	 *
	 * <p>Measured against the live KeyPool gateway on 2026-12-15: asked for {@code {"choice":"op-N"}},
	 * {@code nvidia/nemotron-3-ultra-550b} answered {@code {"card":"op-1","action":"find","target":
	 * "cave resources"}}. The card was right and a strict key reader called it a failed decision.
	 * A brain that is smarter than the previous one must not make the mod look dumber.
	 */
	private static final List<String> CHOICE_KEYS = List.of("choice", "card", "id", "pick", "option");

	/** A bare id is read only from a reply this short; a paragraph with an id in it is prose. */
	private static final int MAX_BARE_REPLY = 160;

	/** What a model says when it means WAIT in words rather than under the configured key. */
	private static final Set<String> WAIT_WORDS = Set.of(
			"wait", "none", "nothing", "skip", "no", "noop", "no-op", "hold", "standby", "idle");

	/**
	 * Read one answer against the ids it was given. Pure, and the seam every test drives.
	 *
	 * <p>Accepted: an id under {@code choice}, {@code card}, {@code id}, {@code pick} or
	 * {@code option}; an id embedded in a short value under one of those keys ("I pick c4f2"); a bare
	 * offered id anywhere in a short reply; or a WAIT word. The id is <b>validated against the offered
	 * list</b>, so tolerance about the shape never turns a name nobody offered into a pick.
	 */
	static Read readChoice(List<String> ids, String modelText) {
		if (ids == null || ids.isEmpty()) return Read.failed("nothing was offered");
		if (modelText == null || modelText.isBlank()) return Read.failed("the model answered nothing");
		String text = modelText.trim();
		// An array is a different answer shape, and "the first element" is a guess about which of them it
		// meant. Failing closed is the rule; being helpful here would be reading a choice out of a list.
		int arrayAt = text.indexOf('[');
		int objectAt = text.indexOf('{');
		if (arrayAt >= 0 && (objectAt < 0 || arrayAt < objectAt)) {
			return Read.failed("the answer was an array, not one object: " + shorten(text));
		}
		JsonObject object = firstObject(text);
		if (object != null) {
			for (String key : CHOICE_KEYS) {
				JsonElement el = object.get(key);
				if (el == null) continue;
				if (!el.isJsonPrimitive()) {
					// A key that means "the answer" holding an array or an object is a shape failure,
					// not permission to read a bare id out of the raw JSON.
					return Read.failed("the answer's " + key + " was not text: " + shorten(text));
				}
				// The first recognised key is the answer. If its value is not an offered id and not
				// WAIT, that is a real failure; trying a second key would be inventing a different answer.
				return fromValue(ids, el.getAsString(), object);
			}
			// An object with no recognised key is a different answer shape. A bare id inside one
			// (`{"answer":"op-1"}`) is the plan's answer field, not a card name, so it is not read.
			return Read.failed("the answer had no choice in it: " + shorten(text));
		}
		// No JSON at all: a short sentence that names exactly one offered id is still an answer.
		if (text.length() <= MAX_BARE_REPLY) {
			List<String> named = idsIn(ids, text);
			if (named.size() == 1) return Read.picked(named.get(0));
			if (named.size() > 1) {
				return Read.failed("named more than one id: " + String.join(", ", named));
			}
		}
		return Read.failed("the answer was not a JSON object: " + shorten(text));
	}

	/** A value under one of the answer keys: an offered id, WAIT, or a real failure. */
	private static Read fromValue(List<String> ids, String raw, JsonObject object) {
		String value = raw == null ? "" : raw.trim();
		if (value.isEmpty()) return Read.failed("the model answered an empty choice");
		if (WAIT_WORDS.contains(core(value))) {
			String why = text(object, "why");
			if (why.isBlank()) why = text(object, "reason");
			return Read.waited(why.isBlank() ? "the model chose WAIT" : why);
		}
		String trimmed = core(value);
		for (String id : ids) {
			if (id != null && id.equalsIgnoreCase(trimmed)) return Read.picked(id);
		}
		List<String> inside = idsIn(ids, value);
		if (inside.size() == 1) return Read.picked(inside.get(0));
		if (inside.size() > 1) {
			return Read.failed("named more than one id: " + String.join(", ", inside));
		}
		return Read.failed("chose '" + shorten(value) + "', which was not on the list");
	}

	/**
	 * Read the model's answer against the list it was given. Accepted: an id under any key a model has
	 * been seen to use, a bare id in a short reply, or a WAIT word. Everything else fails closed to WAIT
	 * with a reason naming the problem, and the raw reply is logged by {@link #ask}.
	 */
	public static Decision parse(Shortlist list, String modelText) {
		if (list == null || list.isEmpty()) return Decision.failedClosed("nothing was offered");
		Read read = readChoice(list.ids(), modelText);
		if (read.failure() != null) return Decision.failedClosed(read.failure());
		if (read.isWait()) return Decision.rejected(read.why());
		Opportunity picked = list.byId(read.id());
		if (picked == null) {
			return Decision.failedClosed("chose '" + read.id() + "', which was not on the list");
		}
		return Decision.pick(picked.id());
	}

	/**
	 * Read an answer to the label-based formats. The ids are opaque, so nothing here can fall back to a
	 * positional reading: a label that is not one of the cards is a WAIT, whatever it looks like. The
	 * scorecard's scores are not required for the decision — the choice is the decision — but they are
	 * kept in {@link Ask#detail} so a measurement can say whether the model actually filled its own
	 * scorecard.
	 */
	static Decision parseCards(List<Card> cards, String modelText) {
		if (cards == null || cards.isEmpty()) return Decision.failedClosed("nothing was offered");
		List<String> ids = new ArrayList<>(cards.size());
		for (Card card : cards) ids.add(card.id());
		Read read = readChoice(ids, modelText);
		if (read.failure() != null) return Decision.failedClosed(read.failure());
		if (read.isWait()) return Decision.rejected(read.why());
		for (Card card : cards) {
			if (card.id().equalsIgnoreCase(read.id())) return Decision.pick(card.opportunity().id());
		}
		return Decision.failedClosed("chose '" + read.id() + "', which was not on the list");
	}

	/** The offered ids that appear as whole tokens in the text, case-insensitively. */
	private static List<String> idsIn(List<String> ids, String text) {
		List<String> found = new ArrayList<>();
		for (String id : ids) {
			if (id == null || id.isBlank()) continue;
			java.util.regex.Pattern token = java.util.regex.Pattern.compile(
					"(?<![a-z0-9_-])" + java.util.regex.Pattern.quote(id) + "(?![a-z0-9_-])",
					java.util.regex.Pattern.CASE_INSENSITIVE);
			if (token.matcher(text).find() && !found.contains(id)) found.add(id);
		}
		return found;
	}

	/** An id stripped of the punctuation a model wraps around it, kept case-insensitive. */
	private static String core(String value) {
		return value.toLowerCase(Locale.ROOT).replaceAll("^[^a-z0-9]+|[^a-z0-9]+$", "");
	}

	/** A primitive field's text, or "" when it is absent or not a primitive. */
	private static String text(JsonObject object, String key) {
		JsonElement el = object.get(key);
		if (el == null || !el.isJsonPrimitive()) return "";
		try {
			return el.getAsString().trim();
		} catch (Exception notText) {
			return "";
		}
	}

	// ------------------------------------------------------------------
	// Asking
	// ------------------------------------------------------------------

	/** The game's own question: the shipped format, no measurement decoration. */
	public static CompletableFuture<Decision> ask(CobbieEntity cobbie, Shortlist list) {
		return ask(cobbie, list, SHIPPED).thenApply(Ask::decision);
	}

	/**
	 * Ask in one named format, returning the presentation as well as the decision. Measurement drives
	 * this directly; the game only ever calls {@link #ask(CobbieEntity, Shortlist)}.
	 */
	public static CompletableFuture<Ask> ask(CobbieEntity cobbie, Shortlist list, Style style) {
		Style use = style == null ? SHIPPED : style;
		if (cobbie == null || list == null || list.isEmpty()) {
			return CompletableFuture.completedFuture(
					failedAsk(use, List.of(), "nothing was offered"));
		}
		List<Card> cards = use == Style.PROSE ? labelled(list) : deck(list, ThreadLocalRandom.current());

		java.util.function.Function<List<Card>, String> stand = script;
		if (stand != null) {
			// The same parsers, the same failure rules; only the socket is missing.
			String text = stand.apply(cards);
			Decision parsed = use == Style.PROSE ? parse(list, text) : parseCards(cards, text);
			return CompletableFuture.completedFuture(new Ask(use, cards,
					new Decision(parsed.opportunityId(), parsed.why(), Origin.SCRIPTED),
					detail(use, cards, text)));
		}

		LlmClient client = CobbieBrain.client();
		if (client == null) {
			return CompletableFuture.completedFuture(failedAsk(use, cards, "my brain is not configured"));
		}
		if (inFlight.incrementAndGet() > 1) {
			inFlight.decrementAndGet();
			return CompletableFuture.completedFuture(
					failedAsk(use, cards, "a choice was already being made"));
		}
		ActionTiming.extraModelCall();
		String system = systemPromptFor(use, cobbie);
		String user = userPrompt(use, cobbie, cards);
		long startedAt = System.currentTimeMillis();
		CompletableFuture<LlmClient.Result> answer;
		try {
			answer = use == Style.PROSE
					? client.completeJson(system, user)
					: client.completeJson(system, user, schema(use, cards));
		} catch (Exception e) {
			inFlight.decrementAndGet();
			return CompletableFuture.completedFuture(
					failedAsk(use, cards, "the request could not be built: " + e.getClass().getSimpleName()));
		}
		return answer.handle((result, error) -> {
			inFlight.decrementAndGet();
			Decision decision;
			String raw = null;
			if (error != null) {
				decision = Decision.failedClosed("the choice request failed: " + error.getClass().getSimpleName());
			} else if (result == null) {
				decision = Decision.failedClosed("no answer came back");
			} else if (!result.success()) {
				decision = Decision.failedClosed("the choice request failed: " + result.error());
			} else {
				raw = result.content();
				decision = use == Style.PROSE ? parse(list, raw) : parseCards(cards, raw);
				if (decision.origin() == Origin.FALLBACK_REJECTED) {
					// A real failure is logged as one, with the reply quoted: the next reader has to be
					// able to tell a bad answer from a bad parser without re-running the session.
					Cobbie.LOGGER.warn("Cobbie could not read a choice from the model's answer: \"{}\"",
							quote(raw));
				}
			}
			Ask ask = new Ask(use, cards, decision, raw == null ? "" : detail(use, cards, raw));
			notice(new Exchange(use, ask, system, user, raw, startedAt, System.currentTimeMillis()));
			return ask;
		});
	}

	private static Ask failedAsk(Style style, List<Card> cards, String why) {
		return new Ask(style, cards, Decision.failedClosed(why), "");
	}

	// ------------------------------------------------------------------
	// Presentation
	// ------------------------------------------------------------------

	/** The prose format's deck: the assessor's own order and the ids it already assigned. */
	private static List<Card> labelled(Shortlist list) {
		List<Card> cards = new ArrayList<>(list.size());
		for (Opportunity o : list.items()) cards.add(new Card(o.id(), o));
		return List.copyOf(cards);
	}

	/**
	 * A label-based deck: the same candidates in an order that carries no information, under ids that
	 * cannot be sorted into one. Four characters, no lookalikes, unique within the deck.
	 */
	static List<Card> deck(Shortlist list, java.util.Random random) {
		List<Opportunity> items = new ArrayList<>(list.items());
		Collections.shuffle(items, random);
		Set<String> used = new HashSet<>();
		List<Card> cards = new ArrayList<>(items.size());
		for (Opportunity o : items) {
			String id;
			do {
				id = opaqueId(random);
			} while (!used.add(id));
			cards.add(new Card(id, o));
		}
		return List.copyOf(cards);
	}

	private static final String ID_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";

	private static String opaqueId(java.util.Random random) {
		StringBuilder sb = new StringBuilder(4);
		for (int i = 0; i < 4; i++) sb.append(ID_ALPHABET.charAt(random.nextInt(ID_ALPHABET.length())));
		return sb.toString();
	}

	/** What one candidate looks like to a label-based format: bounded fields, no essays. */
	public static String bounded(Card card) {
		Opportunity o = card.opportunity();
		return "id " + card.id()
				+ " | " + o.kind().label()
				+ " | " + words(o.reason(), 12)
				+ " | gives: " + words(o.benefit(), 10)
				+ " | needs: " + (o.requires().isEmpty() ? "nothing" : words(String.join(", ", o.requires()), 6))
				+ " | " + Math.max(1, o.estimatedTicks() / 20) + "s"
				+ " | risk " + o.risk().label()
				+ " | urgency " + o.urgency().label()
				+ " | owner " + ownerWord(o.ownerRelevance())
				+ " | cancels if: " + (o.cancelsOn().isEmpty()
						? "anything changes" : words(String.join("; ", o.cancelsOn()), 10));
	}

	private static String ownerWord(int relevance) {
		if (relevance >= 3) return "high";
		if (relevance == 2) return "medium";
		return "low";
	}

	/** At most {@code n} words, with the cut made on whitespace and nothing else added. */
	static String words(String text, int n) {
		if (text == null) return "";
		String[] parts = text.replaceAll("[\\p{Cntrl}]+", " ").trim().split("\\s+");
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < parts.length && i < n; i++) {
			if (sb.length() > 0) sb.append(' ');
			sb.append(parts[i]);
		}
		return sb.toString();
	}

	// ------------------------------------------------------------------
	// Prompts and schemas
	// ------------------------------------------------------------------

	/**
	 * The system prompt a request is built with: the measurement's replacement where one is installed for
	 * this format, the shipped text otherwise. Production never installs one, so this is {@code
	 * systemPrompt} with one branch that a session can move.
	 */
	public static String systemPromptFor(Style style, CobbieEntity cobbie) {
		java.util.function.Function<Style, String> override = promptOverride;
		String replacement = override == null ? null : override.apply(style);
		return replacement == null ? systemPrompt(style, cobbie) : replacement;
	}

	/** Who he is, and the one thing he is being asked. Deliberately short: the list is the content. */
	public static String systemPrompt(Style style, CobbieEntity cobbie) {
		String name = cobbie == null ? "Cobbie" : cobbie.companionName();
		if (style == Style.PROSE) {
			return "You are " + name + ", a companion living in a Minecraft world, choosing what to do next.\n"
					+ "You are not planning and you are not inventing anything: a list of things you could start"
					+ " RIGHT NOW has been worked out from what you can actually see, and every one of them can"
					+ " be started this second.\n"
					+ "Reply with ONE JSON object and nothing else, no code fences, no words around it:\n"
					+ "{\"choice\":\"op-N\"} to do that one, or {\"choice\":\"wait\",\"why\":\"<one short reason>\"}"
					+ " if none of them is worth doing now.\n"
					+ "Rules:\n"
					+ "1. Only ids from the list. An id you were not given is not a choice.\n"
					+ "2. The order of the list means nothing. Do not take the first one because it is first; take"
					+ " the one worth doing.\n"
					+ "3. If you are beside your owner, what serves them is worth more than what is merely"
					+ " convenient for you.\n"
					+ "4. Rejecting all of them is a real answer and never a failure. Do not pick one you do not"
					+ " think is worth it.";
		}
		StringBuilder sb = new StringBuilder(1200);
		sb.append("You are ").append(name).append(", a companion living in a Minecraft world, choosing what")
				.append(" to do next.\n")
				.append("A list of things you could start RIGHT NOW has been worked out from what you can")
				.append(" actually see, and every one of them can be started this second. They are")
				.append(" ALTERNATIVES, not a ranking.\n");
		if (style == Style.SCORECARD) {
			sb.append("Score every candidate from 0 to 2 on three things:\n")
					.append("- benefit: how much good doing it now does for your owner or for you\n")
					.append("- urgency: how much worse the situation gets if it is not done now\n")
					.append("- burden: what it costs you in time, risk, or things spent\n")
					.append("Then choose the candidate with the best case for acting now, or WAIT.\n")
					.append("Reply with ONE JSON object and nothing else: {\"scores\":[{\"id\":\"<id>\",")
					.append("\"benefit\":0,\"urgency\":0,\"burden\":0}],\"choice\":\"<id or WAIT>\"}.\n");
		} else {
			sb.append("Reply with ONE JSON object and nothing else: {\"choice\":\"<id or WAIT>\"}.\n");
		}
		sb.append("Rules:\n")
				.append("1. Only an id from the list, or WAIT. An id you were not given is not a choice.\n")
				.append("2. The order of the list is not a ranking. The ids are labels, not numbers.\n")
				.append("3. When your owner is near, what serves them is worth more than what is merely")
				.append(" convenient for you.\n")
				.append("4. WAIT is a successful decision. Never select the least-bad candidate merely")
				.append(" because it is listed.");
		return sb.toString();
	}

	/** The scene in one line, then the shortlist. Nothing here is a fact he has not just read. */
	public static String userPrompt(Style style, CobbieEntity cobbie, List<Card> cards) {
		if (style == Style.PROSE) {
			StringBuilder sb = new StringBuilder(700);
			sb.append("Where things stand: ").append(sceneLine(cobbie)).append("\n\n");
			sb.append("THINGS YOU COULD START RIGHT NOW (worked out from what you can see; every one of them")
					.append(" can be started this second):").append('\n');
			for (Card card : cards) sb.append(card.opportunity().brief()).append('\n');
			sb.append("The ids are only so you can name one. The order means nothing — do not take the first")
					.append(" because it is first.").append('\n');
			sb.append("Pick at most one, or none. Reply with {\"choice\":\"op-N\"} to do that one, or ")
					.append("{\"choice\":\"wait\",\"why\":\"<one short reason>\"} if none of them is worth it now.");
			return sb.toString();
		}
		StringBuilder sb = new StringBuilder(900);
		sb.append("Where things stand: ").append(sceneLine(cobbie)).append("\n\n");
		sb.append("THINGS YOU COULD START RIGHT NOW (alternatives, not a ranking):").append('\n');
		// The meaning of the one field a reader cannot guess. A definition, not an instruction: it says
		// what each word stands for and leaves the choice where it was.
		sb.append("urgency is what waiting costs: now = something is being hurt this second, soon = it")
				.append(" gets worse within seconds, later = nothing changes.").append('\n');
		for (Card card : cards) sb.append(bounded(card)).append('\n');
		sb.append("The order of this list is not a ranking. The ids are labels, not numbers.");
		if (style == Style.SCORECARD) {
			sb.append(" Score every candidate exactly once, then choose.");
		}
		return sb.toString();
	}

	static JsonObject schema(Style style, List<Card> cards) {
		JsonArray ids = new JsonArray();
		for (Card card : cards) ids.add(card.id());
		JsonObject choice = new JsonObject();
		choice.addProperty("type", "string");
		JsonArray allowed = new JsonArray();
		for (JsonElement id : ids) allowed.add(id.getAsString());
		allowed.add("WAIT");
		choice.add("enum", allowed);

		JsonObject root = new JsonObject();
		root.addProperty("type", "object");
		JsonObject properties = new JsonObject();
		properties.add("choice", choice);
		JsonArray required = new JsonArray();
		required.add("choice");

		if (style == Style.SCORECARD) {
			JsonObject score = new JsonObject();
			score.addProperty("type", "object");
			JsonObject scoreProps = new JsonObject();
			JsonObject id = new JsonObject();
			id.addProperty("type", "string");
			id.add("enum", ids.deepCopy());
			scoreProps.add("id", id);
			scoreProps.add("benefit", zeroToTwo());
			scoreProps.add("urgency", zeroToTwo());
			scoreProps.add("burden", zeroToTwo());
			score.add("properties", scoreProps);
			JsonArray scoreRequired = new JsonArray();
			scoreRequired.add("id");
			scoreRequired.add("benefit");
			scoreRequired.add("urgency");
			scoreRequired.add("burden");
			score.add("required", scoreRequired);

			JsonObject scores = new JsonObject();
			scores.addProperty("type", "array");
			scores.add("items", score);
			properties.add("scores", scores);
			required.add("scores");
		}

		root.add("properties", properties);
		root.add("required", required);
		return root;
	}

	private static JsonObject zeroToTwo() {
		JsonObject o = new JsonObject();
		o.addProperty("type", "integer");
		JsonArray values = new JsonArray();
		values.add(0);
		values.add(1);
		values.add(2);
		o.add("enum", values);
		return o;
	}

	private static String sceneLine(CobbieEntity cobbie) {
		if (cobbie == null) return "unknown";
		StringBuilder sb = new StringBuilder();
		sb.append("health ").append((int) Math.ceil(cobbie.getHealth())).append("/")
				.append((int) cobbie.getMaxHealth())
				.append(", food ").append(cobbie.foodLevel()).append("/20");
		var owner = cobbie.owner();
		if (owner == null) {
			sb.append(", your owner is not here");
		} else {
			sb.append(", your owner is ").append((int) Math.sqrt(cobbie.distanceToSqr(owner))).append(" blocks away");
		}
		sb.append(", ").append(switch (cobbie.threatsNear(CobbieEntity.threatRange())) {
			case 1 -> "something hostile is coming for you or your owner";
			case 2 -> "something hostile is in sight";
			case 3 -> "something hostile is coming for you or your owner, and something else is in sight";
			default -> "nothing hostile in sight";
		});
		// A threat that has chosen the owner is a fact about them, not about the space around him: the
		// owner can be hit while every hostile is further off than his own scan, and a header that only
		// counts what is near him would say "nothing hostile" through it.
		LivingEntity onOwner = cobbie.closingOnOwner(ThreatWatch.REACH);
		if (onOwner != null) {
			String what = onOwner.getName().getString().toLowerCase(Locale.ROOT);
			sb.append(cobbie.threatsNear(CobbieEntity.threatRange()) == 0
					? ", a " + what + " is on your owner right now"
					: ", and a " + what + " is on your owner right now");
		}
		sb.append(", carrying ").append(cobbie.carriedSummary()).append('.');
		return sb.toString();
	}

	/**
	 * What the model did with the scorecard it was given: how many of the presented labels it scored,
	 * exactly once each. Empty for the formats that ask for no scores.
	 */
	static String detail(Style style, List<Card> cards, String raw) {
		if (style != Style.SCORECARD || raw == null || raw.isBlank()) return "";
		JsonObject object = firstObject(raw);
		if (object == null || !object.has("scores") || !object.get("scores").isJsonArray()) {
			return "no scores";
		}
		Set<String> presented = new HashSet<>();
		for (Card card : cards) presented.add(card.id());
		Set<String> seen = new HashSet<>();
		int duplicated = 0;
		int unknown = 0;
		for (JsonElement element : object.getAsJsonArray("scores")) {
			if (!element.isJsonObject()) continue;
			JsonElement id = element.getAsJsonObject().get("id");
			if (id == null || !id.isJsonPrimitive()) continue;
			String label = id.getAsString();
			if (!presented.contains(label)) {
				unknown++;
				continue;
			}
			if (!seen.add(label)) duplicated++;
		}
		List<String> missing = new ArrayList<>();
		for (Card card : cards) {
			if (!seen.contains(card.id())) missing.add(card.id());
		}
		String text = "scores " + seen.size() + "/" + cards.size();
		if (!missing.isEmpty()) text += ", missing " + String.join(", ", missing);
		if (duplicated > 0) text += ", duplicated " + duplicated;
		if (unknown > 0) text += ", unknown " + unknown;
		return text;
	}

	/** The first syntactically valid object in the text, tolerating fences and a sentence in front. */
	private static JsonObject firstObject(String text) {
		String body = text.trim();
		int start = body.indexOf('{');
		int end = body.lastIndexOf('}');
		if (start < 0 || end <= start) return null;
		try {
			JsonElement parsed = JsonParser.parseString(body.substring(start, end + 1));
			return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
		} catch (Exception malformed) {
			return null;
		}
	}

	private static String shorten(String text) {
		String v = text.replaceAll("\\s+", " ").trim();
		return v.length() <= 60 ? v : v.substring(0, 57) + "...";
	}

	/** The raw reply for a log line: one line, long enough to diagnose a shape. */
	private static String quote(String text) {
		if (text == null) return "";
		String v = text.replaceAll("\\s+", " ").trim();
		return v.length() <= 200 ? v : v.substring(0, 197) + "...";
	}
}
