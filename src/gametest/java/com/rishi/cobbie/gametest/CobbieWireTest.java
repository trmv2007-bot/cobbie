package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.brain.ActionParser;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.brain.LlmClient;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.metrics.DiskIO;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunityCycle;
import com.rishi.cobbie.opportunity.OpportunitySelector;
import com.rishi.cobbie.opportunity.Shortlist;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.Difficulty;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The 0.144.0 wire gates, against the live key-pool gateway where a model is the subject.
 *
 * <p>Four things this release claims, each measured through the shipped code:
 *
 * <ol>
 *   <li><b>A choice is read when the model names it under {@code card}.</b> The prompt is a test
 *       instruction that asks for the exact shape measured on 2026-12-15; the parser that reads it is
 *       {@link OpportunitySelector#ask}. A strict {@code choice} key turned this into a failed
 *       decision.</li>
 *   <li><b>A plan wrapped in {@code {"plan":{...}}} is still a plan.</b> The model's own reply goes
 *       through {@link ActionParser#parse}; the actions must survive the wrapper.</li>
 *   <li><b>A timed-out choice falls back inside a stated budget.</b> A local stub that answers too
 *       slowly stands in for a loaded gateway: the choice budget is 1 s, the fallback must arrive
 *       inside two of them, and the log line must name the budget.</li>
 *   <li><b>The message path does not read a large file.</b> The mod's own {@link DiskIO} counters and
 *       the game JVM's process I/O are sampled across one real gateway message.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Wire} and the {@code COBBIE_*}
 * variables pointing at the live gateway. Without a configured brain the class prints a skip line and
 * returns; the harness's other classes are unaffected.
 */
public final class CobbieWireTest implements FabricClientGameTest {

	private static final String CARD_PROMPT =
			"You are Cobbie, a Minecraft companion. Reply with EXACTLY this JSON object and nothing else:\n"
					+ "{\"card\": \"op-1\", \"action\": \"find\", \"target\": \"cave resources\"}";

	private static final String PLAN_PROMPT =
			"You are Cobbie, a Minecraft companion. Reply with EXACTLY this JSON object and nothing else:\n"
					+ "{\"plan\":{\"answer\":\"waving hello\",\"actions\":[{\"action\":\"wave\"}],"
					+ "\"confidence\":\"high\"}}";

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
				Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
			CobbieTestSupport.awaitWorld(context);
			TestServerContext server = world.getServer();
			CobbieTestSupport.spawn(context, server);
			CobbieTestSupport.command(server, "cobbie autonomy off");
			CobbieTestSupport.command(server, "cobbie stay");

			if (CobbieBrain.client() == null) {
				System.out.println("[wire] skipped: no brain configured");
				return;
			}

			liveChoiceWithCard(server);
			liveWrappedPlan();
			timedOutChoiceFallsBack(server);
			diskPerMessage(context, server);
		}
	}

	// ==================================================================
	// 1. the measured shape: card, not choice
	// ==================================================================

	private static void liveChoiceWithCard(TestServerContext server) {
		Shortlist list = shortlist(server);
		LlmClient client = CobbieBrain.client();
		if (client == null) throw new AssertionError("no client for the card-choice gate");
		String raw;
		try {
			// The prompt is the measurement, not the product: it asks for the exact shape measured
			// against this gateway on 2026-12-15. The reader below is the shipped one.
			LlmClient.Result result = client.complete(CARD_PROMPT, List.of(),
					"What will you do? Reply with that one JSON object.").get(90, TimeUnit.SECONDS);
			if (!result.success()) {
				throw new AssertionError("The live card-choice request failed: " + result.error());
			}
			raw = result.content();
		} catch (Exception e) {
			throw new AssertionError("The live card choice failed: " + e, e);
		}
		OpportunitySelector.Decision decision = OpportunitySelector.parse(list, raw);
		if (decision.origin() != OpportunitySelector.Origin.MODEL) {
			throw new AssertionError("The card-shaped answer was not read as a decision ("
					+ decision.origin().label() + "): " + decision.why() + " | raw=" + raw);
		}
		if (!"op-1".equals(decision.opportunityId())) {
			throw new AssertionError("The choice named " + decision.opportunityId()
					+ ", not the offered op-1 | raw=" + raw);
		}
		if (!raw.contains("\"card\"")) {
			throw new AssertionError("The gateway did not answer with the card shape this gate is"
					+ " about; raw=" + raw);
		}
		System.out.println("[wire] card choice ok: raw=" + oneLine(raw) + " -> " + decision.describe());
	}

	// ==================================================================
	// 2. the wrapped plan
	// ==================================================================

	private static void liveWrappedPlan() {
		LlmClient client = CobbieBrain.client();
		if (client == null) throw new AssertionError("no client for the wrapped-plan gate");
		LlmClient.Result result;
		try {
			result = client.complete("You are Cobbie, a Minecraft companion.", List.of(), PLAN_PROMPT)
					.get(90, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new AssertionError("The live wrapped-plan request failed: " + e, e);
		}
		if (!result.success()) {
			throw new AssertionError("The live wrapped-plan request failed: " + result.error());
		}
		String raw = result.content();
		ActionParser.ActionPlan plan = ActionParser.parse(raw);
		if (plan.actions().isEmpty() || !ActionVocabulary.WAVE.equals(plan.actions().get(0).action())) {
			throw new AssertionError("The wrapped plan's wave did not survive the reader: "
					+ plan.problems() + " | raw=" + raw);
		}
		if (!"waving hello".equals(plan.answer())) {
			throw new AssertionError("The wrapped plan's answer was lost: \"" + plan.answer()
					+ "\" | raw=" + raw);
		}
		if (!plan.problems().isEmpty()) {
			throw new AssertionError("The wrapped plan reported problems: " + plan.problems()
					+ " | raw=" + raw);
		}
		if (!raw.contains("\"plan\"")) {
			throw new AssertionError("The gateway did not answer with the wrapped shape this gate is"
					+ " about; raw=" + raw);
		}
		System.out.println("[wire] wrapped plan ok: raw=" + oneLine(raw) + " -> "
				+ plan.actions().get(0).action() + " (\"" + plan.answer() + "\")");
	}

	// ==================================================================
	// 3. a timed-out choice falls back inside its budget
	// ==================================================================

	private static void timedOutChoiceFallsBack(TestServerContext server) {
		HttpServer slow = slowStub();
		try {
			String base = "http://127.0.0.1:" + slow.getAddress().getPort() + "/v1";
			server.computeOnServer(s -> {
				CobbieBrain.configure(base, "stub", "", "openai", 0.7, 1200,
						new LlmClient.Timeouts(2, 1, 5, 5, 1, 0, 0), "30m");
				return null;
			});
			Shortlist list = shortlist(server);
			long start = System.nanoTime();
			CompletableFuture<OpportunitySelector.Ask> pending = server.computeOnServer(s ->
					OpportunitySelector.ask(CobbieTestSupport.cobbie(s).orElseThrow(), list,
							OpportunitySelector.SHIPPED));
			OpportunitySelector.Ask ask = pending.get(15, TimeUnit.SECONDS);
			long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

			if (ask.decision().origin() != OpportunitySelector.Origin.FALLBACK_REJECTED) {
				throw new AssertionError("A timed-out choice did not fall back: "
						+ ask.decision().origin().label() + " / " + ask.decision().why());
			}
			if (!ask.decision().why().contains("choice 1s")) {
				throw new AssertionError("The fallback did not name the expired budget: " + ask.decision().why());
			}
			if (elapsedMs > 3500) {
				throw new AssertionError("The fallback took " + elapsedMs
						+ " ms; two 1 s choice budgets plus one backoff is the stated bound");
			}

			String line = server.computeOnServer(s -> {
				OpportunityCycle.apply(CobbieTestSupport.cobbie(s).orElseThrow(), list, ask.decision());
				return OpportunityCycle.lastDecision();
			});
			if (!line.contains("choice 1s") || !line.contains("fallback_rejected")) {
				throw new AssertionError("The decision line does not quote the expired budget: " + line);
			}
			System.out.println("[wire] timeout fallback ok: " + elapsedMs + " ms, line=\"" + line + "\"");
		} catch (Exception e) {
			throw new AssertionError("The timed-out-choice gate failed: " + e, e);
		} finally {
			slow.stop(0);
			server.computeOnServer(s -> {
				CobbieConfig.reload();
				return null;
			});
		}
	}

	private static HttpServer slowStub() {
		try {
			HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			slow.createContext("/", exchange -> {
				try {
					Thread.sleep(6000);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
				}
				byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, body.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(body);
				}
			});
			slow.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
				Thread t = new Thread(r);
				t.setDaemon(true);
				return t;
			}));
			slow.start();
			return slow;
		} catch (IOException e) {
			throw new AssertionError("Could not start the slow stub: " + e, e);
		}
	}

	// ==================================================================
	// 4. what the disk did across one real message
	// ==================================================================

	private static void diskPerMessage(ClientGameTestContext context, TestServerContext server) {
		UUID owner = server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID());
		String before = server.computeOnServer(s -> lastReply(owner));
		String prompt = "cobbie hello, tell me something friendly";

		DiskIO.Snapshot modBefore = DiskIO.snapshot();
		long[] jvmBefore = processIo();
		long start = System.nanoTime();
		context.runOnClient(mc -> mc.getConnection().sendChat(prompt));
		try {
			server.waitFor(s -> !lastReply(owner).equals(before), 1800);
		} catch (Throwable noReply) {
			throw new AssertionError("No reply reached memory, so there is no message to measure; brain="
					+ CobbieBrain.lastState() + " (" + CobbieBrain.lastStateDetail() + ")", noReply);
		}
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
		DiskIO.Snapshot modAfter = DiskIO.snapshot();
		long[] jvmAfter = processIo();

		long readBytes = modAfter.readDelta(modBefore);
		long writtenBytes = modAfter.writeDelta(modBefore);
		System.out.println("[wire] disk across one message (" + elapsedMs + " ms): mod read="
				+ DiskIO.human(readBytes) + " (" + modAfter.readCalls(modBefore) + " reads), mod wrote="
				+ DiskIO.human(writtenBytes) + " (" + modAfter.writeCalls(modBefore) + " writes)");
		if (jvmBefore != null && jvmAfter != null) {
			long readMb = Math.max(0L, jvmAfter[0] - jvmBefore[0]) / (1024L * 1024L);
			long writeMb = Math.max(0L, jvmAfter[1] - jvmBefore[1]) / (1024L * 1024L);
			System.out.println("[wire] disk across the same message: whole JVM read=" + readMb
					+ " MB, wrote=" + writeMb + " MB (process counters)");
		} else {
			System.out.println("[wire] disk: whole-JVM counters unavailable; the mod counter stands");
		}
		if (readBytes >= 1024L * 1024L) {
			throw new AssertionError("The message path read " + DiskIO.human(readBytes)
					+ " of the mod's own files; one message must not load a large file");
		}
		String reply = server.computeOnServer(s -> lastReply(owner));
		System.out.println("[wire] message reply: \"" + firstLine(reply) + "\"");
	}

	/** The game JVM's process I/O counters, or null when the platform will not answer. */
	private static long[] processIo() {
		try {
			long pid = ProcessHandle.current().pid();
			Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
					"$p = Get-CimInstance Win32_Process -Filter \"ProcessId=" + pid
							+ "\"; Write-Output ($p.ReadTransferCount.ToString() + ' ' + $p.WriteTransferCount.ToString())")
					.redirectErrorStream(true).start();
			String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
			if (!p.waitFor(8, TimeUnit.SECONDS)) {
				p.destroyForcibly();
				return null;
			}
			String[] parts = out.split("\\s+");
			if (parts.length < 2) return null;
			return new long[]{Long.parseLong(parts[0]), Long.parseLong(parts[1])};
		} catch (Exception unavailable) {
			return null;
		}
	}

	private static Shortlist shortlist(TestServerContext server) {
		return server.computeOnServer(s -> {
			CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
			var at = cobbie.blockPosition();
			Opportunity mine = new Opportunity(null, Opportunity.Kind.MINE, "a log within reach", "wood",
					List.of(), 60, Opportunity.Risk.LOW, Opportunity.Urgency.LATER, 1, List.of("you speak"),
					"gathering the log nearby",
					List.of(new ActionIntent(ActionVocabulary.MINE, "", at.getX() + 1, at.getY(), at.getZ(), "")));
			Opportunity build = new Opportunity(null, Opportunity.Kind.BUILD, "flat ground beside me",
					"a marker", List.of("cobblestone x3"), 45, Opportunity.Risk.LOW,
					Opportunity.Urgency.LATER, 1, List.of("you speak"),
					"building a cairn of cobblestone here",
					List.of(new ActionIntent(ActionVocabulary.PLACE, "minecraft:cobblestone",
							at.getX() + 2, at.getY(), at.getZ(), "")));
			return Shortlist.assemble(List.of(mine, build));
		});
	}

	private static String lastReply(UUID ownerId) {
		return CobbieMemory.history(ownerId, 40).stream()
				.filter(m -> "assistant".equals(m.role()) && !m.content().isBlank())
				.reduce((a, b) -> b)
				.map(CobbieMemory.Message::content)
				.orElse("");
	}

	private static String oneLine(String text) {
		if (text == null) return "";
		String v = text.replaceAll("\\s+", " ").trim();
		return v.length() <= 160 ? v : v.substring(0, 157) + "...";
	}

	private static String firstLine(String text) {
		if (text == null) return "";
		return text.lines().findFirst().orElse("");
	}
}
