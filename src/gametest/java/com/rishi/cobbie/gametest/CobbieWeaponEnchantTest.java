package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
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
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.UUID;

/**
 * The enchantment on the weapon he raises is the game's number, not a table of ours.
 *
 * <p>The row this class answers claimed the damage already ran inside {@code Mob.doHurtTarget} and
 * only the weapon <em>choice</em> ignored the enchantment. The first half was right: the jar's
 * {@code doHurtTarget} reads {@code ATTACK_DAMAGE}, hands the held stack to
 * {@code EnchantmentHelper.modifyDamage}, adds {@code Item.getAttackDamageBonus}, and only then calls
 * {@code hurtServer}. The second half was a real gap and is closed with the same figure: a candidate
 * weapon is now ranked by {@code EnchantmentHelper.modifyDamage} against the body he is about to hit.
 *
 * <p>Each case calls the game's own blow on a body his swing could reach (in the item's attack range,
 * with line of sight) and compares the health the body lost with the two calls the game makes inside
 * that method. The target's armour is zeroed so the number read is the swing's and not the armour
 * curve; its health is full and its hurt window clear, because a second hit inside the game's ten
 * ticks is a hit the game throws away.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=WeaponEnchant}.
 */
public final class CobbieWeaponEnchantTest implements FabricClientGameTest {

    /** One blow: the game's own answer and what the world actually lost. */
    private record Hit(String what, int level, float attribute, float gameDamage, float drop, boolean landed) {
        String describe() {
            return what + " [component level " + level + "]: attribute " + attribute
                    + ", the game's answer " + gameDamage + ", health lost " + drop;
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
            // Midnight and pinned: a zombie burning in daylight loses health to a fire tick that is
            // not the swing, which is the one number this measurement cannot have inside it.
            CobbieTestSupport.command(server, "gamerule advance_time false");
            CobbieTestSupport.command(server, "gamerule spawn_monsters false");
            CobbieTestSupport.command(server, "time set midnight");
            CobbieTestSupport.command(server, "effect give @p minecraft:resistance 1200 4 true");

            ItemStack plainSword = new ItemStack(Items.DIAMOND_SWORD);
            ItemStack sharpSword = enchanted(server, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5);
            ItemStack smiteSword = enchanted(server, Items.DIAMOND_SWORD, Enchantments.SMITE, 5);

            Hit plain = hit(server, plainSword, null, Zombie.class, "minecraft:zombie", "plain diamond sword on a zombie");
            Hit sharp = hit(server, sharpSword, Enchantments.SHARPNESS, Zombie.class, "minecraft:zombie",
                    "Sharpness V diamond sword on a zombie");
            Hit smite = hit(server, smiteSword, Enchantments.SMITE, Zombie.class, "minecraft:zombie",
                    "Smite V diamond sword on a zombie (undead)");
            Hit smiteOnSpider = hit(server, smiteSword, Enchantments.SMITE, Spider.class, "minecraft:spider",
                    "Smite V diamond sword on a spider (not undead)");

            for (Hit hit : List.of(plain, sharp, smite, smiteOnSpider)) {
                if (!hit.landed()) {
                    throw new AssertionError(hit.what() + ": the game's blow did not land (" + hit.describe()
                            + ") — there is no damage number to compare");
                }
                if (Math.abs(hit.drop() - hit.gameDamage()) > 1e-4f) {
                    throw new AssertionError(hit.what() + ": the game's own answer is " + hit.gameDamage()
                            + " and the body lost " + hit.drop() + " (" + hit.describe()
                            + "). The enchantment is not the one deciding the damage.");
                }
                System.out.println("[weapon-enchant] " + hit.describe());
            }

            if (plain.level() != 0) {
                throw new AssertionError("the control sword carries an enchantment: " + plain.describe());
            }
            if (sharp.level() != 5) {
                throw new AssertionError("the Sharpness sword does not read as level 5 off its own component"
                        + " data: " + sharp.describe());
            }
            if (Math.abs(plain.drop() - plain.attribute()) > 1e-4f) {
                throw new AssertionError("an unenchanted sword dealt " + plain.drop() + " where its attribute"
                        + " is " + plain.attribute() + " — a bonus appeared from nowhere (" + plain.describe() + ")");
            }
            if (!(sharp.drop() > plain.drop())) {
                throw new AssertionError("Sharpness V cost the same health as a bare sword of the same base"
                        + " damage (" + sharp.describe() + " against " + plain.describe() + ")");
            }
            if (!(smite.drop() > sharp.drop())) {
                throw new AssertionError("Smite V on an undead body did not beat Sharpness V on the same"
                        + " body (" + smite.describe() + " against " + sharp.describe() + ")");
            }
            if (Math.abs(smiteOnSpider.drop() - plain.drop()) > 1e-4f) {
                throw new AssertionError("Smite V added damage against a spider, which is not undead: "
                        + smiteOnSpider.describe() + " against a bare sword's " + plain.drop()
                        + ". The requirement is the target's, and it was not applied.");
            }
            System.out.println("[weapon-enchant] Sharpness V added " + (sharp.drop() - plain.drop())
                    + " health of damage over the bare sword; Smite V added " + (smite.drop() - plain.drop())
                    + " against the undead and " + (smiteOnSpider.drop() - plain.drop()) + " against a spider");

            ItemStack sharpIron = enchanted(server, Items.IRON_SWORD, Enchantments.SHARPNESS, 5);
            choiceCase(server, sharpIron, plainSword);
        }
    }

