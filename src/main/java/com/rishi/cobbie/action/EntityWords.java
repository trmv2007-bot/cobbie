package com.rishi.cobbie.action;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What the owner called a creature, read the way {@link BlockWords} reads a block kind.
 *
 * <p>A scan names what to look for, and a person naming a creature says "cow", "mobs", "the hostile
 * ones" or nothing at all. The collective words are the whole vocabulary this class owns: "any mob"
 * and "the monsters" are a question about a group, and either group is a question the game answers
 * with the same entity query. A single named creature is not decided here — {@link #named} hands the
 * words to {@link ItemWords}, which is the same resolver that turns "iron" into an ingot, so one set
 * of naming rules covers what he can hold and what he can see. There is no table of mob ids.
 *
 * <p>Pure on purpose: the registry's ids are passed in, so the unit tier holds this still without a
 * game.
 */
public final class EntityWords {

    /** Words for "whatever is alive", singular only — plurals are taken out before they are compared. */
    private static final Set<String> ANY = Set.of(
            "mob", "creature", "animal", "entity", "thing", "life", "anything", "everything", "something");

    /** Words for "the ones that would hurt me". */
    private static final Set<String> HOSTILE = Set.of(
            "hostile", "monster", "danger", "dangerous", "enemy", "threat", "predator");

    /** Filling words that say nothing about a kind: "the hostile mobs", "any creature". */
    private static final Set<String> FILLER = Set.of(
            "the", "a", "an", "any", "some", "all", "my", "your", "of", "those", "that", "this", "these", "it");

    private EntityWords() {}

    /** True when the words mean "any creature at all". */
    public static boolean any(String words) {
        Set<String> tokens = tokens(words);
        return !tokens.isEmpty() && ANY.containsAll(tokens);
    }

    /** True when the words mean "the ones that would hurt me" — "hostile mobs" counts. */
    public static boolean hostile(String words) {
        Set<String> tokens = tokens(words);
        if (tokens.isEmpty()) return false;
        for (String token : tokens) {
            if (HOSTILE.contains(token)) return true;
        }
        return false;
    }

    /**
     * The one kind of creature the words name, out of the ids offered, or null when they name none or
     * several equally.
     */
    public static String named(String words, Collection<String> ids) {
        if (words == null || words.isBlank() || ids == null || ids.isEmpty()) return null;
        if (any(words) || hostile(words)) return null;
        // "the husk" is "husk": the words that say nothing about a kind come out, and what is left is
        // the registry name a person would have typed. The resolution itself is ItemWords', so a
        // plural or a two-word name ("zombie villager") resolves exactly as it does for an item.
        StringBuilder name = new StringBuilder();
        for (String token : tokens(words)) {
            if (name.length() > 0) name.append('_');
            name.append(token);
        }
        return name.length() == 0 ? null : ItemWords.resolve(name.toString(), ids).id();
    }

    private static Set<String> tokens(String words) {
        Set<String> out = new LinkedHashSet<>();
        String normalised = ItemWords.normalise(words);
        if (normalised.isEmpty()) return out;
        for (String word : normalised.toLowerCase(Locale.ROOT).split("_")) {
            String singular = ItemWords.singular(word);
            if (singular.isBlank() || FILLER.contains(singular)) continue;
            out.add(singular);
        }
        return out;
    }
}
