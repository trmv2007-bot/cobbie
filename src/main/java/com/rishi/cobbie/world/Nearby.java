package com.rishi.cobbie.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What is in the rock around him — ore, water, lava, and open space with a roof over it.
 *
 * <p>{@link WorldPerception} answers "what is within arm's reach" with a 7x5x7 box, which is the right
 * size for a prompt and the wrong size for a question: a player asking "is there any ore nearby" means
 * further out than three blocks, and a companion who says no because he only looked at his feet is
 * lying with a straight face. This reads a wider box through the same guard rails — nothing forced,
 * nothing guessed, every number a block the game says is there.
 *
 * <p><b>Only the game's own predicates.</b> An ore is a block whose registry id ends in {@code _ore}
 * (the house rule {@link com.rishi.cobbie.presence.Sight} already uses) or ancient debris; water is a
 * fluid in {@code minecraft:water} on the game's fluid tag; a "covered space" is an air block the
 * game's heightmap says cannot see the sky. No heuristic decides whether a hole in the ground counts as
 * a cave — the heightmap already answers it, and the wording says exactly what was measured.
 *
 * <p><b>Bounded and cheap.</b> {@link #RADIUS} is stated in the answer, so "no ore within 8 blocks" is
 * true and a reader can tell what it does not cover. The scan is a few thousand cached block reads and
 * runs on the server thread only, once per question.
 */
public final class Nearby {

    /** How far out he looks, in blocks. It appears in the sentence, so it is not a hidden constant. */
    public static final int RADIUS = 8;

    /** How far below his feet the scan reaches: ore and tunnels are under you, not above you. */
    private static final int DOWN = 5;

    /** How far above: a cave mouth a few blocks up is still worth seeing. */
    private static final int UP = 2;

    /**
     * One reading of the world around him.
     *
     * @param radius        the box the answer is allowed to claim anything about
     * @param ores          ore block id -> how many, most common first
     * @param oreBlocks     every ore block found, so a count and a list cannot disagree
     * @param nearestOre    straight-line distance to the closest ore, -1 when there is none
     * @param nearestWater  straight-line distance to the closest water, -1 when there is none
     * @param nearestLava   straight-line distance to the closest lava, -1 when there is none
     * @param coveredAir    air blocks the heightmap says cannot see the sky
     * @param underSky      whether the game says he can see the sky from where he stands
     */
    public record Scan(int radius, List<String> ores, int oreBlocks, double nearestOre,
            double nearestWater, double nearestLava, int coveredAir, boolean underSky) {

        public Scan {
            ores = ores == null ? List.of() : List.copyOf(ores);
        }

        /** An empty reading, for a body with no level yet. */
        public static Scan nothing() {
            return new Scan(RADIUS, List.of(), 0, -1, -1, -1, 0, true);
        }
    }

    private Nearby() {}

    public static Scan scan(Level level, BlockPos centre) {
        if (level == null || centre == null) return Scan.nothing();
        try {
            return scanChecked(level, centre);
        } catch (Throwable t) {
            // A question that cannot be answered from the world must fall through to the brain, not
            // take the chat handler down with it.
            return Scan.nothing();
        }
    }

    private static Scan scanChecked(Level level, BlockPos centre) {
        Map<String, Integer> ores = new LinkedHashMap<>();
        int oreBlocks = 0;
        double nearestOre = -1;
        double nearestWater = -1;
        double nearestLava = -1;
        int coveredAir = 0;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                for (int dy = -DOWN; dy <= UP; dy++) {
                    at.set(centre.getX() + dx, centre.getY() + dy, centre.getZ() + dz);
                    if (!level.isLoaded(at)) continue;
                    BlockState state = level.getBlockState(at);
                    if (state == null) continue;
                    double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);

                    String id = null;
                    try {
                        String full = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                        id = full.startsWith("minecraft:") ? full.substring("minecraft:".length()) : full;
                    } catch (Throwable ignored) {
                        // An unregistered block is not an ore and not water; skip it.
                    }
                    if (id != null && (id.endsWith("_ore") || "ancient_debris".equals(id))) {
                        oreBlocks++;
                        ores.merge(id, 1, Integer::sum);
                        if (nearestOre < 0 || distance < nearestOre) nearestOre = distance;
                    }
                    if (!state.getFluidState().isEmpty()
                            && state.getFluidState().getType().is(FluidTags.WATER)) {
                        if (nearestWater < 0 || distance < nearestWater) nearestWater = distance;
                    }
                    if (!state.getFluidState().isEmpty()
                            && state.getFluidState().getType().is(FluidTags.LAVA)) {
                        if (nearestLava < 0 || distance < nearestLava) nearestLava = distance;
                    }
                    if (state.isAir() && !level.canSeeSky(at)) coveredAir++;
                }
            }
        }
        List<Map.Entry<String, Integer>> ranked = new ArrayList<>(ores.entrySet());
        ranked.sort(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue)
                .reversed()
                .thenComparing(Map.Entry::getKey));
        List<String> top = new ArrayList<>(ranked.size());
        for (Map.Entry<String, Integer> entry : ranked) {
            top.add(entry.getValue() + " " + entry.getKey().replace('_', ' '));
        }
        boolean underSky = true;
        try {
            underSky = level.canSeeSky(centre);
        } catch (Throwable ignored) {
            // A level that cannot answer is treated as open sky; the wording stays true either way.
        }
        return new Scan(RADIUS, top, oreBlocks, nearestOre, nearestWater, nearestLava, coveredAir, underSky);
    }
}
