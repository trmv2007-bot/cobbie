package com.rishi.cobbie.brain;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.metrics.DiskIO;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The 0.144.0 reader gates against the live key-pool gateway, without a game client.
 *
 * <p>A game client run is the strongest proof, but it also needs the GPU, and the same facts can be
 * checked at the seam that failed: the model's raw text and the shipped reader. This class asks the
 * real model for the two shapes measured on 2026-12-15 — a choice named under {@code card}, and a plan
 * wrapped in {@code {"plan":{...}}} — then feeds each answer to the shipped parser and requires it to
 * be believed. It also records the mod's own disk counters across both live calls.
 *
 * <p>Opt in exactly like {@link LiveProviderTest}:
 * <pre>
 *   ./gradlew test --tests '*LiveWireTest*' -Dcobbie.live=1
 * </pre>
 * The key is read from {@code COBBIE_LIVE_*} or the gitignored {@code config/cobbie.json} and is never
 * printed; only the model's answer and the measured latency are.
 */
class LiveWireTest {

	private static final String CARD_PROMPT =
			"You are Cobbie, a Minecraft companion. Reply with EXACTLY this JSON object and nothing else:\n"
					+ "{\"card\": \"op-1\", \"action\": \"find\", \"target\": \"cave resources\"}";

	private static final String PLAN_PROMPT =
			"You are Cobbie, a Minecraft companion. Reply with EXACTLY this JSON object and nothing else:\n"
					+ "{\"plan\":{\"answer\":\"waving hello\",\"actions\":[{\"action\":\"wave\"}],"
					+ "\"confidence\":\"high\"}}";

	private static String base;
	private static String model;
	private static String key;

	@BeforeAll
	static void resolveProvider() {
		assumeTrue("1".equals(System.getProperty("cobbie.live", "0")),
				"live wire checks need -Dcobbie.live=1");
		base = env("COBBIE_LIVE_BASE");
		model = env("COBBIE_LIVE_MODEL");
		key = env("COBBIE_LIVE_KEY");
		if (base == null || key == null || model == null) readMinecraftConfig();
		assumeTrue(key != null && !key.isBlank(), "no key available for a live check");
		assumeTrue(base != null && !base.isBlank(), "no base URL available for a live check");
		assumeTrue(model != null && !model.isBlank(), "no model available for a live check");
	}

	private static String env(String name) {
		String v = System.getenv(name);
		return v == null || v.isBlank() ? null : v.trim();
	}

	private static void readMinecraftConfig() {
		String appData = System.getenv("APPDATA");
		if (appData == null || appData.isBlank()) return;
		Path file = Path.of(appData, ".minecraft", "config", "cobbie.json");
		if (!Files.exists(file)) return;
		try {
			JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			if (base == null && o.has("base_url")) base = o.get("base_url").getAsString().trim();
			if (model == null && o.has("model")) model = o.get("model").getAsString().trim();
			if (key == null && o.has("api_key")) key = o.get("api_key").getAsString().trim();
		} catch (Exception ignored) {
			// A malformed local config simply means no live check.
		}
	}

	private static LlmClient client() {
		return new LlmClient(base, model, key, "openai", 0.7, 1200,
				new LlmClient.Timeouts(5, 20, 30, 60, 1, 1, 1), "30m");
	}

	private static Shortlist two() {
		Opportunity mine = new Opportunity(null, Opportunity.Kind.MINE, "a log within reach", "wood",
				List.of(), 60, Opportunity.Risk.LOW, Opportunity.Urgency.LATER, 1, List.of("you speak"),
				"gathering the log nearby",
				List.of(new ActionIntent(ActionVocabulary.MINE, "", 3, 64, 0, "")));
		Opportunity build = new Opportunity(null, Opportunity.Kind.BUILD, "flat ground beside me",
				"a marker", List.of("cobblestone x3"), 45, Opportunity.Risk.LOW,
				Opportunity.Urgency.LATER, 1, List.of("you speak"),
				"building a cairn of cobblestone here",
				List.of(new ActionIntent(ActionVocabulary.PLACE, "minecraft:cobblestone", 6, 64, 2, "")));
		return Shortlist.assemble(List.of(mine, build));
	}

	@Test
	void theLiveModelNamingCardIsReadAsAChoice() throws Exception {
		long start = System.nanoTime();
		LlmClient.Result result = client().complete(CARD_PROMPT, List.of(),
				"What will you do? Reply with that one JSON object.").get(120, TimeUnit.SECONDS);
		long millis = (System.nanoTime() - start) / 1_000_000L;
		assertTrue(result.success(), "live card request failed: " + result.error());

		String raw = result.content();
		OpportunitySelector.Decision decision = OpportunitySelector.parse(two(), raw);
		assertEquals(OpportunitySelector.Origin.MODEL, decision.origin(),
				"raw=" + raw + " why=" + decision.why());
		assertEquals("op-1", decision.opportunityId(), "raw=" + raw);
		assertTrue(raw.contains("\"card\""), "the model did not answer in the shape this gate is about: " + raw);
		System.out.println("[live-wire] card choice ok in " + millis + " ms: " + oneLine(raw));
	}

	@Test
	void theLiveWrappedPlanIsStillAPlan() throws Exception {
		long start = System.nanoTime();
		LlmClient.Result result = client().complete(PLAN_PROMPT, List.of(),
				"Reply with that one JSON object.").get(120, TimeUnit.SECONDS);
		long millis = (System.nanoTime() - start) / 1_000_000L;
		assertTrue(result.success(), "live wrapped-plan request failed: " + result.error());

		String raw = result.content();
		ActionParser.ActionPlan plan = ActionParser.parse(raw);
		assertTrue(raw.contains("\"plan\""), "the model did not answer in the wrapped shape: " + raw);
		assertEquals("waving hello", plan.answer());
		assertFalse(plan.actions().isEmpty(), "raw=" + raw + " problems=" + plan.problems());
		assertEquals(ActionVocabulary.WAVE, plan.actions().get(0).action());
		assertTrue(plan.problems().isEmpty(), plan.problems().toString());
		System.out.println("[live-wire] wrapped plan ok in " + millis + " ms: " + oneLine(raw));
	}

	@Test
	void noModFileMovedForEitherLiveCall() throws Exception {
		DiskIO.Snapshot before = DiskIO.snapshot();
		client().complete(CARD_PROMPT, List.of(), "Reply with that one JSON object.")
				.get(120, TimeUnit.SECONDS);
		client().complete(PLAN_PROMPT, List.of(), "Reply with that one JSON object.")
				.get(120, TimeUnit.SECONDS);
		DiskIO.Snapshot after = DiskIO.snapshot();

		assertEquals(0L, after.readDelta(before), "the message path read a mod file: "
				+ DiskIO.human(after.readDelta(before)));
		System.out.println("[live-wire] mod disk across two live requests: read="
				+ DiskIO.human(after.readDelta(before)) + ", wrote=" + DiskIO.human(after.writeDelta(before)));
	}

	private static String oneLine(String text) {
		String v = text == null ? "" : text.replaceAll("\\s+", " ").trim();
		return v.length() <= 160 ? v : v.substring(0, 157) + "...";
	}
}
