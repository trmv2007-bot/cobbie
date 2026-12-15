package com.rishi.cobbie.brain;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rishi.cobbie.Cobbie;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Talks to one LLM endpoint: Ollama-native ({@code POST /api/chat}) or OpenAI-compatible
 * ({@code POST /v1/chat/completions}).
 *
 * <p>Contract worth knowing before editing:
 * <ul>
 *   <li>Nothing here ever blocks the game thread — {@link #complete} returns a future immediately.</li>
 *   <li>Failures come back as {@link Result#failure}, never null and never a fake answer, so a
 *       dead server can never be mistaken for a conversation.</li>
 *   <li>The {@code Authorization} header is only attached when an API key is configured. Ollama
 *       rejects a null/empty bearer token, which is what made 0.1.0 "work but never answer".</li>
 *   <li>Retries are bounded ({@code max_retries}) and only for transport errors and 5xx/429 —
 *       a 404 (wrong model/endpoint) is reported immediately instead of hammered. Two protocol
 *       corrections are exempt because retrying them is guaranteed to be the right move: dropping
 *       Ollama's {@code think} when a server rejects it, and renaming {@code max_tokens} to
 *       {@code max_completion_tokens} when an OpenAI reasoning model demands it.</li>
 *   <li>The key never leaves the {@code Authorization} header: not in the body, not in a log line,
 *       and not in the error text a {@link Result} carries (error bodies are redacted against it).</li>
 * </ul>
 */
public final class LlmClient {

	private static final Gson GSON = new Gson();

	/** One turn in the conversation. Role is {@code system}, {@code user} or {@code assistant}. */
	public record Msg(String role, String content) {}

	/**
	 * Why a request is being made. The same endpoint serves three jobs with three different deadlines:
	 * a card choice is a tiny answer nobody is waiting on for long, a chat reply is short and
	 * user-visible, and a plan may legitimately take a while. One read timeout for all three was the
	 * 0.143.0 behaviour this replaces.
	 */
	public enum Purpose {
		CHOICE("choice"), CHAT("chat"), PLAN("plan");

		private final String label;

		Purpose(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	/**
	 * The four budgets and the three retry counts, as the config states them. Kept as one value so
	 * {@link LlmClient} cannot be constructed with a timeout for one purpose and the retries for another.
	 */
	public record Timeouts(int connectSeconds, int choiceSeconds, int chatSeconds, int planSeconds,
			int choiceRetries, int chatRetries, int planRetries) {

		public Timeouts {
			connectSeconds = Math.max(1, connectSeconds);
			choiceSeconds = Math.max(1, choiceSeconds);
			chatSeconds = Math.max(1, chatSeconds);
			planSeconds = Math.max(1, planSeconds);
			choiceRetries = clampRetries(choiceRetries);
			chatRetries = clampRetries(chatRetries);
			planRetries = clampRetries(planRetries);
		}

		private static int clampRetries(int n) {
			return Math.max(0, Math.min(3, n));
		}

		public int seconds(Purpose purpose) {
			return switch (purpose) {
				case CHOICE -> choiceSeconds;
				case CHAT -> chatSeconds;
				case PLAN -> planSeconds;
			};
		}

		public int retries(Purpose purpose) {
			return switch (purpose) {
				case CHOICE -> choiceRetries;
				case CHAT -> chatRetries;
				case PLAN -> planRetries;
			};
		}

		/** The shape every pre-0.144.0 caller and test used: one read timeout for every purpose. */
		public static Timeouts uniform(int connectSeconds, int readSeconds, int retries) {
			return new Timeouts(connectSeconds, readSeconds, readSeconds, readSeconds,
					retries, retries, retries);
		}
	}

	/**
	 * What went wrong, as a small closed vocabulary so the UI, the chat fallback and the release
	 * notes all use the same words. {@link #NONE} is a successful reply.
	 */
	public enum Failure {
		NONE(""),
		KEY_REJECTED("the AI rejected my key"),
		MODEL_NOT_FOUND("the AI could not find my model"),
		TIMEOUT("the AI took too long to answer"),
		UNREACHABLE("the AI server is unreachable"),
		SERVER("the AI is having trouble");

		private final String playerLine;

		Failure(String playerLine) {
			this.playerLine = playerLine;
		}

		/** Player-safe wording: never a URL, key or stack trace. */
		public String playerLine() {
			return playerLine;
		}
	}

	/**
	 * Structured outcome of a request. {@code retryable} tells the caller (and the retry loop)
	 * whether asking again could plausibly help; {@code reasoningTokens} is what the provider
	 * billed for hidden thinking before the visible answer ({@code 0} when it reports none);
	 * {@code expiredBudget} names the purpose and seconds that ran out when this was a timeout,
	 * so the caller can say which deadline it hit rather than only that something took too long.
	 */
	public record Result(String content, boolean success, String error, boolean retryable, int reasoningTokens,
			boolean budgetExhausted, String expiredBudget) {
		public Result(String content, boolean success, String error, boolean retryable) {
			this(content, success, error, retryable, 0, false, null);
		}

		public Result(String content, boolean success, String error, boolean retryable, int reasoningTokens) {
			this(content, success, error, retryable, reasoningTokens, false, null);
		}

		public Result(String content, boolean success, String error, boolean retryable, int reasoningTokens,
				boolean budgetExhausted) {
			this(content, success, error, retryable, reasoningTokens, budgetExhausted, null);
		}

		public static Result success(String content) {
			return success(content, 0);
		}

		public static Result success(String content, int reasoningTokens) {
			return new Result(content, true, null, false, reasoningTokens);
		}

		public static Result failure(String error) {
			return failure(error, false);
		}

		public static Result failure(String error, boolean retryable) {
			return new Result(null, false, error, retryable, 0);
		}

		/** A read deadline ran out; the budget is named in both the text and its own field. */
		public static Result timeout(Purpose purpose, int seconds, boolean retryable) {
			String budget = purpose.label() + " " + seconds + "s";
			return new Result(null, false, "timeout: " + budget + " budget expired",
					retryable, 0, false, budget);
		}

		/** The purpose deadline that expired, or null when this was not a timeout. */
		public boolean timedOut() {
			return expiredBudget != null;
		}

		/** Player-safe wording: never leaks a URL, key or stack trace. */
		public String friendlyError() {
			if (error == null) return "the AI did not answer";
			return kind().playerLine();
		}

		/** The closed-vocabulary classification of this outcome. */
		public Failure kind() {
			if (success) return Failure.NONE;
			if (error == null) return Failure.SERVER;
			String e = error.toLowerCase(Locale.ROOT);
			if (e.contains("unauthorized") || e.contains("401") || e.contains("forbidden") || e.contains("403")) {
				return Failure.KEY_REJECTED;
			}
			if (e.contains("404") || e.contains("model not found") || e.contains("no such model")) {
				return Failure.MODEL_NOT_FOUND;
			}
			// Before "connect": HttpConnectTimeoutException is a timeout, not a refusal.
			if (e.contains("timed out") || e.contains("timeout")) return Failure.TIMEOUT;
			if (e.contains("refused") || e.contains("unknown host") || e.contains("connect")
					|| e.contains("unresolved") || e.contains("no route")) {
				return Failure.UNREACHABLE;
			}
			return Failure.SERVER;
		}
	}

	private final HttpClient http;
	private final URI endpoint;
	private final String model;
	private final String apiKey;
	private final String provider;
	private final double temperature;
	/** The most a retry is ever allowed to raise the completion budget to. */
	private static final int MAX_BUDGET_CEILING = 2400;

	private final int maxTokens;
	private final Timeouts timeouts;
	private final String keepAlive;
	private final AtomicInteger inFlight = new AtomicInteger();

	/** The pre-0.144.0 constructor: one read timeout for every purpose, kept for tests and callers. */
	public LlmClient(String baseUrl, String model, String apiKey, String provider,
			double temperature, int maxTokens, int connectTimeoutSeconds, int readTimeoutSeconds,
			int maxRetries) {
		this(baseUrl, model, apiKey, provider, temperature, maxTokens,
				Timeouts.uniform(connectTimeoutSeconds, readTimeoutSeconds, maxRetries), "30m");
	}

	public LlmClient(String baseUrl, String model, String apiKey, String provider,
			double temperature, int maxTokens, Timeouts timeouts, String keepAlive) {
		// Slash-safe AND paste-safe: people write ".../api/" or the full ".../v1/chat/completions"
		// in base_url, and appending an endpoint to that produced "/api/api/chat" 404s.
		String cleaned = origin(baseUrl);
		this.provider = (provider == null || provider.isBlank() ? "ollama" : provider.trim().toLowerCase(Locale.ROOT));
		String path = this.provider.startsWith("openai") ? "v1/chat/completions" : "api/chat";
		URI resolved;
		try {
			resolved = URI.create(cleaned + "/" + path);
		} catch (Exception badUrl) {
			Cobbie.LOGGER.error("Cobbie has an invalid base_url '{}', falling back to local Ollama", baseUrl);
			resolved = URI.create("http://127.0.0.1:11434/api/chat");
		}
		this.endpoint = resolved;
		this.model = (model == null || model.isBlank()) ? "latest" : model.trim();
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.temperature = temperature;
		this.maxTokens = maxTokens;
		this.timeouts = timeouts == null ? Timeouts.uniform(5, 30, 1) : timeouts;
		this.keepAlive = keepAlive == null || keepAlive.isBlank() ? "30m" : keepAlive.trim();
		this.http = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(this.timeouts.connectSeconds()))
				.build();
	}

	public String model() {
		return model;
	}

	/** The four deadlines and three retry counts this client is actually using. */
	public Timeouts timeouts() {
		return timeouts;
	}

	/**
	 * Reduce a user-supplied base URL to scheme://host[:port][/context] with no trailing slash and
	 * no API path on the end, so callers can safely append their own endpoint.
	 */
	public static String origin(String baseUrl) {
		String v = (baseUrl == null || baseUrl.isBlank()) ? "http://127.0.0.1:11434" : baseUrl.trim();
		v = v.replaceAll("/+$", "");
		// Strip a pasted endpoint (…, /api, /v1, /api/chat, /v1/chat/completions, /api/tags…).
		v = v.replaceFirst("(?i)/(api|v1)(/(chat/completions|chat|tags|models))?$", "");
		return v.isEmpty() ? "http://127.0.0.1:11434" : v;
	}

	public String endpoint() {
		return endpoint.toString();
	}

	/** How many requests are outstanding right now (diagnostics / status command). */
	public int inFlight() {
		return inFlight.get();
	}

	/**
	 * Ask the model, with conversation history. Never blocks; never returns null.
	 *
	 * @param system  the personality + rules for this turn
	 * @param history previous turns, oldest first, roles {@code user}/{@code assistant}
	 * @param user    what the player just said
	 */
	public CompletableFuture<Result> complete(String system, List<Msg> history, String user) {
		return complete(system, history, user, Purpose.PLAN);
	}

	/** Ask with one purpose's deadline and retry count. The game uses the public overloads below. */
	public CompletableFuture<Result> complete(String system, List<Msg> history, String user, Purpose purpose) {
		JsonObject payload;
		try {
			payload = buildPayload(system, history, user);
		} catch (Exception e) {
			return CompletableFuture.completedFuture(Result.failure("could not build request: " + e));
		}
		// Every caller of this method is holding CobbiePrompt's contract, which is one JSON object.
		// Asking for it in words is not enough for lfm2.5:8b: measured on this machine, the same chat
		// request with think:false and no shape constraint returned no text at all after 35.8 s (its
		// reasoning fills the answer), and with the constraint below the same prompt produced a clean
		// object in 0.5 s. A server that rejects the field loses the constraint, not the turn — the
		// protocol correction in attempt() already handles that.
		return attempt(withJsonOnly(payload), 0, purpose);
	}

	/** Convenience overload for single-turn calls (connection smoke tests). */
	public CompletableFuture<Result> completeOnce(String system, String user) {
		return complete(system, List.of(), user, Purpose.CHAT);
	}

	/**
	 * Ask for prose, not the action contract's JSON object.
	 *
	 * <p>{@link #complete} forces a JSON answer because every caller of it is holding
	 * {@link CobbiePrompt}'s one-object contract. A conversation summary is the first caller in this mod
	 * that wants a paragraph, and asking for a paragraph through a request that demands an object is how
	 * a model answers with an object anyway. The rest of the pipeline is unchanged — the same retry
	 * budget, the same reasoning-token accounting, the same redaction — because only the shape
	 * constraint is dropped, not the protocol.
	 */
	public CompletableFuture<Result> completeProse(String system, String user) {
		JsonObject payload;
		try {
			payload = buildPayload(system, List.of(), user);
		} catch (Exception e) {
			return CompletableFuture.completedFuture(Result.failure("could not build request: " + e));
		}
		return attempt(payload, 0, Purpose.CHAT);
	}

	/**
	 * Ask for an answer that is only JSON, using the server's own structured-output mode.
	 *
	 * <p>Ollama takes {@code format: "json"} and the OpenAI-compatible shape takes
	 * {@code response_format: {"type":"json_object"}}; this is the same payload either way with that one
	 * field added, so every rule already in this class — the retry budget, the reasoning-token
	 * accounting, the redaction — applies to it unchanged. A server that rejects the field gets the same
	 * one protocol correction the {@code think} field gets: the field is dropped and the request is
	 * re-sent, because a constraint on the shape is a convenience and the prompt still asks for JSON.
	 *
	 * <p>It is a <em>hint to the server</em> and never a promise: callers still parse what comes back and
	 * must fail closed when it is not the shape they asked for.
	 */
	public CompletableFuture<Result> completeJson(String system, String user) {
		JsonObject payload;
		try {
			payload = buildPayload(system, List.of(), user);
		} catch (Exception e) {
			return CompletableFuture.completedFuture(Result.failure("could not build request: " + e));
		}
		return attempt(withJsonOnly(payload), 0, Purpose.CHOICE);
	}

	/**
	 * Ask for JSON that also matches a schema, so the set of allowed answers is the server's constraint
	 * rather than a sentence the model may ignore.
	 *
	 * <p>Measured on this machine with {@code lfm2.5:8b}: asked for {@code {"choice":"op-N"}} in words,
	 * the model answered a different shape entirely on the second turn; with {@code format:"json"} it
	 * answered the shape in 0.2s; with a schema whose {@code choice} enum was the candidate ids it could
	 * not name anything off the list at all. That is the difference between asking a small model and
	 * constraining it, and it is why the decision path can use the answer without a second guess.
	 *
	 * <p>Ollama takes a JSON Schema as {@code format}; the OpenAI-compatible shape takes it under
	 * {@code response_format.json_schema}. The same protocol correction as the plain JSON mode applies: a
	 * server that rejects the field loses the constraint, not the turn.
	 */
	public CompletableFuture<Result> completeJson(String system, String user, JsonObject schema) {
		JsonObject payload;
		try {
			payload = buildPayload(system, List.of(), user);
		} catch (Exception e) {
			return CompletableFuture.completedFuture(Result.failure("could not build request: " + e));
		}
		if (provider.startsWith("openai")) {
			JsonObject format = new JsonObject();
			format.addProperty("type", "json_schema");
			JsonObject named = new JsonObject();
			named.addProperty("name", "cobbie_decision");
			named.addProperty("strict", true);
			named.add("schema", schema);
			format.add("json_schema", named);
			payload.add("response_format", format);
		} else {
			payload.add("format", schema);
		}
		return attempt(payload, 0, Purpose.CHOICE);
	}

	/** The payload every JSON mode carries: no streaming, and a server-side shape constraint. */
	private JsonObject withJsonOnly(JsonObject payload) {
		if (provider.startsWith("openai")) {
			JsonObject format = new JsonObject();
			format.addProperty("type", "json_object");
			payload.add("response_format", format);
		} else {
			payload.addProperty("format", "json");
		}
		return payload;
	}

	// ---- retry loop ----

	private CompletableFuture<Result> attempt(JsonObject payload, int attemptNo, Purpose purpose) {
		final String body = GSON.toJson(payload);
		CompletableFuture<Result> first = sendOnce(body, purpose);
		// Anonymous class: an explicit return type here dodges the javac inference failure that
		// a lambda (.thenCompose(res -> ...)) hits when both branches are CompletableFuture<Result>.
		return first.thenCompose(new Function<Result, CompletableFuture<Result>>() {
			@Override
			public CompletableFuture<Result> apply(Result res) {
				if (res.success()) return CompletableFuture.completedFuture(res);

				// Some Ollama builds reject the "think" field outright. Drop it once and retry —
				// that is a protocol correction, not a flaky failure, so it does not eat the budget.
				if (payload.has("think") && thinksFieldWasRejected(res.error())) {
					payload.remove("think");
					Cobbie.LOGGER.info("Cobbie: this server rejects \"think\", reasoning tokens are back on");
					return attempt(payload, attemptNo, purpose);
				}
				// The same correction for forced JSON: a server that does not know the field is not a
				// reason to lose the turn, and the prompt still asks for one object.
				if (jsonFieldWasRejected(payload, res.error())) {
					payload.remove("format");
					payload.remove("response_format");
					Cobbie.LOGGER.info("Cobbie: this server rejects the forced-JSON field, asking in words instead");
					return attempt(payload, attemptNo, purpose);
				}
				// OpenAI's reasoning models take max_completion_tokens and reject max_tokens with a
				// 400. Same protocol correction: rename the field once instead of failing the turn.
				if (payload.has("max_tokens") && maxTokensParameterWasRejected(res.error())) {
					JsonElement budget = payload.remove("max_tokens");
					payload.add("max_completion_tokens", budget);
					Cobbie.LOGGER.info("Cobbie: this model wants max_completion_tokens, retrying with it");
					return attempt(payload, attemptNo, purpose);
				}
				// A budget eaten by reasoning gets one retry with more headroom rather than the same
				// wall twice. Capped, so a model that thinks in circles cannot escalate the bill.
				if (res.budgetExhausted() && attemptNo < timeouts.retries(purpose)) {
					String key = payload.has("max_tokens") ? "max_tokens"
							: payload.has("max_completion_tokens") ? "max_completion_tokens" : null;
					int current = key == null ? 0 : payload.get(key).getAsInt();
					int bigger = Math.min(Math.max(current * 2, current + 400), MAX_BUDGET_CEILING);
					if (key != null && bigger > current) {
						payload.addProperty(key, bigger);
						Cobbie.LOGGER.info("Cobbie: retrying with a raised budget ({} -> {}) after the whole"
								+ " ceiling went to reasoning", current, bigger);
						return attempt(payload, attemptNo + 1, purpose);
					}
				}
				if (!res.retryable() || attemptNo >= timeouts.retries(purpose)) {
					return CompletableFuture.completedFuture(res);
				}
				long backoffMs = 400L * (attemptNo + 1L);
				Cobbie.LOGGER.warn("Cobbie {} retry {}/{} in {}ms ({})", purpose.label(), attemptNo + 1,
					timeouts.retries(purpose), backoffMs, res.error());
				return CompletableFuture
						.supplyAsync(() -> Boolean.TRUE,
								CompletableFuture.delayedExecutor(backoffMs, TimeUnit.MILLISECONDS))
						.thenCompose(ignored -> attempt(payload, attemptNo + 1, purpose));
			}
		});
	}

	private static boolean jsonFieldWasRejected(JsonObject payload, String error) {
		if (error == null) return false;
		if (!payload.has("format") && !payload.has("response_format")) return false;
		String e = error.toLowerCase(Locale.ROOT);
		return e.contains("400") && (e.contains("format") || e.contains("response_format") || e.contains("json"));
	}

	private static boolean thinksFieldWasRejected(String error) {
		if (error == null) return false;
		String e = error.toLowerCase(Locale.ROOT);
		return e.contains("400") && e.contains("think");
	}

	private static boolean maxTokensParameterWasRejected(String error) {
		if (error == null) return false;
		String e = error.toLowerCase(Locale.ROOT);
		return e.contains("400") && e.contains("max_tokens") && e.contains("max_completion_tokens");
	}

	/** Model round trips started since the process began: the cost a learned skill is meant to save. */
	private static final java.util.concurrent.atomic.AtomicInteger requestsSent =
			new java.util.concurrent.atomic.AtomicInteger();

	/** How many requests have gone out, so a replay can be measured against a first attempt. */
	public static int requestsSent() {
		return requestsSent.get();
	}

	private CompletableFuture<Result> sendOnce(String body, Purpose purpose) {
		requestsSent.incrementAndGet();
		final int budgetSeconds = timeouts.seconds(purpose);
		HttpRequest.Builder req = HttpRequest.newBuilder()
				.uri(endpoint)
				// Plain HTTP with the default HTTP/2 setting makes Java attempt a cleartext upgrade.
				// Proxies built on asyncio/uvicorn answer that by failing to parse the body, which
				// surfaces as "Request body must be valid JSON" on a body that is perfectly valid.
				.version(java.net.http.HttpClient.Version.HTTP_1_1)
				.timeout(Duration.ofSeconds(budgetSeconds))
				.header("Content-Type", "application/json")
				.header("Accept", "application/json");
		if (!apiKey.isEmpty()) {
			req.header("Authorization", "Bearer " + apiKey);
		}

		inFlight.incrementAndGet();
		return http.sendAsync(req.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
						HttpResponse.BodyHandlers.ofString())
				.<Result>handle((resp, ex) -> {
					if (ex != null) {
						Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
						String msg = cause.getClass().getSimpleName() + ": " + cause.getMessage();
						// A timeout names its purpose and budget so the fallback line and the log can
						// say which deadline ran out. Only a choice gets a second attempt: a chat reply
						// the player has been waiting for twice is worse than an honest failure, and a
						// plan is already long. Everything else transport-level gets its own retry.
						boolean timeout = cause instanceof java.util.concurrent.TimeoutException
								|| cause instanceof java.net.http.HttpTimeoutException;
						if (timeout) {
							Cobbie.LOGGER.warn("Cobbie {} request timed out: {}s budget expired",
									purpose.label(), budgetSeconds);
							return Result.timeout(purpose, budgetSeconds, purpose == Purpose.CHOICE);
						}
						return Result.failure(msg, true);
					}
					int code = resp.statusCode();
					if (code == 200) {
						String content = extractContent(resp.body());
						int reasoning = reasoningTokens(resp.body());
						if (content == null || content.isBlank()) {
							if (reasoning > 0) {
								// The whole ceiling went into hidden thinking and the visible answer never
								// arrived. Repeating the same request at the same size would spend it the
								// same way, but the same request with more headroom is a fair second try —
								// so this is marked budget-exhausted and the retry loop doubles the ceiling
								// once. If that also comes back empty, the refusal stands and names the
								// number.
								Cobbie.LOGGER.warn("Cobbie: no text back after {} reasoning tokens on a "
										+ "{} token budget — raising the budget for one retry", reasoning, maxTokens);
								return new Result(null, false, "model returned no text after "
										+ reasoning + " reasoning tokens on a " + maxTokens + " token budget",
										true, reasoning, true);
							}
							// No reasoning reported: an ordinary empty sample, worth one retry.
							return Result.failure("model returned no text", true);
						}
						return Result.success(content, reasoning);
					}
					if (code == 429 || code >= 500) {
						return Result.failure("HTTP " + code, true);
					}
					// A server that rejects the body is worth diagnosing from the log: show what we
					// sent (the request body never contains the API key — that travels in a header).
					if (code == 400) {
						Cobbie.LOGGER.warn("Cobbie request rejected; body was {} chars, starts: {}",
								body.length(), body.length() > 300 ? body.substring(0, 300) : body);
					}
					return Result.failure("HTTP " + code + " " + redact(snip(resp.body())), false);
				})
				.whenComplete((res, ignored) -> inFlight.decrementAndGet());
	}

	private static String snip(String body) {
		if (body == null) return "";
		String s = body.replaceAll("\\s+", " ").trim();
		return s.length() > 120 ? s.substring(0, 120) + "..." : s;
	}

	/**
	 * Belt and braces for error text: some gateways echo the presented credential back in a 401
	 * body, and that text ends up in chat and in the log. Anything matching the configured key is
	 * replaced before it can travel.
	 */
	private String redact(String text) {
		if (text == null || apiKey.length() < 8) return text;
		return text.replace(apiKey, "***");
	}

	/**
	 * How many tokens the provider says it spent thinking before answering. OpenAI-compatible
	 * servers put it under {@code usage.completion_tokens_details.reasoning_tokens}, some Ollama
	 * builds under {@code usage.reasoning_tokens}. A reply that burned the whole budget on this is
	 * the difference between "no text" and a real answer, so the number is worth carrying.
	 */
	private static int reasoningTokens(String responseBody) {
		try {
			JsonElement parsed = JsonParser.parseString(responseBody);
			if (!parsed.isJsonObject()) return 0;
			JsonObject usage = parsed.getAsJsonObject().getAsJsonObject("usage");
			if (usage == null) return 0;
			if (usage.has("reasoning_tokens")) return usage.get("reasoning_tokens").getAsInt();
			JsonObject details = usage.getAsJsonObject("completion_tokens_details");
			if (details != null && details.has("reasoning_tokens")) {
				return details.get("reasoning_tokens").getAsInt();
			}
			return 0;
		} catch (Exception malformed) {
			return 0;
		}
	}

	// ---- wire format ----

	private JsonObject buildPayload(String system, List<Msg> history, String user) {
		JsonArray messages = new JsonArray();
		if (system != null && !system.isBlank()) {
			messages.add(message("system", system));
		}
		if (history != null) {
			for (Msg m : history) {
				if (m == null || m.content() == null || m.content().isBlank()) continue;
				String role = "assistant".equalsIgnoreCase(m.role()) ? "assistant" : "user";
				messages.add(message(role, m.content()));
			}
		}
		messages.add(message("user", user == null ? "" : user));

		JsonObject root = new JsonObject();
		root.addProperty("model", model);
		root.add("messages", messages);
		root.addProperty("stream", false);

		if (provider.startsWith("openai")) {
			root.addProperty("temperature", temperature);
			root.addProperty("max_tokens", maxTokens);
		} else {
			// Ollama wants its options object; a top-level temperature is silently ignored.
			JsonObject options = new JsonObject();
			options.addProperty("temperature", temperature);
			options.addProperty("num_predict", maxTokens);
			root.add("options", options);
			// Reasoning-capable models (this Spark build advertises "thinking") otherwise spend
			// hundreds of hidden tokens before answering, which on a laptop GPU is the difference
			// between 2s and 20s. Servers that reject the field are handled in attempt().
			root.addProperty("think", false);
			// Ollama's default idle unload is five minutes. A player who speaks in bursts then pays a
			// multi-gigabyte model load on every message after a pause; this keeps it resident.
			if (keepAlive != null && !keepAlive.isBlank()) root.addProperty("keep_alive", keepAlive);
		}
		return root;
	}

	private static JsonObject message(String role, String content) {
		JsonObject o = new JsonObject();
		o.addProperty("role", role);
		o.addProperty("content", content);
		return o;
	}

	/** Reads {@code message.content} (Ollama) or {@code choices[0].message.content} (OpenAI). */
	private static String extractContent(String responseBody) {
		try {
			JsonElement parsed = JsonParser.parseString(responseBody);
			if (!parsed.isJsonObject()) return null;
			JsonObject root = parsed.getAsJsonObject();

			if (root.has("message") && root.get("message").isJsonObject()) {
				JsonObject message = root.getAsJsonObject("message");
				if (message.has("content") && message.get("content").isJsonPrimitive()) {
					return stripThinking(message.get("content").getAsString());
				}
			}
			if (root.has("choices") && root.get("choices").isJsonArray()) {
				JsonArray choices = root.getAsJsonArray("choices");
				for (JsonElement el : choices) {
					if (!el.isJsonObject()) continue;
					JsonObject choice = el.getAsJsonObject();
					if (choice.has("message") && choice.get("message").isJsonObject()) {
						JsonObject msg = choice.getAsJsonObject("message");
						if (msg.has("content") && msg.get("content").isJsonPrimitive()) {
							return stripThinking(msg.get("content").getAsString());
						}
					}
					if (choice.has("text") && choice.get("text").isJsonPrimitive()) {
						return stripThinking(choice.get("text").getAsString());
					}
				}
			}
			if (root.has("error")) {
				// 200-with-error-body: treat as no content, the caller reports a failed request.
				return null;
			}
			return null;
		} catch (Exception malformed) {
			return null;
		}
	}

	/**
	 * Remove reasoning blocks from model output.
	 *
	 * <p>Ollama models sometimes inject a zero-width space inside the tags, and a reply cut off by the
	 * token limit leaves the block unterminated — either way the reasoning ends up in the player's
	 * chat unless it is stripped here. An unterminated block keeps whatever JSON follows it.
	 */
	private static String stripThinking(String text) {
		if (text == null) return null;
		String out = text.replaceAll("[\u200B-\u200D\uFEFF]", "");
		out = out.replaceAll("(?is)<thinking>.*?</thinking>", "");
		out = out.replaceAll("(?is)<think>.*?</think>", "");
		out = out.replaceAll("(?is)<reasoning>.*?</reasoning>", "");

		// An unterminated block (reply cut off by the token limit) keeps whatever JSON follows it.
		String lower = out.toLowerCase(java.util.Locale.ROOT);
		int open = lower.indexOf("<think");
		if (open < 0) open = lower.indexOf("<reasoning");
		if (open >= 0) {
			int json = out.indexOf('{', open);
			out = json >= 0 ? out.substring(json) : "";
		}
		return out.trim();
	}

	/** Build the history window from raw role/content pairs. */
	public static List<Msg> toMessages(List<String> roles, List<String> contents) {
		List<Msg> out = new ArrayList<>();
		int n = Math.min(roles == null ? 0 : roles.size(), contents == null ? 0 : contents.size());
		for (int i = 0; i < n; i++) {
			out.add(new Msg(roles.get(i), contents.get(i)));
		}
		return out;
	}
}
