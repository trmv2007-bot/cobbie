package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.opportunity.Opportunity;
import com.rishi.cobbie.opportunity.OpportunityAssessor;
import com.rishi.cobbie.opportunity.Shortlist;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;

/**
 * The last step of the hunting loop: raw meat goes into a furnace, and he eats what comes out.
 *
 * <p>0.89.0 taught him to hunt and stopped there. He would kill a cow, hold raw beef, and starve, because
 * the eating policy spent the raw meat for three points while the furnace would have made eight — and
 * nothing carried the meat to the furnace in the first place. This class proves the loop closes, and it
 * proves it against the game rather than against my arithmetic:
 *
 * <ul>
 *   <li>the furnace's own block entity does the cooking, so the steak appears <b>not before</b> the
 *       smelting time the recipe itself declares, and it is there after it;</li>
 *   <li>the fuel is spent by the game's rule — a coal leaves the fuel slot and the furnace's own
 *       {@code lit} state goes true;</li>
 *   <li>the hunger policy is the one that reaches it: he stands hungry beside raw beef for two seconds
 *       and does <b>not</b> eat it, and the shortlist offers the cook as a {@code replenish};</li>
 *   <li>the food bar then moves by exactly the {@code FOOD} nutrition the cooked item declares;</li>
 *   <li>and with no furnace and no stone he does not pretend to cook: nothing is offered, the kitchen is
 *       empty, and he eats the raw meat rather than wait for a furnace that is not there.</li>
 * </ul>
 *
 * <p>Every number in the assertions is read from the game in this run — the cooking time from the
 * smelting recipe, the nutrition from the item's component, the slots from the furnace's own
 * {@link Container} — so a change to vanilla's figures moves the test with it instead of reddening it.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Cook}.
 */
public final class CobbieCookTest implements FabricClientGameTest {

    private static final int FURNACE_INPUT = 0;
    private static final int FURNACE_FUEL = 1;
    private static final int FURNACE_RESULT = 2;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.NORMAL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.permit(server, "containers", true);
            CobbieTestSupport.permit(server, "crafting", true);
            CobbieTestSupport.permit(server, "building", true);

            cookItInTheFurnaceHeCanSee(context, server);
            withNoFurnaceAndNoStone(server);

