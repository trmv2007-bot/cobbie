package com.rishi.cobbie.world;

import com.rishi.cobbie.entity.CobbieEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * The living things around him — the nearest mob of any kind, and whether anything hostile is within
 * a stated radius.
 *
 * <p>{@link WorldPerception} already lists entities for the prompt, but at twelve blocks and only as
 * prompt lines. A question is narrower than a prompt: "are there mobs near" wants a count and a
 * distance, and "what is that" wants the one body closest to him. This reads the same world through
 * the same guard rails and answers those two shapes directly.
 *
 * <p><b>The game's own predicates.</b> A mob is an instance of {@link Mob} — not an item on the
 * ground, not an arrow, not the owner. Hostile is {@link Enemy}, the interface every monster
 * implements, plus any mob whose own target is him, which is the pair the prompt already uses. The
 * distance is the game's {@code distanceToSqr} between the two bodies. No table of mob ids decides
 * anything here.
 *
 * <p><b>Bounded and cheap.</b> {@link #RADIUS} is stated in the answer, so "nothing hostile within 16
 * blocks" is a claim with a boundary. One entity query over a box, no block reads, no chunk loads.
 */
public final class Creatures {

    /** How far out he looks, in blocks. It appears in the sentence, so it is not a hidden constant. */
    public static final int RADIUS = 16;

    /**
     * One reading of the creatures around him.
     *
     * @param radius          the distance the answer is allowed to claim anything about
     * @param nearestId       registry id of the closest mob of any kind, "" when there is none
     * @param nearest         straight-line distance to that mob, -1 when there is none
     * @param nearestHostile  whether that closest mob is hostile
     * @param mobs            every mob inside the radius
     * @param hostiles        how many of them are hostile
     * @param nearestHostileDistance  distance to the closest hostile, -1 when there is none
     */
    public record Scan(int radius, String nearestId, double nearest, boolean nearestHostile,
            int mobs, int hostiles, double nearestHostileDistance) {

        /** An empty reading, for a body with no level yet. */
        public static Scan nothing() {
            return new Scan(RADIUS, "", -1, false, 0, 0, -1);
        }
    }

    private Creatures() {}

    public static Scan scan(CobbieEntity body, int radius) {
        if (body == null || body.level() == null) return Scan.nothing();
        try {
            return scanChecked(body, radius);
        } catch (Throwable t) {
            // A question that cannot be answered from the world falls through rather than taking chat down.
            return Scan.nothing();
        }
    }

    public static Scan scan(CobbieEntity body) {
        return scan(body, RADIUS);
    }

    private static Scan scanChecked(CobbieEntity body, int radius) {
        Level level = body.level();
        double limit = (double) radius * radius;
        AABB box = new AABB(body.blockPosition()).inflate(radius + 1.0);
        List<Entity> seen = level.getEntities(body, box,
                candidate -> candidate instanceof Mob mob && !mob.isRemoved() && mob.isAlive());

        int mobs = 0;
        int hostiles = 0;
        String nearestId = "";
        double nearest = -1;
        double nearestSqr = -1;
        boolean nearestHostile = false;
        double nearestHostileDistance = -1;
        for (Entity entity : seen) {
            double distanceSqr = entity.distanceToSqr(body);
            if (distanceSqr > limit) continue;                      // a box is not a radius
            mobs++;
            boolean hostile = isHostile(entity, body);
            if (hostile) {
                hostiles++;
                double distance = Math.sqrt(distanceSqr);
                if (nearestHostileDistance < 0 || distance < nearestHostileDistance) {
                    nearestHostileDistance = distance;
                }
            }
            if (nearestSqr < 0 || distanceSqr < nearestSqr) {
                nearestSqr = distanceSqr;
                nearest = Math.sqrt(distanceSqr);
                nearestId = typeId(entity);
                nearestHostile = hostile;
            }
        }
        return new Scan(radius, nearestId, nearest, nearestHostile, mobs, hostiles, nearestHostileDistance);
    }

    /** The game's answer to "is this dangerous": a monster, or a mob that has decided he is prey. */
    private static boolean isHostile(Entity entity, CobbieEntity body) {
        if (entity instanceof Enemy) return true;
        return entity instanceof Mob mob && mob.getTarget() == body;
    }

    private static String typeId(Entity entity) {
        try {
            return EntityType.getKey(entity.getType()).toString();
        } catch (Throwable t) {
            return entity.getName().getString();
        }
    }
}
