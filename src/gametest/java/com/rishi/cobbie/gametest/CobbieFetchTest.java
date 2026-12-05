package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.OperationalMemory;
import com.rishi.cobbie.memory.OperationalMemory.Entry;
import com.rishi.cobbie.memory.OperationalMemory.Kind;
import com.rishi.cobbie.memory.WorldMemory;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

/**
 * He brings the owner what he was asked for, and says the true number when he cannot.
 *
 * <p>This is the join the companion was missing: he could remember a chest (0.86.0) and open one (0.83.0),
 * and nothing ever put the two together into "go and get it". Every case here is about the count, because
 * the count is the only claim worth making — a fetch that reports "done" over an empty chest is the whole
 * defect this slice exists to prevent.
 *
 * <p>Four cases, in one world, each one starting from what the last one left:
 * <ol>
 *   <li>a chest with 30 iron and an owner who asks for 16 of them — sixteen in the owner's bag, his own
 *       bag short by sixteen, the chest short by sixteen;</li>
 *   <li>a chest that only holds 5 — he delivers the five and says how many, without inventing the rest;</li>
 *   <li>a memory of 30 over an empty chest — he opens it, finds nothing, and does not claim otherwise;</li>
 *   <li>enough already in his bag — he hands it over without going anywhere.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Fetch}.
 */
public final class CobbieFetchTest implements FabricClientGameTest {

