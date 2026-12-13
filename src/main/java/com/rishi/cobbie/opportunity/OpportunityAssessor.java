package com.rishi.cobbie.opportunity;

import com.rishi.cobbie.Cobbie;
import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.OperationalMemory;
import com.rishi.cobbie.presence.ThreatWatch;
import com.rishi.cobbie.task.TaskRunner;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Reads the world, the owner, his own body and his notes, and produces the shortlist. Decides nothing.
 *
 * <p>This replaces a picker that decided by itself: it looked for a pile of blocks and, if it found one,
 * that was the project. The inversion is that <b>the assessor only says what could be started</b>, and
 * the choice among those is the model's — which is why nothing here ranks, scores or sorts by worth.
 * Candidates come out in a fixed order of kind, ids are numbered in that order, and the prompt tells the
 * model the order means nothing.
 *
 * <p><b>Validation is the executor's own gate, not a second opinion.</b> Every candidate is built only
 * after the exact check its first step will run: {@code canStartMining} for a block, {@code canPlace}
 * for a square, the legality rule and line of sight for a fight, a real path for a walk. An opportunity
 * that cannot take its first step is not offered at all — the promise-before-the-check defect this
 * codebase keeps finding, closed by construction rather than by care. Those per-family reads say there
 * is something to act on; the gate that decides whether the card may be offered is {@link #startable},
 * which asks the executor's own {@code cannotStart} of the card's first step, so a family and the verb
 * it would hand the step to cannot answer different questions.
 *
 * <p>Which families are produced today, and what is missing from the rest of the brief's list:
 *
 * <table>
 *   <tr><td>{@code protect}</td><td>a hostile already coming for him or his owner, in sight</td></tr>
 *   <tr><td>{@code return}</td><td>the owner is further than arm's reach, walked back in legal legs</td></tr>
 *   <tr><td>{@code mine}</td><td>three or more logs or stone he can actually break, or rubble to tidy</td></tr>
 *   <tr><td>{@code build}</td><td>a cairn from what he carries, on ground that is free</td></tr>
 *   <tr><td>{@code replenish}</td><td>something on the ground he can walk to and pick up, an animal he may hunt while he is hungry and carrying nothing to eat, or the raw food he is carrying cooked in a furnace he can see or build</td></tr>
 *   <tr><td>{@code farm}</td><td>ripe crops around his feet</td></tr>
 *   <tr><td>{@code fight}</td><td>a hostile in sight that is not yet engaging</td></tr>
 *   <tr><td>{@code find}</td><td>ground he has not walked, when exploring is allowed</td></tr>
 *   <tr><td>{@code help}</td><td>the ground by the owner is dark enough for the game to spawn a hostile
 *       on, and he carries a torch that would put the light above the dimension's own spawning
 *       ceiling; or the owner is building with a block they are nearly out of and he knows where more
 *       of it is</td></tr>
 *   <tr><td>{@code interact}, {@code trade}</td><td><b>not offered</b> — no deterministic gate says a
 *       station or a villager's offer is both affordable and his to use unasked</td></tr>
 *   <tr><td>{@code wait}</td><td><b>not a candidate</b> — rejecting the list already means WAIT; an
 *       idleness candidate would let the assessor offer doing nothing as if it were a choice</td></tr>
 * </table>
 *
 * <p>One behaviour in this slice is deliberately <b>not</b> a candidate: the warning line itself. When a
 * hostile is coming for the owner and they have not seen it, he says one sentence without asking anyone —
 * a warning that waits for a model round trip arrives after the bite, and the words are the whole
 * behaviour. What he may <em>do</em> about the same threat is still the {@code protect} candidate below,
 * so the two halves of presence go through the same gate as everything else the moment they cost a step.
 */
public final class OpportunityAssessor {

	/** How far he will look for something to take, and how many squares one job may touch. */
	private static final int GATHER_RADIUS = 6;
	private static final int MAX_STEPS = 3;
	private static final int MIN_BLOCKS = 3;

	/** How far a hostile counts, how far a loose item or a crop counts. */
	private static final int FIGHT_RADIUS = 16;
	private static final int FARM_RADIUS = 4;

	/** How far round the owner a square is worth lighting, in blocks. Closer than the hazard radius. */
	public static final int LIGHT_RADIUS = 6;

	/** Closer than this the owner does not need collecting: he is already there. */
	private static final int RETURN_NEAR = 8;

	/** How few of the block they are building with counts as "nearly out". */
	private static final int OWNER_LOW = 8;
	/** What one offer puts back in their hands: the same sixteen blocks a person tops a stack up to. */
	private static final int HELP_STOCK = 16;
	/** How close the owner has to be for their held block to be what they are building with now. */
	private static final int HELP_RADIUS = 24;

	/** A return is walked in legs the verb will accept; more than four legs is out of a walk's range. */
	private static final int MAX_RETURN_LEGS = 4;

	/** What he is willing to stack a cairn out of, in the order he would rather use it. */
	private static final List<String> CAIRN_MATERIALS = List.of(
			"minecraft:cobblestone", "minecraft:stone", "minecraft:oak_planks", "minecraft:dirt");

	private OpportunityAssessor() {}

	/** Everything he could start right now, suppressed and numbered. Empty when there is nothing. */
	public static Shortlist assess(CobbieEntity cobbie) {
		List<Opportunity> found = new ArrayList<>();
		if (cobbie == null || !(cobbie.level() instanceof ServerLevel level)) return Shortlist.assemble(found);
		BlockPos feet = cobbie.blockPosition();

		protect(found, cobbie);
		returning(found, cobbie);
		mining(found, cobbie, level, feet);
		building(found, cobbie, level, feet);
		collecting(found, cobbie);
		hunting(found, cobbie);
		cooking(found, cobbie);
		fetching(found, cobbie, level);
		farming(found, cobbie, level, feet);
		fighting(found, cobbie);
		lighting(found, cobbie);
		finding(found, cobbie);

		// Three removals after the families have spoken, all before the ids are handed out so the list
		// stays dense: a card whose own first step the executor would refuse is not an offer, nor is a
		// card a rule would stop before its last step, nor a family a rule cancelled here a moment ago.
		// Then the owner's standing prohibitions.
		List<Opportunity> possible = startable(cobbie, found);
		possible = completable(cobbie, possible);
		possible = remembered(cobbie, possible);
		return Shortlist.assemble(OwnerVeto.keep(cobbie, possible));
	}

	// ------------------------------------------------------------------
	// The candidates. Each one asks the gate its own first step will ask.
	// ------------------------------------------------------------------

	/**
	 * Something is already coming for him or for his owner, inside the attack verb's own reach.
	 *
	 * <p>The reason carries the three facts that make it urgent — what it is, how far it is from the body
	 * it has chosen, and that body — because a card that only says "coming for you" cannot be told from a
	 * card about a zombie that has not moved. The urgency states the same facts as a cost of waiting: the
	 * game's own melee test ({@code Mob.isWithinMeleeAttackRange}) says whether the next blow can land
	 * this second. No adjective is added and nothing here orders the list.
	 */
	private static void protect(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.ATTACK) || cobbie.isRetreating()) return;
		// Already answered by the reflex this tick: offering the model a fight that is underway is
		// the round trip the 0.127.0 slice removes, not a choice.
		if (cobbie.reflexEngaged()) return;
		LivingEntity threat = cobbie.threatToDefendAgainst();
		if (threat == null) return;
		String what = threat.getName().getString();
		boolean onOwner = ownsIt(cobbie, threat);
		String whom = onOwner ? "you" : "me";
		LivingEntity victim = threat instanceof net.minecraft.world.entity.Mob mob ? mob.getTarget() : null;
		if (victim == null) return; // a threat with no target is not one anything is coming for
		int gap = (int) Math.round(Math.sqrt(threat.distanceToSqr(victim)));
		out.add(new Opportunity(null, Opportunity.Kind.PROTECT,
				"a " + what + " " + gap + " blocks from " + whom + ", coming for " + whom,
				"whoever it reaches first is hurt if nobody stops it",
				List.of(),
				140,
				Opportunity.Risk.MEDIUM,
				urgencyOf(threat, victim),
				3,
				List.of("it dies or runs", "you speak", "my health drops below a third"),
				"fighting the " + what,
				List.of(swingAt(threat))));
	}

	/** The owner has walked off further than he follows from. Walked back in legs the verb accepts. */
	private static void returning(List<Opportunity> out, CobbieEntity cobbie) {
		ServerPlayer owner = cobbie.owner();
		if (owner == null) return; // offline or another dimension: the follow goal owns that case
		double away = Math.sqrt(cobbie.distanceToSqr(owner));
		if (away <= RETURN_NEAR) return;

		List<BlockPos> legs = legsToward(cobbie, owner.blockPosition());
		if (legs.isEmpty()) return;
		// The first leg is checked the way its own step will be checked on the ground he is standing on; the
		// legs after it for room, because reachability from a square he has not reached yet is not a question
		// the pathfinder can be asked. Each of those is re-checked by its own step when it runs.
		for (int i = 0; i < legs.size(); i++) {
			if (i == 0 ? !cobbie.canWalkTo(legs.get(i)) : !cobbie.canStandAt(legs.get(i))) return;
		}
		List<ActionIntent> steps = new ArrayList<>(legs.size());
		for (BlockPos leg : legs) {
			steps.add(new ActionIntent(ActionVocabulary.WALK_TO, "", leg.getX(), leg.getY(), leg.getZ(), ""));
		}
		// The danger fact belongs on the candidate that can act on it first. When the threat already
		// offered as a protect is the one on his owner, this walk keeps its ordinary reason; when nothing
		// reachable is coming for them, the walk home is the only help there is and it says why.
		LivingEntity reachable = cobbie.threatToDefendAgainst();
		LivingEntity onOwner = reachable != null && ownsIt(cobbie, reachable)
				? null : cobbie.closingOnOwner(ThreatWatch.REACH);
		boolean danger = onOwner != null;
		String reason = danger
				? "a " + onOwner.getName().getString() + " is on you and I am " + (int) away + " blocks off"
				: "you are " + (int) away + " blocks off and I am not with you";
		out.add(new Opportunity(null, Opportunity.Kind.RETURN,
				reason,
				"back at your side, where a companion is useful",
				List.of(),
				(int) Math.max(20, away * 4),
				Opportunity.Risk.LOW,
				danger ? urgencyOf(onOwner, owner) : Opportunity.Urgency.LATER,
				3,
				List.of("you come back to me", "you speak"),
				"coming back to you",
				steps));
	}

	/** Three or more of one useful block within reach, or rubble worth tidying. */
	private static void mining(List<Opportunity> out, CobbieEntity cobbie, ServerLevel level, BlockPos feet) {
		if (!CobbieConfig.permits(ActionVocabulary.MINE)) return;

		Map<String, List<BlockPos>> useful = new LinkedHashMap<>();
		List<BlockPos> rubble = new ArrayList<>();
		List<com.rishi.cobbie.safety.Hazards.Protected> keep = ownersWork(cobbie, level, feet, GATHER_RADIUS);
		for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-GATHER_RADIUS, -1, -GATHER_RADIUS),
				feet.offset(GATHER_RADIUS, 2, GATHER_RADIUS))) {
			BlockState state = level.getBlockState(pos);
			if (state.isAir() || !breakable(level, pos, state)) continue;
			// Unprompted tidying stops at the owner's things: a stone pile and a stone wall are the same
			// blockstate, so the only honest difference is whether he was told where the wall is.
			if (com.rishi.cobbie.safety.Hazards.nearOwnersWork(keep, pos)) continue;
			// The gate his first step will run. A promise made before the check is the defect.
			if (!cobbie.canStartMining(pos)) continue;
			if (state.is(BlockTags.LOGS) || stoneLike(state)) {
				useful.computeIfAbsent(state.getBlock().getName().getString(), k -> new ArrayList<>())
						.add(pos.immutable());
			} else if (isRubble(state) && pos.getY() == feet.getY() && level.getBlockState(pos.above()).isAir()) {
				rubble.add(pos.immutable());
			}
		}

		for (Map.Entry<String, List<BlockPos>> entry : useful.entrySet()) {
			List<BlockPos> pile = new ArrayList<>(entry.getValue());
			pile.sort(nearestFirst(cobbie));
			if (pile.size() < MIN_BLOCKS) continue;
			List<ActionIntent> steps = mines(pile.subList(0, Math.min(MAX_STEPS, pile.size())));
			String what = entry.getKey().toLowerCase(Locale.ROOT);
			String request = "gathering the " + what + " nearby";
			out.add(new Opportunity(null, Opportunity.Kind.MINE,
					pile.size() + " " + what + " within reach" + lastTime(cobbie, request),
					"material for tools, planks and repairs",
					List.of(),
					stepTicks(steps.size(), 25),
					Opportunity.Risk.LOW,
					1,
					List.of("you speak", "the blocks are gone"),
					request,
					steps));
		}

		if (rubble.size() >= MIN_BLOCKS) {
			rubble.sort(nearestFirst(cobbie));
			List<ActionIntent> steps = mines(rubble.subList(0, Math.min(MAX_STEPS, rubble.size())));
			String request = "clearing the rubble around me";
			out.add(new Opportunity(null, Opportunity.Kind.MINE,
					rubble.size() + " loose block(s) underfoot" + lastTime(cobbie, request),
					"ground that can be built on",
					List.of(),
					stepTicks(steps.size(), 25),
					Opportunity.Risk.LOW,
					1,
					List.of("you speak", "the ground is clear"),
					request,
					steps));
		}
	}

	/** A cairn from what he carries: the one thing whose shape he decides, so it is a real choice. */
	private static void building(List<Opportunity> out, CobbieEntity cobbie, ServerLevel level, BlockPos feet) {
		if (!CobbieConfig.permits(ActionVocabulary.PLACE)) return;
		List<com.rishi.cobbie.safety.Hazards.Protected> keep = ownersWork(cobbie, level, feet, 4);
		for (String material : CAIRN_MATERIALS) {
			if (cobbie.countOf(material) < MIN_BLOCKS) continue;
			for (BlockPos site : flatSitesNear(level, feet)) {
				// A cairn in the middle of a room is a block the owner has to take down again.
				if (com.rishi.cobbie.safety.Hazards.nearOwnersWork(keep, site)) continue;
				List<ActionIntent> steps = new ArrayList<>();
				for (int i = 0; i < MAX_STEPS && cobbie.countOf(material) > steps.size(); i++) {
					BlockPos pos = site.above(i);
					// The base needs real ground; each block above stands on the one the plan places first.
					boolean buildable = i == 0 ? cobbie.canPlace(material, pos) : cobbie.canPlaceOnOwn(material, pos);
					if (!buildable) break;
					steps.add(new ActionIntent(ActionVocabulary.PLACE, material,
							pos.getX(), pos.getY(), pos.getZ(), ""));
				}
				if (steps.size() < MIN_BLOCKS) continue;
				String name = material.substring(material.indexOf(':') + 1).replace('_', ' ');
				String request = "building a cairn of " + name + " here";
				out.add(new Opportunity(null, Opportunity.Kind.BUILD,
						"flat ground beside me, " + steps.size() + " " + name + " in my bag"
								+ lastTime(cobbie, request),
						"a marker at this spot, visible from a distance",
						List.of(name + " x" + steps.size()),
						stepTicks(steps.size(), 20),
						Opportunity.Risk.LOW,
						1,
						List.of("you speak", "the ground is taken"),
						request,
						steps));
				break;
			}
		}
	}

	/**
	 * Something on the ground he can walk to: restocking his own bag, which is what {@code replenish} means
	 * here. Eating is not offered — that is his body's own policy at {@code EAT_AT}, and offering it would
	 * be offering something that happens without a decision.
	 *
	 * <p>Picking something up is only worth offering when there is room for it, and that is the verb's
	 * own first question rather than a second one here: the pick-up step is built, then handed to the
	 * executor's gate, so a full bag and the verb that would say "my bag has no room" agree by
	 * construction.
	 */
	private static void collecting(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.COLLECT)) return;
		ItemEntity item = cobbie.nearestLooseItem();
		if (item == null) return;
		ItemStack stack = item.getItem();
		BlockPos at = item.blockPosition();
		if (!cobbie.canWalkTo(at)) return;
		String what = stack.getHoverName().getString();
		ActionIntent pickUp = new ActionIntent(ActionVocabulary.COLLECT, "", at.getX(), at.getY(), at.getZ(), "");
		// The pick-up's own first question, which includes whether his bag has room for it: a full bag
		// was offered a job the verb answers "my bag has no room" to.
		if (cobbie.cannotStart(pickUp) != null) return;
		out.add(new Opportunity(null, Opportunity.Kind.REPLENISH,
				"a " + what + " is lying " + (int) Math.sqrt(cobbie.distanceToSqr(item)) + " blocks away",
				"in the bag rather than on the ground",
				List.of(),
				30,
				Opportunity.Risk.LOW,
				2,
				List.of("someone else takes it", "you speak"),
				"picking up the " + what,
				List.of(pickUp)));
	}

	/**
	 * Hungry with nothing to eat and an animal he may take: the one way he feeds himself unasked.
	 *
	 * <p>This is what closed the hole the capability document named first: he could not attack an animal,
	 * so a companion with a hunger bar had to be fed by hand. The candidate is offered only when the hunting
	 * rule already says yes ({@link CobbieEntity#mayHunt()}, with a pet and a pen both refused), so the
	 * assessor never proposes a kill the executor would then refuse. It is a {@code replenish} because that
	 * is what it is: restocking his own food, by the only route the game gives a body that is not a farmer.
	 */
	private static void hunting(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.ATTACK)) return;
		LivingEntity prey = cobbie.huntableNear(FIGHT_RADIUS);
		if (prey == null) return;
		String what = prey.getName().getString();
		String request = "hunting the " + what + " for food";
		out.add(new Opportunity(null, Opportunity.Kind.REPLENISH,
				"nothing to eat and a " + what + " " + (int) Math.sqrt(cobbie.distanceToSqr(prey)) + " blocks off"
						+ lastTime(cobbie, request),
				"meat in my bag before I am too weak to hunt",
				List.of(),
				120,
				Opportunity.Risk.LOW,
				Opportunity.Urgency.SOON,
				1,
				List.of("you speak", "I find something to eat", "it moves out of sight"),
				request,
				List.of(swingAt(prey))));
	}

	/**
	 * Hungry with raw food in his bag: the last step of the hunting loop, offered so the loop closes.
	 *
	 * <p>0.89.0 gave him the kill and nothing to carry the meat further: he took a cow, held raw beef, and
	 * still starved because his eating policy ate the raw meat while it was worth three and the furnace
	 * would have made it worth eight. The candidate is the answer to that, and it is gated the way hunting
	 * is — hungry, and nothing he carries is ready to eat — so at any moment he is offered one route to a
	 * meal and not two.
	 *
	 * <p>Both shapes are here because they are the same job: cook it in the furnace he can see, or build
	 * the furnace first out of the stone he has. {@link CobbieEntity#kitchen()} is what decides which, and
	 * it returns null for "no furnace and no stone", so the assessor cannot offer a cook he cannot start.
	 * The furnace site is inside the radius the hazard guard already protects: a furnace goes at home, not
	 * wherever he happens to be standing.
	 */
	private static void cooking(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.SMELT)) return;
		CobbieEntity.Kitchen kitchen = cobbie.kitchen();
		if (kitchen == null) return;

		BlockPos stove = kitchen.furnace();
		List<ActionIntent> steps = new ArrayList<>(3);
		String what = displayName(kitchen.input());
		if (kitchen.building()) {
			steps.add(new ActionIntent(ActionVocabulary.CRAFT, "minecraft:furnace", 0, 0, 0, "1"));
			steps.add(new ActionIntent(ActionVocabulary.PLACE, "minecraft:furnace",
					stove.getX(), stove.getY(), stove.getZ(), ""));
		}
		steps.add(new ActionIntent(ActionVocabulary.SMELT, kitchen.input(),
				stove.getX(), stove.getY(), stove.getZ(), ""));

		List<String> spends = new ArrayList<>(2);
		spends.add("1 " + kitchen.fuelName());
		if (kitchen.building()) spends.add(kitchen.stone() + " " + kitchen.stoneName());

		String request = "cooking the " + what;
		int away = (int) Math.round(Math.sqrt(cobbie.blockPosition().distSqr(stove)));
		out.add(new Opportunity(null, Opportunity.Kind.REPLENISH,
				"nothing ready to eat, only " + what
						+ (kitchen.building()
								? ", and the stone to build a furnace here"
								: ", and a furnace " + away + " blocks off")
						+ lastTime(cobbie, request),
				displayName(kitchen.result()) + " instead of raw " + what + ", before I am too weak to cook",
				spends,
				kitchen.ticks() + (kitchen.building() ? 260 : 80),
				Opportunity.Risk.LOW,
				Opportunity.Urgency.SOON,
				1,
				List.of("you speak", "the furnace is gone", "I find something to eat"),
				request,
				steps));
	}

	/** An item's own name, so the shortlist reads as a person would say it. */
	private static String displayName(String registryId) {
		try {
			return net.minecraft.core.registries.BuiltInRegistries.ITEM
					.getOptional(net.minecraft.resources.Identifier.parse(registryId))
					.map(item -> new ItemStack(item).getHoverName().getString())
					.orElse(registryId);
		} catch (RuntimeException e) {
			return registryId;
		}
	}

	/** Ripe crops within arm's reach: food without leaving his owner. */
	private static void farming(List<Opportunity> out, CobbieEntity cobbie, ServerLevel level, BlockPos feet) {		if (!CobbieConfig.permits(ActionVocabulary.FARM)) return;
		int ripe = cobbie.ripeCropsNear(FARM_RADIUS);
		if (ripe <= 0) return;
		out.add(new Opportunity(null, Opportunity.Kind.FARM,
				ripe + " ripe crop(s) right beside me",
				"food, and the field keeps growing",
				List.of(),
				40,
				Opportunity.Risk.LOW,
				1,
				List.of("you speak", "it is harvested"),
				"harvesting what is ripe here",
				List.of(new ActionIntent(ActionVocabulary.FARM, "", feet.getX(), feet.getY(), feet.getZ(), ""))));
	}

	/** A hostile in sight that is not yet coming for anyone: worth going after, never urgent. */
	private static void fighting(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.ATTACK) || cobbie.isRetreating()) return;
		LivingEntity hostile = cobbie.idleHostileNear(FIGHT_RADIUS);
		if (hostile == null) return;
		// A creeper he walks up to explodes where it stands. He will still fight one that is already
		// coming for him — the alternative is being blown up without a fight — but going after one beside
		// the owner's things is a demolition with extra steps.
		if (hostile instanceof net.minecraft.world.entity.monster.Creeper
				&& com.rishi.cobbie.safety.Hazards.nearOwnersWork(
						ownersWork(cobbie, cobbie.level() instanceof ServerLevel world ? world : null,
								hostile.blockPosition(), 2),
						hostile.blockPosition())) {
			return;
		}
		String what = hostile.getName().getString();
		out.add(new Opportunity(null, Opportunity.Kind.FIGHT,
				"a " + what + " in sight, " + (int) Math.sqrt(cobbie.distanceToSqr(hostile)) + " blocks off",
				"it gone before it turns into a problem",
				List.of(),
				120,
				Opportunity.Risk.MEDIUM,
				2,
				List.of("it moves out of sight", "you speak", "my health drops below a third"),
				"putting down the " + what,
				List.of(swingAt(hostile))));
	}

	/**
	 * The ground by the owner is dark enough for the game to spawn on, and he carries torches.
	 *
	 * <p>This is the other half of presence, and it is the kind of help only a companion standing in the
	 * room can give: a player mining or building cannot stop to light the square behind them. The darkness
	 * is not a guess — {@link CobbieEntity#darkSpotByOwner} reads the game's own spawning numbers for the
	 * square ({@link com.rishi.cobbie.world.SpawnLight}: the dimension's block-light ceiling and the
	 * brightness the game rolls against), so night and a cave are one answer, and a torch that would not
	 * beat the ceiling is not offered at all.
	 *
	 * <p>It is a {@code help} because that is what it is: work that is not his, done for the person he is
	 * beside. The cooldown and the per-night cap live in the same read, so the candidate simply stops
	 * appearing once he has spent the night's torches — no plan is started to be refused later.
	 */
	private static void lighting(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.LIGHT)) return;
		CobbieEntity.DarkSpot dark = cobbie.darkSpotByOwner(LIGHT_RADIUS);
		if (dark == null) return;
		BlockPos at = dark.at();
		String request = "lighting the dark by you";
		out.add(new Opportunity(null, Opportunity.Kind.HELP,
				"the ground beside you is dark enough to spawn things" + lastTime(cobbie, request),
				"block light " + dark.torchLight() + " there, where the game spawns at "
						+ dark.now().blockLightLimit() + " or less",
				List.of("1 torch"),
				60,
				Opportunity.Risk.LOW,
				Opportunity.Urgency.SOON,
				3,
				List.of("you speak", "the sun comes up", "it is lit already"),
				request,
				List.of(new ActionIntent(ActionVocabulary.LIGHT, "", at.getX(), at.getY(), at.getZ(), ""))));
	}

	/**
	 * Ground he has not walked, bounded to what the return rule permits.
	 *
	 * <p>The wander used to be handed to the executor as a bare {@code explore} step: the target was
	 * picked later, from {@code exploration_radius} around the owner (48 by default), so the nearest
	 * square it could choose was 26.4 blocks from the owner while the return rule cancels past 24. The
	 * card could start and could not finish. This builds the two walks itself — out and back — from a
	 * target inside {@link Completability#findRadius}, so what the model chooses is exactly what runs
	 * and the furthest step is a number the assessor already checked.
	 */
	private static void finding(List<Opportunity> out, CobbieEntity cobbie) {
		if (!CobbieConfig.permits(ActionVocabulary.EXPLORE)) return;
		ServerPlayer owner = cobbie.owner();
		BlockPos centre = owner != null ? owner.blockPosition() : cobbie.blockPosition();
		int separation = CobbieConfig.getSeparationLimitBlocks();
		double fromOwner = owner == null ? 0.0 : Math.sqrt(cobbie.distanceToSqr(owner));

		// A rule-cancelled family is still the same situation even when the geometry would now allow a
		// shorter errand, so the mark is checked before the bound.
		if (owner != null) {
			RuleCooldowns.Mark mark = cobbie.ruleCooldowns().mark(Opportunity.Kind.FIND, cobbie.tickCount);
			if (mark != null && cobbie.ruleCooldowns().holds(Opportunity.Kind.FIND,
					owner.getBlockX(), owner.getBlockZ(), cobbie.tickCount, separation)) {
				findDecision("find not offered: the separation rule cancelled one at " + mark.ownerX()
						+ " " + mark.ownerZ() + " here; " + mark.remaining(cobbie.tickCount)
						+ " ticks of the " + RuleCooldowns.COOLDOWN_TICKS + "-tick cooldown left");
				return;
			}
		}

		int radius;
		if (owner == null) {
			radius = Math.max(Completability.MIN_ERRAND_BLOCKS, CobbieConfig.getExplorationRadius());
		} else {
			if (fromOwner > separation - Completability.SEPARATION_GUARD) {
				findDecision("find not offered: you are " + (int) Math.ceil(fromOwner)
						+ " blocks off, past the " + separation
						+ "-block line, so the errand would be cancelled before it began");
				return;
			}
			radius = Completability.findRadius(separation, CobbieConfig.getNavigationRange(),
					CobbieConfig.getExplorationRadius(), fromOwner);
			if (radius < 0) {
				findDecision("find not offered: " + (int) fromOwner + " blocks from you and a "
						+ separation + "-block limit leave no errand of "
						+ Completability.MIN_ERRAND_BLOCKS + " blocks");
				return;
			}
		}

		BlockPos target = cobbie.wanderTargetNear(centre, radius);
		if (target == null) {
			findDecision("find not offered: no loaded square inside " + radius + " blocks of "
					+ (owner == null ? "me" : "you") + " had ground to stand on");
			return;
		}
		if (owner != null
				&& Math.sqrt(target.distSqr(centre)) > separation - Completability.SEPARATION_GUARD) {
			findDecision("find not offered: the nearest square " + target.toShortString() + " is "
					+ Math.round(Math.sqrt(target.distSqr(centre))) + " blocks from you, at the "
					+ separation + "-block line");
			return;
		}
		if (!cobbie.canExploreTo(target)) {
			findDecision("find not offered: no way from here to " + target.toShortString()
					+ " inside the wander's " + findViewById() + " blocks");
			return;
		}
		if (!cobbie.canStandAt(centre)) {
			findDecision("find not offered: there is no room to stand by you to walk back to");
			return;
		}

		List<ActionIntent> steps = new ArrayList<>(2);
		steps.add(exploreWalk(target));
		if (!target.equals(centre)) steps.add(exploreWalk(centre));
		double reach = Math.max(fromOwner, Math.sqrt(target.distSqr(centre)));
		if (!Completability.fits(Opportunity.Kind.FIND, steps.size(), 400, reach,
				CobbieConfig.getPlanStepLimit(), CobbieConfig.getTaskTimeoutSeconds() * 20, separation)) {
			findDecision("find not offered: the planner's own limits (" + steps.size() + " steps of "
					+ CobbieConfig.getPlanStepLimit() + ", ~400t of "
					+ CobbieConfig.getTaskTimeoutSeconds() * 20 + ") would end it early");
			return;
		}

		int blocks = (int) Math.round(Math.sqrt(target.distSqr(centre)));
		findDecision("find offered bounded: " + target.toShortString() + " is " + blocks
				+ " block(s) from " + (owner == null ? "me" : "you") + ", inside the "
				+ separation + "-block separation limit and the " + findViewById() + "-block wander");
		out.add(new Opportunity(null, Opportunity.Kind.FIND,
				"nothing is close to hand; the ground " + radius + " blocks around "
						+ (owner == null ? "me" : "you") + " is not walked yet",
				"a bearing on what is around, and maybe something worth doing",
				List.of(),
				400,
				Opportunity.Risk.MEDIUM,
				0,
				List.of("you speak", "something worth doing turns up"),
				"looking around a bit",
				steps));
	}

	private static ActionIntent exploreWalk(BlockPos pos) {
		return new ActionIntent(ActionVocabulary.WALK_TO, "", pos.getX(), pos.getY(), pos.getZ(),
				CobbieEntity.EXPLORE_WALK);
	}

	/** The wander verb's own range: the wider of the navigation and exploration budgets. */
	private static int findViewById() {
		return Math.max(8, Math.max(CobbieConfig.getNavigationRange(), CobbieConfig.getExplorationRadius()));
	}

	/** The last line the find builder wrote, for the in-game class and for a person reading the log. */
	private static volatile String lastFindDecision = "find not asked yet";

	public static String lastFindDecision() {
		return lastFindDecision;
	}

	private static void findDecision(String line) {
		lastFindDecision = line;
		Cobbie.LOGGER.info("[assessor] {}", line);
	}

	/**
	 * The owner is building and nearly out of the block they are holding, and he knows where more of it
	 * is: go and fetch it.
	 *
	 * <p>This is the one kind of help that is not a fight, and it is gated the way the others are: the
	 * permission, then a source that already exists — the item in his bag, or a container he remembers
	 * as holding it near enough to walk to ({@code CobbieEntity.fetchCouldStart}). That is deliberately
	 * the stricter half of the verb's own planning question: a box he can merely see is worth opening
	 * when the owner asked, and is not a reason to volunteer, so the two answers differ in the safe
	 * direction and neither refuses a card it has accepted. The block is whatever the game says the held
	 * stack is ({@link net.minecraft.world.item.BlockItem}), never a list of building materials, and
	 * "nearly out" is their own inventory's count.
	 *
	 * <p>He is not deciding to help. He is saying what could be started, and the model still chooses —
	 * one of these among the fights, the crops and the cooking, or waiting.
	 */
	private static void fetching(List<Opportunity> out, CobbieEntity cobbie, ServerLevel level) {
		if (!CobbieConfig.permits(ActionVocabulary.FETCH) || !CobbieConfig.isContainersAllowed()) return;
		ServerPlayer owner = cobbie.owner();
		if (owner == null || owner.level() != level) return;
		if (cobbie.distanceToSqr(owner) > (double) HELP_RADIUS * HELP_RADIUS) return;
		// The game decides what a building block is: a held stack that can be placed as a block.
		ItemStack held = owner.getMainHandItem();
		if (held.isEmpty() || !(held.getItem() instanceof net.minecraft.world.item.BlockItem)) return;
		int theyHave = owner.getInventory().countItem(held.getItem());
		if (theyHave > OWNER_LOW) return;
		String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
		if (!cobbie.fetchCouldStart(id)) return;
		String name = held.getHoverName().getString().toLowerCase(Locale.ROOT);
		out.add(new Opportunity(null, Opportunity.Kind.HELP,
				"you are down to " + theyHave + " " + name + " and I know where more are",
				"your building does not have to stop for it",
				List.of(),
				200,
				Opportunity.Risk.LOW,
				3,
				List.of("you put that block away", "you speak", "the " + name + " is gone when I get there"),
				"fetching " + name,
				List.of(new ActionIntent(ActionVocabulary.FETCH, id, 0, 0, 0,
						String.valueOf(Math.max(1, HELP_STOCK - theyHave))))));
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	/**
	 * The owner's things he must not go rearranging, read once per assessment rather than per square.
	 *
	 * <p>What the owner named and where they respawn, plus any bed in the box being searched: a bed is a
	 * block, and the game will not say whose it is, so the only honest reading is "there is a bed here" —
	 * the same reading the fire guard uses. The owner's own body is not on this list: mining beside a
	 * companion's owner is what a companion is for.
	 */
	private static List<com.rishi.cobbie.safety.Hazards.Protected> ownersWork(CobbieEntity cobbie,
			ServerLevel level, BlockPos from, int radius) {
		List<com.rishi.cobbie.safety.Hazards.Protected> keep = new ArrayList<>();
		try {
			keep.addAll(com.rishi.cobbie.safety.Hazards.structures(cobbie));
		} catch (Throwable ignored) {
			// An unreadable memory is no reason to offer nothing; it only means he cannot tell where the
			// owner's things are, and everything else about the candidate still stands.
		}
		if (level == null) return keep;
		for (BlockPos pos : BlockPos.betweenClosed(from.offset(-radius, -2, -radius), from.offset(radius, 2, radius))) {
			if (!level.getBlockState(pos).is(BlockTags.BEDS)) continue;
			keep.add(new com.rishi.cobbie.safety.Hazards.Protected("a bed",
					pos.getX(), pos.getY(), pos.getZ()));
		}
		return keep;
	}

	private static ActionIntent swingAt(LivingEntity target) {
		BlockPos at = target.blockPosition();
		String id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
		return new ActionIntent(ActionVocabulary.ATTACK, id, at.getX(), at.getY(), at.getZ(), "");
	}

	/**
	 * What waiting costs, from the game's own melee test: if the thing it has chosen is already inside its
	 * attack range, its next blow lands this second and waiting costs health; otherwise it has to walk.
	 */
	private static Opportunity.Urgency urgencyOf(LivingEntity threat, LivingEntity victim) {
		if (threat == null || victim == null || !victim.isAlive()) return Opportunity.Urgency.LATER;
		return threat instanceof net.minecraft.world.entity.Mob mob && mob.isWithinMeleeAttackRange(victim)
				? Opportunity.Urgency.NOW : Opportunity.Urgency.SOON;
	}

	/** Whether the hostile's own target is his owner rather than him: it decides how the reason reads. */
	private static boolean ownsIt(CobbieEntity cobbie, LivingEntity threat) {
		ServerPlayer owner = cobbie.owner();
		return owner != null && threat instanceof net.minecraft.world.entity.Mob mob && mob.getTarget() == owner;
	}

	private static int stepTicks(int steps, int each) {
		return Math.max(1, steps * each);
	}

	private static Comparator<BlockPos> nearestFirst(CobbieEntity cobbie) {
		BlockPos feet = cobbie.blockPosition();
		return Comparator.comparingDouble((BlockPos p) -> p.distSqr(feet))
				.thenComparingInt(BlockPos::getY)
				.thenComparingInt(BlockPos::getX)
				.thenComparingInt(BlockPos::getZ);
	}

	private static List<ActionIntent> mines(List<BlockPos> positions) {
		List<ActionIntent> steps = new ArrayList<>(positions.size());
		for (BlockPos pos : positions) {
			steps.add(new ActionIntent(ActionVocabulary.MINE, "", pos.getX(), pos.getY(), pos.getZ(), ""));
		}
		return steps;
	}

	/**
	 * The walk home in legs the verb accepts, or an empty list when it is further than a walk's worth.
	 *
	 * <p>A player's "come to me" is one instruction; his verb refuses a target beyond its own range, so
	 * a distance that long is walked as consecutive points along the line. Each leg is inside the limit
	 * when it is planned, and each is re-checked by its own step when it runs.
	 */
	private static List<BlockPos> legsToward(CobbieEntity cobbie, BlockPos owner) {
		double limit = Math.max(8, CobbieConfig.getNavigationRange()) - 1.0;
		double distance = Math.sqrt(cobbie.blockPosition().distSqr(owner));
		int legs = (int) Math.ceil(distance / limit);
		if (legs < 1) return List.of();
		if (legs > MAX_RETURN_LEGS) return List.of(); // further than any walk the verb allows: the follow goal's job
		BlockPos from = cobbie.blockPosition();
		List<BlockPos> out = new ArrayList<>(legs);
		for (int i = 1; i <= legs; i++) {
			double t = Math.min(1.0, (limit * i) / distance);
			int x = (int) Math.round(from.getX() + (owner.getX() - from.getX()) * t);
			int y = (int) Math.round(from.getY() + (owner.getY() - from.getY()) * t);
			int z = (int) Math.round(from.getZ() + (owner.getZ() - from.getZ()) * t);
			BlockPos leg = i == legs ? owner : new BlockPos(x, y, z);
			out.add(leg);
		}
		return out;
	}

	/** What he last recorded about this exact job, appended to the reason — never a veto, always info. */
	private static String lastTime(CobbieEntity cobbie, String request) {
		UUID owner = cobbie.getOwner();
		if (owner == null) return "";
		try {
			for (OperationalMemory.Entry entry : OperationalMemory.entries(owner)) {
				if (entry.kind() != OperationalMemory.Kind.OUTCOME) continue;
				if (!request.equalsIgnoreCase(entry.subject())) continue;
				String fact = entry.fact() == null ? "" : entry.fact().trim();
				// Only failures are worth saying: "worked" is what a companion should assume.
				if (!fact.toLowerCase(Locale.ROOT).startsWith("failed")) return "";
				return " (last time: " + fact + ")";
			}
		} catch (Throwable ignored) {
			// a note that cannot be read is not a reason to offer nothing
		}
		return "";
	}

	/**
	 * The executor's own first-step gate, asked of the card's first step before the card is offered.
	 *
	 * <p>Each family builds its candidate only after the check its first step will run, and each of those
	 * checks is a second copy of a question the body already answers for itself
	 * ({@code CobbieEntity#cannotStart}). Copies drift: 0.135.0's {@code canStartMining} asked the break
	 * and drop gates but not the walk to the block, so the shortlist offered a pile further than his own
	 * reach rules allow and the executor refused it at step one. This filter makes the promise and the
	 * refusal one answer for <b>every</b> family, present and future, by construction rather than by
	 * remembering: the card is built, then handed to the same gate the runner calls before it mints a
	 * plan id.
	 *
	 * <p>Only the first step is judged, and that is the whole point of it being the first: a later step
	 * may depend on an earlier one having done its work. A card whose first step is a walk is judged on
	 * that walk's own gate; the family's read of the world stays, because a family that has nothing to
	 * act on should not build a card at all.
	 */
	static List<Opportunity> startable(TaskRunner.Executor gate, List<Opportunity> found) {
		List<Opportunity> kept = new ArrayList<>(found.size());
		for (Opportunity o : found) {
			ActionIntent first = o.steps().get(0);
			String refusal = gate.cannotStart(first);
			if (refusal == null) {
				kept.add(o);
				continue;
			}
			Cobbie.LOGGER.info("[assessor] {} not offered: {} would refuse its first step ({})",
					o.kind().label(), first.action(), refusal);
		}
		return kept;
	}

	/**
	 * The rule check the executor will apply, asked before the card is offered: the runner's step and
	 * time ceilings, and the return rule's line around the owner. The furthest point is read off the
	 * card's own steps, never estimated from a family's usual radius.
	 */
	private static List<Opportunity> completable(CobbieEntity cobbie, List<Opportunity> found) {
		ServerPlayer owner = cobbie.owner();
		int stepLimit = CobbieConfig.getPlanStepLimit();
		int timeoutTicks = CobbieConfig.getTaskTimeoutSeconds() * 20;
		int separation = CobbieConfig.getSeparationLimitBlocks();
		List<Opportunity> kept = new ArrayList<>(found.size());
		for (Opportunity o : found) {
			double reach = owner == null ? -1.0 : furthestFrom(cobbie, o, owner.blockPosition());
			if (Completability.fits(o.kind(), o.steps().size(), o.estimatedTicks(), reach,
					stepLimit, timeoutTicks, separation)) {
				kept.add(o);
				continue;
			}
			Cobbie.LOGGER.info("[assessor] {} not offered: its own rules would end it early"
					+ " (furthest {} block(s) of a {}-block line, {} step(s) of {}, ~{}t of {})",
					o.kind().label(), (int) Math.round(reach),
					separation - Completability.SEPARATION_GUARD, o.steps().size(), stepLimit,
					o.estimatedTicks(), timeoutTicks);
		}
		return kept;
	}

	/** The furthest the body would stand from the owner while these steps run. */
	private static double furthestFrom(CobbieEntity cobbie, Opportunity o, BlockPos owner) {
		double furthest = Math.sqrt(cobbie.blockPosition().distSqr(owner));
		for (ActionIntent step : o.steps()) {
			if (!hasPlace(step)) continue;
			BlockPos at = new BlockPos(step.x(), step.y(), step.z());
			furthest = Math.max(furthest, Math.sqrt(at.distSqr(owner)));
		}
		return furthest;
	}

	/**
	 * Whether the step names a square. {@code needsPosition} covers the verbs that cannot exist
	 * without one; the coordinate test covers the ones that carry a place without being in that set
	 * ({@code attack}, {@code collect}, {@code farm}) and leaves the all-zero payloads of
	 * {@code explore}, {@code fetch} and {@code craft} out of the arithmetic.
	 */
	private static boolean hasPlace(ActionIntent step) {
		return ActionVocabulary.needsPosition(step.action())
				|| step.x() != 0 || step.y() != 0 || step.z() != 0;
	}

	/** A family a rule cancelled here recently is not offered again in the same situation. */
	private static List<Opportunity> remembered(CobbieEntity cobbie, List<Opportunity> found) {
		ServerPlayer owner = cobbie.owner();
		if (owner == null || found.isEmpty()) return found;
		int samePlace = CobbieConfig.getSeparationLimitBlocks();
		List<Opportunity> kept = new ArrayList<>(found.size());
		for (Opportunity o : found) {
			// The card that answers the separation rule must never be withheld by it.
			if (o.kind() != Opportunity.Kind.RETURN
					&& cobbie.ruleCooldowns().holds(o.kind(), owner.getBlockX(), owner.getBlockZ(),
							cobbie.tickCount, samePlace)) {
				RuleCooldowns.Mark mark = cobbie.ruleCooldowns().mark(o.kind(), cobbie.tickCount);
				Cobbie.LOGGER.info("[assessor] {} not offered: a rule cancelled one at {} {} here, "
						+ "{} ticks of the {} left", o.kind().label(),
						mark == null ? "?" : mark.ownerX(), mark == null ? "?" : mark.ownerZ(),
						mark == null ? 0 : mark.remaining(cobbie.tickCount),
						RuleCooldowns.COOLDOWN_TICKS);
				continue;
			}
			kept.add(o);
		}
		return kept;
	}

	/** Flat ground within reach that nothing occupies and nobody he can see is standing on. */
	private static List<BlockPos> flatSitesNear(ServerLevel level, BlockPos feet) {
		List<BlockPos> sites = new ArrayList<>();
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				if (dx == 0 && dz == 0) continue;
				BlockPos site = feet.offset(dx, 0, dz);
				if (!level.isLoaded(site)) continue;
				if (level.getBlockState(site.below()).isAir()) continue;
				if (!level.getBlockState(site).canBeReplaced()) continue;
				if (crowded(level, site)) continue;
				sites.add(site);
			}
		}
		return sites;
	}

	/** Somebody standing on the spot, in any of the three blocks he would fill. */
	private static boolean crowded(ServerLevel level, BlockPos site) {
		for (int i = 0; i < MAX_STEPS; i++) {
			BlockPos pos = site.above(i);
			if (!level.getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(pos),
					LivingEntity::isAlive).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/** Not lava or fire, and not somebody's storage or machinery, which is what a block entity means. */
	private static boolean breakable(ServerLevel level, BlockPos pos, BlockState state) {
		if (state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)) return false;
		if (state.getBlock() instanceof net.minecraft.world.level.block.BaseEntityBlock) return false;
		return level.getBlockEntity(pos) == null;
	}

	/** Loose ground standing on top of the surface: dirt, gravel, cobblestone and the like. */
	private static boolean isRubble(BlockState state) {
		return state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.GRAVEL)
				|| state.is(Blocks.COBBLESTONE) || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF);
	}

	/** Stone that a pickaxe takes and a wall is made of: worth carrying, unlike dirt. */
	private static boolean stoneLike(BlockState state) {
		return state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.ANDESITE)
				|| state.is(Blocks.DIORITE) || state.is(Blocks.GRANITE) || state.is(Blocks.TUFF)
				|| state.is(Blocks.COBBLESTONE) || state.is(Blocks.CALCITE) || state.is(Blocks.DRIPSTONE_BLOCK);
	}
}
