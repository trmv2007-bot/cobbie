package com.rishi.cobbie.action;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The single source of truth for verbs Cobbie is allowed to execute.
 *
 * <p>Everything that accepts an action name — the LLM response parser, saved skills, the task
 * runner and the entity's execution switch — validates against this class, and the entity checks
 * it AGAIN at execution time together with {@link com.rishi.cobbie.config.CobbieConfig#permits(String)}.
 * A model-generated verb can therefore never reach the world without passing two gates.
 */
public final class ActionVocabulary {

	/** Hard ceiling on how many actions one reply may queue. */
	public static final int MAX_ACTIONS = 32;

	public static final String ANSWER = "answer";
	public static final String CHAT = "chat";
	public static final String FOLLOW = "follow";
	public static final String STAY = "stay";
	public static final String WAVE = "wave";
	public static final String WALK_TO = "walk-to";
	public static final String MINE = "mine";
	public static final String PLACE = "place";
	/** Put words on a sign. The block is the target; the text rides in {@code target}. */
	public static final String WRITE = "write";
	public static final String ATTACK = "attack";
	public static final String COLLECT = "collect";
	public static final String EAT = "eat";
	public static final String EXPLORE = "explore";
	public static final String LIGHT = "light";
	public static final String GIVE = "give";
	public static final String DROP = "drop";
	public static final String EQUIP = "equip";
	public static final String CRAFT = "craft";
	public static final String SMELT = "smelt";
	public static final String TAKE = "take";
	/**
	 * Go to a container he remembers (or can see), take a thing out of it, and put it in the owner's hands.
	 * One verb because it is one errand: a plan of walk-take-walk-give would let the middle of it fail and
	 * still report a delivery, and the count he owes the owner is the whole claim.
	 */
	public static final String FETCH = "fetch";
	public static final String PUT = "put";
	public static final String USE = "use";
	public static final String REPAIR = "repair";
	public static final String DYE = "dye";
	public static final String ENCHANT = "enchant";
	public static final String ANVIL = "anvil";
	/** Put a name on something at an anvil: the item in target, the name in data. */
	public static final String RENAME = "rename";
	public static final String BOARD = "board";
	public static final String DRIVE = "drive";
	public static final String STOP_VEHICLE = "stop-vehicle";
	public static final String DISMOUNT = "dismount";
	public static final String BREW = "brew";
	public static final String SMITH = "smith";
	public static final String GRIND = "grind";
	public static final String WEAVE = "weave";
	public static final String MAP = "map";
	public static final String FARM = "farm";
	public static final String BREED = "breed";
	public static final String TRADE = "trade";
	/** Put saplings or seeds in the ground through the item's own use, as one row with walking lanes. */
	public static final String PLANT = "plant";
	/** Feed a growing crop, sapling or grass block bone meal until the game says it is done. */
	public static final String BONEMEAL = "bonemeal";
	/** Take leaves or vines with shears and keep what the game drops. */
	public static final String SHEAR = "shear";
	/** Put a lead on one animal, so it follows him. */
	public static final String LEAD = "lead";
	/** Tie the animal he is leading to a fence, the way a player knots a lead. */
	public static final String TIE = "tie";
	/** Let the animal he is leading go, and take the lead back. */
	public static final String RELEASE = "release";
	/** Offer a cat or wolf the food it takes until the game's own roll makes it his. */
	public static final String TAME = "tame";
	/** Set a beacon's power through its own menu, paid for with an item the game's tag names. */
	public static final String BEACON = "beacon";
	/** Write down what the owner just told him. Claims nothing about the world; his own notebook. */
	public static final String REMEMBER = "remember";
	public static final String LOOKUP = "lookup";
	/**
	 * Look at the ground and the creatures around him and say what is there — including that nothing is.
	 * One verb because it is one question with one answer: target = a block kind ("lava", "logs", "iron ore"),
	 * a creature ("cow", "mobs", "the hostile ones"), or "caves"; blank means the caves under him.
	 * It loads no chunk and changes nothing, so it has no permission of its own.
	 */
	public static final String SCAN = "scan";
	public static final String WAIT = "wait";

	private static final Set<String> ALLOWED = new LinkedHashSet<>(List.of(
			ANSWER, CHAT, FOLLOW, STAY, WAVE, WALK_TO, MINE, PLACE, WRITE, ATTACK, COLLECT, EAT, EXPLORE, LIGHT, GIVE, DROP, EQUIP, CRAFT, SMELT, TAKE, FETCH, PUT, USE, REPAIR, DYE, ENCHANT, ANVIL, RENAME, BOARD, DRIVE, STOP_VEHICLE, DISMOUNT, BREW, SMITH, GRIND, WEAVE, MAP, FARM, BREED, TRADE, PLANT, BONEMEAL, SHEAR, LEAD, TIE, RELEASE, TAME, BEACON, REMEMBER, LOOKUP, SCAN, WAIT));

	/** Actions that are meaningless without an explicit target position. */
	private static final Set<String> NEEDS_POSITION = Set.of(WALK_TO, MINE, PLACE, WRITE, LIGHT, TAKE, PUT, SMELT, DRIVE, PLANT, TIE);

	/** Verbs the brain answers itself (it owns the network and the chat line, not the entity). */
	private static final Set<String> BRAIN_SIDE = Set.of(LOOKUP);

	public static boolean isBrainSide(String action) {
		return action != null && BRAIN_SIDE.contains(action.toLowerCase(Locale.ROOT));
	}

	/**
	 * Actions that change the world and therefore need verification afterwards. {@code board} is one of
	 * them: being carried by a boat is a fact about his body in the world, and a chat reply whose only
	 * action was boarding used to be read as talk and never reach the plan gate at all.
	 */
	private static final Set<String> WORLD_CHANGING =
			Set.of(MINE, PLACE, WRITE, ATTACK, COLLECT, EAT, LIGHT, GIVE, DROP, EQUIP, CRAFT, SMELT, TAKE, FETCH, PUT, USE,
					REPAIR, DYE, ENCHANT, ANVIL, RENAME, DRIVE, STOP_VEHICLE, DISMOUNT, BREW, SMITH, GRIND, WEAVE, MAP, FARM, BREED, TRADE, BOARD,
					PLANT, BONEMEAL, SHEAR, LEAD, TIE, RELEASE, TAME, BEACON);

	/**
	 * The verbs that claim nothing about the world: he spoke, waved, is following, is waiting, or the brain
	 * answered. There is no fact for these to disagree with, so there is nothing to read back.
	 *
	 * <p>Everything else — the 32 that change or read the world, {@code walk-to} and {@code board} included,
	 * because arriving somewhere and being carried are facts about his body in the world — has to be able to
	 * say what it saw. The list is the exception, so a verb nobody classified falls on the strict side.
	 */
	private static final Set<String> NO_WORLD_CLAIM =
			Set.of(ANSWER, CHAT, FOLLOW, STAY, WAVE, EXPLORE, REMEMBER, LOOKUP, WAIT);

	private ActionVocabulary() {}

	public static Set<String> allowed() {
		return ALLOWED;
	}

	public static boolean isAllowed(String action) {
		return action != null && ALLOWED.contains(action.toLowerCase(Locale.ROOT));
	}

	public static boolean needsPosition(String action) {
		return action != null && NEEDS_POSITION.contains(action);
	}

	public static boolean isWorldChanging(String action) {
		return action != null && WORLD_CHANGING.contains(action);
	}

	/**
	 * What a success from this verb has to rest on: {@code true} means the world was read back, and a claim
	 * that cannot show one is not a completion.
	 *
	 * <p>This is the endings inventory of {@code docs/AUDIT.md} turned into code — the one place that decides
	 * what grade of evidence each verb owes. It is deliberately fail-closed: a verb nobody listed, or a null,
	 * has to show the world, because the only safe answer to "what does this verb owe?" from a list that has
	 * not heard of it is "the strict one". An allowlist that means "not a claim" when it misses is the family
	 * of defect this file's audit is mostly about.
	 */
	public static boolean provesWorld(String action) {
		return action == null || !NO_WORLD_CLAIM.contains(action.toLowerCase(Locale.ROOT));
	}

	/** Normalise what the model wrote into a known verb, or return null when it is nonsense. */
	public static String normalise(String raw) {
		if (raw == null) return null;
		String v = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace(' ', '-');
		v = switch (v) {
			case "walk", "move", "move-to", "goto", "go-to", "path-to" -> WALK_TO;
			case "break", "dig", "harvest", "mine-block" -> MINE;
			case "build", "set-block", "place-block" -> PLACE;
			case "sign", "write-on-sign", "label" -> WRITE;
			case "hit", "fight", "kill", "attack-mob" -> ATTACK;
			case "pick-up", "pickup", "grab", "gather" -> COLLECT;
			case "torch", "light-up", "illuminate", "place-torch" -> LIGHT;
			case "hand", "hand-over", "handover", "deliver", "give-item" -> GIVE;
			case "drop-item", "toss", "throw", "discard", "put-down", "unload" -> DROP;
			case "wear", "put-on", "wield", "hold", "equip-item", "armour", "armor" -> EQUIP;
			case "make", "craft-item", "crafting", "make-item", "build-item" -> CRAFT;
			case "smelt", "cook", "smelting", "fire" -> SMELT;
			case "withdraw", "take-from", "remove", "unload-from" -> TAKE;
			// "fetch" was an alias of take; it is its own errand now — take and then bring it to you.
			case "fetch", "fetch-me", "bring", "bring-me", "get-me", "get-for-me", "fetch-for-me" -> FETCH;
			case "store", "deposit", "stow", "put-in", "put-away", "box" -> PUT;
			case "right-click", "rightclick", "interact", "use-item", "till", "activate" -> USE;
			// Planting and feeding have their own finders: one square is a click, a row and a whole
			// crop are errands, and an errand that starts must already know where it will work.
			case "plant", "sow", "seed", "sow-seeds", "plant-saplings", "put-in-the-ground" -> PLANT;
			case "bonemeal", "bone-meal", "fertilise", "fertilize", "feed-crops", "grow-crops" -> BONEMEAL;
			case "shear", "shears", "trim-leaves", "clip-leaves" -> SHEAR;
			case "lead", "leash", "put-a-lead-on", "lead-animal" -> LEAD;
			case "tie", "tether", "hitch", "tie-up", "tie-lead", "tie-to-fence" -> TIE;
			case "release", "let-go", "unleash", "untie", "loose", "set-free" -> RELEASE;
			case "tame", "tame-animal", "tame-cat", "tame-wolf" -> TAME;
			case "beacon", "beacon-effect", "set-beacon", "beacon-power" -> BEACON;
			case "mend", "fix", "repair-item" -> REPAIR;
			case "enchant-item", "enchanting", "imbue" -> ENCHANT;
			case "apply-book", "anvil-use", "book-on" -> ANVIL;
			case "name", "name-item", "call", "label-item", "rename-item" -> RENAME;
			case "ride", "get-in", "sit", "hop-in" -> BOARD;
			case "drive", "pilot", "steer" -> DRIVE;
			case "stop-vehicle", "stop-driving", "brake" -> STOP_VEHICLE;
			case "dismount", "get-off", "leave-vehicle", "exit-vehicle" -> DISMOUNT;
			case "brew-potion", "alchemy", "make-potion", "make-potions", "potions" -> BREW;
			case "smithing", "upgrade", "netherite", "apply-template", "trim", "smithing-table" -> SMITH;
			case "grindstone", "disenchant", "unenchant", "strip", "strip-enchantments" -> GRIND;
			case "loom", "banner", "banner-pattern", "pattern-on", "weave-banner" -> WEAVE;
			case "cartography", "cartography-table", "map-making", "zoom-map", "make-map" -> MAP;
			case "harvest-crops", "replant", "tend-crops", "tend", "farm-crops", "harvest-and-replant" -> FARM;
			case "mate", "breed-animals", "raise-animals", "make-a-baby" -> BREED;
			case "buy", "villager", "trade-with", "purchase", "sell" -> TRADE;
			case "colour", "color", "dye-item", "paint" -> DYE;
			case "remember", "memorise", "memorize", "note", "note-down", "write-down", "keep-in-mind",
					"bear-in-mind" -> REMEMBER;
			case "look-up", "search", "wiki", "google" -> LOOKUP;
			case "scan", "survey", "sweep", "prospect", "scout", "look-for", "search-area",
					"what-is-around", "check-around" -> SCAN;
			case "say", "speak", "tell" -> CHAT;
			case "wander", "roam", "look-around" -> EXPLORE;
			case "come", "come-here" -> FOLLOW;
			case "halt", "wait-here", "idle" -> WAIT;
			default -> v;
		};
		return isAllowed(v) ? v : null;
	}

	/** One-line verb list for the prompt. */
	public static String describe() {
		StringBuilder sb = new StringBuilder();
		for (String verb : ALLOWED) {
			if (sb.length() > 0) sb.append(", ");
			sb.append(verb);
			if (needsPosition(verb) && !DRIVE.equals(verb)) sb.append(" (needs x,y,z)");
			else if (EAT.equals(verb)) sb.append(" (target = the food to eat, e.g. cooked_beef)");
			else if (CRAFT.equals(verb)) sb.append(" (needs target = the item to make, e.g. oak_planks)");
			else if (SMELT.equals(verb)) sb.append(" (needs x,y,z of a furnace and target = the thing to cook)");
			else if (TAKE.equals(verb)) sb.append(" (needs x,y,z of a container and target = what to take)");
			else if (FETCH.equals(verb)) {
				sb.append(" (target = what to bring, in the owner's words, e.g. iron_ingot; data = how many).");
				sb.append(" I find it in a container I remember or can see, take it, and hand it to you.");
			}
			else if (PUT.equals(verb)) sb.append(" (needs x,y,z of a container and target = what to put in)");
			else if (USE.equals(verb)) {
				sb.append(" (x,y,z of the block to use, or 0,0,0 to use in the air,");
				sb.append(" or 0,0,0 with data = a mob to use it on, e.g. data=sheep with shears)");
			}
			else if (REPAIR.equals(verb)) sb.append(" (target = which of my things to mend)");
			else if (DYE.equals(verb)) sb.append(" (target = the colour; data = what to dye)");
			else if (ENCHANT.equals(verb)) sb.append(" (target = what to enchant; data = low|mid|high)");
			else if (ANVIL.equals(verb)) {
				sb.append(" (target = the item; data = the enchanted book to apply, or repair to mend it");
				sb.append(" with a material or a second damaged one)");
			}
			else if (RENAME.equals(verb)) sb.append(" (target = the item; data = the name to give it)");
			else if (BOARD.equals(verb)) sb.append(" (target = boat|minecart; rides as a passenger)");
			else if (DRIVE.equals(verb)) sb.append(" (needs x,y,z; target = boat|minecart; drives there and stops)");
			else if (STOP_VEHICLE.equals(verb)) sb.append(" (brakes the boat or minecart you are in)");
			else if (DISMOUNT.equals(verb)) sb.append(" (gets out of the current boat or minecart)");
			else if (BREW.equals(verb)) sb.append(" (target = the ingredient to brew in, e.g. nether_wart)");
			else if (SMITH.equals(verb)) sb.append(" (target = the item to upgrade, e.g. diamond_pickaxe)");
			else if (GRIND.equals(verb)) sb.append(" (target = the enchanted thing to take the enchantments off)");
			else if (WEAVE.equals(verb)) sb.append(" (target = the banner pattern item, e.g. creeper_banner_pattern; data = the colour)");
			else if (MAP.equals(verb)) sb.append(" (target = the map; data = paper to zoom, empty_map to copy, glass_pane to lock)");
			else if (FARM.equals(verb)) sb.append(" (harvests every ripe crop near me and replants it; target = the crop, e.g. wheat, or blank for all)");
			else if (BREED.equals(verb)) sb.append(" (feeds two adults of a kind and lets them breed; target = the animal, e.g. cow)");
			else if (TRADE.equals(verb)) sb.append(" (buys from a villager; target = what to buy, e.g. bread; data = how many)");
			else if (PLANT.equals(verb)) sb.append(" (target = the sapling or seed, e.g. oak_sapling; needs x,y,z of the"
					+ " ground to plant on; sows one row of them and leaves the rows beside it to walk in)");
			else if (BONEMEAL.equals(verb)) sb.append(" (feeds bone meal from my bag to a growing crop, sapling or grass"
					+ " block until the game says it is as grown as it will get; x,y,z of the plant, or 0,0,0 for the nearest)");
			else if (SHEAR.equals(verb)) sb.append(" (target = shears; takes the leaves or vines at x,y,z, or the nearest"
					+ " one when x,y,z are 0,0,0, and keeps the drops)");
			else if (LEAD.equals(verb)) sb.append(" (target = the animal, e.g. cow; puts a lead on it so it follows me —"
					+ " one animal at a time)");
			else if (TIE.equals(verb)) sb.append(" (needs x,y,z of a fence; ties the animal I am leading to it)");
			else if (RELEASE.equals(verb)) sb.append(" (target = the animal, or blank for the one I am leading; lets it"
					+ " go and takes the lead back)");
			else if (TAME.equals(verb)) sb.append(" (target = the animal, e.g. cat; offers it the food it takes, e.g. fish,"
					+ " until the game's own roll tames it)");
			else if (BEACON.equals(verb)) sb.append(" (x,y,z of a beacon, or 0,0,0 for the nearest one;"
					+ " target = the power, e.g. haste; data = primary (default) or secondary — a second"
					+ " power needs the same power first, or regeneration, and a four-level pyramid)");
			else if (SCAN.equals(verb)) sb.append(" (looks at the ground and the creatures around me and says what is"
					+ " there, or that nothing is; target = a block kind like lava or iron ore, a creature"
					+ " like cow or mobs, or caves; blank = the caves under me)");
			else if (REMEMBER.equals(verb)) sb.append(" (writes down what the owner told you; target = what it is about,"
					+ " data = what they said, x,y,z if it is a place)");
		}
		return sb.toString();
	}
}
