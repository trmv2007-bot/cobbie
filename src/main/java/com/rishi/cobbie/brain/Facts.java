package com.rishi.cobbie.brain;

import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.presence.Sight;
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
        INVENTORY("inventory"), DOING("doing"), HEALTH("health"), SURROUNDINGS("surroundings");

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
        for (String word : kept) {
            if (ACTIONS.contains(word)) return null;
        }

        // The noun questions come first: "how far is that water" is a water answer, and it carries the
        // distance the player wanted.
        if (nearAsk(core, kept, "cave") || core.contains("caves")) return Kind.CAVE;
        if (asksAboutOre(core, kept)) return Kind.ORE;
        if (nearAsk(core, kept, "water")) return Kind.WATER;

        // The word "distance" on its own is the distance between them; "how far" needs a subject of
        // you/me/us/away, because "how far is the village" is not a question about him and falls through.
        if (core.contains("distance")) return Kind.DISTANCE;
        boolean farAsk = core.contains("how far") || core.contains("how many blocks");
        if (farAsk && (core.contains("you") || core.contains("me") || core.contains("us")
                || core.contains("away"))) {
            return Kind.DISTANCE;
        }
        if (asksWhere(core, kept)) return Kind.POSITION;
        // Health before the bag: "how much health do you have" is a health question that happens to
        // contain the shape of an inventory one.
        if (asksHealth(core, kept)) return Kind.HEALTH;
        if (asksInventory(core, kept)) return Kind.INVENTORY;
        if (asksDoing(core)) return Kind.DOING;
        if (asksSurroundings(core)) return Kind.SURROUNDINGS;
        return null;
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
     * @return the answer, or null when the world cannot supply it (no level yet, say) so the caller can
     *         fall through to the brain rather than invent something.
     */
    public static Answer answer(CobbieEntity body, ServerPlayer asker, Kind kind) {
        if (body == null || kind == null || body.level() == null) return null;
        String line = switch (kind) {
            case INVENTORY -> inventoryLine(body);
            case POSITION -> positionLine(body);
            case DISTANCE -> distanceLine(body, asker);
            case DOING -> doingLine(body);
            case HEALTH -> healthLine(body);
            case SURROUNDINGS -> surroundingsLine(body);
            case ORE -> oreLine(body);
            case WATER -> waterLine(body);
            case CAVE -> caveLine(body);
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

    private static String oreLine(CobbieEntity body) {
        Nearby.Scan scan = Nearby.scan(body.level(), body.blockPosition());
        if (scan.oreBlocks() <= 0) {
            return "no ore within " + scan.radius() + " blocks that i can see";
        }
        String listed = String.join(", ", scan.ores());
        long nearest = Math.round(scan.nearestOre());
        return "there is " + listed + " within " + scan.radius() + " blocks, nearest "
                + (nearest == 1 ? "1 block" : nearest + " blocks") + " out";
    }

    private static String waterLine(CobbieEntity body) {
        Nearby.Scan scan = Nearby.scan(body.level(), body.blockPosition());
        if (scan.nearestWater() < 0) return "no water within " + scan.radius() + " blocks that i can see";
        long nearest = Math.round(scan.nearestWater());
        if (nearest <= 0) return "i am standing in water";
        return "water " + (nearest == 1 ? "1 block" : nearest + " blocks") + " out";
    }

    private static String caveLine(CobbieEntity body) {
        Nearby.Scan scan = Nearby.scan(body.level(), body.blockPosition());
        String cover = scan.underSky()
                ? "i am in the open, sky above me"
                : "i am under cover, no sky above me";
        return cover + " - " + scan.coveredAir() + " covered spaces within " + scan.radius() + " blocks";
    }

    /** The dimension's own short name: "minecraft:overworld" reads as "overworld" out loud. */
    private static String dimension(CobbieEntity body) {
        try {
            String id = body.level().dimension().identifier().toString();
            return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
        } catch (Throwable t) {
            return "this world";
        }
    }

    // ==================================================================
    // Words
    // ==================================================================

    /** Lowercase, punctuation flattened, shorthand expanded, one space between words. */
    static String normalise(String raw) {
        String text = raw.toLowerCase(Locale.ROOT).replaceAll("[!?.,;:()\\[\\]{}'\"`]+", " ");
        text = text.replaceAll("\\s+", " ").trim();
        for (Map.Entry<String, String> entry : SHORTHAND.entrySet()) {
            text = text.replaceAll("\\b" + java.util.regex.Pattern.quote(entry.getKey()) + "\\b",
                    java.util.regex.Matcher.quoteReplacement(entry.getValue()));
        }
        return text.replaceAll("\\s+", " ").trim();
    }

    /** "diamonds" is "diamond": players pluralise, the registry does not. */
    private static String singular(String word) {
        if (word.length() > 4 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}
