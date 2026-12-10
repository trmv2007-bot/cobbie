package com.rishi.cobbie.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rishi.cobbie.brain.BrainPresets;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.brain.ConnectionState;
import com.rishi.cobbie.brain.ConnectionTest;
import com.rishi.cobbie.brain.OllamaDiscovery;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.memory.OperationalMemory;
import com.rishi.cobbie.memory.WorldMemory;
import com.rishi.cobbie.metrics.Metrics;
import com.rishi.cobbie.skill.Skill;
import com.rishi.cobbie.skill.SkillRegistry;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;

/**
 * {@code /cobbie ...} — the owner's control surface. Everything here acts on the companion the
 * sender owns, and every effect is reported back rather than assumed.
 *
 * <ul>
 *   <li>{@code status} — real connection state, current task, last verified result, what he carries</li>
 *   <li>{@code follow} / {@code stay} / {@code cancel} — movement and plan control</li>
 *   <li>{@code permit <switch> <on|off>} — mining, building, combat, player_combat, exploration,
 *       collection, crafting, containers, ender_chest (persisted; re-checked at execution time, not just
 *       when a reply is parsed)</li>
 *   <li>{@code autonomy <off|assistive|creative>}</li>
 *   <li>{@code metrics} — the session totals, or {@code metrics autonomy} for the companion's own view</li>
 *   <li>{@code skills [list|on|off|delete]} and {@code memory [show|clear]}</li>
 *   <li>{@code reload} — re-read config/cobbie.json without restarting the game</li>
 * </ul>
 */
public final class CobbieCommands {

	private CobbieCommands() {}

