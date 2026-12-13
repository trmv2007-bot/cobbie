package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.AABB;

import java.util.UUID;

/**
 * The mace in his hand smashes with the game's own figure, including the fall bonus the map said a
 * mob could not get.
 *
 * <p>The row claimed the fall-distance bonus lived in {@code Player.attack} and did not apply to him.
 * The jar says otherwise: {@code MaceItem.getAttackDamageBonus(Entity, float, DamageSource)} reads the
 * <em>attacker</em> off the damage source, asks {@code MaceItem.canSmashAttack(attacker)} (fall
 * distance above 1.5 and not fall-flying), and returns 4 per block for the first three, 12 + 2 per
 * block for the next five, and 22 + one per block beyond — and {@code Mob.doHurtTarget} calls
 * {@code Item.getAttackDamageBonus} on every mob swing. This class feeds that method a real falling
 * body and reads the health it cost.
 *
 * <p>What the mob path does <em>not</em> call is {@code ItemStack.postHurtEnemy}, which a player's
 * swing reaches through {@code Player.itemAttackInteraction}: a mob's smash does not reset its fall
 * distance. That is named as the row's remainder rather than invented here.
 *
 * <p>The fall is real: he is put seven blocks above the body and the blow is taken only once
 * {@code canSmashAttack} is true and the body is inside the mace's own attack range. The target has
 * forty health so a bonus above fourteen is not hidden by the twenty-health clamp; a clamped blow
 * would read twenty whatever the bonus was.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Mace}.
 */
public final class CobbieMaceTest implements FabricClientGameTest {

    private record Blow(String what, double fallDistance, boolean smashing, float attribute,
                        float gameDamage, float bonus, float drop, boolean landed) {
        String describe() {
            return what + ": fall " + fallDistance + ", canSmash " + smashing + ", attribute " + attribute
                    + ", the game's answer " + gameDamage + " (fall bonus " + bonus + "), health lost " + drop;
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.permit(server, "combat", true);
            CobbieTestSupport.command(server, "gamerule advance_time false");
            CobbieTestSupport.command(server, "gamerule spawn_monsters false");
            CobbieTestSupport.command(server, "time set midnight");
            CobbieTestSupport.command(server, "effect give @p minecraft:resistance 1200 4 true");

            Blow flat = noFall(server);
            Blow smash = falling(server);

            if (!flat.landed() || !smash.landed()) {
                throw new AssertionError("a mace blow did not land: " + flat.describe() + " / " + smash.describe());
            }
            if (flat.smashing()) {
                throw new AssertionError("the game read a body standing on the ground as smashing: " + flat.describe());
            }
            if (flat.bonus() != 0.0f) {
                throw new AssertionError("a mace swing with no fall carried a bonus of " + flat.bonus()
                        + " (" + flat.describe() + ") — the no-fall figure must be the plain one");
            }
            if (Math.abs(flat.drop() - flat.gameDamage()) > 1e-4f) {
                throw new AssertionError("the plain mace swing: the game's answer is " + flat.gameDamage()
                        + " and the body lost " + flat.drop() + " (" + flat.describe() + ")");
            }
            if (!smash.smashing()) {
                throw new AssertionError("a blow taken on the way down did not read as a smash: " + smash.describe());
            }
            if (!(smash.bonus() > 0.0f)) {
                throw new AssertionError("the smash bonus is " + smash.bonus() + " at fall " + smash.fallDistance()
                        + " (" + smash.describe() + ") — the fall-distance component did not reach the blow");
            }
            if (Math.abs(smash.drop() - smash.gameDamage()) > 1e-4f) {
                throw new AssertionError("the falling smash: the game's answer is " + smash.gameDamage()
                        + " and the body lost " + smash.drop() + " (" + smash.describe()
                        + "). The bonus is not the one deciding the blow.");
            }
            if (!(smash.drop() > flat.drop())) {
                throw new AssertionError("a smash on the way down cost the same health as a flat swing: "
                        + smash.describe() + " against " + flat.describe());
            }
            System.out.println("[mace] a flat swing: " + flat.describe());
            System.out.println("[mace] on the way down: " + smash.describe());
            System.out.println("[mace] the fall added " + (smash.drop() - flat.drop()) + " health of damage;"
                    + " a player's own swing would also reset the fall distance after the hit"
                    + " (MaceItem.postHurtEnemy), and the mob path does not call it");
        }
    }