            System.out.println("[gametest] cook ok: the beef became steak on the recipe's own clock, the coal"
                    + " burned by the furnace's rule, he ate the steak for its own nutrition, and with no"
                    + " furnace he did not pretend to cook");
        }
    }

    // ------------------------------------------------------------------
    // 1. A furnace is there: cook the beef, then eat the steak
    // ------------------------------------------------------------------

    private void cookItInTheFurnaceHeCanSee(ClientGameTestContext context, TestServerContext server) {
        BlockPos furnace = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.setHunger(6, 0.0f);
            cobbie.addItem(new ItemStack(Items.BEEF, 1));
            cobbie.addItem(new ItemStack(Items.COAL, 1));
            BlockPos site = cobbie.blockPosition().offset(3, 0, 0);
            CobbieTestSupport.command(s, "setblock " + site.getX() + " " + site.getY() + " " + site.getZ()
                    + " minecraft:furnace");
            if (!(s.overworld().getBlockEntity(site) instanceof Container)) {
                throw new AssertionError("Setup failed: no furnace block entity at " + site);
            }
            return site.immutable();
        });

        // The eating policy defers to the furnace. This is the defect the slice exists for: two seconds
        // hungry beside raw beef used to end with the beef eaten for three points.
        CobbieTestSupport.elapsed(server, 40);
        int stillRaw = carried(server, Items.BEEF);
        if (stillRaw != 1) {
            throw new AssertionError("At food 6 with a furnace beside him he ate the raw beef instead of"
                    + " cooking it — he carries " + stillRaw + " raw beef, food " + food(server));
        }

        CobbieEntity.Kitchen kitchen = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().kitchen());
        if (kitchen == null) throw new AssertionError("He has raw beef, coal and a furnace, and no kitchen");
        if (kitchen.building()) {
            throw new AssertionError("He would build a furnace although one stands at "
                    + kitchen.furnace());
        }

        Opportunity cook = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Shortlist list = OpportunityAssessor.assess(cobbie);
            System.out.println("[cook] shortlist: " + list.describe());
            return cookIn(list).orElseThrow(() -> new AssertionError(
                    "No cook was offered beside a furnace: " + list.describe()));
        });
        System.out.println("[cook] offered: " + cook.brief());

        String refused = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().startOpportunity(cook));
        if (refused != null) throw new AssertionError("Starting the cook was refused: " + refused);

        // The game's own clock for this item, read from the smelting recipe in this run.
        int smeltTicks = server.computeOnServer(s -> smeltTime(s, Items.BEEF));
        if (smeltTicks <= 0) throw new AssertionError("The recipe table gives no smelting time for beef");
        int half = Math.max(20, smeltTicks / 2);

        CobbieTestSupport.elapsed(server, half);
        String early = server.computeOnServer(s -> slotLine(s, furnace));
        if (carried(server, Items.COOKED_BEEF) > 0) {
            throw new AssertionError("The steak was out after " + half + " of the recipe's " + smeltTicks
                    + " ticks: " + early);
        }
        if (carried(server, Items.COAL) != 0 || !slot(server, furnace, FURNACE_FUEL).isEmpty()) {
            throw new AssertionError("The coal was not spent on the fire: bag " + carried(server, Items.COAL)
                    + ", furnace " + early);
        }
        boolean lit = server.computeOnServer(s -> isLit(s, furnace));
        if (!lit) {
            throw new AssertionError("The furnace is not lit with fuel in it: " + early);
        }
        System.out.println("[cook] half way (" + half + " of " + smeltTicks + " ticks): " + early
                + ", and he carries no steak yet");

        // The steak does not last: he is hungry at six, so the eating policy takes it within a second of
        // it landing. The clock is therefore watched one tick at a time rather than sampled once at the
        // end, so both halves of the claim are seen — that nothing came out before the recipe's own time,
        // and that a steak did exist before he ate it.
        int nutrition = server.computeOnServer(s -> nutritionOf(Items.COOKED_BEEF));
        int foodBefore = food(server);
        int seenAt = -1;
        int eatenAt = -1;
        for (int t = 1; t <= smeltTicks + 200 && eatenAt < 0; t++) {
            context.waitTicks(1);
            int sinceStart = half + t;   // ticks since the cook started, not since this loop did
            int[] state = server.computeOnServer(s -> new int[]{
                    held(s, Items.COOKED_BEEF), resultSlot(s, furnace)});
            int steakAnywhere = state[0] + state[1];
            if (seenAt < 0 && steakAnywhere > 0) {
                seenAt = sinceStart;
                if (sinceStart < smeltTicks - 5) {
                    throw new AssertionError("The steak came out at tick " + sinceStart + ", before the"
                            + " recipe's own " + smeltTicks + "-tick cooking time");
                }
            }
            if (seenAt > 0 && steakAnywhere == 0) eatenAt = sinceStart;
        }
        if (seenAt < 0) {
            throw new AssertionError("No steak ever appeared within " + (smeltTicks + 200)
                    + " ticks of a " + smeltTicks + "-tick recipe; furnace " + slotsNow(server, furnace)
                    + "; plan " + planReport(server));
        }
        if (seenAt > smeltTicks + 40) {
            throw new AssertionError("The steak took " + seenAt + " ticks for a recipe that says "
                    + smeltTicks);
        }
        int after = food(server);
        if (eatenAt < 0 || carried(server, Items.COOKED_BEEF) != 0) {
            throw new AssertionError("He never ate the steak: food " + foodBefore + " -> " + after
                    + ", he still carries " + carried(server, Items.COOKED_BEEF) + "; plan " + planReport(server));
        }
        if (after - foodBefore != nutrition) {
            throw new AssertionError("Eating the steak moved his food bar by " + (after - foodBefore)
                    + " and the item says " + nutrition);
        }
        System.out.println("[cook] cooked at tick " + seenAt + " of the recipe's own " + smeltTicks
                + ", eaten at tick " + eatenAt + ": food " + foodBefore + " -> " + after
                + ", which is the cooked beef's own " + nutrition + " points");
        System.out.println("[cook] plan: " + planReport(server));
    }

    // ------------------------------------------------------------------
    // 2. No furnace and no stone: he does not pretend to cook
    // ------------------------------------------------------------------

    private void withNoFurnaceAndNoStone(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            // Take every furnace away, and leave him with raw meat and nothing else: no stone, no wood.
            BlockPos feet = cobbie.blockPosition();
            for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-8, -4, -8), feet.offset(8, 4, 8))) {
                if (s.overworld().getBlockState(pos).getBlock() instanceof AbstractFurnaceBlock) {
                    CobbieTestSupport.command(s, "setblock " + pos.getX() + " " + pos.getY() + " "
                            + pos.getZ() + " minecraft:air");
                }
            }
            cobbie.setHunger(6, 0.0f);
            cobbie.addItem(new ItemStack(Items.BEEF, 1));
            return null;
        });

        boolean hungryWithOnlyRaw = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().mayCook());
        if (!hungryWithOnlyRaw) {
            throw new AssertionError("Setup failed: he should be hungry with nothing but raw beef");
        }
        CobbieEntity.Kitchen kitchen = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().kitchen());
        if (kitchen != null) {
            throw new AssertionError("He found a kitchen with no furnace and no stone: " + kitchen);
        }
        String shortlist = server.computeOnServer(s ->
                OpportunityAssessor.assess(CobbieTestSupport.cobbie(s).orElseThrow()).describe());
        boolean offered = server.computeOnServer(s ->
                cookIn(OpportunityAssessor.assess(CobbieTestSupport.cobbie(s).orElseThrow())).isPresent());
        if (offered) {
            throw new AssertionError("A cook was offered with no furnace and no stone: " + shortlist);
        }

        // The honest fallback: raw meat is a meal when it is the only one.
        boolean ate = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().eatSomething());
        if (!ate || carried(server, Items.BEEF) != 0) {
            throw new AssertionError("With no way to cook he neither ate the raw beef nor kept claiming a"
                    + " furnace: ate=" + ate + " beef=" + carried(server, Items.BEEF));
        }
        System.out.println("[cook] no furnace, no stone: no cook offered (" + shortlist
                + "), kitchen=null, and he ate the raw beef rather than starve");
    }

    // ------------------------------------------------------------------
    // Helpers — every figure read from the game
    // ------------------------------------------------------------------

    /** The replenish candidate whose last step is a smelt: the cook, in whatever shape it came. */
    private static java.util.Optional<Opportunity> cookIn(Shortlist list) {
        for (Opportunity candidate : list.items()) {
            boolean smelts = !candidate.steps().isEmpty()
                    && ActionVocabulary.SMELT.equals(candidate.steps().get(candidate.steps().size() - 1).action());
            if (candidate.kind() == Opportunity.Kind.REPLENISH && smelts) return java.util.Optional.of(candidate);
        }
        return java.util.Optional.empty();
    }

    /** The furnace's own cooking time for an item, straight from the smelting recipe table. */
    private static int smeltTime(MinecraftServer server, net.minecraft.world.item.Item item) {
        var level = server.overworld();
        if (!(level.recipeAccess() instanceof RecipeManager manager)) return 0;
        var found = manager.getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(new ItemStack(item, 1)), level);
        return found.map(holder -> holder.value().cookingTime()).orElse(0);
    }

    private static int nutritionOf(net.minecraft.world.item.Item item) {
        FoodProperties food = new ItemStack(item).get(DataComponents.FOOD);
        if (food == null) throw new AssertionError(item + " is not food any more");
        return food.nutrition();
    }

    private static int food(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().foodLevel());
    }

    private static int carried(TestServerContext server, net.minecraft.world.item.Item item) {
        return server.computeOnServer(s -> held(s, item));
    }

    /** How many of an item he carries, asked on the server thread. */
    private static int held(MinecraftServer server, net.minecraft.world.item.Item item) {
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
        return CobbieTestSupport.cobbie(server).orElseThrow().countItem(id);
    }

    /** How many of a furnace's result slot an item there is — the steak between the cook and the eating. */
    private static int resultSlot(MinecraftServer server, BlockPos furnace) {
        if (!(server.overworld().getBlockEntity(furnace) instanceof Container container)) return 0;
        return container.getItem(FURNACE_RESULT).getCount();
    }

    private static String slotsNow(TestServerContext server, BlockPos furnace) {
        return server.computeOnServer(s -> slotLine(s, furnace));
    }

    /** The plan's own account of itself, for a failure that has to say what happened. */
    private static String planReport(TestServerContext server) {
        return server.computeOnServer(s -> {
            var plan = CobbieTestSupport.cobbie(s).orElseThrow().lastPlan();
            return plan == null ? "none" : plan.status() + " — " + plan.report() + " — log: " + plan.log();
        });
    }

    private static ItemStack slot(TestServerContext server, BlockPos furnace, int slot) {
        return server.computeOnServer(s -> {
            if (!(s.overworld().getBlockEntity(furnace) instanceof Container container)) {
                throw new AssertionError("The furnace at " + furnace + " is gone");
            }
            return container.getItem(slot).copy();
        });
    }

    /** What the furnace's own slots hold, as one line, so a failure names what it saw. */
    private static String slotLine(MinecraftServer server, BlockPos furnace) {
        if (!(server.overworld().getBlockEntity(furnace) instanceof Container container)) return "no furnace";
        return "input=" + itemName(container.getItem(FURNACE_INPUT))
                + " fuel=" + itemName(container.getItem(FURNACE_FUEL))
                + " result=" + itemName(container.getItem(FURNACE_RESULT))
                + " lit=" + isLit(server, furnace);
    }

    /** The furnace block's own lit property, which the block entity sets while it burns fuel. */
    private static boolean isLit(MinecraftServer server, BlockPos furnace) {
        return isLit(server.overworld(), furnace);
    }

    private static boolean isLit(net.minecraft.server.level.ServerLevel level, BlockPos furnace) {
        var state = level.getBlockState(furnace);
        if (!(state.getBlock() instanceof AbstractFurnaceBlock)) return false;
        if (!(level.getBlockEntity(furnace) instanceof AbstractFurnaceBlockEntity)) return false;
        return state.getValue(AbstractFurnaceBlock.LIT);
    }

    private static String itemName(ItemStack stack) {
        return stack.isEmpty() ? "empty" : stack.getCount() + "x " + stack.getHoverName().getString();
    }
}
