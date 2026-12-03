package com.rishi.cobbie.opportunity;

import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.OperationalMemory;
import com.rishi.cobbie.metrics.Metrics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Something the owner said never to do unasked, and the candidates it takes off the list.
 *
 * <p>Until this class existed an owner could correct him and the correction went nowhere that mattered:
 * {@code Kind.PREFERENCE} was written into the note book, was rendered into the chat prompt, and had no
 * effect at all on what he chose to do on his own. That is the "preference adaptation" the metric list
 * asks for, and it was missing rather than weak.
 *
 * <p><b>This is a guard, not an opinion.</b> It reads one shape of sentence the owner can type, in a
 * fixed vocabulary, and drops the matching family from the shortlist before the model ever sees it:
 * an owner who has said "never mine oak_log" does not want a model talked out of it, they want it not
 * offered. The assessor is not choosing a winner here, it is honouring a prohibition, which is the same
 * place the hazard radius and the hunting rule stand.
 *
 * <p><b>A sentence it cannot read is not a prohibition.</b> {@link #parse} returns null for anything
 * outside the vocabulary, and the note still reaches him as context through the chat prompt exactly as
 * before. A parser that guessed at "he probably does not want me to dig" would silently remove work the
 * owner never asked to lose.
 *
 * <p><b>It only governs his own initiative.</b> An instruction is obeyed: if the owner says "mine that
 * oak_log" after saying "never mine oak_log", the plan runs, because the second sentence is the later
 * one and it was addressed to him. This is deliberately the opposite of {@link com.rishi.cobbie.safety.Hazards},
 * which holds whoever asked: a fire is unsafe whoever asked for it, and work is not.
 *
 * <h2>The vocabulary</h2>
 * <table>
 *   <tr><td>{@code mine}</td><td>{@code Opportunity.Kind.MINE} — the block named, or any block</td></tr>
 *   <tr><td>{@code build} / {@code place}</td><td>{@code BUILD} — the material named, or any</td></tr>
 *   <tr><td>{@code fight} / {@code attack}</td><td>{@code FIGHT}</td></tr>
 *   <tr><td>{@code explore} / {@code wander}</td><td>{@code FIND}</td></tr>
 *   <tr><td>{@code collect} / {@code take} / {@code pick up}</td><td>{@code REPLENISH} that walks to an item</td></tr>
 *   <tr><td>{@code hunt} / {@code kill}</td><td>{@code REPLENISH} that swings at an animal</td></tr>
 *   <tr><td>{@code farm}</td><td>{@code FARM}</td></tr>
 *   <tr><td>{@code fetch} / {@code bring}</td><td>{@code HELP} that fetches — the item named, or any</td></tr>
 * </table>
 */
public final class OwnerVeto {

    /** How a subject can run: one family, and optionally the block or item it is about. */
    public record Veto(String family, String target) {

        public String describe() {
            return "never " + family + (target.isEmpty() ? "" : " " + target);
        }
    }

    /** The families a person can name. Everything else is context, not a prohibition. */
    private static final List<String> OPENERS = List.of(
            "please ", "also ", "and ", "just ");

    /** family word -> the spelling we keep. Synonyms collapse here rather than in the matcher. */
    private static final java.util.Map<String, String> FAMILIES = java.util.Map.ofEntries(
            java.util.Map.entry("mine", "mine"),
            java.util.Map.entry("mining", "mine"),
            java.util.Map.entry("dig", "mine"),
            java.util.Map.entry("digging", "mine"),
            java.util.Map.entry("build", "build"),
            java.util.Map.entry("building", "build"),
            java.util.Map.entry("place", "build"),
            java.util.Map.entry("placing", "build"),
            java.util.Map.entry("fight", "fight"),
            java.util.Map.entry("fighting", "fight"),
            java.util.Map.entry("attack", "fight"),
            java.util.Map.entry("attacking", "fight"),
            java.util.Map.entry("explore", "explore"),
            java.util.Map.entry("exploring", "explore"),
            java.util.Map.entry("wander", "explore"),
            java.util.Map.entry("collect", "collect"),
            java.util.Map.entry("collecting", "collect"),
            java.util.Map.entry("take", "collect"),
            java.util.Map.entry("taking", "collect"),
            java.util.Map.entry("grab", "collect"),
            java.util.Map.entry("hunt", "hunt"),
            java.util.Map.entry("hunting", "hunt"),
            java.util.Map.entry("kill", "hunt"),
            java.util.Map.entry("killing", "hunt"),
            java.util.Map.entry("farm", "farm"),
            java.util.Map.entry("farming", "farm"),
            java.util.Map.entry("harvest", "farm"),
            java.util.Map.entry("harvesting", "farm"),
            java.util.Map.entry("fetch", "fetch"),
            java.util.Map.entry("fetching", "fetch"),
            java.util.Map.entry("bring", "fetch"),
            java.util.Map.entry("bringing", "fetch"));

    /** The words that make a sentence a prohibition rather than a wish. */
    private static final List<String> NEGATIONS = List.of("never ", "don't ", "dont ", "do not ", "stop ");

    /** Articles and quantifiers an owner will naturally put between the verb and the thing. */
    private static final List<String> FILLER = List.of("the ", "my ", "any ", "more ", "up ", "a ", "that ");

    /**
     * Trailing words that describe the act rather than name a thing: "never wander off" forbids
     * wandering, and "off" is not a block. Without this the object would be a word no candidate can
     * match, and the veto would look like a rule and behave like nothing.
     */
    private static final java.util.Set<String> NOISE = java.util.Set.of(
            "off", "around", "away", "anymore", "again", "at", "all", "stuff", "things", "thing",
            "anything", "everything", "please", "now", "here", "there");

    private OwnerVeto() {}

    /**
     * The prohibition in this sentence, or null when it is not one.
     *
     * <p>Reads the owner's own words, which arrive here as the subject and fact of a remembered
     * preference: {@code "never mine oak_log"} is one sentence, and so is {@code "never mine"}.
     */
    public static Veto parse(String sentence) {
        if (sentence == null) return null;
        String text = sentence.toLowerCase(Locale.ROOT).trim().replaceAll("[\\p{Punct}&&[^_:]]+$", "");
        boolean opened = true;
        while (opened) {
            opened = false;
            for (String open : OPENERS) {
                if (text.startsWith(open)) {
                    text = text.substring(open.length()).trim();
                    opened = true;
                    break;
                }
            }
        }
        boolean denied = false;
        for (String no : NEGATIONS) {
            if (text.startsWith(no)) {
                text = text.substring(no.length()).trim();
                denied = true;
                break;
            }
        }
        if (!denied || text.isEmpty()) return null;
        // "ever" is the one word that survives all four negations and changes nothing.
        if (text.startsWith("ever ")) text = text.substring(5).trim();

        String head;
        String rest;
        int space = text.indexOf(' ');
        if (space < 0) {
            head = text;
            rest = "";
        } else {
            head = text.substring(0, space);
            rest = text.substring(space + 1).trim();
        }
        String family = FAMILIES.get(head);
        if (family == null) {
            // "pick up" is the one two-word family; everything else is one word.
            if (text.startsWith("pick up ")) {
                family = "collect";
                rest = text.substring("pick up ".length()).trim();
            } else {
                return null;
            }
        }
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String filler : FILLER) {
                if (rest.startsWith(filler)) {
                    rest = rest.substring(filler.length()).trim();
                    stripped = true;
                    break;
                }
            }
        }
        String target = normalise(rest);
        if (NOISE.contains(target)) target = "";
        return new Veto(family, target);
    }

    /** Every prohibition this owner has standing. Unreadable notes are skipped, never guessed at. */
    public static List<Veto> of(CobbieEntity body) {
        List<Veto> out = new ArrayList<>();
        if (body == null) return out;
        UUID owner = body.getOwner();
        if (owner == null) return out;
        try {
            for (OperationalMemory.Entry entry : OperationalMemory.entries(owner)) {
                if (entry.kind() != OperationalMemory.Kind.PREFERENCE) continue;
                Veto veto = parse(entry.subject() + " " + (entry.fact() == null ? "" : entry.fact()));
                if (veto != null) out.add(veto);
            }
        } catch (Throwable unreadable) {
            // A note book that will not open is not a licence: no prohibition is read, and nothing is
            // removed on the strength of a file that could not be read.
        }
        return out;
    }

    /**
     * The candidates that survive the owner's prohibitions, in the order they arrived.
     *
     * <p>Removals are recorded one line each with the sentence that caused them, because "he did not
     * offer to mine" and "he was told never to mine" look identical from the outside and only one of
     * them is the feature working.
     */
    public static List<Opportunity> keep(CobbieEntity body, List<Opportunity> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        List<Veto> vetoes = of(body);
        if (vetoes.isEmpty()) return candidates;
        List<Opportunity> kept = new ArrayList<>(candidates.size());
        for (Opportunity o : candidates) {
            Veto hits = forbidding(body, vetoes, o);
            if (hits == null) {
                kept.add(o);
            } else {
                Metrics.veto(o.kind().label() + " (" + hits.describe() + ")");
            }
        }
        return kept;
    }

    /**
     * The prohibition this candidate breaks, or null. First match wins; the line only needs one.
     *
     * <p>A mine step carries no material in it: the verb names a square and the game answers with the
     * block that is there. So a veto on a material is decided by the blockstate at the step's own
     * coordinates, which is the same answer the mine itself will read a moment later. A veto on the
     * family needs no world at all.
     */
    static Veto forbidding(CobbieEntity body, List<Veto> vetoes, Opportunity o) {
        if (o == null) return null;
        for (Veto veto : vetoes) {
            if (!sameFamily(veto.family(), o)) continue;
            if (veto.target().isEmpty()) return veto;
            for (com.rishi.cobbie.action.ActionIntent step : o.steps()) {
                if (touches(body, step, veto.target())) return veto;
            }
        }
        return null;
    }

    /** What this candidate breaks without a world to read: only the materials a step names itself. */
    static Veto forbidding(List<Veto> vetoes, Opportunity o) {
        return forbidding(null, vetoes, o);
    }

    private static boolean touches(CobbieEntity body, com.rishi.cobbie.action.ActionIntent step, String wanted) {
        if (step == null) return false;
        if (names(step.target(), wanted)) return true;
        if (body == null || body.level() == null) return false;
        if (!ActionVocabulary.MINE.equals(step.action()) && !ActionVocabulary.FARM.equals(step.action())) {
            return false;
        }
        BlockPos pos = new BlockPos(step.x(), step.y(), step.z());
        if (!body.level().isLoaded(pos)) return false;
        String id = BuiltInRegistries.BLOCK.getKey(body.level().getBlockState(pos).getBlock()).toString();
        return names(id, wanted);
    }

    private static boolean sameFamily(String family, Opportunity o) {
        return switch (family) {
            case "mine" -> o.kind() == Opportunity.Kind.MINE && hasStep(o, ActionVocabulary.MINE);
            case "build" -> o.kind() == Opportunity.Kind.BUILD && hasStep(o, ActionVocabulary.PLACE);
            case "fight" -> o.kind() == Opportunity.Kind.FIGHT && hasStep(o, ActionVocabulary.ATTACK);
            case "explore" -> o.kind() == Opportunity.Kind.FIND;
            case "collect" -> o.kind() == Opportunity.Kind.REPLENISH && hasStep(o, ActionVocabulary.COLLECT);
            case "hunt" -> o.kind() == Opportunity.Kind.REPLENISH && hasStep(o, ActionVocabulary.ATTACK);
            case "farm" -> o.kind() == Opportunity.Kind.FARM;
            case "fetch" -> o.kind() == Opportunity.Kind.HELP && hasStep(o, ActionVocabulary.FETCH);
            default -> false;
        };
    }

    private static boolean hasStep(Opportunity o, String action) {
        for (com.rishi.cobbie.action.ActionIntent step : o.steps()) {
            if (action.equals(step.action())) return true;
        }
        return false;
    }

    /**
     * Whether a step's target is the thing the owner named.
     *
     * <p>Textual, against the id the game reported: {@code oak_log} matches {@code minecraft:oak_log},
     * and {@code oak_log} matches {@code oak_logs} because owners say the plural. A name that matches
     * nothing vetos nothing beyond its family, which is the safe direction — the opposite rule would let
     * one misheard word quietly cancel work the owner never mentioned.
     */
    static boolean names(String target, String wanted) {
        if (target == null || wanted == null || wanted.isEmpty()) return false;
        String id = path(target);
        if (id.equals(wanted)) return true;
        return id.equals(wanted + "s") || (id + "s").equals(wanted);
    }

    private static String path(String id) {
        String v = id.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        int colon = v.indexOf(':');
        return colon < 0 ? v : v.substring(colon + 1);
    }

    private static String normalise(String text) {
        String v = text.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        if (v.endsWith("s") && v.length() > 3) v = v.substring(0, v.length() - 1);
        return v;
    }
}