    /** A mace swing from the ground: the plain attribute figure, no bonus. */
    private static Blow noFall(TestServerContext server) {
        UUID target = prepare(server, new ItemStack(Items.MACE), Zombie.class, "minecraft:zombie");
        CobbieTestSupport.elapsed(server, 2);
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Mob body = (Mob) CobbieTestSupport.entity(s, target);
            if (body == null || !body.isAlive()) throw new AssertionError("the zombie vanished before the plain mace swing");
            stripArmour(body);
            body.setHealth(body.getMaxHealth());
            ItemStack mace = cobbie.getMainHandItem().copy();
            if (!mace.is(Items.MACE)) throw new AssertionError("the mace is not in his hand");
            cobbie.resetFallDistance();
            boolean smashing = MaceItem.canSmashAttack(cobbie);
            float attribute = (float) cobbie.getAttributeValue(Attributes.ATTACK_DAMAGE);
            var source = mace.getDamageSource(cobbie);
            float modified = EnchantmentHelper.modifyDamage(s.overworld(), mace, body, source, attribute);
            float bonus = mace.getItem().getAttackDamageBonus(body, modified, source);
            float before = body.getHealth();
            boolean landed = cobbie.doHurtTarget(s.overworld(), body);
            return new Blow("mace on the ground", cobbie.fallDistance, smashing, attribute,
                    modified + bonus, bonus, before - body.getHealth(), landed);
        });
    }

    /**
     * A mace swing taken on the way down, from a real fall, at the moment the game's own gate says the
     * body is smashing and the mace's own range contains the target.
     */
    private static Blow falling(TestServerContext server) {
        UUID target = prepare(server, new ItemStack(Items.MACE), Zombie.class, "minecraft:zombie");
        CobbieTestSupport.elapsed(server, 2);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Mob body = (Mob) CobbieTestSupport.entity(s, target);
            if (body == null || !body.isAlive()) throw new AssertionError("the zombie vanished before the falling swing");
            // The armour is zeroed for the same reason the flat case zeroes it: the number this case
            // reads is the swing's, and a two-point armour value scales it by 0.984.
            stripArmour(body);
            // Forty health: a twenty-health zombie reads twenty for any bonus above fourteen, which
            // would hide the very number this case exists to read.
            body.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40.0);
            body.setHealth(40.0f);
            BlockPos at = body.blockPosition();
            cobbie.resetFallDistance();
            cobbie.setDeltaMovement(0.0, 0.0, 0.0);
            cobbie.teleportTo(s.overworld(), at.getX() + 0.5, at.getY() + 7.0, at.getZ() + 0.5,
                    java.util.Set.of(), 0.0f, 0.0f, true);
            cobbie.getNavigation().stop();
            cobbie.setTarget(null);
            return null;
        });
        Blow[] taken = {null};
        server.waitFor(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Mob body = (Mob) CobbieTestSupport.entity(s, target);
            if (body == null || !body.isAlive()) return false;
            double above = cobbie.getY() - body.getY();
            if (!MaceItem.canSmashAttack(cobbie) || above > 2.0 || above < 1.0) return false;
            ItemStack mace = cobbie.getMainHandItem().copy();
            if (!mace.is(Items.MACE)) throw new AssertionError("the mace left his hand during the fall");
            if (!cobbie.getAttackRangeWith(mace).isInRange(cobbie, body.getBoundingBox(), 0.0)
                    || !cobbie.hasLineOfSight(body)) {
                throw new AssertionError("the falling blow is outside the mace's own attack range or line of"
                        + " sight, so it is not a blow his swing could land");
            }
            float attribute = (float) cobbie.getAttributeValue(Attributes.ATTACK_DAMAGE);
            var source = mace.getDamageSource(cobbie);
            float modified = EnchantmentHelper.modifyDamage(s.overworld(), mace, body, source, attribute);
            float bonus = mace.getItem().getAttackDamageBonus(body, modified, source);
            float before = body.getHealth();
            boolean landed = cobbie.doHurtTarget(s.overworld(), body);
            taken[0] = new Blow("mace on the way down", cobbie.fallDistance, MaceItem.canSmashAttack(cobbie),
                    attribute, modified + bonus, bonus, before - body.getHealth(), landed);
            return true;
        }, 400);
        if (taken[0] == null) {
            throw new AssertionError("he never took the blow while the game read him as smashing; fall distance"
                    + " ended at " + server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().fallDistance));
        }
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).ifPresent(c -> {
                c.setHealth(c.getMaxHealth());
                c.resetFallDistance();
            });
            return null;
        });
        return taken[0];
    }

    /** Put him on the ground, empty-handed, and summon one new body. */
    private static UUID prepare(TestServerContext server, ItemStack stack, Class<? extends Mob> type, String summon) {
        BlockPos spot = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.cancelTask("the next mace case");
            cobbie.interrupt();
            cobbie.setTarget(null);
            cobbie.getNavigation().stop();
            cobbie.setHealth(cobbie.getMaxHealth());
            cobbie.resetFallDistance();
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            cobbie.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            for (int i = 0; i < cobbie.getInventoryContainer().getContainerSize(); i++) {
                cobbie.getInventoryContainer().setItem(i, ItemStack.EMPTY);
            }
            BlockPos anchor = CobbieTestSupport.owner(s).blockPosition().offset(-2, 0, 0);
            for (Entity e : s.overworld().getEntitiesOfClass(Entity.class, new AABB(anchor).inflate(40),
                    e -> e instanceof Mob && !(e instanceof CobbieEntity))) {
                e.discard();
            }
            cobbie.teleportTo(s.overworld(), anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5,
                    java.util.Set.of(), 0.0f, 0.0f, true);
            cobbie.setYRot(0.0f);
            cobbie.setYHeadRot(0.0f);
            cobbie.setXRot(0.0f);
            if (!stack.isEmpty()) cobbie.setItemInHand(InteractionHand.MAIN_HAND, stack.copy());
            return anchor.offset(0, 0, 2);
        });
        String command = "summon " + summon + " " + (spot.getX() + 0.5) + " " + spot.getY() + " "
                + (spot.getZ() + 0.5) + " {NoAI:1b}";
        CobbieTestSupport.elapsed(server, 2);
        return CobbieTestSupport.summonNew(server, command, type, spot);
    }

    private static void stripArmour(LivingEntity body) {
        var armour = body.getAttribute(Attributes.ARMOR);
        if (armour != null) armour.setBaseValue(0.0);
        var toughness = body.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughness != null) toughness.setBaseValue(0.0);
    }
}