    /**
     * The choice half: a Sharpness V iron sword and an unenchanted diamond sword in the bag, and a
     * zombie to fight. The game says the enchanted iron is worth more against that body, so the iron
     * is the one in his hand when he engages; before 0.129.0 the base figures tied him to the diamond.
     */
    private static void choiceCase(TestServerContext server, ItemStack sharpIron, ItemStack bareDiamond) {
        UUID target = prepare(server, ItemStack.EMPTY, Zombie.class, "minecraft:zombie");
        CobbieTestSupport.elapsed(server, 2);
        BlockPos spot = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(bareDiamond.copy());
            cobbie.addItem(sharpIron.copy());
            Mob zombie = (Mob) CobbieTestSupport.entity(s, target);
            return zombie.blockPosition();
        });
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "attack the zombie", List.of(new ActionIntent(ActionVocabulary.ATTACK, "minecraft:zombie",
                        spot.getX(), spot.getY(), spot.getZ(), ""))));
        if (refusal != null) throw new AssertionError("the attack was refused before it started: " + refusal);
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                Entity zombie = CobbieTestSupport.entity(s, target);
                return !cobbie.getMainHandItem().isEmpty() || zombie == null || !zombie.isAlive();
            }, 300);
        } catch (Throwable t) {
            throw new AssertionError("he never raised a weapon; it reports " + CobbieTestSupport.lastReport(server), t);
        }
        ItemStack held = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getMainHandItem().copy());
        if (!held.is(Items.IRON_SWORD)) {
            throw new AssertionError("with an unenchanted diamond sword (base 6) and a Sharpness V iron sword"
                    + " (base 5, +3 against a body) in his bag, he fought with "
                    + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(held.getItem())
                    + " — the enchanted figure is the better weapon and it did not decide the choice");
        }
        int level = server.computeOnServer(s -> EnchantmentHelper.getItemEnchantmentLevel(
                holder(s, Enchantments.SHARPNESS), CobbieTestSupport.cobbie(s).orElseThrow().getMainHandItem()));
        if (level != 5) {
            throw new AssertionError("the raised iron sword does not carry Sharpness V (level " + level + ")");
        }
        System.out.println("[weapon-enchant] choice: Sharpness V iron sword (level " + level
                + ") was raised over an unenchanted diamond sword, because the game's enchanted figure"
                + " against the target is higher");
    }

    // ---- the game's blow, with the body prepared for one clean number ----

    private static Hit hit(TestServerContext server, ItemStack stack, ResourceKey<Enchantment> enchantment,
                           Class<? extends Mob> type, String summon, String what) {
        UUID target = prepare(server, stack, type, summon);
        // Equipment modifiers reach the attribute map on the next tick, so a read in the same tick
        // answers the bare body's 1.0 and every weapon looks identical.
        CobbieTestSupport.elapsed(server, 2);
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Mob body = type.cast(CobbieTestSupport.entity(s, target));
            if (body == null || !body.isAlive()) {
                throw new AssertionError(what + ": the target vanished before the blow");
            }
            stripArmour(body);
            body.setHealth(body.getMaxHealth());
            ItemStack weapon = cobbie.getMainHandItem().copy();
            if (weapon.isEmpty()) throw new AssertionError(what + ": nothing is in his hand");
            float attribute = (float) cobbie.getAttributeValue(Attributes.ATTACK_DAMAGE);
            float itemDamage = itemDamage(weapon);
            if (Math.abs(attribute - (1.0f + itemDamage)) > 1e-4f) {
                throw new AssertionError(what + ": the game's ATTACK_DAMAGE is " + attribute
                        + " but the item carries " + itemDamage + " and a body's base is 1.0 — the hand's"
                        + " modifier did not reach the attribute, so the blow would be measured against a"
                        + " number the swing does not use");
            }
            if (!cobbie.getAttackRangeWith(weapon).isInRange(cobbie, body.getBoundingBox(), 0.0)
                    || !cobbie.hasLineOfSight(body)) {
                throw new AssertionError(what + ": the body is not where a swing could reach it, so this"
                        + " would be a blow only a direct call can land");
            }
            var source = weapon.getDamageSource(cobbie);
            float modified = EnchantmentHelper.modifyDamage(s.overworld(), weapon, body, source, attribute);
            float gameDamage = modified + weapon.getItem().getAttackDamageBonus(body, modified, source);
            int level = enchantment == null ? 0
                    : EnchantmentHelper.getItemEnchantmentLevel(holder(s, enchantment), weapon);
            float before = body.getHealth();
            boolean landed = cobbie.doHurtTarget(s.overworld(), body);
            float drop = before - body.getHealth();
            return new Hit(what, level, attribute, gameDamage, drop, landed);
        });
    }

    /**
     * Put him back on the arena, empty-handed, and summon one new body. The summon is identified by
     * diffing ids, not by proximity: a helper that matched the nearest zombie has measured the wrong
     * body before, and that reads like a code defect.
     */
    private static UUID prepare(TestServerContext server, ItemStack stack, Class<? extends Mob> type, String summon) {
        BlockPos spot = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.cancelTask("the next weapon case");
            cobbie.interrupt();
            cobbie.setTarget(null);
            cobbie.getNavigation().stop();
            cobbie.setHealth(cobbie.getMaxHealth());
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

    /** The item's own main-hand attack-damage modifier, read from its component data. */
    private static float itemDamage(ItemStack stack) {
        float[] damage = {0.0f};
        stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (modifier.operation() == AttributeModifier.Operation.ADD_VALUE
                    && attribute.value() == Attributes.ATTACK_DAMAGE.value()) {
                damage[0] += (float) modifier.amount();
            }
        });
        return damage[0];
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