	public static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
				dispatcher.register(Commands.literal("cobbie")
						.then(Commands.literal("status").executes(CobbieCommands::status))
						.then(Commands.literal("follow").executes(CobbieCommands::follow))
						.then(Commands.literal("stay").executes(CobbieCommands::stay))
						.then(Commands.literal("sneak")
								.then(Commands.argument("value", StringArgumentType.word())
										.executes(CobbieCommands::sneak)))
						.then(Commands.literal("autojump")
								.then(Commands.argument("value", StringArgumentType.word())
										.executes(CobbieCommands::autojump)))
						.then(Commands.literal("cancel").executes(CobbieCommands::cancel))
						.then(Commands.literal("inventory").executes(CobbieCommands::inventory))
						.then(Commands.literal("name")
								.executes(CobbieCommands::showName)
								.then(Commands.argument("name", StringArgumentType.greedyString())
										.executes(CobbieCommands::rename)))
						.then(Commands.literal("do")
								.then(Commands.argument("skill", StringArgumentType.greedyString())
										.executes(CobbieCommands::runSkill)))
						.then(Commands.literal("reload").executes(CobbieCommands::reload))
						.then(Commands.literal("test").executes(CobbieCommands::testConnection))
						.then(Commands.literal("autonomy")
								.then(Commands.argument("mode", StringArgumentType.word())
										.executes(CobbieCommands::autonomy)))
						.then(Commands.literal("permit")
								.then(Commands.argument("switch", StringArgumentType.word())
										.then(Commands.argument("value", StringArgumentType.word())
												.executes(CobbieCommands::permit))))
						.then(Commands.literal("skills")
								.then(Commands.argument("action", StringArgumentType.greedyString())
										.executes(CobbieCommands::skills)))
						.then(Commands.literal("memory")
								.executes(CobbieCommands::memoryList)
								.then(Commands.argument("action", StringArgumentType.word())
										.executes(CobbieCommands::memory)))
						.then(Commands.literal("opportunities").executes(CobbieCommands::opportunities))
						.then(Commands.literal("metrics")
								.executes(CobbieCommands::metrics)
								.then(Commands.literal("reset").executes(CobbieCommands::resetMetrics))
								.then(Commands.literal("autonomy").executes(CobbieCommands::autonomyMetrics)))
						.then(Commands.literal("glide")
								.executes(CobbieCommands::glide)
								.then(Commands.literal("stop").executes(CobbieCommands::glideStop)))
						.then(Commands.literal("forget")
								.then(Commands.argument("which", IntegerArgumentType.integer(1))
										.executes(CobbieCommands::forget)))));
	}

	// ---- helpers ----

	private static ServerPlayer player(CommandContext<CommandSourceStack> ctx) {
		return ctx.getSource().getPlayer();
	}

	private static void reply(CommandContext<CommandSourceStack> ctx, String text) {
		ctx.getSource().sendSuccess(() -> Component.literal("§e" + text), false);
	}

	private static CobbieEntity requireCompanion(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return null;
		if (!CobbieConfig.mayUse(player.getGameProfile().name())) {
			reply(ctx, "§cYou are not allowed to use Cobbie on this server.");
			return null;
		}
		CobbieEntity cobbie = CobbieBrain.companionOf(player);
		if (cobbie == null) {
			reply(ctx, "§cNo companion that you may command. Use /spawncobbie.");
		}
		return cobbie;
	}

	// ---- subcommands ----

	/**
	 * What he could start right now, and what he chose last time.
	 *
	 * <p>Instrumentation, not a feature: the shortlist is what the model reads, so being able to look at it
	 * in the same game it is choosing in is how a decision that went wrong gets explained later. Reading
	 * it does not wake anything — the cadence is untouched, and no model call is made.
	 */
	private static int opportunities(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		com.rishi.cobbie.opportunity.Shortlist list =
				com.rishi.cobbie.opportunity.OpportunityAssessor.assess(cobbie);
		reply(ctx, "§fLast decision: " + com.rishi.cobbie.opportunity.OpportunityCycle.lastDecision());
		if (list.isEmpty()) {
			reply(ctx, "§fOffered now: nothing that could start here");
			return 1;
		}
		reply(ctx, "§fOffered now (" + list.size() + "):");
		for (com.rishi.cobbie.opportunity.Opportunity o : list.items()) {
			reply(ctx, "  " + o.brief());
		}
		return 1;
	}

	/**
	 * The session in numbers: what was offered and taken, how his plans ended, what he did about
	 * instructions, what the guard refused, and how far he strayed.
	 *
	 * <p>Printed here rather than left in a log file because this is the question the owner actually
	 * asks after five minutes of playing, and it is the same numbers {@code metrics/README.md} tells them
	 * to read. Every event behind them is one {@code [metrics]} line in the game log.
	 */
	private static int metrics(CommandContext<CommandSourceStack> ctx) {
		reply(ctx, "§fCobbie, this session:");
		for (String line : Metrics.report()) {
			reply(ctx, "  §f" + line);
		}
		return 1;
	}

	/** Start counting from now: a person reading a session wants their session, not the last one. */
	private static int resetMetrics(CommandContext<CommandSourceStack> ctx) {
		Metrics.reset();
		reply(ctx, "§fCounting from now. " + Metrics.sessionFile());
		return 1;
	}

	/**
	 * The companion's own counters, since it spawned: the second view of the same recorder that writes
	 * the session totals. This one lives on the entity, keeps its own plan-id accounting, and resets
	 * when he is reloaded; {@code /cobbie metrics} answers for the world session instead.
	 */
	private static int autonomyMetrics(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		Metrics.Companion.Snapshot snapshot = cobbie.autonomyMetrics().snapshot(System.currentTimeMillis());
		reply(ctx, "§fAutonomy metrics — since this companion spawned");
		reply(ctx, String.format(Locale.ROOT, "§f  Time: %s · Plan time: %s (%.1f%%)",
				duration(snapshot.elapsedMillis()), duration(snapshot.activeMillis()),
				snapshot.activePresenceRate() * 100.0));
		reply(ctx, String.format(Locale.ROOT,
				"§f  Offers: %d · Nothing offered: %d · Choices: %d · Waits: %d · Rejected: %d · Start refusals: %d",
				snapshot.offerCycles(), snapshot.nothingOffered(), snapshot.choices(), snapshot.waits(),
				snapshot.rejected(), snapshot.refusedStarts()));
		reply(ctx, String.format(Locale.ROOT,
				"§f  Started: %d · Completed: %d · Failed: %d · Cancelled: %d · Expired: %d · Owner interruptions: %d",
				snapshot.started(), snapshot.completed(), snapshot.failed(), snapshot.cancelled(),
				snapshot.expired(), snapshot.ownerInterruptions()));
		reply(ctx, String.format(Locale.ROOT,
				"§f  Completion: %.1f%% · Wait/reject: %.1f%% · Owner interruption: %.1f%%",
				snapshot.completionRate() * 100.0, snapshot.waitRate() * 100.0,
				snapshot.ownerInterruptionRate() * 100.0));
		StringBuilder activities = new StringBuilder();
		for (Metrics.Companion.Activity activity : Metrics.Companion.Activity.values()) {
			Metrics.Companion.ActivityCounts counts = snapshot.activities().get(activity);
			if (counts.offered() + counts.chosen() + counts.started() + counts.completed()
					+ counts.failed() + counts.cancelled() + counts.expired() == 0) continue;
			if (activities.length() > 0) activities.append(" · ");
			activities.append(activity.label()).append(' ').append(counts.offered()).append('/')
					.append(counts.chosen()).append('/').append(counts.completed());
		}
		reply(ctx, "§f  Activities (offered/chosen/completed): "
				+ (activities.length() == 0 ? "none" : activities));
		return 1;
	}

	private static String duration(long millis) {
		long seconds = Math.max(0L, millis) / 1_000L;
		return String.format(Locale.ROOT, "%dm %02ds", seconds / 60L, seconds % 60L);
	}

	private static int status(CommandContext<CommandSourceStack> ctx) {
		ConnectionState state = CobbieBrain.lastState();
		reply(ctx, "§fAI: " + state + " — " + CobbieBrain.lastStateDetail());
		reply(ctx, "§fRequests in flight: " + CobbieBrain.inFlightCount());
		reply(ctx, "§fConfig: " + CobbieConfig.describe().replace("\n", "  |  "));
		CobbieEntity cobbie = CobbieBrain.companionOf(player(ctx));
		if (cobbie == null) {
			reply(ctx, "§fCompanion: none nearby");
			return 1;
		}
		reply(ctx, "§fCompanion: " + (cobbie.isFollowing() ? "following" : "staying")
				+ ", health " + String.format("%.0f", cobbie.getHealth()) + "/"
				+ String.format("%.0f", cobbie.getMaxHealth())
				+ ", at " + cobbie.blockPosition().getX() + " " + cobbie.blockPosition().getY()
				+ " " + cobbie.blockPosition().getZ());
		// His own hunger bar, in the same sentence shape as everything else here: the three numbers the
		// game keeps, so an owner can see what the companion is doing about it.
		reply(ctx, "§fFood: " + cobbie.hungerLine());
		reply(ctx, "§fTask: " + cobbie.currentTaskDescription());
		reply(ctx, "§fLast result: " + cobbie.lastActionResult());
		reply(ctx, "§fCarrying: " + cobbie.describeInventory());
		return 1;
	}

	private static int follow(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		cobbie.startFollowing();
		reply(ctx, "§fCobbie will follow you again.");
		return 1;
	}

	/**
	 * {@code /cobbie glide} — fly to the owner. The game's own check decides whether a glide can start;
	 * on the ground he walks off the edge first, and a flat field answers honestly that it never let go.
	 */
	private static int glide(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		String note = cobbie.requestGlide(player(ctx).blockPosition());
		if (note.isBlank()) {
			reply(ctx, "§fCobbie is taking off — the game decides when the glide starts.");
			return 1;
		}
		reply(ctx, "§fCobbie cannot glide: " + note);
		return 0;
	}

	private static int glideStop(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		reply(ctx, "§fCobbie stopped gliding: " + cobbie.stopGliding());
		return 1;
	}

	private static int stay(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		cobbie.stopFollowing();
		reply(ctx, "§fCobbie will stay where he is.");
		return 1;
	}

	/**
	 * Stay low on the owner's word.
	 *
	 * <p>The third of the three reasons he sneaks, and the only one a person can give: the other two are
	 * read off the world. It is an instruction rather than a setting, so it lives on the body and not in
	 * {@code cobbie.json} — {@code off} hands him back to the automatic rule instead of pinning him tall.
	 */
	private static int sneak(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		String value = StringArgumentType.getString(ctx, "value").trim().toLowerCase(Locale.ROOT);
		if (value.equals("on") || value.equals("true")) {
			cobbie.sneakWhenAsked(true);
			reply(ctx, "§fStaying low. /cobbie sneak off hands me back to my own judgement.");
			return 1;
		}
		if (value.equals("off") || value.equals("false")) {
			cobbie.sneakWhenAsked(false);
			reply(ctx, "§fWalking tall again — I will still crouch at a lethal edge or beside fire.");
			return 1;
		}
		reply(ctx, "§cTry /cobbie sneak on|off");
		return 0;
	}

	/**
	 * The step-up, on or off, kept in {@code cobbie.json} so it survives a reload.
	 *
	 * <p>Off by default because auto-jump also jumps when a walk would have done. The reply says which
	 * way it ended up rather than what was asked for, so a value that did not stick is visible.
	 */
	private static int autojump(CommandContext<CommandSourceStack> ctx) {
		String value = StringArgumentType.getString(ctx, "value").trim().toLowerCase(Locale.ROOT);
		Boolean on = value.equals("on") || value.equals("true") ? Boolean.TRUE
				: value.equals("off") || value.equals("false") ? Boolean.FALSE : null;
		if (on == null) {
			reply(ctx, "§cTry /cobbie autojump on|off");
			return 0;
		}
		boolean now = CobbieConfig.setAutoJump(on);
		reply(ctx, now
				? "§fAuto-jump is on — I will jump a one-block step instead of walking up it."
				: "§fAuto-jump is off — my feet take the step.");
		return 1;
	}

	private static int cancel(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		boolean stopped = cobbie.cancelTask("cancelled by owner");
		reply(ctx, stopped ? "§fStopped what he was doing." : "§fHe was not doing anything.");
		return stopped ? 1 : 0;
	}

	private static int inventory(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		reply(ctx, "§fCarrying: " + cobbie.describeInventory());
		return 1;
	}

	private static int reload(CommandContext<CommandSourceStack> ctx) {
		CobbieConfig.reload();
		reply(ctx, "§fConfig reloaded: " + CobbieConfig.describe().replace("\n", "  |  "));
		return 1;
	}

	/**
	 * Same check the config screen's button runs, so chat and GUI can never disagree: a real
	 * completion, classified into key rejected / model missing / unreachable / ready.
	 */
	private static int testConnection(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		BrainPresets.Preset preset = BrainPresets.infer(CobbieConfig.getProvider(), CobbieConfig.getBaseUrl());
		reply(ctx, "§7Testing " + preset.label() + " (" + CobbieConfig.getModel() + ")...");
		ConnectionTest.run(CobbieBrain.client(), preset.label()).thenAccept(report -> {
			if (report.healthy()) CobbieBrain.noteRequestSuccess();
			source.getServer().execute(() -> reply(ctx,
					(report.healthy() ? "§a" : "§c") + report.line()));
		}).exceptionally(ex -> {
			source.getServer().execute(() -> reply(ctx, "§cTest threw: " + ex.getClass().getSimpleName()));
			return null;
		});
		return 1;
	}

	private static int autonomy(CommandContext<CommandSourceStack> ctx) {
		String mode = StringArgumentType.getString(ctx, "mode");
		if (!CobbieConfig.setAutonomyMode(mode)) {
			reply(ctx, "§cUnknown mode. Use off, assistive or creative.");
			return 0;
		}
		reply(ctx, "§fAutonomy is now " + CobbieConfig.getAutonomyMode() + " — "
				+ CobbieConfig.getAutonomyMode().blurb() + ".");
		return 1;
	}

	private static int permit(CommandContext<CommandSourceStack> ctx) {
		String which = StringArgumentType.getString(ctx, "switch");
		String value = StringArgumentType.getString(ctx, "value");
		if (!CobbieConfig.setPermission(which, value)) {
			reply(ctx, "§cUnknown switch or value. Try: mining|building|combat|player_combat|exploration"
					+ "|collection|crafting|containers|ender_chest on|off");
			return 0;
		}
		reply(ctx, "§fUpdated. " + CobbieConfig.describe().replace("\n", "  |  "));
		return 1;
	}

	private static int showName(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		reply(ctx, cobbie.companionName() + " — rename with /cobbie name <name>");
		return 1;
	}

	/**
	 * The name is his, so it lives on him: saved with his body, shown on his nameplate, in his panel, on
	 * his own chat lines and in his own prompt. Memory, skills and levels are keyed by owner, so a rename
	 * orphans nothing.
	 */
	private static int rename(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		String wanted = StringArgumentType.getString(ctx, "name");
		String before = cobbie.companionName();
		String refusal = cobbie.renameBy(player(ctx), wanted);
		if (refusal != null) {
			reply(ctx, "§c" + refusal);
			return 0;
		}
		reply(ctx, "§f" + before + " is now called " + cobbie.companionName());
		return 1;
	}

	/** Run a learned skill now, through the same verified planner as everything else. */
	private static int runSkill(CommandContext<CommandSourceStack> ctx) {
		CobbieEntity cobbie = requireCompanion(ctx);
		if (cobbie == null) return 0;
		String name = StringArgumentType.getString(ctx, "skill");
		com.rishi.cobbie.skill.SkillExecutor.Outcome outcome =
				com.rishi.cobbie.skill.SkillExecutor.run(cobbie, name);
		reply(ctx, outcome.started() ? "§f" + outcome.message() : "§c" + outcome.message());
		return outcome.started() ? 1 : 0;
	}

	private static int skills(CommandContext<CommandSourceStack> ctx) {
		String raw = StringArgumentType.getString(ctx, "action").trim();
		String lower = raw.toLowerCase(java.util.Locale.ROOT);

		if (lower.isEmpty() || lower.equals("list")) {
			List<Skill> all = SkillRegistry.all();
			if (all.isEmpty()) {
				reply(ctx, "§fNo skills learned yet. Finish a multi-step job with me and I will remember how.");
				return 1;
			}
			reply(ctx, "§fSkills:\n" + SkillRegistry.inspect());
			return 1;
		}
		if (lower.startsWith("delete ")) {
			String name = raw.substring("delete ".length()).trim();
			reply(ctx, SkillRegistry.delete(name) ? "§fDeleted \"" + name + "\"."
					: "§cNo skill called \"" + name + "\".");
			return 1;
		}
		if (lower.startsWith("on ") || lower.startsWith("off ")) {
			boolean enable = lower.startsWith("on ");
			String name = raw.substring(3).trim();
			reply(ctx, SkillRegistry.setEnabled(name, enable)
					? "§fSkill \"" + name + "\" " + (enable ? "enabled." : "disabled.")
					: "§cNo skill called \"" + name + "\".");
			return 1;
		}
		reply(ctx, "§cUsage: /cobbie skills [list|on <name>|off <name>|delete <name>]");
		return 0;
	}

	/**
	 * What he knows, numbered, with how he came to know it. The numbers are the ones
	 * {@code /cobbie forget <n>} takes, because a list you cannot act on is a list you cannot correct.
	 */
	private static int memoryList(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		String listing = WorldMemory.listing(player.getUUID());
		if (listing.isBlank()) {
			reply(ctx, "§fI do not know this world yet. Tell me things with: cobbie remember home is at 12 64 -7");
			return 1;
		}
		reply(ctx, "§fWhat I remember (/cobbie forget <n> drops one):\n" + listing);
		return 1;
	}

	private static int forget(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		int which = IntegerArgumentType.getInteger(ctx, "which");
		if (WorldMemory.forget(player.getUUID(), which)) {
			reply(ctx, "§fForgot number " + which + ".");
			return 1;
		}
		reply(ctx, "§cI have no memory number " + which + " — /cobbie memory lists what I know.");
		return 0;
	}

	private static int memory(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		String action = StringArgumentType.getString(ctx, "action").trim().toLowerCase(java.util.Locale.ROOT);
		if (action.equals("clear")) {
			CobbieMemory.clear(player.getUUID());
			reply(ctx, "§fForgot everything about you.");
			return 1;
		}
		if (action.equals("show")) {
			reply(ctx, "§f" + CobbieMemory.inspect(player.getUUID()));
			return 1;
		}
		reply(ctx, "§cUsage: /cobbie memory show|clear");
		return 0;
	}
}
