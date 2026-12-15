package com.rishi.cobbie.brain;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.memory.OwnerWords;
import com.rishi.cobbie.memory.WorldMemory;
import com.rishi.cobbie.presence.ActionTiming;
import com.rishi.cobbie.presence.Narrator;
import com.rishi.cobbie.skill.ActionStep;
import com.rishi.cobbie.skill.SkillExecutor;
import com.rishi.cobbie.skill.SkillRegistry;
import com.rishi.cobbie.task.TaskPlan;
import com.rishi.cobbie.task.TaskStep;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * The wire between chat, the model and Cobbie's body.
 *
 * <p>Rules that matter, all enforced here:
 * <ul>
 *   <li><b>Activation is explicit.</b> He answers when the whole word "cobbie" appears (or when the
 *       owner turns on always-listen). Unrelated multiplayer conversation is never sent to an AI
 *       provider.</li>
 *   <li><b>Ownership.</b> A player may only talk to their own companion, or one nobody owns.
 *       Someone else's Cobbie is invisible to them.</li>
 *   <li><b>Threading.</b> The world is read on the server thread before going async; every reply is
 *       scheduled back through {@link MinecraftServer#execute}. Nothing here touches blocks,
 *       entities or chat from a worker thread.</li>
 *   <li><b>Failure is not a conversation.</b> A failed request sends a friendly line to the asker
 *       only and stores nothing — no half-turns, no fabricated answers in tomorrow's context.</li>
 *   <li><b>Results come back.</b> When a plan settles, the verified report is shown to the owner,
 *       stored in memory, credited to the skill that ran it, and fed to the model, so he can only
 *       ever talk about what actually happened.</li>
 * </ul>
 */
public final class CobbieBrain {

	/** "cobbie" as a whole word — a player called Cobbieman or a URL must not summon him. */
	private static final Pattern TRIGGER = Pattern.compile("(?i)(^|[^a-z0-9])cobbie([^a-z0-9]|$)");

	private static volatile LlmClient client;
	private static volatile ConnectionState lastState = ConnectionState.DISCONNECTED;
	private static volatile String lastStateDetail = "no request made yet";

	private static final AtomicInteger inFlight = new AtomicInteger();
	private static final ConcurrentHashMap<UUID, Long> lastChatAt = new ConcurrentHashMap<>();
	/** dedup key -> cancelled flag. putIfAbsent makes check-and-register atomic. */
	private static final ConcurrentHashMap<String, AtomicBoolean> pending = new ConcurrentHashMap<>();
	/** Completion reports waiting for the next server tick: {CobbieEntity, TaskPlan, report, ownerOrder}. */
	private static final ArrayDeque<Object[]> reportQueue = new ArrayDeque<>();
	/**
	 * Speakers with one chat order in flight. A second line waits in the batch queue until the first has
	 * been answered, so two orders cannot overtake each other and leave the owner hearing a stale reply
	 * behind someone else's plan.
	 */
	private static final java.util.Set<UUID> ORDER_IN_FLIGHT = ConcurrentHashMap.newKeySet();

	private CobbieBrain() {}

	// ==================================================================
	// Wiring
	// ==================================================================

	/** Called from {@link CobbieConfig} once settings are known. Performs no network I/O. */
	public static void configure(String baseUrl, String model, String apiKey, String provider,
			double temperature, int maxTokens, int connectTimeoutSeconds, int readTimeoutSeconds,
			int maxRetries) {
		configure(baseUrl, model, apiKey, provider, temperature, maxTokens,
				LlmClient.Timeouts.uniform(connectTimeoutSeconds, readTimeoutSeconds, maxRetries), "30m");
	}

	/** Called from {@link CobbieConfig}: the four deadlines and the three retry counts it states. */
	public static void configure(String baseUrl, String model, String apiKey, String provider,
			double temperature, int maxTokens, LlmClient.Timeouts timeouts, String keepAlive) {
		client = new LlmClient(baseUrl, model, apiKey, provider, temperature, maxTokens, timeouts, keepAlive);
		lastState = ConnectionState.DISCONNECTED;
		lastStateDetail = "configured, not probed yet";
		Cobbie.LOGGER.info("Cobbie brain configured: {} model={} budgets connect={}s choice={}s chat={}s plan={}s",
				client.endpoint(), model, timeouts.connectSeconds(), timeouts.choiceSeconds(),
				timeouts.chatSeconds(), timeouts.planSeconds());
	}

	public static LlmClient client() {
		return client;
	}

	public static ConnectionState lastState() {
		return lastState;
	}

	public static String lastStateDetail() {
		return lastStateDetail;
	}

	public static int inFlightCount() {
		return inFlight.get();
	}

	/** Records a probe so {@code /cobbie status} reports reachability and model presence separately. */
	public static void noteProbe(OllamaDiscovery.Probe probe) {
		if (probe == null) return;
		lastState = probe.state();
		lastStateDetail = probe.describe();
	}

	/** A test succeeded: clear any stale failure so {@code /cobbie status} stops reporting it. */
	public static void noteRequestSuccess() {
		lastState = ConnectionState.MODEL_AVAILABLE;
		lastStateDetail = "answered a test request";
	}

	public static void noteRequestFailure(String error) {
		lastState = ConnectionState.REQUEST_FAILED;
		lastStateDetail = error == null ? "unknown" : error;
	}

	/** Hook up chat and the tick pump. Called once from {@code Cobbie.onInitialize}. */
	public static void register() {
		ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> handleChat(message, sender));
		ServerTickEvents.END_SERVER_TICK.register(CobbieBrain::onServerTick);
		Cobbie.LOGGER.info("Cobbie brain listening (activation mode {})", CobbieConfig.getChatMode());
	}

	/** Chat entry point. Always invoked on the server thread. */
	public static void handleChat(PlayerChatMessage message, ServerPlayer sender) {
		String text = message == null ? null : message.signedContent();
		if (text == null || text.isBlank() || sender == null) return;
		onChat(sender, text);
	}

	/** Per-tick pump: delivers plan reports on the server thread. */
	public static void onServerTick(MinecraftServer server) {
		deliverReports(server);
		flushBatches();
		com.rishi.cobbie.entity.CobbieEntity.tickDeferredDrops();
	}

	/** Owner asked him to stop thinking about the last thing they said. */
	public static int cancelRequestsFor(UUID speaker) {
		int n = 0;
		for (String key : pending.keySet()) {
			if (key.startsWith(speaker + ":")) {
				pending.get(key).set(true);
				n++;
			}
		}
		return n;
	}

	/** Forget a companion who went away, so nothing keeps a reference to him. */
	public static void forget(CobbieEntity cobbie) {
		if (cobbie != null) cobbie.cancelTask("i had to stop");
	}

	// ==================================================================
	// Chat in
	// ==================================================================

	private static void onChat(ServerPlayer sender, String text) {
		final String name = sender.getGameProfile().name();
		final UUID speakerId = sender.getUUID();
		final boolean mentioned = TRIGGER.matcher(text).find();

		// 1. Slash-free commands the owner gives directly (never sent to the model).
		if (isDirectCommand(text)) {
			handleDirectCommand(sender, text);
			return;
		}

		// 2. Is he being spoken to at all?
		if (!addressedTo(sender, mentioned)) return;

		// Where this instruction's time goes, measured from the moment it arrived.
		ActionTiming.chat(System.currentTimeMillis());

		// 3. Which companion may this player talk to?
		final CobbieEntity body = companionOf(sender);
		if (body == null) {
			if (mentioned) sender.sendSystemMessage(cobbieSays(body, "spawn me with /spawncobbie first"));
			return;
		}

		// 3a. Facts he already holds are answered from the game, before anything can get in the way.
		// His bag is a list in a container, his position is a vector and his health is a number: asking
		// a model about them is how "what do u have?" came back as "i couldn't turn that into a step".
		// Deliberately ahead of the brain-configured check, the imperatives, the throttle and the
		// batch window — a fact question must be answerable with no provider at all, and must never
		// wait on a request already out for the previous line.
		Facts.Kind asking = Facts.kind(text);
		if (asking != null) {
			if (answerFromTheGame(sender, body, asking, text)) return;
		}

		if (client == null) {
			sender.sendSystemMessage(cobbieSays(body, "my brain is not configured - check config/cobbie.json"));
			return;
		}

		// 3b. Short imperatives run deterministically: the model narrated "waving hello" without
		// queueing the wave, and "coming right over" without moving. A command a player typed is not
		// a conversation to be interpreted.
		Imperatives.Hit hit = Imperatives.match(text);
		if (hit != null) {
			runImperative(sender, body, hit);
			return;
		}

		// 4. Per-player throttle.
		long now = System.currentTimeMillis();
		long cooldown = Math.max(200, CobbieConfig.getChatCooldownMs());
		Long last = lastChatAt.get(speakerId);
		if (last != null && now - last < cooldown) {
			if (mentioned) sender.sendSystemMessage(cobbieSays(body, "hold on, still thinking about the last thing"));
			return;
		}

		// Everything past here is the model's. Recording the pass is what makes the fast path's
		// narrowness measurable: a session with no lines in this half is a companion who stopped
		// talking, not a companion who got faster.
		com.rishi.cobbie.metrics.Metrics.fastPass(body.tickCount, text);

		// 5. Orchestration: bursts are coalesced into one call, and concurrency is a queue rather
		// than a "busy" reply. Two quick lines ("mine this", "and get coal") are one thought, not two
		// racing ones, and the model sees both together.
		batch(sender, body, name, text);
	}

	/** One buffered line waiting to be sent as part of the next model call. */
	private static final class Batch {
		final ServerPlayer sender;
		final CobbieEntity body;
		final String name;
		final List<String> lines = new ArrayList<>();
		long dueAt;

		Batch(ServerPlayer sender, CobbieEntity body, String name) {
			this.sender = sender;
			this.body = body;
			this.name = name;
		}
	}

	private static final Map<UUID, Batch> BATCHES = new ConcurrentHashMap<>();

	private static void batch(ServerPlayer sender, CobbieEntity body, String name, String text) {
		long window = Math.max(0, CobbieConfig.getChatBatchMs());
		BATCHES.compute(sender.getUUID(), (id, existing) -> {
			Batch b = existing == null ? new Batch(sender, body, name) : existing;
			if (!b.lines.contains(text)) b.lines.add(text);
			b.dueAt = System.currentTimeMillis() + window;
			return b;
		});
	}

	/** Called every server tick: send what has settled, while respecting the concurrency cap. */
	private static void flushBatches() {
		if (BATCHES.isEmpty()) return;
		long now = System.currentTimeMillis();
		for (Map.Entry<UUID, Batch> entry : BATCHES.entrySet()) {
			Batch b = entry.getValue();
			if (b.dueAt > now) continue;
			if (ORDER_IN_FLIGHT.contains(entry.getKey())) continue;
			if (inFlight.get() >= CobbieConfig.getMaxConcurrentRequests()) {
				// Full: wait for a slot instead of telling the player he is busy.
				b.dueAt = now + 250;
				continue;
			}
			if (BATCHES.remove(entry.getKey(), b)) {
				dispatch(b.sender, b.body, b.name, String.join(" ; ", b.lines));
			}
		}
	}

	private static void dispatch(ServerPlayer sender, CobbieEntity body, final String name, String text) {
		final UUID speakerId = sender.getUUID();
		final String key = speakerId + ":" + text.hashCode();
		if (!ORDER_IN_FLIGHT.add(speakerId)) return;
		if (pending.putIfAbsent(key, new AtomicBoolean(false)) != null) {
			ORDER_IN_FLIGHT.remove(speakerId);
			return;
		}
		lastChatAt.put(speakerId, System.currentTimeMillis());
		inFlight.incrementAndGet();
		ActionTiming.dispatched(System.currentTimeMillis());
		final OwnerIntent.Kind intentKind = OwnerIntent.classify(text);
		final boolean order = intentKind == OwnerIntent.Kind.ORDER;
		final String orderedKind = MineOrder.kind(text);
		final boolean codeWillOrderMine = order && orderedKind != null
				&& CobbieConfig.permits(ActionVocabulary.MINE) && body != null
				&& body.knowsMineKind(orderedKind);

		// Perceive the world HERE (server thread) and assemble the prompt.
		final WorldSnapshotHolder snapshot = new WorldSnapshotHolder(body.perceive());
		final MinecraftServer server = sender.level() instanceof ServerLevel sl ? sl.getServer() : null;
		final List<LlmClient.Msg> turns = conversationTurns(speakerId);
		final String system = CobbiePrompt.systemPrompt(body.companionName(), snapshot.value,
				CobbieConfig.isMemoryEnabled() ? CobbieMemory.longTermSummary(speakerId) : "",
				CobbieConfig.isMemoryEnabled() ? CobbieMemory.summary(speakerId) : "",
				WorldMemory.promptBlock(body, speakerId, text),
				CobbieConfig.isMemoryEnabled() ? CobbieMemory.currentObjective(speakerId) : "",
				SkillRegistry.describeForPrompt(4), body.takeRenameNote());
		final String user = CobbiePrompt.userMessage(name, text);
		final long now = System.currentTimeMillis();

		client.complete(system, turns, user).thenAccept(result -> {
			inFlight.decrementAndGet();
			AtomicBoolean cancelled = pending.remove(key);
			ActionTiming.replied(System.currentTimeMillis());
			if (server == null) {
				ORDER_IN_FLIGHT.remove(speakerId);
				return;
			}

			if (cancelled != null && cancelled.get()) {
				ORDER_IN_FLIGHT.remove(speakerId);
				Cobbie.LOGGER.info("Cobbie discarded a stale reply for {} (owner cancelled)", name);
				return;
			}
			if (result == null || !result.success()) {
				String why = result == null ? "no answer" : result.error();
				noteRequestFailure(why);
				Cobbie.LOGGER.warn("Cobbie LLM request failed for {}: {}", name, why);
				// Nothing is stored: a failed request is not a conversation turn.
				if (server == null) {
					ORDER_IN_FLIGHT.remove(speakerId);
					return;
				}
				server.execute(() -> {
					try {
						sender.sendSystemMessage(
								cobbieSays(body, result == null ? "the AI did not answer" : result.friendlyError()));
						ActionTiming.resultSpoken(System.currentTimeMillis());
					} finally {
						ORDER_IN_FLIGHT.remove(speakerId);
					}
				});
				return;
			}

			lastState = ConnectionState.MODEL_AVAILABLE;
			lastStateDetail = "answered " + name + " at " + now;
			final ActionParser.ActionPlan plan = ActionParser.parse(result.content());

			// A reply that promises an action and queues none is the one failure this project exists
			// to prevent, and it is not rare: measured on six plain asks, "zoom my map out" lost the
			// action three times in four and "this enchanted book" twice in four, with the sentence
			// "On it — zooming your map out" sent and nothing behind it. Prompt rules do not hold
			// against that (rule 10 says exactly this and it still happens), so the invariant is
			// enforced here instead: one repair call, and only on the failing path.
			// -Dcobbie.repair=off turns it off, so the before and after can be measured under the
			// same build flags instead of comparing today's run with yesterday's.
			// The declaration can add a promise the phrase list would miss; it cannot remove one. A
			// reply that says "On it." while declaring doing=false is still a promise to the player,
			// and 0.100.0's full suite caught exactly that shape on the zoom ask: a sentence spoken,
			// no action, no repair. The second model's objection to a regex was that it can turn a
			// missing action into an unintended one — so the repair is still one call, and only when
			// the reply both has no action and claims one.
			boolean promised = promisedAnAction(plan);
			// A question or small talk is never a failed order: no repair, no failure line. Only an
			// order whose reply promised a step and queued none gets the one bounded repair call.
			if (REPAIR_ENABLED && order && !codeWillOrderMine && !plan.hasWorldAction() && promised
					&& !plan.askedWhere()) {
				repair(sender, body, speakerId, name, text, plan, system, turns, user, server);
				return;
			}
			server.execute(() -> deliver(sender, body, speakerId, name, text, plan, intentKind));
		}).exceptionally(ex -> {
			inFlight.decrementAndGet();
			pending.remove(key);
			ORDER_IN_FLIGHT.remove(speakerId);
			Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
			noteRequestFailure(cause.toString());
			Cobbie.LOGGER.warn("Cobbie request blew up: {}", cause.toString());
			if (server != null) {
				server.execute(() -> sender.sendSystemMessage(
						cobbieSays(body, "something went wrong in my head there")));
			}
			return null;
		});
	}

	/** Whether the narration repair runs at all. Off only for A/B measurement. */
	private static final boolean REPAIR_ENABLED =
			!"off".equalsIgnoreCase(System.getProperty("cobbie.repair", "on"));

	/**
	 * Words that claim he is doing something.
	 *
	 * <p>This was a hand-written verb list — zooming, weaving, brewing, grinding, stripping — and it missed the
	 * words the model actually reached for: *"Equipping my worst pickaxe — the worn one — now"*, *"Switching to
	 * your worn pickaxe now"* and *"Applying that sharpness book to your best sword"* all escaped the honesty check
	 * and were delivered as if the work had been queued. A list of verbs cannot keep up with a model's phrasing, so
	 * the gerund rule carries the weight and the list is only an extra signal: any "-ing" word in a reply is a claim
	 * worth one repair call, and the repair is bounded to exactly one.
	 */
	private static final java.util.regex.Pattern PROMISE = java.util.regex.Pattern.compile(
			"\\b(i'?ll|i will|i'm going|on it|heading|going to|let me|\\w+ing)\\b",
			java.util.regex.Pattern.CASE_INSENSITIVE);

	/**
	 * Whether a reply claims he is doing something. Public so the narration gate can judge a transcript
	 * by the same rule the repair uses: one definition of "a promise", or the test and the fix drift.
	 */
	public static boolean promisesAnAction(String answer) {
		return answer != null && !answer.isBlank() && PROMISE.matcher(answer).find();
	}

	/**
	 * Whether a reply claims an action, judged from the plan rather than the sentence alone.
	 *
	 * <p>The model may declare whether it is doing something; that declaration can add a promise the
	 * phrase list would miss ("consider it done"), but it can never remove one. The player reads the
	 * sentence, not the flag, so a reply that says "On it." and declares {@code doing=false} is still a
	 * promise — this is exactly the 0.100.0 full-suite failure: "cobbie zoom my map out with paper"
	 * answered "On it." with no action and no repair, and the narration gate caught it.
	 */
	public static boolean promisedAnAction(ActionParser.ActionPlan plan) {
		return plan != null
				&& (Boolean.TRUE.equals(plan.declaredAction()) || promisesAnAction(plan.answer()));
	}

	/**
	 * Ask once for the actions behind the sentence he already sent.
	 *
	 * <p>The second reply is parsed the same way as the first. If it carries actions, that plan is
	 * delivered with the sentence he originally said — the player has already read it, so the repair
	 * must not change it. If it carries none, the original conversational reply stands, which is the
	 * honest outcome: he was talking, not acting.
	 */
	private static void repair(ServerPlayer sender, CobbieEntity body, UUID speakerId, String name,
			String said, ActionParser.ActionPlan original, String system, List<LlmClient.Msg> turns,
			String user, MinecraftServer server) {
		inFlight.incrementAndGet();
		List<LlmClient.Msg> withTurn = new ArrayList<>(turns);
		withTurn.add(new LlmClient.Msg("user", user));
		withTurn.add(new LlmClient.Msg("assistant", original.answer()));
		String ask = "You just replied: \"" + original.answer() + "\". If that promised an action, reply with ONLY"
				+ " the JSON object containing \"actions\" and no other prose. If you were only talking,"
				+ " reply with exactly {\"answer\":\"\"} and nothing else.";
		client.complete(system + "\n\nREPAIR: your previous reply promised something and queued no action.",
				withTurn, ask).thenAccept(second -> {
					inFlight.decrementAndGet();
					if (server == null) {
						ORDER_IN_FLIGHT.remove(speakerId);
						return;
					}
					final ActionParser.ActionPlan parsed = second != null && second.success()
							? ActionParser.parse(second.content())
							: null;
					final ActionParser.ActionPlan repaired =
							parsed != null && parsed.hasWorldAction() ? parsed : null;
					server.execute(() -> {
						if (repaired != null) {
							Cobbie.LOGGER.info("Cobbie repaired a narrated action for {} ({} step(s))",
									name, repaired.actions().size());
							deliver(sender, body, speakerId, name, said,
									new ActionParser.ActionPlan(original.answer(), repaired.actions(), List.of()),
									OwnerIntent.Kind.ORDER);
						} else {
							// The owner gave an order and no step could be made from it. The failure line
							// names what he could not understand instead of asking the owner to rephrase,
							// and it is only ever said for an order — never for a question.
							deliver(sender, body, speakerId, name, said,
									new ActionParser.ActionPlan(unresolvedOrderLine(said), List.of(), List.of()),
									OwnerIntent.Kind.ORDER);
						}
					});
				}).exceptionally(ex -> {
					inFlight.decrementAndGet();
					if (server != null) {
						server.execute(() -> deliver(sender, body, speakerId, name, said, original,
								OwnerIntent.Kind.ORDER));
					} else {
						ORDER_IN_FLIGHT.remove(speakerId);
					}
					return null;
				});
	}

	/**
 * The live companion for a reply that was composed for one particular instance.
 *
 * <p>A crossing replaces the entity — {@code TeleportTransition} returns a new instance and removes
 * the old one — while keeping its UUID. So "is the body still there" is the wrong question for a
 * reply in flight: it cannot tell <b>died</b> from <b>replaced</b>, and answering "gone" for a
 * replacement drops the answer with no line and no log. This asks the server for the companion with
 * that UUID instead, which gives the same answer as before for a death (nothing) and the right one
 * for a replacement.
 *
 * <p>Nothing is returned when he has genuinely gone: he must not speak after dying.
 */
	public static CobbieEntity reattach(CobbieEntity body, ServerPlayer player) {
		if (body == null) return null;
		if (!body.isRemoved()) return body;
		var server = player.level().getServer();
		if (server == null) return null;
		UUID id = body.getUUID();
		for (ServerLevel level : server.getAllLevels()) {
			net.minecraft.world.entity.Entity found = level.getEntity(id);
			if (found instanceof CobbieEntity cobbie && !cobbie.isRemoved() && cobbie.isAlive()) return cobbie;
		}
		return null;
	}

/**
	 * The one line he says when a reply named work and no place to do it.
	 *
	 * <p>Not a question the model is asked again: the model already failed to turn the owner's "here"
	 * into a position, and asking it a second time is how 0.103.0 spent a round trip to invent the
	 * same origin. The owner is the only one who can say where, so the owner is asked, once.
	 */
	static final String ASK_WHERE = "where exactly? tell me a spot and i'll do it there — i won't guess one";

	/**
	 * What he says when the owner gave an order and no step could be made from it: the words he could
	 * not understand, not a demand that the owner rephrase.
	 */
	public static String unresolvedOrderLine(String said) {
		String what = said == null ? "" : said.replaceAll("\\s+", " ").trim();
		if (what.length() > 70) what = what.substring(0, 70).trim() + "...";
		return what.isEmpty()
				? "i couldn't understand what you asked me to do — i don't know what step to take for it"
				: "i couldn't understand \"" + what + "\" — i don't know what step to take for it";
	}

	/** Runs on the server thread: offer the work, speak one line that matches what happened, store the turn. */
	private static void deliver(ServerPlayer player, CobbieEntity body, UUID speakerId, String speakerName,
			String said, ActionParser.ActionPlan plan, OwnerIntent.Kind kind) {
		try {
			deliverNow(player, body, speakerId, speakerName, said, plan, kind);
		} finally {
			ORDER_IN_FLIGHT.remove(speakerId);
		}
	}

	private static void deliverNow(ServerPlayer player, CobbieEntity body, UUID speakerId, String speakerName,
			String said, ActionParser.ActionPlan plan, OwnerIntent.Kind kind) {
		if (player.isRemoved()) return;
		CobbieEntity said_by = reattach(body, player);
		if (said_by == null) return;

		// The kind of thing the owner named is resolved against the world here, on the server thread:
		// the model may order the verb, but it must not be the one doing arithmetic on block positions.
		if (kind != OwnerIntent.Kind.ORDER) {
			// A question or small talk is conversation, never a plan: a stray world action from the
			// model must not turn an answer into an order.
			if (plan.hasWorldAction()) {
				List<ActionIntent> kept = new ArrayList<>();
				for (ActionIntent action : plan.actions()) {
					if (!ActionVocabulary.isWorldChanging(action.action())) kept.add(action);
				}
				plan = new ActionParser.ActionPlan(plan.answer(), kept, plan.problems(),
						plan.declaredAction(), false);
			}
		} else {
			String orderKind = MineOrder.kind(said);
			if (orderKind != null && CobbieConfig.permits(ActionVocabulary.MINE)
					&& said_by.level() != null) {
				CobbieEntity.MineTarget target = said_by.nearestMineTarget(orderKind);
				if (target != null) {
					plan = new ActionParser.ActionPlan(plan.answer(),
							List.of(new ActionIntent(ActionVocabulary.MINE, target.target(),
									target.x(), target.y(), target.z(), "")),
							List.of(), plan.declaredAction(), false);
				} else if (said_by.knowsMineKind(orderKind)) {
					plan = new ActionParser.ActionPlan(
							"i couldn't find any " + orderKind.replace('_', ' ') + " near me",
							List.of(new ActionIntent(ActionVocabulary.ANSWER, "", 0, 0, 0, "")),
							List.of(), Boolean.FALSE, false);
				}
			}
		}

		// Act, then speak. When there is work in this reply he starts it; the one line for the owner
		// is the plan's own closing result, so the reply and the result cannot arrive as two lines.
		boolean acting = plan.hasWorldAction();
		String spoken = acting ? Narrator.firstSentence(plan.answer()) : plan.answer();
		if (spoken == null || spoken.isBlank()) spoken = plan.answer();
		if (!acting && plan.askedWhere()) spoken = ASK_WHERE;
		UUID ownerId = said_by.getOwner();

		if (!plan.problems().isEmpty()) {
			Cobbie.LOGGER.warn("Cobbie dropped actions from a reply: {}", plan.problems());
		}

		List<ActionIntent> allowed = new ArrayList<>();
		List<String> blocked = new ArrayList<>();
		for (ActionIntent intent : plan.actions()) {
			if (!ActionVocabulary.isAllowed(intent.action())) {
				blocked.add(intent.action());
			} else if (!CobbieConfig.permits(intent.action())) {
				blocked.add(intent.action() + " (not permitted)");
			} else {
				allowed.add(intent);
			}
		}
		if (!blocked.isEmpty()) {
			Cobbie.LOGGER.warn("Cobbie blocked actions from a reply: {}", blocked);
			if (acting && allowed.isEmpty()) {
				spoken = "I cannot do: " + String.join(", ", blocked);
				acting = false;
			}
		}

		// Busy? Then this is an addition to the job in hand, not a second queue entry: he keeps
		// working and folds the new request in, nearest target first.
		String refusal = null;
		boolean replyPlan = false;
		if (acting && !allowed.isEmpty()) {
			if (said_by.isBusy()) {
				refusal = said_by.offerAddition(said, allowed);
			} else {
				refusal = said_by.offerPlan(said, allowed);
				if (refusal == null) {
					long planId = said_by.latestPlanId();
					if (planId > 0) {
						said_by.markReplyPlan(planId);
						replyPlan = true;
					}
				}
			}
		}

		if (replyPlan) {
			// One order, one line: the model's ack is not spoken now, the plan's closing line is the
			// reply the owner hears, and the turn is remembered when that line is said.
			if (CobbieConfig.isMemoryEnabled() && ownerId != null) {
				CobbieMemory.setCurrentObjective(ownerId, said);
			}
			return;
		}

		String first = refusal == null ? spoken : Narrator.spokenRefusal(refusal);
		// The turn he remembers is the line the owner actually heard. Before this it was the model's
		// sentence, which is a different thing whenever the offer replaced a promise with a refusal or
		// the reply named no place: the promise then sat in history as if it had been spoken.
		rememberTurn(speakerId, said, first);
		player.sendSystemMessage(cobbieSays(said_by, first));
		if (ownerId != null && !ownerId.equals(speakerId)) {
			ServerPlayer owner = said_by.owner();
			if (owner != null) {
				owner.sendSystemMessage(cobbieSays(said_by, "(to " + speakerName + ") " + first));
			}
		}
		if (acting && refusal == null) {
			said_by.noteSpokenNow();
		} else {
			// Nothing will run for this instruction, so its time ends here rather than at a report
			// that will never come — and the session's answer count must not read a refusal as silence.
			ActionTiming.resultSpoken(System.currentTimeMillis());
			if (refusal != null) {
				com.rishi.cobbie.metrics.Metrics.answered(said_by.tickCount, "refused: " + refusal);
				Cobbie.LOGGER.info("Cobbie refused before a plan existed: {} -> {}", said, refusal);
			}
		}

		// A lookup is not a world action: run it here, off-thread, and answer when the wiki does.
		for (ActionIntent intent : plan.actions()) {
			if (ActionVocabulary.LOOKUP.equals(intent.action())) {
				if (CobbieConfig.isMemoryEnabled()) CobbieMemory.setCurrentObjective(speakerId, "look up " + intent.target());
				WebLookup.search(intent.target()).thenAccept(answer -> {
					MinecraftServer server = player.level().getServer();
					if (server != null) {
						server.execute(() -> {
							player.sendSystemMessage(cobbieSays(said_by, answer));
							rememberTurn(speakerId, "look up " + intent.target(), answer);
						});
					}
				});
				return;
			}
		}

		if (refusal == null && acting && CobbieConfig.isMemoryEnabled() && ownerId != null) {
			CobbieMemory.setCurrentObjective(ownerId, said);
		}
	}

	/**
	 * Record one exchange, then offer the oldest turns for condensation when the window has overflowed.
	 *
	 * <p>The two halves belong together: a turn is remembered exactly when a summary may be due, and
	 * nowhere else in this class writes conversation history. The refresh is fire-and-forget, and it
	 * changes nothing unless the model actually produced a summary — see {@link ConversationSummary}.
	 */
	private static void rememberTurn(UUID speakerId, String said, String answer) {
		if (!CobbieConfig.isMemoryEnabled()) return;
		CobbieMemory.addTurn(speakerId, said, answer);
		ConversationSummary.refresh(speakerId, CobbieConfig.getMaxChatHistory(), ConversationSummary.from(client));
	}

	private static List<LlmClient.Msg> conversationTurns(UUID speakerId) {
		if (!CobbieConfig.isMemoryEnabled()) return List.of();
		List<CobbieMemory.Message> history =
				CobbieMemory.history(speakerId, CobbieConfig.getMaxChatHistory());
		List<LlmClient.Msg> out = new ArrayList<>(history.size());
		for (CobbieMemory.Message m : history) {
			out.add(new LlmClient.Msg(m.role(), m.content()));
		}
		return out;
	}

	// ==================================================================
	// Owner commands that need no model
	// ==================================================================

	private static boolean isDirectCommand(String text) {
		String t = text.toLowerCase(Locale.ROOT).trim();
		return t.startsWith("cobbie follow") || t.startsWith("cobbie stay") || t.startsWith("cobbie stop")
				|| t.startsWith("cobbie cancel") || t.startsWith("cobbie come") || t.startsWith("cobbie wait")
				|| t.startsWith("cobbie inventory") || t.startsWith("cobbie bag") || t.startsWith("cobbie skills")
				|| t.startsWith("cobbie remember") || t.startsWith("cobbie forget")
				|| t.startsWith("cobbie do ");
	}

	private static void handleDirectCommand(ServerPlayer sender, String text) {
		String t = text.toLowerCase(Locale.ROOT).trim();
		CobbieEntity body = companionOf(sender);
		if (body == null) {
			sender.sendSystemMessage(cobbieSays(body, "spawn me with /spawncobbie first"));
			return;
		}
		UUID speakerId = sender.getUUID();
		boolean owner = body.isOwner(sender);

		if (t.startsWith("cobbie cancel") || t.startsWith("cobbie stop")) {
			int dropped = cancelRequestsFor(sender.getUUID());
			boolean stopped = body.cancelTask("owner said stop");
			sender.sendSystemMessage(cobbieSays(body, stopped || dropped > 0
					? "stopped (" + dropped + " pending thought(s) dropped)"
					: "I was not doing anything"));
			return;
		}
		if (t.startsWith("cobbie follow") || t.startsWith("cobbie come")) {
			// "come here" is an interruption, not a request queued behind the job in hand. The
			// deterministic imperative path already dropped the plan (runImperative, "follow"); this
			// direct branch did not, so a plain "cobbie come here" waited for the fetch to finish while
			// the unscripted session was measuring exactly the opposite. Measured 2026-12-08: the fetch
			// of eight sandstone completed before the follow step started.
			body.startFollowing();
			body.cancelTask("owner called me over");
			body.enqueue(new ActionIntent(ActionVocabulary.FOLLOW, "", 0, 0, 0, ""));
			sender.sendSystemMessage(cobbieSays(body, "following you"));
			return;
		}
		if (t.startsWith("cobbie stay") || t.startsWith("cobbie wait")) {
			body.stopFollowing();
			body.cancelTask("owner asked me to stay");
			body.enqueue(new ActionIntent(ActionVocabulary.STAY, "", 0, 0, 0, ""));
			sender.sendSystemMessage(cobbieSays(body, "staying here"));
			return;
		}
		if (t.startsWith("cobbie inventory") || t.startsWith("cobbie bag")) {
			sender.sendSystemMessage(cobbieSays(body, Facts.inventoryLine(body)));
			return;
		}
		if (t.startsWith("cobbie skills")) {
			sender.sendSystemMessage(cobbieSays(body, "skills I know:\n" + SkillExecutor.describeAll()));
			return;
		}
		if (t.startsWith("cobbie remember")) {
			// The owner's own words, written down without the model in the loop: a correction that
			// depends on a model call is a correction that sometimes does not happen.
			String said = text.trim().substring("cobbie remember".length()).trim();
			OwnerWords.Said statement = OwnerWords.parse(said);
			if (statement == null) {
				sender.sendSystemMessage(cobbieSays(body,
						"remember what? try: cobbie remember home is at 12 64 -7"));
				return;
			}
			UUID ownerId = body.getOwner();
			WorldMemory.learnFromOwner(body, ownerId, statement.subject(), statement.fact(),
					statement.at(), statement.x(), statement.y(), statement.z());
			com.rishi.cobbie.metrics.Metrics.preference(statement.subject()
					+ (statement.fact().isBlank() ? "" : " " + statement.fact()));
			// A sentence in the small vocabulary of prohibitions is said back as one, because "noted"
			// over a rule he will actually follow is the only place the owner learns which it was.
			com.rishi.cobbie.opportunity.OwnerVeto.Veto veto =
					com.rishi.cobbie.opportunity.OwnerVeto.parse(statement.subject() + " "
							+ statement.fact());
			if (veto != null) {
				sender.sendSystemMessage(cobbieSays(body, "noted — I will not " + veto.family()
						+ (veto.target().isEmpty() ? "" : " " + veto.target()) + " unless you tell me to"));
				return;
			}
			sender.sendSystemMessage(cobbieSays(body, statement.at()
					? "noted where " + statement.subject() + " is"
					: "noted: " + statement.subject()
							+ (statement.fact().isBlank() ? "" : " — " + statement.fact())));
			return;
		}
		if (t.startsWith("cobbie forget")) {
			String arg = text.trim().substring("cobbie forget".length()).trim();
			int index = -1;
			try {
				index = Integer.parseInt(arg);
			} catch (NumberFormatException notANumber) {
				index = -1;
			}
			if (index < 1) {
				sender.sendSystemMessage(cobbieSays(body,
						"which one? /cobbie memory numbers them, and /cobbie forget <n> drops one"));
				return;
			}
			boolean dropped = WorldMemory.forget(speakerId, index);
			sender.sendSystemMessage(cobbieSays(body, dropped
					? "forgot number " + index
					: "I have no memory number " + index + " — /cobbie memory lists what I know"));
			return;
		}
		if (t.startsWith("cobbie do ") && owner) {
			String skill = text.trim().substring("cobbie do ".length()).trim();
			SkillExecutor.Outcome outcome = SkillExecutor.run(body, skill);
			sender.sendSystemMessage(cobbieSays(body, outcome.message()));
			return;
		}
		if (t.startsWith("cobbie do ")) {
			sender.sendSystemMessage(cobbieSays(body, "only my owner can tell me to run a saved skill"));
		}
	}

	// ==================================================================
	// Plan results out — the closed half of the loop
	// ==================================================================

	/** Called from the entity when a plan settles. Queued; delivered on the next server tick. */
	public static void reportPlanSettled(CobbieEntity cobbie, TaskPlan plan) {
		reportPlanSettled(cobbie, plan, true);
	}

	/** As above, remembering whether the plan was the owner's order or his own initiative. */
	public static void reportPlanSettled(CobbieEntity cobbie, TaskPlan plan, boolean ownerOrder) {
		if (cobbie == null || plan == null || cobbie.getOwner() == null) return;
		synchronized (reportQueue) {
			while (reportQueue.size() > 16) reportQueue.pollFirst();   // bounded, oldest dropped
			reportQueue.addLast(new Object[]{cobbie, plan, plan.report(), ownerOrder});
		}
	}

	/**
	 * Answer a fact question from the body and the world, in the tick it arrived.
	 *
	 * <p>No prompt, no plan, no queue and no model: {@link Facts} reads the number at answer time, the
	 * line goes straight to the person who asked, and the timing record is closed with {@code model
	 * calls=0} so the claim is in the log rather than in a sentence here.
	 *
	 * @return true when the line was spoken; false when the world could not supply the fact, so the
	 *         question carries on to the brain instead of being answered with a guess.
	 */
	private static boolean answerFromTheGame(ServerPlayer sender, CobbieEntity body, Facts.Kind asking,
			String words) {
		Facts.Answer answer;
		try {
			answer = Facts.answer(body, sender, asking, words);
		} catch (Throwable t) {
			Cobbie.LOGGER.warn("Cobbie could not answer a {} question from the world: {}",
					asking.label(), t.toString());
			return false;
		}
		if (answer == null) return false;
		body.answerTo(sender, answer.line());
		com.rishi.cobbie.metrics.Metrics.fastAnswer(body.tickCount, answer.kind().label(), answer.line());
		ActionTiming.resultSpoken(System.currentTimeMillis());
		return true;
	}

	/** Execute a recognised short command without the model in the loop. */
	private static void runImperative(ServerPlayer sender, CobbieEntity body, Imperatives.Hit hit) {
		switch (hit.verb()) {
			case "wave" -> {
				body.wave();
				body.say("here's a wave");
			}
			case "follow" -> {
				body.startFollowing();
				body.cancelTask("owner called me over");
				body.enqueue(new ActionIntent(ActionVocabulary.FOLLOW, "", 0, 0, 0, ""));
				body.say("coming");
			}
			case "stay" -> {
				body.stopFollowing();
				body.cancelTask("owner said stay");
				body.enqueue(new ActionIntent(ActionVocabulary.STAY, "", 0, 0, 0, ""));
				body.say("staying here");
			}
			case "collect" -> body.enqueue(new ActionIntent(ActionVocabulary.COLLECT, "", 0, 0, 0, ""));
			case "scan" -> {
				// A look, run as one step of a real plan so the count lands in the report it produces:
				// the step's evidence is the scan's own numbers, "none within N blocks" included.
				String what = hit.target() == null ? "" : hit.target();
				String refusal = body.offerPlan("scan for " + (what.isBlank() ? "caves" : what.replace('_', ' ')),
						List.of(new ActionIntent(ActionVocabulary.SCAN, what, 0, 0, 0, "")));
				if (refusal != null) sender.sendSystemMessage(cobbieSays(body, refusal));
			}
			case "fetch" -> {
				// Urgent: "bring me 16 iron" is for now, not a job queued behind a project. One step,
				// and the count is checked against the owner's own bag before it is claimed.
				String refusal = body.offerUrgentPlan("bring " + hit.target(),
						List.of(new ActionIntent(ActionVocabulary.FETCH, hit.target(), 0, 0, 0, hit.data())));
				if (refusal != null) sender.sendSystemMessage(cobbieSays(body, refusal));
			}
			case "bag" -> sender.sendSystemMessage(cobbieSays(body, Facts.inventoryLine(body)));
			case "drop" -> {
				// Urgent: whatever he was doing is parked and resumes afterwards, not thrown away.
				String refusal = body.offerUrgentPlan("drop " + hit.target(),
						List.of(new ActionIntent(ActionVocabulary.DROP, hit.target(), 0, 0, 0, "all")));
				if (refusal != null) sender.sendSystemMessage(cobbieSays(body, refusal));
			}
			case "lookup" -> {
				sender.sendSystemMessage(cobbieSays(body, "looking that up..."));
				WebLookup.search(hit.target()).thenAccept(answer -> {
					MinecraftServer server = sender.level().getServer();
					if (server != null) {
						server.execute(() -> {
							sender.sendSystemMessage(cobbieSays(body, answer));
							rememberTurn(sender.getUUID(), "look up " + hit.target(), answer);
						});
					}
				});
			}
			default -> { }
		}
	}

	private static void deliverReports(MinecraftServer server) {
		Object[] entry;
		synchronized (reportQueue) {
			entry = reportQueue.pollFirst();
		}
		if (entry == null) return;

		final CobbieEntity cobbie = (CobbieEntity) entry[0];
		final TaskPlan finished = (TaskPlan) entry[1];
		final String report = (String) entry[2];
		final boolean ownerOrder = entry.length > 3 && Boolean.TRUE.equals(entry[3]);

		server.execute(() -> {
			if (cobbie.isRemoved()) return;
			UUID ownerId = cobbie.getOwner();
			if (ownerId == null) return;
			ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
			boolean replyPlan = finished != null && cobbie.isReplyPlan(finished.id());
			boolean toldByEntity = finished != null && cobbie.consumeEndingSpoken(finished.id());

			String line = finished != null && toldByEntity
					? finished.abortReason()
					: Narrator.jobLine(finished);
			if (line == null || line.isBlank()) line = "done";
			if (owner != null) {
				// One line, in his voice, without the report's coordinates and step logs. The full
				// report still goes to memory below, where detail is worth having. When the entity
				// already said the abort reason on the tick the plan ended, that is the one line.
				if (!toldByEntity) {
					cobbie.sayToOwner(line);
				}
				cobbie.noteSpokenNow();
				ActionTiming.resultSpoken(System.currentTimeMillis());
				if (ownerOrder) {
					com.rishi.cobbie.metrics.Metrics.answered(cobbie.tickCount,
							"result: " + (finished == null ? "done"
									: finished.status().name().toLowerCase(Locale.ROOT)));
				}
			}
			if (replyPlan && finished != null) {
				rememberTurn(ownerId, finished.request(), line);
				cobbie.clearReplyPlan(finished.id());
			}
			if (CobbieConfig.isMemoryEnabled()) {
				CobbieMemory.noteDiscovery(ownerId, shorten(report, 140));
				CobbieMemory.setCurrentObjective(ownerId, "");
			}

			WorldMemory.recordOutcome(cobbie, ownerId, finished);
			if (finished != null) {
				SkillExecutor.recordForPlanRequest(finished.request(),
						finished.status() == TaskPlan.Status.COMPLETED);
			}
			learnFromPlan(cobbie, finished, report);

			// One order, one answer: no model call is queued after an owner's plan ends. Its closing
			// line above is the answer; a follow-up reply arriving later was a stale second line behind
			// whatever ran next.
		});
	}

	/** A clean multi-step run becomes a reusable skill, recorded relative to where he stood. */
	private static void learnFromPlan(CobbieEntity cobbie, TaskPlan plan, String report) {
		if (plan == null || plan.status() != TaskPlan.Status.COMPLETED) return;
		// A plan the world had already done demonstrated nothing. Recording it would teach the owner's next
		// replay to swing at a block that is not there, or to "place" one that is — a skill made of steps
		// nobody performed.
		if (plan.alreadyDoneCount() > 0) return;
		BlockPos origin = cobbie.planOrigin();
		if (origin == null || plan.request().startsWith(SkillExecutor.REQUEST_PREFIX)) return;

		// Where a replay should stand the plan up again. Standing still is the wrong anchor for work on
		// blocks: the next pile is somewhere else, and offsets from his feet would point at air. When the
		// first step works on a block, the block is the anchor, and the skill records which block to look
		// for — so "gather oak logs" replays against whatever oak log is nearest next time.
		BlockPos anchor = origin;
		String anchorToken = "rel";
		TaskStep first = plan.steps().isEmpty() ? null : plan.steps().get(0);
		if (first != null && ActionVocabulary.isWorldChanging(first.intent().action())) {
			ActionIntent head = first.intent();
			anchor = new BlockPos(head.x(), head.y(), head.z());
			if (head.target() != null && !head.target().isBlank()) {
				anchorToken = "rel anchor=" + head.target().trim().toLowerCase(java.util.Locale.ROOT);
			}
		}

		List<ActionStep> steps = new ArrayList<>();
		int worldSteps = 0;
		for (TaskStep step : plan.steps()) {
			if (step.status() != TaskStep.Status.DONE) return;   // only a clean run is worth learning
			ActionIntent intent = step.intent();
			if (!ActionVocabulary.isAllowed(intent.action())) return;
			if (ActionVocabulary.isWorldChanging(intent.action())) worldSteps++;
			steps.add(new ActionStep(intent.action(), intent.target(),
					intent.x() - anchor.getX(), intent.y() - anchor.getY(), intent.z() - anchor.getZ(),
					anchorToken));
		}
		if (worldSteps < 2 || steps.size() < 2) return;

		String name = skillNameFor(plan.request());
		if (SkillRegistry.saveSkill(name, "learned from: " + shorten(plan.request(), 90), steps,
				worldName(cobbie))) {
			Cobbie.LOGGER.info("Cobbie learned the skill \"{}\" from: {}", name, report);
			ServerPlayer owner = cobbie.owner();
			if (owner != null) {
				owner.sendSystemMessage(cobbieSays(cobbie, "I learned how to do that - saved as \"" + name
						+ "\" (cobbie do " + name + ")"));
			}
			if (CobbieConfig.isMemoryEnabled()) {
				CobbieMemory.addSkill(cobbie.getOwner(), name);
			}
		}
	}

	/** The human name of the world a skill came from, for the owner's list — never a filter. */
	private static String worldName(CobbieEntity cobbie) {
		if (cobbie != null && cobbie.level() != null && cobbie.level().getServer() != null) {
			return cobbie.level().getServer().getWorldData().getLevelName();
		}
		return "";
	}

	private static String skillNameFor(String request) {
		String base = request == null || request.isBlank() ? "procedure"
				: request.trim().toLowerCase(Locale.ROOT);
		StringBuilder sb = new StringBuilder();
		for (String word : base.split("[^a-z0-9]+")) {
			if (word.isEmpty() || word.length() < 3) continue;
			if (sb.length() > 0) sb.append('-');
			sb.append(word);
			if (sb.length() > 26) break;
		}
		String name = sb.length() == 0 ? "procedure" : sb.toString();
		return name.length() > 36 ? name.substring(0, 36) : name;
	}

	// ==================================================================
	// Helpers
	// ==================================================================

	/** Does this chat line count as speaking to Cobbie, for this speaker? */
	private static boolean addressedTo(ServerPlayer speaker, boolean mentioned) {
		if (CobbieConfig.isAllowedPlayer(speaker.getGameProfile().name())) return true;
		boolean owns = ownsNearby(speaker);
		switch (CobbieConfig.getChatMode()) {
			case MENTION:
				return mentioned;
			case OWNER_MENTION:
				return mentioned && owns;
			case ALWAYS_LISTEN:
				return true;
			case ALLOWLIST:
				return mentioned && owns;
			default:
				return mentioned;
		}
	}

	private static boolean ownsNearby(ServerPlayer speaker) {
		// Ownership is a fact about him, not about the box the owner happens to be standing in: a
		// companion five hundred blocks away still belongs to the person talking to him.
		return com.rishi.cobbie.entity.CompanionLink.has(speaker.getUUID())
				|| !speaker.level().getEntitiesOfClass(CobbieEntity.class, nearbyBox(speaker.blockPosition()),
						e -> e.isOwner(speaker)).isEmpty();
	}

	private static AABB nearbyBox(BlockPos at) {
		return new AABB(at).inflate(Math.max(16, CobbieConfig.getNavigationRange()));
	}

	/** The companion this player may talk to: theirs if they have one, else an unowned stray. */
	public static CobbieEntity companionOf(ServerPlayer speaker) {
		List<CobbieEntity> around = speaker.level().getEntitiesOfClass(CobbieEntity.class,
				nearbyBox(speaker.blockPosition()), e -> !e.isRemoved());

		CobbieEntity mine = null;
		CobbieEntity stray = null;
		double mineDist = Double.MAX_VALUE;
		double strayDist = Double.MAX_VALUE;
		for (CobbieEntity c : around) {
			double d = c.distanceToSqr(speaker);
			if (c.isOwner(speaker)) {
				if (d < mineDist) {
					mineDist = d;
					mine = c;
				}
			} else if (c.getOwner() == null && d < strayDist) {
				strayDist = d;
				stray = c;
			}
		}
		if (mine != null) return mine;
		// A companion outside this box is not a companion who does not exist. He is found by the owner
		// recorded on him, in any dimension, and if his chunk went away he is loaded again rather than
		// answered for with a spawn hint.
		MinecraftServer server = speaker.level().getServer();
		if (server != null) {
			com.rishi.cobbie.entity.CobbieEntity linked =
					com.rishi.cobbie.entity.CompanionLink.findLoaded(server, speaker.getUUID());
			if (linked != null) return linked;
			java.util.UUID recorded = com.rishi.cobbie.entity.CompanionLink.companionOf(speaker.getUUID());
			if (recorded != null) {
				com.rishi.cobbie.entity.CobbieEntity woken =
						com.rishi.cobbie.entity.CrossDimensionFollow.wake(server, recorded);
				if (woken != null && woken.isOwner(speaker)) return woken;
			}
		}
		if (stray != null) return stray;
		// Someone else's companion: only the allow-list can reach it, never a random player.
		if (!around.isEmpty() && CobbieConfig.isAllowedPlayer(speaker.getGameProfile().name())) {
			return around.get(0);
		}

		// The near box is a chat convenience, not the definition of "my companion". A hundred blocks
		// away — exactly when "come here" matters — the nearby lookup found nothing and the owner was
		// told "spawn me with /spawncobbie first" about a body that was loaded and ticking. Measured
		// in the unscripted session, 2026-12-08: every command after a 100-block move answered that
		// line. The companion is theirs wherever in the world he is loaded; the owner-keyed lookup
		// above goes further and loads a body whose chunk has gone.
		return ownersCompanionAnywhere(speaker);
	}

	/** The speaker's companion in any loaded level, by owner — the fallback for a far-off body. */
	private static CobbieEntity ownersCompanionAnywhere(ServerPlayer speaker) {
		if (speaker.level().getServer() == null) return null;
		for (net.minecraft.server.level.ServerLevel level : speaker.level().getServer().getAllLevels()) {
			for (CobbieEntity c : level.getEntitiesOfClass(CobbieEntity.class,
					new AABB(-3.0E7, -1024, -3.0E7, 3.0E7, 1024, 3.0E7), e -> !e.isRemoved())) {
				if (c.isOwner(speaker)) return c;
			}
		}
		return null;
	}

	private static Component cobbieSays(String text) {
		return cobbieSays(null, text);
	}

	/** His own lines carry his own name: a prefix that says Cobbie while the nameplate does not is the bug. */
	public static Component cobbieSays(CobbieEntity cobbie, String text) {
		if (cobbie != null) return cobbie.says(text);
		return Component.literal("§e[" + com.rishi.cobbie.identity.CompanionName.DEFAULT + "] §f"
				+ (text == null ? "..." : text));
	}

	private static String shorten(String s, int max) {
		if (s == null) return "";
		String v = s.replaceAll("\\s+", " ").trim();
		return v.length() <= max ? v : v.substring(0, max) + "...";
	}

	/** Holder so the snapshot type stays out of the lambda capture list. */
	private static final class WorldSnapshotHolder {
		private final com.rishi.cobbie.world.WorldSnapshot value;

		WorldSnapshotHolder(com.rishi.cobbie.world.WorldSnapshot v) {
			this.value = v;
		}
	}
}
