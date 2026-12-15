package com.rishi.cobbie.brain;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.WorldMemory;
import com.rishi.cobbie.presence.Sight;
import com.rishi.cobbie.world.AreaScan;
import com.rishi.cobbie.world.Creatures;
import com.rishi.cobbie.world.Nearby;
import com.rishi.cobbie.world.WorldPerception;
import com.rishi.cobbie.world.WorldSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Questions about facts he already holds, answered from the game instead of the model.
 *
 * <p>His bag is a list in a container, his position is a vector, his health is a number the game
 * already tracks, and the block under his feet is readable. None of that is a judgement, and asking a
 * 4B model about it is how a companion ends up answering "what do u have?" with "i couldn't turn that
 * into a step". A fact question is answered here, in one line, in the tick it arrived: no prompt, no
 * plan, no model, no failure line.
 *
 * <p><b>Matched on what a person types.</b> The patterns read shorthand ("u", "ur", "r", "whats"),
 * apostrophes, singulars and plural nouns, and the address word wherever it falls. The vocabulary is
 * deliberately question-shaped: a line with an action verb in it ("go", "mine", "bring") is an
 * instruction or a conversation and falls through untouched, because a fast path that swallows general
 * talk is worse than the bug it fixes.
 *
 * <p><b>The game decides, the code does not guess.</b> Every number here is read at answer time from
 * the thing that owns it — {@link CobbieEntity#inventoryTotal()}, the block position, the distance the
 * game computes, the block that is actually there. Nothing is cached between calls, so an answer cannot
 * describe a bag from three seconds ago.
 *
 * <p>{@link #kind(String)} is pure text and unit-tested without a game; {@link #answer} is the half
 * that reads the body and the world.
 */
public final class Facts {

    /** The shapes he can answer himself, in the order the fast path tries them. */
    public enum Kind {
        ORE("ore"), CAVE("cave"), WATER("water"), DISTANCE("distance"), POSITION("position"),
        INVENTORY("inventory"), DOING("doing"), HEALTH("health"), SURROUNDINGS("surroundings"),
        TIME("time"), BIOME("biome"), MOBS("mobs"), THAT("that"), LAVA("lava"), STORED("stored"),
        WHEREAMI("whereami"), MYHEALTH("myhealth");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        /** The word written into the metric line, so a reader can total the split by kind. */
        public String label() {
            return label;
        }
    }

    /** One answered question: which shape it was, and the line he says. */
    public record Answer(Kind kind, String line) {}

    /**
     * A question is a sentence, not a paragraph: past this many words it is a conversation.
     *
     * <p>Twelve, not six, because the shape is what decides and this is only a paragraph guard: the
     * cave question Rishi actually typed — "scan the location and tell me if u find any caves" — is
     * nine words once the address words come out, and one more courtesy would have pushed it over.
     */
    private static final int MAX_WORDS = 12;

    /**
     * Words that mean "tell me", not "tell me about": he strips them before matching, so "cobbie what
     * do u have" and "what do u have" are the same question.
     */
    private static final List<String> ADDRESS = List.of(
            "cobbie", "hey", "hi", "hello", "yo", "ok", "okay", "so", "please", "pls", "plz",
            "bro", "bruh", "buddy", "man", "mate", "dude", "now", "then", "just", "quick", "quickly",
            "tell", "me", "say");

    /**
     * An action verb anywhere in the line means this is an instruction or an offer, not a question
     * about a fact — "where are you going", "how far can you go", "what do you see up there, go grab
     * it". Those belong to the model, and to the verbs.
     */
    private static final List<String> ACTIONS = List.of(
            "go", "goes", "going", "gone", "walk", "walking", "run", "mine", "mining", "dig",
            "digging", "chop", "break", "get", "bring", "fetch", "grab", "collect", "come", "follow",
            "drop", "craft", "make", "place", "build", "give", "take", "kill", "attack", "eat",
            "sleep", "put", "open", "use", "cut", "plant", "cook", "smelt", "trade", "ride", "stop",
            "stay", "wait", "remember", "forget", "help", "swim", "climb", "enter", "leave");

    /** Player shorthand, replaced as whole words before anything is matched. */
    private static final Map<String, String> SHORTHAND = Map.ofEntries(
            Map.entry("u", "you"), Map.entry("ur", "your"), Map.entry("r", "are"),
            Map.entry("ya", "you"), Map.entry("yu", "you"), Map.entry("yur", "your"),
            Map.entry("whats", "what is"), Map.entry("hows", "how is"), Map.entry("wheres", "where is"),
            Map.entry("im", "i am"), Map.entry("dont", "do not"), Map.entry("carryin", "carrying"),
            Map.entry("hav", "have"), Map.entry("co-ord", "coords"));

    /** Ore materials a player names instead of the word "ore": "any diamonds nearby". */
    private static final List<String> ORE_WORDS = List.of(
            "ore", "coal", "iron", "copper", "gold", "redstone", "lapis", "diamond", "emerald",
            "quartz", "debris", "netherite");

    /** Words that make a noun question about what is around him rather than about the world at large. */
    private static final List<String> NEAR_MARKERS = List.of(
            "nearby", "near", "around", "any", "here", "there", "see", "some", "far", "is there",
            "hidden", "close", "plenty", "much", "lot");

    /**
     * Openers that make a short line an order to look rather than a question about a fact. The order
     * belongs to the {@code scan} verb, which runs it as one step of a plan whose evidence is the
     * scan's own count.
     */
    private static final List<String> LOOK_ORDERS = List.of("scan", "survey", "sweep", "prospect", "scout");

    /**
     * The same few-word bound the imperatives use. Past it a sentence is a question, not an order:
     * "scan the location and tell me if u find any caves" is nine words and is answered below.
     */
    private static final int ORDER_WORDS = 8;

    /** Proximity words that make a creature question about the radius he can see. */
    private static final List<String> MOB_MARKERS = List.of(
            "nearby", "near", "around", "any", "here", "see", "some", "far", "close", "plenty",
            "much", "lot");

    /** The nouns that make a question about creatures, singular and plural. */
    private static final List<String> MOB_NOUNS = List.of(
            "mob", "mobs", "monster", "monsters", "creature", "creatures");

    /** Filling words between a possessive and the thing it names: "where is my old chest". */
    private static final List<String> FILLER = List.of(
            "the", "a", "an", "some", "all", "that", "those", "this", "these", "them", "it",
            "is", "are", "was", "were", "in", "at", "on", "of", "to", "for", "and", "now", "again",
            "stuff", "things", "thing", "something", "anything", "everything");

    private Facts() {}

    // ==================================================================
    // Matching — pure text, no game
    // ==================================================================

    /**
     * @return the shape this line asks about, or null when it is not a fact question and belongs to
     *         the model. Null is the common case and must stay that way.
     */
    public static Kind kind(String raw) {
        if (raw == null) return null;
        String text = normalise(raw);
        if (text.isBlank()) return null;

        List<String> kept = new ArrayList<>();
        for (String word : text.split(" ")) {
            if (word.isBlank() || ADDRESS.contains(word)) continue;
            kept.add(word);
        }
        if (kept.isEmpty() || kept.size() > MAX_WORDS) return null;
        String core = String.join(" ", kept);

        // "look up obsidian" is the wiki, and a wiki question is not a fact about his body.
        if (core.contains("look up") || core.contains("search for")) return null;

        // An order to look is the scan verb's, not a fact: "scan for lava" becomes a one-step plan so
        // the answer carries what the scan measured. The bound is the imperatives' own, so a longer
        // sentence that happens to open with the word stays here and is answered as a question.
        if (kept.size() <= ORDER_WORDS && LOOK_ORDERS.contains(kept.get(0))) return null;

        // Where a thing he put away ended up. Checked before the verb guard because "where did you
        // put the wood" carries "put" and is still a question, not an order: the words in front of
        // it make it one, and the guard exists to catch "put the wood in the chest".
        if (asksStored(core) && !storedNouns(raw).isEmpty()) return Kind.STORED;

        for (String word : kept) {
            if (ACTIONS.contains(word)) return null;
        }

        // The noun questions come first: "how far is that water" is a water answer, and it carries the
        // distance the player wanted.
        if (nearAsk(core, kept, "cave") || core.contains("caves")) return Kind.CAVE;
        if (asksAboutOre(core, kept)) return Kind.ORE;
        if (nearAsk(core, kept, "water")) return Kind.WATER;
        if (nearAsk(core, kept, "lava")) return Kind.LAVA;

        // The word "distance" on its own is the distance between them; "how far" needs a subject of
        // you/me/us/away, because "how far is the village" is not a question about him and falls through.
        if (core.contains("distance")) return Kind.DISTANCE;
        boolean farAsk = core.contains("how far") || core.contains("how many blocks");
        if (farAsk && (core.contains("you") || core.contains("me") || core.contains("us")
                || core.contains("away"))) {
            return Kind.DISTANCE;
        }
        // The asker's own square and bar: "where am i" is not a question about him, and answering it
        // with his position would be a confident wrong answer.
        if (asksYourWhere(core)) return Kind.WHEREAMI;
        if (asksWhere(core, kept)) return Kind.POSITION;
        // Same split for the bar: "how many hearts" alone is the person asking about themselves.
        if (asksYourHealth(core)) return Kind.MYHEALTH;
        // Health before the bag: "how much health do you have" is a health question that happens to
        // contain the shape of an inventory one.
        if (asksHealth(core, kept)) return Kind.HEALTH;
        if (asksInventory(core, kept)) return Kind.INVENTORY;
        if (asksDoing(core)) return Kind.DOING;
        if (asksTime(core)) return Kind.TIME;
        if (asksBiome(core)) return Kind.BIOME;
        if (asksMobs(core, kept)) return Kind.MOBS;
        if (asksThat(core)) return Kind.THAT;
        if (asksSurroundings(core)) return Kind.SURROUNDINGS;
        return null;
    }

    /**
     * A question about where something he put away is.
     *
     * <p>Only the shapes that name whose thing it is ("my", "your") or ask about his own past
     * placement are taken. "where is the village" is world knowledge and does not match, which is
     * the whole reason the possessive is required rather than a bare "where is the".
     */
    private static boolean asksStored(String core) {
        if (!core.contains("where")) return false;
        return core.contains("where is my") || core.contains("where are my")
                || core.contains("where is your") || core.contains("where are your")
                || core.contains("where did you put") || core.contains("where have you put")
                || core.contains("where did you leave") || core.contains("where have you left")
                || core.contains("where did you stash") || core.contains("where did you store")
                || core.contains("where did you keep");
    }

    private static boolean asksYourWhere(String core) {
        return core.contains("where am i") || core.contains("where i am")
                || core.contains("my coords") || core.contains("my coordinates")
                || core.contains("my position");
    }

    private static boolean asksYourHealth(String core) {
        return core.equals("how many hearts") || core.equals("hearts")
                || core.equals("my hearts") || core.equals("my health") || core.equals("my hp")
                || core.contains("how many hearts do i have") || core.contains("how much health do i have")
                || core.contains("how is my health") || core.contains("what is my health")
                || core.contains("how hurt am i") || core.contains("am i hurt")
                || core.contains("am i injured");
    }

    private static boolean asksTime(String core) {
        if (core.equals("time") || core.equals("the time")) return true;
        if (core.contains("what time is it") || core.contains("what time of day")) return true;
        if (core.contains("what is the time")) return true;
        return core.contains("is it night") || core.contains("is it nighttime")
                || core.contains("is it night time") || core.contains("is it day")
                || core.contains("is it daytime") || core.contains("is it day time")
                || core.contains("are we at night") || core.contains("are we in the night");
    }

    /** This biome, not the best biome: the place he is standing in is a fact, a ranking is not. */
    private static boolean asksBiome(String core) {
        if (core.equals("biome") || core.equals("what biome") || core.equals("which biome")) return true;
        if (!core.contains("biome")) return false;
        return core.contains("biome is this") || core.contains("biome is here")
                || core.contains("this biome") || core.contains("biome here")
                || core.contains("biome are we in") || core.contains("biome are we standing")
                || core.contains("biome am i in") || core.contains("biome do i stand")
                || core.contains("biome are you in");
    }

    private static boolean asksMobs(String core, List<String> kept) {
        boolean names = core.contains("hostile") || core.contains("dangerous");
        if (!names) {
            for (String word : kept) {
                if (MOB_NOUNS.contains(word)) {
                    names = true;
                    break;
                }
            }
        }
        if (!names) return false;
        // Whole words, because "here" lives inside "there" and "where", and "are there mobs in the
        // nether" names a world rather than a radius.
        for (String word : kept) {
            if (MOB_MARKERS.contains(word)) return true;
        }
        return false;
    }

    /**
     * A bare "what is that" points at something only the asker can see, so the answer is the nearest
     * creature rather than a claim about what the asker is looking at. With nothing alive in range
     * the answer is null and the question goes to the brain.
     */
    private static boolean asksThat(String core) {
        return core.equals("what is that") || core.equals("what is this")
                || core.equals("what is that thing") || core.equals("what is this thing")
                || core.equals("what is that over there") || core.equals("what is this over here");
    }

    private static boolean asksWhere(String core, List<String> kept) {
        return core.contains("where are you") || core.contains("where you at") || core.contains("where you are")
                || core.contains("where do you") || core.contains("where art thou")
                || core.contains("your coords") || core.contains("your coordinates")
                || core.equals("coords") || core.equals("coordinates")
                || core.contains("your position") || core.contains("what position")
                || core.contains("what are your coords") || core.contains("which block")
                || (core.contains("where") && kept.contains("you"));
    }

    private static boolean asksInventory(String core, List<String> kept) {
        String head = kept.isEmpty() ? "" : kept.get(0);
        return core.contains("what do you have") || core.contains("what have you got")
                || core.contains("what you got") || core.contains("what do you carry")
                || core.contains("what are you carrying") || core.contains("what you carrying")
                || core.contains("what is in your bag") || core.contains("what is in your inventory")
                || core.contains("show me your bag") || core.contains("show me your inventory")
                || core.contains("show your inventory") || core.contains("do you have")
                || core.contains("your stuff") || core.contains("your items")
                || core.contains("what are you holding") || core.contains("what is in your hand")
                || head.equals("inventory") || head.equals("bag") || head.equals("stuff");
    }

    private static boolean asksDoing(String core) {
        return core.contains("what are you doing") || core.contains("what you doing")
                || core.contains("what are you up to") || core.contains("what you up to")
                || core.contains("what are you working on") || core.contains("what you working on")
                || core.contains("what are you busy") || core.contains("doing what")
                || core.contains("what job") || core.contains("current task")
                || core.contains("what did you do") || core.contains("what have you been doing")
                || core.contains("what are you on");
    }

    private static boolean asksHealth(String core, List<String> kept) {
        String head = kept.isEmpty() ? "" : kept.get(0);
        return core.contains("how are you feeling") || core.contains("how is your health")
                || core.contains("how is your hp") || core.contains("your health")
                || core.contains("your hp") || core.contains("how much health")
                || core.contains("are you hurt") || core.contains("are you injured")
                || core.contains("are you hungry") || core.contains("how hungry")
                || core.contains("your food") || core.contains("your hunger")
                || ((core.contains("heart") || core.contains("hearts"))
                        && (core.contains("you") || core.contains("your")))
                || head.equals("hp") || head.equals("health");
    }

    private static boolean asksSurroundings(String core) {
        return core.contains("what do you see") || core.contains("what can you see")
                || core.contains("what you see") || core.contains("what is around")
                || core.contains("what around you") || core.contains("around here")
                || core.contains("look around") || core.contains("anything nearby")
                || core.contains("what is nearby") || core.contains("see anything")
                || core.contains("what is out there") || core.contains("describe what you see");
    }

    private static boolean asksAboutOre(String core, List<String> kept) {
        for (String word : kept) {
            if (ORE_WORDS.contains(singular(word))) return nearAskShape(core, kept, word);
        }
        return false;
    }

    /** The question names this noun, and it is about the noun being here rather than anywhere. */
    private static boolean nearAsk(String core, List<String> kept, String noun) {
        return kept.contains(noun) && nearAskShape(core, kept, noun);
    }

    private static boolean nearAskShape(String core, List<String> kept, String noun) {
        // A bare noun is a question, not an order: "water" on its own asks whether there is any.
        if (kept.size() == 1 && kept.get(0).equals(noun)) return true;
        if (kept.size() <= 2 && (core.startsWith("a " + noun) || core.startsWith("the " + noun))) return true;
        for (String marker : NEAR_MARKERS) {
            if (core.contains(marker)) return true;
        }
        return false;
    }

    // ==================================================================
    // Answering — the half that reads the game
    // ==================================================================

    /**
     * Build the line for a question already recognised by {@link #kind(String)}.
     *
     * <p>The line the person typed comes back in because three shapes need it: the clock answers
     * "is it night" with a yes or a no, the stored-thing shape needs the noun, and neither can be
     * guessed from the kind alone.
     *
     * @return the answer, or null when the world cannot supply it (no level yet, say) so the caller can
     *         fall through to the brain rather than invent something.
     */
    public static Answer answer(CobbieEntity body, ServerPlayer asker, Kind kind, String raw) {
        if (body == null || kind == null || body.level() == null) return null;
        String line = switch (kind) {
            case INVENTORY -> inventoryLine(body);
            case POSITION -> positionLine(body);
            case DISTANCE -> distanceLine(body, asker);
            case DOING -> doingLine(body);
            case HEALTH -> healthLine(body);
            case SURROUNDINGS -> surroundingsLine(body);
            case ORE -> oreLine(body, raw);
            case WATER -> waterLine(body);
            case CAVE -> caveLine(body);
            case TIME -> timeLine(body, raw);
            case BIOME -> biomeLine(body);
            case MOBS -> mobsLine(body);
            case THAT -> thatLine(body);
            case LAVA -> lavaLine(body);
            case STORED -> storedLine(body, raw);
            case WHEREAMI -> yourPositionLine(asker);
            case MYHEALTH -> yourHealthLine(asker);
        };
        return line == null || line.isBlank() ? null : new Answer(kind, line);
    }

    /** The bag, in one line. Public because every entry point that answers "what do you have" says this. */
    public static String inventoryLine(CobbieEntity body) {
        int total = body.inventoryTotal();
        if (total <= 0) return "nothing at all - my bag is empty (0 items)";
        return "i am carrying " + total + (total == 1 ? " item" : " items") + ": "
                + body.describeInventoryBrief(4);
    }

    private static String positionLine(CobbieEntity body) {
        BlockPos at = body.blockPosition();
        return "i am at " + at.getX() + " " + at.getY() + " " + at.getZ() + " in " + dimension(body);
    }

    private static String distanceLine(CobbieEntity body, ServerPlayer asker) {
        if (asker == null) return null;
        if (asker.level() != body.level()) return "you are not in the same world as me right now";
        double blocks = Math.sqrt(body.distanceToSqr(asker));
        long rounded = Math.round(blocks);
        if (rounded <= 0) return "i am right next to you (0 blocks)";
        return "i am " + rounded + (rounded == 1 ? " block" : " blocks") + " from you";
    }

    private static String doingLine(CobbieEntity body) {
        String status = body.statusWord();
        String task = body.currentTaskDescription();
        if (task == null || task.isBlank() || "none".equals(task)) {
            return "i am " + status + " - nothing in hand (0 steps)";
        }
        if (task.startsWith("last: ")) {
            return "i am " + status + " - last job " + task.substring("last: ".length());
        }
        return "i am " + status + " - " + task;
    }

    private static String healthLine(CobbieEntity body) {
        return "my health is " + Math.round(body.getHealth()) + "/" + Math.round(body.getMaxHealth())
                + " and my food bar is " + body.foodLevel() + "/20";
    }

    private static String surroundingsLine(CobbieEntity body) {
        WorldSnapshot world = WorldPerception.snapshot(body);
        return Sight.observe(world);
    }

    /**
     * Ore, asked through the scan: the material the question named if it named one, and the game's own
     * ore tag when it did not.
     *
     * <p>"is there any diamonds near" becomes "diamond ore" rather than "diamond", because a question
     * about ore is a question about ore: the block named diamond is a different thing and counting it
     * would answer something nobody asked. It also replaces the eight-block box {@link Nearby} answered
     * this from — the scan states its own radius and how much of the world it could see.
     */
    private static String oreLine(CobbieEntity body, String raw) {
        AreaScan.Reading scan = AreaScan.blocks(body.level(), body.blockPosition(), oreWords(raw));
        if (!scan.sawAnyChunk()) return scan.blindLine();
        return scan.blocksLine();
    }

    /** The ore the question named, in the words the block matcher reads: "iron ore", or just "ore". */
    static String oreWords(String raw) {
        for (String word : coreOf(raw).split(" ")) {
            String named = singular(word);
            if (named.isBlank() || "ore".equals(named) || !ORE_WORDS.contains(named)) continue;
            if ("debris".equals(named) || "netherite".equals(named)) return "ancient debris";
            return named + " ore";
        }
        return "ore";
    }

    private static String waterLine(CobbieEntity body) {
        Nearby.Scan scan = Nearby.scan(body.level(), body.blockPosition());
        if (scan.nearestWater() < 0) return "no water within " + scan.radius() + " blocks that i can see";
        long nearest = Math.round(scan.nearestWater());
        if (nearest <= 0) return "i am standing in water";
        return "water " + (nearest == 1 ? "1 block" : nearest + " blocks") + " out";
    }

    /**
     * The caves under him, from the scan: an open space is air with rock above and below it, below his
     * feet and under the surface, and the answer says how deep it looked and how many chunks it saw.
     */
    private static String caveLine(CobbieEntity body) {
        AreaScan.Reading scan = AreaScan.caves(body.level(), body.blockPosition());
        if (!scan.sawAnyChunk()) return scan.blindLine();
        return scan.cavesLine();
    }

    /**
     * The world's own clock, and the band the game puts it in.
     *
     * <p>{@code getOverworldClockTime} is the clock the player reads with F3 and changes with
     * {@code /time set} — not game time, which keeps counting while the day does not move. The band is
     * {@link WorldSnapshot#phase}, the same four words the prompt already uses.
     */
    private static String timeLine(CobbieEntity body, String raw) {
        long clock = Math.floorMod(body.level().getOverworldClockTime(), 24000L);
        String phase = WorldSnapshot.phase(clock);
        String asked = coreOf(raw);
        if (asked.contains("is it night") || asked.contains("are we at night")
                || asked.contains("are we in the night")) {
            boolean night = "night".equals(phase);
            return (night ? "yes, it is night - " : "no, it is not night - ")
                    + clock + " on the world clock (" + phase + ")";
        }
        if (asked.contains("is it day")) {
            boolean day = "day".equals(phase);
            return (day ? "yes, it is day - " : "no, it is not day - ")
                    + clock + " on the world clock (" + phase + ")";
        }
        return "it is " + clock + " on the world clock - " + phase;
    }

    private static String biomeLine(CobbieEntity body) {
        String biome = WorldPerception.biome(body.level(), body.blockPosition());
        if (biome == null || biome.isBlank() || "?".equals(biome)) return null;
        return "i am standing in " + biome.replace('_', ' ') + " (" + dimension(body) + ")";
    }

    private static String mobsLine(CobbieEntity body) {
        Creatures.Scan scan = Creatures.scan(body);
        if (scan.mobs() == 0) return "no mobs within " + scan.radius() + " blocks";
        long nearest = Math.round(scan.nearest());
        StringBuilder sb = new StringBuilder("the nearest is a ")
                .append(Sight.creatureName(scan.nearestId())).append(", ")
                .append(nearest).append(nearest == 1 ? " block" : " blocks").append(" out");
        if (scan.hostiles() == 0) {
            sb.append(" - nothing hostile within ").append(scan.radius()).append(" blocks");
        } else {
            long hostile = Math.round(scan.nearestHostileDistance());
            sb.append(" - ").append(scan.hostiles()).append(" hostile within ")
                    .append(scan.radius()).append(" blocks, closest ").append(hostile).append(" out");
        }
        return sb.toString();
    }

    /** "what is that" answered with the nearest body the game can see, or nothing (and the brain). */
    private static String thatLine(CobbieEntity body) {
        Creatures.Scan scan = Creatures.scan(body);
        if (scan.mobs() == 0 || scan.nearest() < 0) return null;
        long nearest = Math.round(scan.nearest());
        return "a " + Sight.creatureName(scan.nearestId()) + ", " + nearest
                + (nearest == 1 ? " block" : " blocks") + " from me"
                + (scan.nearestHostile() ? ", and it is hostile" : "");
    }

    private static String lavaLine(CobbieEntity body) {
        Nearby.Scan scan = Nearby.scan(body.level(), body.blockPosition());
        if (scan.nearestLava() < 0) return "no lava within " + scan.radius() + " blocks that i can see";
        long nearest = Math.round(scan.nearestLava());
        if (nearest <= 0) return "i am standing in lava";
        return "lava " + (nearest == 1 ? "1 block" : nearest + " blocks") + " out";
    }

    /**
     * The remembered thing the question names, re-read from the world.
     *
     * <p>The memory is the index — a container he has used is remembered by its square — and the
     * container itself is the evidence, so the line can say what is in it now rather than what it
     * held when he wrote the memory down. A noun that names nothing he knows returns null: "where is
     * my chest" before he has ever touched one is a question for the brain, not a "no".
     */
    private static String storedLine(CobbieEntity body, String raw) {
        WorldMemory.Found found = WorldMemory.locate(body, storedNouns(raw));
        if (found == null) return null;
        String where = found.x() + " " + found.y() + " " + found.z() + " in " + shortDimension(found.dimension());
        return switch (found.kind()) {
            case CONTAINER -> "the " + found.subject() + " at " + where + " " + found.fact();
            case BLOCK -> "the " + found.subject() + " at " + where + " is " + found.fact();
            default -> found.subject() + " is at " + where
                    + (found.fact() == null || found.fact().isBlank() ? "" : " - " + found.fact());
        };
    }

    private static String yourPositionLine(ServerPlayer asker) {
        if (asker == null || asker.level() == null) return null;
        BlockPos at = asker.blockPosition();
        return "you are at " + at.getX() + " " + at.getY() + " " + at.getZ() + " in "
                + shortDimension(asker.level().dimension().identifier().toString());
    }

    private static String yourHealthLine(ServerPlayer asker) {
        if (asker == null) return null;
        double health = asker.getHealth();
        double max = asker.getMaxHealth();
        return "you are on " + number(health) + "/" + number(max) + " health - "
                + number(health / 2.0) + " of " + number(max / 2.0) + " hearts";
    }

    /** The dimension's own short name: "minecraft:overworld" reads as "overworld" out loud. */
    private static String dimension(CobbieEntity body) {
        try {
            return shortDimension(body.level().dimension().identifier().toString());
        } catch (Throwable t) {
            return "this world";
        }
    }

    private static String shortDimension(String dimension) {
        if (dimension == null || dimension.isBlank()) return "this world";
        return dimension.startsWith("minecraft:") ? dimension.substring("minecraft:".length()) : dimension;
    }

    /** Whole numbers print as integers; anything else keeps one decimal. A half heart reads "9.5". */
    private static String number(double value) {
        long rounded = Math.round(value);
        if (Math.abs(value - rounded) < 0.05) return Long.toString(rounded);
        return Double.toString(Math.round(value * 10) / 10.0);
    }

    // ==================================================================
    // Words
    // ==================================================================

    /** Lowercase, punctuation flattened, shorthand expanded, one space between words. */
    static String normalise(String raw) {
        // An apostrophe is removed rather than turned into a space, so "what's" becomes "whats" and
        // then "what is": a player's contraction is the same question as the spelled-out one.
        String text = raw.toLowerCase(Locale.ROOT).replaceAll("['’`]", "");
        text = text.replaceAll("[!?.,;:()\\[\\]{}\"\\s]+", " ").trim();
        for (Map.Entry<String, String> entry : SHORTHAND.entrySet()) {
            text = text.replaceAll("\\b" + java.util.regex.Pattern.quote(entry.getKey()) + "\\b",
                    java.util.regex.Matcher.quoteReplacement(entry.getValue()));
        }
        return text.replaceAll("\\s+", " ").trim();
    }

    /** The line with the address words out, which is what the question shapes are read against. */
    private static String coreOf(String raw) {
        if (raw == null) return "";
        List<String> kept = new ArrayList<>();
        for (String word : normalise(raw).split(" ")) {
            if (word.isBlank() || ADDRESS.contains(word)) continue;
            kept.add(word);
        }
        return String.join(" ", kept);
    }

    /**
     * The nouns in a "where is it" question: the words after the possessive or the placement verb.
     *
     * <p>"where is my chest" names the chest, "where did you put the wood" names the wood, and
     * "where did you leave my iron" names the iron (the possessive is the later anchor). Filling
     * words are dropped, so the lookup compares things rather than sentences.
     */
    static List<String> storedNouns(String raw) {
        if (raw == null) return List.of();
        List<String> kept = new ArrayList<>();
        for (String word : normalise(raw).split(" ")) {
            if (word.isBlank() || ADDRESS.contains(word)) continue;
            kept.add(word);
        }
        int anchor = -1;
        for (int i = 0; i < kept.size(); i++) {
            String word = kept.get(i);
            if (word.equals("my") || word.equals("your")) anchor = i;
            if (word.equals("put") || word.equals("leave") || word.equals("left")
                    || word.equals("stash") || word.equals("store") || word.equals("kept")
                    || word.equals("keep")) {
                anchor = i;
            }
        }
        if (anchor < 0) return List.of();
        List<String> nouns = new ArrayList<>();
        for (int i = anchor + 1; i < kept.size(); i++) {
            String word = kept.get(i);
            if (FILLER.contains(word)) continue;
            nouns.add(word);
        }
        return nouns;
    }

    /** "diamonds" is "diamond": players pluralise, the registry does not. */
    private static String singular(String word) {
        if (word.length() > 4 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}
