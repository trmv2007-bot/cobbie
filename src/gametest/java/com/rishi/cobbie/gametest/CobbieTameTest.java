package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.feline.Cat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

/**
 * A cat tamed by the game's own roll, with the outcome spoken.
 *
 * <p>A tame is a chance, not a command: {@code Cat.mobInteract} spends one fish and lets
 * {@code tryToTame} roll one in three. The class hands him more fish than the odds need, calls the
 * verb, and requires the cat's own {@code isTame} — never a success summary — plus an owner that is
 * Cobbie rather than the actor who rolled it. The sentence the owner hears names how many fish the
 * roll took, because "I tamed the cat" after one fish out of three is the small lie that teaches an
 * owner not to trust the next one.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Tame}.
 */
public final class CobbieTameTest implements FabricClientGameTest {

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
            UUID catId = server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.COD, 48));
                Cat cat = new Cat(EntityTypes.CAT, s.overworld());
                cat.setPos(base.getX() + 2.0, base.getY(), base.getZ() + 0.5);
                // The fixture stands still; whether the roll is a chance is the point, not the cat's wandering.
                cat.setNoAi(true);
                cat.setPersistenceRequired();
                s.overworld().addFreshEntity(cat);
                return cat.getUUID();
            });

            boolean tamed = false;
            String lastRefusal = null;
            for (int round = 0; round < 4 && !tamed; round++) {
                lastRefusal = tame(server, "16");
                if (lastRefusal != null) throw new AssertionError("tame refused outright: " + lastRefusal);
                CobbieTestSupport.awaitPlanSettled(server, 600);
                tamed = server.computeOnServer(s -> {
                    Cat cat = cat(s, catId);
                    return cat != null && cat.isTame();
                });
            }
            if (!tamed) {
                throw new AssertionError("The cat is still wild after four handfuls of fish: "
                        + CobbieTestSupport.lastReport(server));
            }
            boolean mine = server.computeOnServer(s -> {
                Cat cat = cat(s, catId);
                return cat != null && cat.isTame() && cat.isOwnedBy(CobbieTestSupport.cobbie(s).orElseThrow());
            });
            if (!mine) {
                throw new AssertionError("The cat tamed to someone other than Cobbie: "
                        + CobbieTestSupport.lastReport(server));
            }
            int fish = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .countItem("minecraft:cod"));
            if (fish >= 48) {
                throw new AssertionError("The cat is tame and no fish was spent: " + fish + " cod left");
            }
            String report = CobbieTestSupport.lastReport(server);
            if (!report.contains("the game said yes after")) {
                throw new AssertionError("The report does not name the roll that tamed it: " + report);
            }

            System.out.println("[gametest] tame ok: the cat's own isTame is true and its owner is Cobbie; "
                    + (48 - fish) + " cod went into the game's roll; report: " + report);
        }
    }

    private static String tame(TestServerContext server, String fish) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().offerPlan(
                "tame that cat",
                List.of(new ActionIntent(ActionVocabulary.TAME, "cat", 0, 0, 0, fish))));
    }

    private static Cat cat(net.minecraft.server.MinecraftServer server, UUID id) {
        var entity = server.overworld().getEntity(id);
        return entity instanceof Cat cat ? cat : null;
    }
}
