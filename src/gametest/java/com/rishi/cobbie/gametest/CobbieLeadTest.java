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
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

/**
 * One animal on a lead, walked, knotted to a fence, and let go.
 *
 * <p>The lead already worked at 0.21: a cow leashed to Cobbie rather than to the actor, proved by
 * {@code CobbieInteractTest}. What no class proved is the rest of the errand a player runs around a
 * base: the animal follows him N blocks and is still on the lead when he stops; the lead is knotted
 * to a fence with the game's own {@code LeashFenceKnotEntity}; letting go with {@code dropLeash}
 * returns the lead rather than duplicating or losing it; and a lead that comes off on its own is
 * said out loud once instead of a companion walking on with an animal that is no longer attached.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Lead}.
 */
public final class CobbieLeadTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.command(server, "cobbie stay");

            BlockPos base = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos fence = base.offset(7, 0, 0);
            CobbieTestSupport.command(server, "setblock " + fence.getX() + " " + fence.getY() + " "
                    + fence.getZ() + " minecraft:oak_fence");
            UUID cowId = server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.LEAD, 3));
                Cow cow = new Cow(EntityTypes.COW, s.overworld());
                cow.setPos(base.getX() + 2.0, base.getY(), base.getZ() + 0.5);
                s.overworld().addFreshEntity(cow);
                return cow.getUUID();
            });

            // 1. One lead, one animal, and the item is spent.
            String refused = plan(server, ActionVocabulary.LEAD, "cow", 0, 0, 0, "");
            if (refused != null) throw new AssertionError("lead refused outright: " + refused);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            boolean held = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                Cow cow = cow(s, cowId);
                return cow != null && cow.isLeashed() && cow.getLeashHolder() == cobbie;
            });
            if (!held) throw new AssertionError("The cow is not on his lead: " + CobbieTestSupport.lastReport(server));
            int leads = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:lead"));
            if (leads != 2) throw new AssertionError("Putting a lead on spent " + (3 - leads) + " leads");

            // 2. Walk six blocks: the animal is dragged with him and is still on the lead where he stops.
            BlockPos stop = base.offset(5, 0, 0);
            String walkRefused = plan(server, ActionVocabulary.WALK_TO, "", stop.getX(), stop.getY(),
                    stop.getZ(), "");
            if (walkRefused != null) throw new AssertionError("walk-to refused outright: " + walkRefused);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            double[] moved = new double[1];
            try {
                server.waitFor(s -> {
                    CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                    Cow cow = cow(s, cowId);
                    if (cow == null || !cow.isLeashed() || cow.getLeashHolder() != cobbie) return false;
                    // The walk is east: a cow dragged along it gains X, and the leash is still his.
                    moved[0] = cow.getX() - (base.getX() + 2.0);
                    return moved[0] > 2.5 && cow.distanceToSqr(cobbie) < 100.0;
                }, 300);
            } catch (Throwable t) {
                throw new AssertionError("The cow did not follow the lead: it moved "
                        + String.format(java.util.Locale.ROOT, "%.1f", moved[0]) + " blocks. "
                        + CobbieTestSupport.lastReport(server), t);
            }

            // 3. Knot it to the fence: the game's own knot entity becomes the holder.
            String tieRefused = plan(server, ActionVocabulary.TIE, "", fence.getX(), fence.getY(),
                    fence.getZ(), "");
            if (tieRefused != null) throw new AssertionError("tie refused outright: " + tieRefused);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            boolean knotted = server.computeOnServer(s -> {
                Cow cow = cow(s, cowId);
                var knot = net.minecraft.world.entity.decoration.LeashFenceKnotEntity
                        .getKnot(s.overworld(), fence).orElse(null);
                return cow != null && knot != null && cow.getLeashHolder() == knot
                        && knot.blockPosition().equals(fence);
            });
            if (!knotted) {
                throw new AssertionError("The cow is not knotted to the fence: " + CobbieTestSupport.lastReport(server));
            }
            String notLeading = plan(server, ActionVocabulary.RELEASE, "cow", 0, 0, 0, "");
            if (notLeading == null || !notLeading.contains("not leading")) {
                throw new AssertionError("A tied cow was treated as if it were still on his lead: " + notLeading);
            }

            // 4. A second animal: let go properly, and the lead is still exactly one item.
            UUID secondId = server.computeOnServer(s -> {
                BlockPos at = CobbieTestSupport.cobbie(s).orElseThrow().blockPosition().offset(2, 0, 0);
                Cow cow = new Cow(EntityTypes.COW, s.overworld());
                cow.setPos(at.getX(), at.getY(), at.getZ());
                s.overworld().addFreshEntity(cow);
                return cow.getUUID();
            });
            String secondLead = plan(server, ActionVocabulary.LEAD, "cow", 0, 0, 0, "");
            if (secondLead != null) throw new AssertionError("second lead refused outright: " + secondLead);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            String releaseRefused = plan(server, ActionVocabulary.RELEASE, "cow", 0, 0, 0, "");
            if (releaseRefused != null) throw new AssertionError("release refused outright: " + releaseRefused);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            boolean loose = server.computeOnServer(s -> {
                Cow cow = cow(s, secondId);
                return cow != null && !cow.isLeashed();
            });
            if (!loose) throw new AssertionError("The cow is still leashed: " + CobbieTestSupport.lastReport(server));
            int leadItems = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                int inBag = cobbie.countItem("minecraft:lead");
                int onGround = s.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                        cobbie.getBoundingBox().inflate(8),
                        e -> e.getItem().is(Items.LEAD)).stream().mapToInt(e -> e.getItem().getCount()).sum();
                return inBag + onGround;
            });
            if (leadItems != 2) {
                throw new AssertionError("Leads are not conserved: 3 went in, 1 is in the knot, and "
                        + leadItems + " are in his bag or on the ground");
            }

            // 5. A lead that comes off on its own is said once, and nothing claims the animal is attached.
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.LEAD, 1));
                return null;
            });
            String thirdLead = plan(server, ActionVocabulary.LEAD, "cow", 0, 0, 0, "");
            if (thirdLead != null) throw new AssertionError("third lead refused outright: " + thirdLead);
            CobbieTestSupport.awaitPlanSettled(server, 400);
            server.computeOnServer(s -> {
                CobbieEntity cobbie = cobbie(s);
                Cow led = s.overworld().getEntitiesOfClass(Cow.class, cobbie.getBoundingBox().inflate(8))
                        .stream().filter(m -> m.getLeashHolder() == cobbie).findFirst().orElse(null);
                if (led != null) led.removeLeash();
                return null;
            });
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                        .saidRecently("lead came off"), 200);
            } catch (Throwable t) {
                throw new AssertionError("A lead that came off was not said: "
                        + server.computeOnServer(s -> String.valueOf(CobbieTestSupport.cobbie(s)
                                .orElseThrow().recentLines())), t);
            }
            String lostRefusal = plan(server, ActionVocabulary.RELEASE, "cow", 0, 0, 0, "");
            if (lostRefusal == null || !lostRefusal.contains("not leading")) {
                throw new AssertionError("A lost lead was treated as still attached: " + lostRefusal);
            }

            System.out.println("[gametest] lead ok: cow led " + String.format(java.util.Locale.ROOT, "%.1f", moved[0])
                    + " blocks and still leashed; knotted to the fence with the game's knot; a second"
                    + " animal released with the lead conserved; a lead that came off said out loud");
        }
    }

    private static CobbieEntity cobbie(net.minecraft.server.MinecraftServer server) {
        return CobbieTestSupport.cobbie(server).orElseThrow();
    }

    private static Cow cow(net.minecraft.server.MinecraftServer server, UUID id) {
        var entity = server.overworld().getEntity(id);
        return entity instanceof Cow cow ? cow : null;
    }

    private static String plan(TestServerContext server, String verb, String target, int x, int y, int z,
                               String data) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "do the animal work",
                List.of(new ActionIntent(verb, target, x, y, z, data))));
    }
}