    private static final String IRON = "minecraft:iron_ingot";
    private static final int IN_THE_CHEST = 30;
    private static final int ASKED = 16;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy off");
            CobbieTestSupport.command(server, "cobbie stay");
            CobbieTestSupport.permit(server, "containers", true);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            // Far enough that the errand is a walk there and a walk back, not an arm's reach.
            BlockPos chest = new BlockPos(start.getX() + 10, start.getY() - 1, start.getZ() + 2);
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "setblock " + chest.getX() + " " + chest.getY() + " "
                        + chest.getZ() + " minecraft:chest");
                if (!(s.overworld().getBlockEntity(chest) instanceof net.minecraft.world.Container)) {
                    throw new AssertionError("Setup failed: the square is not a container");
                }
                return null;
            });

            // 1. The chest is known the honest way: he took ten out of it once, and the note says how many
            //    are left. That is the memory the whole slice leans on.
            fillChest(server, chest, IN_THE_CHEST + 10);
            UUID ownerId = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getOwner());
            String takeRefusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .offerPlan("take 10 iron", List.of(new ActionIntent(ActionVocabulary.TAKE, IRON,
                            chest.getX(), chest.getY(), chest.getZ(), "10"))));
            if (takeRefusal != null) throw new AssertionError("The take that seeds the memory was refused: " + takeRefusal);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            if (carried(server) != 10) {
                throw new AssertionError("The seeding take did not happen: he carries " + carried(server)
                        + ". " + CobbieTestSupport.lastReport(server));
            }
            Entry remembered = containerMemory(server, ownerId);
            if (remembered == null || !remembered.fact().equals("holds " + IN_THE_CHEST + " iron_ingot")) {
                throw new AssertionError("The chest is not remembered as holding " + IN_THE_CHEST
                        + ": " + (remembered == null ? "no container memory" : remembered.fact()));
            }
            // Start the errand from empty-handed, which is what the owner's ask assumes.
            server.computeOnServer(s -> {
                boolean gone = CobbieTestSupport.cobbie(s).orElseThrow().consumeItem(IRON, 10);
                if (!gone) throw new AssertionError("Setup: the ten could not be put out of his bag");
                return null;
            });

            // ---- case 1: 30 in the chest, 16 asked for ----
            int ownerBefore = ownerIron(server);
            int chestBefore = chestCount(server, chest);
            String refusal = offer(server, "iron", ASKED);
            if (refusal != null) throw new AssertionError("fetch refused: " + refusal);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            int delivered = ownerIron(server) - ownerBefore;
            int hisBag = carried(server);
            int chestAfter = chestCount(server, chest);
            if (delivered != ASKED || hisBag != 0 || chestAfter != chestBefore - ASKED) {
                throw new AssertionError("Case 1 is not sixteen across: your bag gained " + delivered
                        + ", his bag holds " + hisBag + ", the chest went " + chestBefore + " -> " + chestAfter
                        + ". Plan " + planStatus(server) + ": " + CobbieTestSupport.lastReport(server));
            }
            requireSaid(server, "brought you 16", "Case 1");
            System.out.println("[gametest] fetch 1 ok: 30 in the chest, 16 asked for -> your bag +"
                    + delivered + ", his bag " + hisBag + ", chest " + chestBefore + " -> " + chestAfter);

            // ---- case 2: only five in the chest, sixteen asked for ----
            fillChest(server, chest, 5);
            int ownerBefore2 = ownerIron(server);
            String refusal2 = offer(server, "iron", ASKED);
            if (refusal2 != null) throw new AssertionError("fetch refused: " + refusal2);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            int delivered2 = ownerIron(server) - ownerBefore2;
            if (delivered2 != 5 || carried(server) != 0 || chestCount(server, chest) != 0) {
                throw new AssertionError("Case 2 is not the honest five: your bag gained " + delivered2
                        + ", his bag holds " + carried(server) + ", the chest holds " + chestCount(server, chest)
                        + ". Plan " + planStatus(server) + ": " + CobbieTestSupport.lastReport(server));
            }
            requireSaid(server, "only 5", "Case 2");
            System.out.println("[gametest] fetch 2 ok: 5 in the chest, 16 asked for -> delivered "
                    + delivered2 + " and said so");

            // ---- case 3: the memory says 30, the chest is empty ----
            fillChest(server, chest, IN_THE_CHEST);
            server.computeOnServer(s -> {
                WorldMemory.observeContainer(CobbieTestSupport.cobbie(s).orElseThrow(), chest);
                return null;
            });
            Entry stale = containerMemory(server, ownerId);
            if (stale == null || !stale.fact().equals("holds " + IN_THE_CHEST + " iron_ingot")) {
                throw new AssertionError("Setup: the memory does not say " + IN_THE_CHEST + " before it goes stale: "
                        + (stale == null ? "none" : stale.fact()));
            }
            fillChest(server, chest, 0);
            int ownerBefore3 = ownerIron(server);
            String refusal3 = offer(server, "iron", ASKED);
            if (refusal3 != null) throw new AssertionError("fetch refused: " + refusal3);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            int delivered3 = ownerIron(server) - ownerBefore3;
            String report3 = CobbieTestSupport.lastReport(server);
            if (delivered3 != 0 || carried(server) != 0) {
                throw new AssertionError("Case 3 delivered something out of an empty chest: your bag gained "
                        + delivered3 + ", his bag holds " + carried(server) + ". " + report3);
            }
            if (!"FAILED".equals(planStatus(server))) {
                throw new AssertionError("An errand that found nothing did not end as a failure: "
                        + planStatus(server) + " — " + report3);
            }
            if (!report3.contains("no iron ingot")) {
                throw new AssertionError("He did not say what he found: " + report3);
            }
            if (report3.contains(String.valueOf(IN_THE_CHEST))) {
                throw new AssertionError("He repeated the remembered 30 as if he had seen it: " + report3);
            }
            requireSaid(server, "no iron ingot", "Case 3");
            System.out.println("[gametest] fetch 3 ok: memory said " + IN_THE_CHEST + ", the chest was empty, "
                    + "nothing was delivered and nothing was claimed");

            // ---- case 4: enough already in his bag ----
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.IRON_INGOT, 20));
                return null;
            });
            int ownerBefore4 = ownerIron(server);
            String refusal4 = offer(server, "iron", 8);
            if (refusal4 != null) throw new AssertionError("fetch refused: " + refusal4);
            CobbieTestSupport.awaitPlanSettled(server, 300);
            int delivered4 = ownerIron(server) - ownerBefore4;
            if (delivered4 != 8 || carried(server) != 12) {
                throw new AssertionError("Case 4 did not hand over eight from his own bag: your bag gained "
                        + delivered4 + ", his bag holds " + carried(server) + ". "
                        + CobbieTestSupport.lastReport(server));
            }
            System.out.println("[gametest] fetch 4 ok: 20 already in his bag, 8 asked for -> your bag +"
                    + delivered4 + ", his bag " + carried(server));

            // ---- case 5: the owner says it in chat, with no model in the loop ----
            // Everything above drives the plan the brain would hand the runner. This one is the words
            // themselves: a typed command, matched before the model, ending in four items in the bag.
            fillChest(server, chest, 10);
            server.computeOnServer(s -> {
                boolean gone = CobbieTestSupport.cobbie(s).orElseThrow().consumeItem(IRON, 12);
                if (!gone) throw new AssertionError("Setup: the twelve could not be put out of his bag");
                return null;
            });
            int ownerBefore5 = ownerIron(server);
            int chestBefore5 = chestCount(server, chest);
            context.runOnClient(mc -> mc.getConnection().sendChat("cobbie bring me 4 iron"));
            try {
                server.waitFor(s -> CobbieTestSupport.owner(s).getInventory().countItem(Items.IRON_INGOT)
                        >= ownerBefore5 + 4, 600);
            } catch (Throwable t) {
                throw new AssertionError("'cobbie bring me 4 iron' in chat did not deliver four: he carries "
                        + carried(server) + ", the chest holds " + chestCount(server, chest)
                        + ". " + CobbieTestSupport.lastReport(server), t);
            }
            if (chestCount(server, chest) != chestBefore5 - 4 || carried(server) != 0) {
                throw new AssertionError("The chat errand did not come out of the chest: chest "
                        + chestBefore5 + " -> " + chestCount(server, chest) + ", his bag " + carried(server));
            }
            System.out.println("[gametest] fetch 5 ok: 'bring me 4 iron' typed in chat went to the chest, "
                    + "took four and put them in your bag");

            // ---- case 6: the offer, gated by the same checks the errand will run ----
            // The assessor is allowed to say "I could fetch that"; it is not allowed to decide that he
            // should. What is asserted here is only that the candidate exists when the world says it can,
            // and is gone when the owner is not short any more.
            String offered = offerWhenBuilding(server, chest, 3);
            if (offered == null) {
                throw new AssertionError("A nearly-empty stack on the owner's hand and a remembered chest of it "
                        + "did not produce a fetch offer: " + assessorLine(server));
            }
            String notOffered = offerWhenBuilding(server, chest, 30);
            if (notOffered != null) {
                throw new AssertionError("He offered to fetch a block the owner is not short of: " + notOffered);
            }
            System.out.println("[gametest] fetch 6 ok: offered " + offered + " while the owner held 3, and "
                    + "offered nothing when they held 30");

            System.out.println("[gametest] fetch ok: 30->14 and 16 delivered, then the honest 5, then "
                    + "nothing claimed over an empty chest, then 8 handed over from his own bag, then four "
                    + "from a typed sentence, then the offer gated by the owner's own stock");
        }
    }

    /**
     * What the assessor offers while the owner is "building" with a stack of the planks in the chest.
     *
     * @return the fetch step's description when a fetch offer is on the shortlist, else null
     */
    private static String offerWhenBuilding(TestServerContext server, BlockPos chest, int inHand) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            var owner = CobbieTestSupport.owner(s);
            fillChestIn(s, chest, Items.OAK_PLANKS, 16);
            com.rishi.cobbie.memory.WorldMemory.observeContainer(cobbie, chest);
            owner.getInventory().clearContent();
            owner.getInventory().setSelectedSlot(0);
            owner.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, inHand));
            var list = com.rishi.cobbie.opportunity.OpportunityAssessor.assess(cobbie);
            for (var candidate : list.items()) {
                for (var step : candidate.steps()) {
                    if (ActionVocabulary.FETCH.equals(step.action())
                            && "minecraft:oak_planks".equals(step.target())) {
                        return candidate.kind().label() + ": " + candidate.reason() + " (fetch "
                                + step.target() + " x" + step.data() + ")";
                    }
                }
            }
            return null;
        });
    }

    /** The shortlist as one line, for a failure that has to show what was actually offered. */
    private static String assessorLine(TestServerContext server) {
        return server.computeOnServer(s -> com.rishi.cobbie.opportunity.OpportunityAssessor
                .assess(CobbieTestSupport.cobbie(s).orElseThrow()).describe());
    }

    private static void fillChestIn(MinecraftServer server, BlockPos chest, net.minecraft.world.item.Item item,
            int count) {
        if (!(server.overworld().getBlockEntity(chest) instanceof net.minecraft.world.Container container)) {
            throw new AssertionError("The chest is gone at " + chest);
        }
        for (int i = 0; i < container.getContainerSize(); i++) {
            container.setItem(i, ItemStack.EMPTY);
        }
        int left = count;
        for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
            int stack = Math.min(left, 64);
            container.setItem(i, new ItemStack(item, stack));
            left -= stack;
        }
        container.setChanged();
    }

    private static String offer(TestServerContext server, String words, int count) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("bring me " + count + " " + words,
                        List.of(new ActionIntent(ActionVocabulary.FETCH, words, 0, 0, 0, String.valueOf(count)))));
    }

    private static void fillChest(TestServerContext server, BlockPos chest, int count) {
        server.computeOnServer(s -> {
            if (!(s.overworld().getBlockEntity(chest) instanceof net.minecraft.world.Container container)) {
                throw new AssertionError("The chest is gone at " + chest);
            }
            for (int i = 0; i < container.getContainerSize(); i++) {
                container.setItem(i, ItemStack.EMPTY);
            }
            int left = count;
            for (int i = 0; i < container.getContainerSize() && left > 0; i++) {
                int stack = Math.min(left, 64);
                container.setItem(i, new ItemStack(Items.IRON_INGOT, stack));
                left -= stack;
            }
            container.setChanged();
            return null;
        });
    }

    private static int chestCount(TestServerContext server, BlockPos pos) {
        return server.computeOnServer(s -> {
            if (!(s.overworld().getBlockEntity(pos) instanceof net.minecraft.world.Container container)) return -1;
            int total = 0;
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack stack = container.getItem(i);
                if (!stack.isEmpty() && stack.is(Items.IRON_INGOT)) total += stack.getCount();
            }
            return total;
        });
    }

    private static int carried(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).map(c -> c.countItem(IRON)).orElse(-1));
    }

    private static int ownerIron(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.owner(s).getInventory().countItem(Items.IRON_INGOT));
    }

    private static Entry containerMemory(TestServerContext server, UUID ownerId) {
        return server.computeOnServer(s -> OperationalMemory.entries(ownerId).stream()
                .filter(e -> e.kind() == Kind.CONTAINER).findFirst().orElse(null));
    }

    private static String planStatus(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::lastPlan).map(p -> p.status().toString()).orElse("no plan"));
    }

    /** The count he says has to reach the owner's chat, which is the delivery path a person reads. */
    private static void requireSaid(TestServerContext server, String fragment, String what) {
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s).map(c -> c.saidRecently(fragment))
                    .orElse(false), 100);
        } catch (Throwable t) {
            throw new AssertionError(what + ": he never said \"" + fragment + "\". He said "
                    + server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .map(CobbieEntity::recentLines).map(Object::toString).orElse("nothing")));
        }
    }
}
