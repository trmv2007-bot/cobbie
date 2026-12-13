package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * The knockback he gives and the knockback he receives are the game's, measured against the owner's
 * own swing with the same item.
 *
 * <p>The row called this partial for a sprint bonus. The sprint bonus is real — {@code Player.attack}
 * adds 0.5 when sprinting — but it is not what a companion does: every mob's swing goes through
 * {@code Mob.doHurtTarget}, which calls {@code LivingEntity.getKnockback} (the attack-knockback
 * attribute with the Knockback enchantment's own effect, halved), then
 * {@code causeExtraKnockback}. The ordinary hurt knockback is {@code hurtServer}'s
 * {@code dealDefaultKnockback} at strength 0.4, and it is scaled by the victim's own
 * {@code KNOCKBACK_RESISTANCE}. This class reads all three numbers off the world rather than inventing
 * a displacement.
 *
 * <p>The oracle is the owner standing in the same geometry with the same item and swinging at an
 * identical zombie: the two routes are independent ({@code Player.attack} versus
 * {@code Mob.doHurtTarget}), so agreement is evidence, not the same call twice. The bare-hand case is
 * the default 0.4; the Knockback II case adds the game's own {@code modifyKnockback} figure, halved
 * by {@code getKnockback}; the received case is the same 0.4 against him, and with
 * {@code KNOCKBACK_RESISTANCE} 1.0 the same blow moves him not at all while still costing health.
 *
 * <p>Combat is switched off and the zombies are NoAI so no goal or reflex can move either body
 * between the call and the read; the blow is the game's method in the same tick as the measurement.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Knockback}.
 */
public final class CobbieKnockbackTest implements FabricClientGameTest {

    private record Push(String what, Vec3 velocity, float healthLost) {
        float horizontal() {
            return (float) Math.sqrt(velocity().x * velocity().x + velocity().z * velocity().z);
        }

        String describe() {
            return what + ": delta (" + velocity().x + ", " + velocity().y + ", " + velocity().z
                    + "), " + horizontal() + " blocks/tick horizontal, health lost " + healthLost();
        }
    }

    /** The two written velocities, plus the game's own modifyKnockback answer for his weapon. */
    private record Pair(Push his, Push owner, float knockbackFigure) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");
            // The blow is called directly, so no goal needs the switch on; off keeps every goal and
            // the reflex from moving a body between the call and the read.
            CobbieTestSupport.permit(server, "combat", false);
            CobbieTestSupport.command(server, "gamerule advance_time false");
            CobbieTestSupport.command(server, "gamerule spawn_monsters false");
            CobbieTestSupport.command(server, "time set midnight");
            CobbieTestSupport.command(server, "gamerule natural_health_regeneration false");

            Pair bare = given(server, ItemStack.EMPTY, "bare hand");
            Pair enchanted = given(server, enchanted(server, Items.IRON_SWORD, Enchantments.KNOCKBACK, 2),
                    "iron sword, Knockback II");
            Pair received = received(server, 0.0f, "zombie blow");
            Pair resisted = received(server, 1.0f, "zombie blow, KNOCKBACK_RESISTANCE 1.0");

            checkGiven(bare, "a bare hand");
            checkGiven(enchanted, "Knockback II");
            if (received.his().healthLost() <= 0.0f) {
                throw new AssertionError("the zombie's blow did not land on him: " + received.his().describe());
            }
            if (received.his().velocity().distanceTo(received.owner().velocity()) > 1e-6) {
                throw new AssertionError("the same zombie wrote " + received.his().describe() + " on him and "
                        + received.owner().describe() + " on the owner — the received knockback is not the game's.");
            }
            assertBarePush(received.his(), 0.4f, "being hit");
            if (resisted.his().healthLost() <= 0.0f) {
                throw new AssertionError("with KNOCKBACK_RESISTANCE 1.0 the zombie's blow did not land at all: "
                        + resisted.his().describe());
            }
            if (resisted.his().velocity().length() > 1e-9) {
                throw new AssertionError("with KNOCKBACK_RESISTANCE 1.0 he still moved: " + resisted.his().describe());
            }
            assertBarePush(resisted.owner(), 0.4f, "being hit without resistance");

            System.out.println("[knockback] " + bare.his().describe() + "; the owner's own swing: " + bare.owner().describe());
            System.out.println("[knockback] " + enchanted.his().describe() + "; the owner's own swing: " + enchanted.owner().describe());
            System.out.println("[knockback] the game's modifyKnockback answer for Knockback II was read as "
                    + enchanted.knockbackFigure() + ", and getKnockback halves it: 0.4/2 + "
                    + (enchanted.knockbackFigure() / 2.0f) + " = " + enchanted.his().horizontal()
                    + " blocks/tick");
            System.out.println("[knockback] " + received.his().describe() + "; the owner: " + received.owner().describe());
            System.out.println("[knockback] " + resisted.his().describe() + "; the owner without resistance: "
                    + resisted.owner().describe());
        }
    }

    /** A swing from each side at an identical body in identical geometry, read in the same tick. */
    private static Pair given(TestServerContext server, ItemStack weapon, String what) {
        prepare(server, weapon);
        BlockPos cobbieAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
        BlockPos ownerAt = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
        UUID hisTarget = summon(server, cobbieAt.offset(0, 0, 3), "minecraft:zombie");
        UUID ownerTarget = summon(server, ownerAt.offset(0, 0, 3), "minecraft:zombie");
        CobbieTestSupport.elapsed(server, 10);
        awaitGrounded(server, hisTarget, ownerTarget);
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            Mob hisBody = (Mob) CobbieTestSupport.entity(s, hisTarget);
            Mob ownerBody = (Mob) CobbieTestSupport.entity(s, ownerTarget);
            requireGrounded(hisBody, "his target");
            requireGrounded(ownerBody, "the owner's target");
            // Identical geometry: both attackers face +Z, which is the line to their own body, and
            // both bodies start from rest, so the only difference left is the route.
            cobbie.setYRot(0.0f);
            cobbie.setYHeadRot(0.0f);
            owner.setYRot(0.0f);
            owner.setYHeadRot(0.0f);
            owner.setSprinting(false);
            hisBody.setDeltaMovement(Vec3.ZERO);
            ownerBody.setDeltaMovement(Vec3.ZERO);
            float hisHealth = hisBody.getHealth();
            float ownerHealth = ownerBody.getHealth();
            boolean landedHis = cobbie.doHurtTarget(s.overworld(), hisBody);
            Vec3 fromHis = hisBody.getDeltaMovement();
            float hisLost = hisHealth - hisBody.getHealth();
            owner.resetAttackStrengthTicker();
            owner.attack(ownerBody);
            Vec3 fromOwner = ownerBody.getDeltaMovement();
            float ownerLost = ownerHealth - ownerBody.getHealth();
            if (!landedHis || hisLost <= 0.0f) {
                throw new AssertionError(what + ": his blow did not land; there is no knockback to read");
            }
            ItemStack inHand = cobbie.getMainHandItem();
            float knockbackFigure = inHand.isEmpty() ? 0.0f
                    : EnchantmentHelper.modifyKnockback(s.overworld(), inHand, hisBody,
                            inHand.getDamageSource(cobbie), (float) cobbie.getAttributeValue(Attributes.ATTACK_KNOCKBACK));
            return new Pair(new Push(what + " (his swing)", fromHis, hisLost),
                    new Push(what + " (owner's swing)", fromOwner, ownerLost), knockbackFigure);
        });
    }

    /** The owner's zombie hits him, and an identical one hits the owner, in the same tick. */
    private static Pair received(TestServerContext server, float resistance, String what) {
        prepare(server, ItemStack.EMPTY);
        BlockPos cobbieAt = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
        BlockPos ownerAt = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
        UUID onHim = summon(server, cobbieAt.offset(0, 0, 2), "minecraft:zombie");
        UUID onOwner = summon(server, ownerAt.offset(0, 0, 2), "minecraft:zombie");
        CobbieTestSupport.elapsed(server, 10);
        awaitGrounded(server, onHim, onOwner);
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            Mob hisAttacker = (Mob) CobbieTestSupport.entity(s, onHim);
            Mob ownerAttacker = (Mob) CobbieTestSupport.entity(s, onOwner);
            requireGrounded(hisAttacker, "his attacker");
            requireGrounded(ownerAttacker, "the owner's attacker");
            cobbie.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(resistance);
            if (owner.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) != 0.0) {
                throw new AssertionError("the owner carries a knockback resistance of "
                        + owner.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE)
                        + ", so the two received velocities are not comparable");
            }
            cobbie.setDeltaMovement(Vec3.ZERO);
            owner.setDeltaMovement(Vec3.ZERO);
            cobbie.setHealth(cobbie.getMaxHealth());
            owner.setHealth(owner.getMaxHealth());
            float hisHealth = cobbie.getHealth();
            float ownerHealth = owner.getHealth();
            boolean hitHim = hisAttacker.doHurtTarget(s.overworld(), cobbie);
            Vec3 hisVelocity = cobbie.getDeltaMovement();
            boolean hitOwner = ownerAttacker.doHurtTarget(s.overworld(), owner);
            Vec3 ownerVelocity = owner.getDeltaMovement();
            if (!hitHim || !hitOwner) {
                throw new AssertionError(what + ": the zombie's blow did not land on one of the two bodies");
            }
            return new Pair(new Push(what + " (on him)", hisVelocity, hisHealth - cobbie.getHealth()),
                    new Push(what + " (on the owner)", ownerVelocity, ownerHealth - owner.getHealth()), 0.0f);
        });
    }

    /** The same item on two bodies: the written velocities must agree, not merely both be non-zero. */
    private static void checkGiven(Pair pair, String what) {
        if (pair.his().healthLost() <= 0.0f) {
            throw new AssertionError(what + ": his blow did not land: " + pair.his().describe());
        }
        if (pair.his().velocity().distanceTo(pair.owner().velocity()) > 1e-6) {
            throw new AssertionError(what + ": his swing wrote " + pair.his().describe() + " and the owner's"
                    + " own swing wrote " + pair.owner().describe() + " at the same body in the same geometry");
        }
        // The default hurt knockback is 0.4. A weapon with knockback adds a second call whose strength
        // is getKnockback: the enchantment's own modifyKnockback figure halved. LivingEntity.knockback
        // halves the body's existing horizontal motion when it writes the new push, so the second call
        // turns the first 0.4 into 0.2 and adds the extra.
        float extra = pair.knockbackFigure() / 2.0f;
        float expected = extra == 0.0f ? 0.4f : 0.4f / 2.0f + extra;
        if (Math.abs(pair.his().horizontal() - expected) > 1e-6) {
            throw new AssertionError(what + ": the game's figure is " + expected
                    + " blocks/tick horizontal and the body got " + pair.his().describe());
        }
        if (pair.his().velocity().y < 0.3999 || pair.his().velocity().y > 0.4001) {
            throw new AssertionError(what + ": the game's knockback lifts a grounded body to 0.4 and this"
                    + " body got " + pair.his().describe());
        }
    }

    /** The default hurt knockback: 0.4 written along the line away from the attacker. */
    private static void assertBarePush(Push push, float expectedHorizontal, String what) {
        if (Math.abs(push.horizontal() - expectedHorizontal) > 1e-6) {
            throw new AssertionError(what + ": the game's default knockback is " + expectedHorizontal
                    + " blocks/tick and the body got " + push.describe());
        }
    }

    /**
     * The two compare bodies have to have landed: the game's vertical rule is min(0.4, ...) only for a
     * grounded body and the old velocity otherwise. Ten ticks is normally enough; this waits up to a
     * hundred and, on a timeout, prints where each body is and what it is standing on.
     */
    private static void awaitGrounded(TestServerContext server, UUID... ids) {
        try {
            server.waitFor(s -> {
                for (UUID id : ids) {
                    Entity e = CobbieTestSupport.entity(s, id);
                    if (!(e instanceof Mob mob) || !mob.onGround()) return false;
                }
                return true;
            }, 100);
        } catch (Throwable t) {
            throw new AssertionError("a compare body never landed: " + where(server, ids), t);
        }
    }

    private static String where(TestServerContext server, UUID... ids) {
        return server.computeOnServer(s -> {
            StringBuilder sb = new StringBuilder();
            for (UUID id : ids) {
                Entity e = CobbieTestSupport.entity(s, id);
                if (e == null) {
                    sb.append(id).append("=gone; ");
                    continue;
                }
                sb.append(id).append(" at ").append(e.position())
                        .append(" onGround=").append(e.onGround())
                        .append(" in=").append(s.overworld().getBlockState(e.blockPosition()))
                        .append(" below=").append(s.overworld().getBlockState(e.blockPosition().below()))
                        .append("; ");
            }
            return sb.toString();
        });
    }

    private static void requireGrounded(Mob body, String who) {
        if (body == null || !body.isAlive()) {
            throw new AssertionError(who + " vanished before the measurement");
        }
        if (!body.onGround()) {
            throw new AssertionError(who + " is not on the ground, so the game's own vertical knockback rule"
                    + " would be a different one; the case needs both bodies grounded");
        }
    }

    /** Both bodies at their sites, empty-handed, clean of the last case's mobs, resistance back to 0. */
    private static void prepare(TestServerContext server, ItemStack weapon) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ServerPlayer owner = CobbieTestSupport.owner(s);
            cobbie.cancelTask("the next knockback case");
            cobbie.interrupt();
            cobbie.setTarget(null);
            cobbie.getNavigation().stop();
            cobbie.setHealth(cobbie.getMaxHealth());
            cobbie.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.0);
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, weapon.isEmpty() ? ItemStack.EMPTY : weapon.copy());
            cobbie.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            owner.setItemInHand(InteractionHand.MAIN_HAND, weapon.isEmpty() ? ItemStack.EMPTY : weapon.copy());
            owner.setHealth(owner.getMaxHealth());
            owner.setSprinting(false);
            BlockPos anchor = owner.blockPosition();
            for (Entity e : s.overworld().getEntitiesOfClass(Entity.class, new AABB(anchor).inflate(64),
                    e -> e instanceof Mob && !(e instanceof CobbieEntity))) {
                e.discard();
            }
            // Both bodies pinned to block centres: the default push is the normalised line between
            // them, so a fraction of a block in the owner's stance would make the two vectors differ
            // for a reason that is not the swing.
            owner.teleportTo(s.overworld(), anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5,
                    java.util.Set.of(), 0.0f, 0.0f, true);
            BlockPos far = anchor.offset(-24, 0, 0);
            cobbie.teleportTo(s.overworld(), far.getX() + 0.5, far.getY(), far.getZ() + 0.5,
                    java.util.Set.of(), 0.0f, 0.0f, true);
            cobbie.setYRot(0.0f);
            cobbie.setYHeadRot(0.0f);
            cobbie.setDeltaMovement(Vec3.ZERO);
            owner.setDeltaMovement(Vec3.ZERO);
            owner.setYRot(0.0f);
            owner.setYHeadRot(0.0f);
            return null;
        });
        // Long enough for both bodies to be back on the ground and for a victim's ten-tick hurt
        // window from the previous case to clear; a blow swallowed by that window would measure nothing.
        CobbieTestSupport.elapsed(server, 20);
    }

    private static UUID summon(TestServerContext server, BlockPos at, String type) {
        // The terrain height, not the attacker's block Y: a body summoned a block above the ground
        // spends its first ticks falling.
        int y = server.computeOnServer(s -> s.overworld().getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ()));
        // No NoAI in the summon: LivingEntity.aiStep only runs travel for an effective AI, so a body
        // summoned with NoAI never lands and onGround stays false — and the game's vertical rule is
        // min(0.4, ...) for a grounded body and the old velocity otherwise. Let the game land it, then
        // freeze it and pin it to the exact centre: the flag the game wrote is the one the rule reads.
        String command = "summon " + type + " " + (at.getX() + 0.5) + " " + y + " " + (at.getZ() + 0.5);
        UUID id = CobbieTestSupport.summonNew(server, command, Zombie.class, at);
        try {
            server.waitFor(s -> {
                Entity e = CobbieTestSupport.entity(s, id);
                return e instanceof Mob mob && mob.onGround();
            }, 40);
        } catch (Throwable t) {
            throw new AssertionError("the compare body never landed at " + at + ": " + where(server, id), t);
        }
        server.computeOnServer(s -> {
            Entity e = CobbieTestSupport.entity(s, id);
            if (!(e instanceof Mob mob)) throw new AssertionError("the compare body vanished after landing");
            mob.setNoAi(true);
            mob.setTarget(null);
            mob.getNavigation().stop();
            mob.setDeltaMovement(Vec3.ZERO);
            mob.setPos(at.getX() + 0.5, y, at.getZ() + 0.5);
            // A zombie's own spawn adds a random 0-0.05 knockback resistance
            // (Zombie.handleAttributes, RANDOM_SPAWN_BONUS_ID). It is zeroed so the velocity this
            // case reads is the swing's; the number is otherwise a different one per body and two
            // identical swings would never agree.
            var resistance = mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (resistance != null) resistance.setBaseValue(-resistance.getValue());
            return null;
        });
        return id;
    }

    private static ItemStack enchanted(TestServerContext server, net.minecraft.world.item.Item item,
                                       ResourceKey<Enchantment> enchantment, int level) {
        return server.computeOnServer(s -> {
            ItemStack stack = new ItemStack(item);
            ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
            mutable.set(holder(s, enchantment), level);
            stack.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
            return stack;
        });
    }

    private static Holder<Enchantment> holder(MinecraftServer server, ResourceKey<Enchantment> key) {
        return server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }
}
