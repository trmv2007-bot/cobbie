package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.task.TaskPlan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;

import java.util.List;

/**
 * A beacon: refused for a pyramid that is too small, accepted for one the game counts, paid for once,
 * and its effect actually landing on the owner.
 *
 * <p>A beacon is a menu, not a click. The verb builds the real {@code BeaconMenu} over the beacon's
 * own data, puts one payment item from the game's tag in its slot, and calls
 * {@code updateEffects} — so the pyramid level, the legal effect and the charge are the game's. The
 * test proves the three claims that would otherwise be a menu answering "yes": the stored effect
 * read back off the beacon's own NBT, the iron ingot count falling by exactly one, and the owner
 * receiving the effect on the game's next 80-tick beacon tick.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=Redstone}.
 */
public final class CobbieRedstoneBeaconTest implements FabricClientGameTest {

    private static final String INGOT = "minecraft:iron_ingot";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.permit(server, "building", true);

            BlockPos base = server.computeOnServer(s -> cobbie(s).orElseThrow().blockPosition());
            BlockPos beacon = base.offset(0, 0, 6);
            CobbieTestSupport.command(server, "setblock " + beacon.getX() + " " + beacon.getY() + " "
                    + beacon.getZ() + " minecraft:beacon");
            server.computeOnServer(s -> {
                cobbie(s).orElseThrow().addItem(new ItemStack(Items.IRON_INGOT, 4));
                return null;
            });

            // 1. No pyramid: the start gate refuses, and the reason is the level the game reads.
            String refusal = offer(server, beacon, "haste", "primary");
            if (refusal == null) {
                throw new AssertionError("a beacon with no pyramid should be refused before the plan"
                        + " starts, and a plan was offered");
            }
            if (!refusal.contains("pyramid") || !refusal.contains("0 level")) {
                throw new AssertionError("the small-pyramid refusal does not name the pyramid: " + refusal);
            }

            // 2. A 3x3 base: one level, one primary power, one ingot.
            fill(server, beacon.offset(-1, -1, -1), beacon.offset(1, -1, 1));
            awaitLevels(server, beacon, 1, 160);
            int before = ingots(server);
            String started = offer(server, beacon, "haste", "primary");
            if (started != null) throw new AssertionError("the beacon plan was refused: " + started);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            requireCompleted(server, "the level-1 beacon");
            int after = ingots(server);
            if (after != before - 1) {
                throw new AssertionError("the beacon took " + (before - after) + " ingot(s), wanted exactly 1."
                        + " " + CobbieTestSupport.lastReport(server));
            }
            requireReport(server, "haste", "the beacon's report");
            requireReport(server, "1-level", "the beacon's report");
            requireStored(server, beacon, "primary_effect", "haste");

            // 3. The game applies it to a player in range on its own beacon tick.
            awaitOwnerEffect(server, MobEffects.HASTE, 240);

            // 4. A second power at one level: started (the pyramid exists), refused by the game's
            //    validator, and the payment refunded rather than kept.
            int beforeRefusal = ingots(server);
            String secondAtOne = offer(server, beacon, "haste", "secondary");
            if (secondAtOne != null) {
                throw new AssertionError("the secondary plan should start so its run can name the pyramid,"
                        + " and was refused at the gate: " + secondAtOne);
            }
            CobbieTestSupport.awaitPlanSettled(server, 600);
            requireReport(server, "4-level pyramid", "the one-level secondary refusal");
            int afterRefusal = ingots(server);
            if (afterRefusal != beforeRefusal) {
                throw new AssertionError("a refused beacon set spent " + (beforeRefusal - afterRefusal)
                        + " ingot(s); it must refund the payment. " + CobbieTestSupport.lastReport(server));
            }

            // 5. The full four-level pyramid: a second power is legal, and both land on the owner.
            fill(server, beacon.offset(-2, -2, -2), beacon.offset(2, -2, 2));
            fill(server, beacon.offset(-3, -3, -3), beacon.offset(3, -3, 3));
            fill(server, beacon.offset(-4, -4, -4), beacon.offset(4, -4, 4));
            awaitLevels(server, beacon, 4, 240);
            int beforeFull = ingots(server);
            String full = offer(server, beacon, "regeneration", "secondary");
            if (full != null) throw new AssertionError("the full-pyramid plan was refused: " + full);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            requireCompleted(server, "the four-level beacon");
            int afterFull = ingots(server);
            if (afterFull != beforeFull - 1) {
                throw new AssertionError("the four-level beacon took " + (beforeFull - afterFull)
                        + " ingot(s), wanted exactly 1. " + CobbieTestSupport.lastReport(server));
            }
            requireReport(server, "regeneration", "the four-level beacon's report");
            requireReport(server, "4-level", "the four-level beacon's report");
            requireStored(server, beacon, "primary_effect", "haste");
            requireStored(server, beacon, "secondary_effect", "regeneration");
            awaitOwnerEffect(server, MobEffects.REGENERATION, 240);
            if (!server.computeOnServer(s -> CobbieTestSupport.owner(s).hasEffect(MobEffects.HASTE))) {
                throw new AssertionError("the four-level beacon kept regeneration but the owner lost haste");
            }

            // 6. The same power in both slots is the game's upgrade: primary II. A different power
            //    beside the first (regeneration) is level I each, which is what step 5 proved.
            int beforeUpgrade = ingots(server);
            String upgrade = offer(server, beacon, "haste", "secondary");
            if (upgrade != null) throw new AssertionError("the same-power upgrade was refused: " + upgrade);
            CobbieTestSupport.awaitPlanSettled(server, 600);
            requireCompleted(server, "the same-power beacon");
            if (ingots(server) != beforeUpgrade - 1) {
                throw new AssertionError("the same-power beacon charged "
                        + (beforeUpgrade - ingots(server)) + " ingot(s), wanted exactly 1");
            }
            requireStored(server, beacon, "secondary_effect", "haste");
            awaitHasteTwo(server, 240);

            System.out.println("[gametest] beacon ok: no pyramid refused with the level named; a 3x3"
                    + " pyramid took haste and exactly one ingot, and the owner got haste; a second power"
                    + " was refused at one level with the payment refunded; the four-level pyramid took"
                    + " regeneration beside haste, charged one ingot, and the owner got both; the same"
                    + " power in both slots charged one more and raised the owner's haste to II");
        }
    }

    /** Offer one beacon plan; returns the gate's refusal, or null when the plan started. */
    private static String offer(TestServerContext server, BlockPos beacon, String effect, String slot) {
        return server.computeOnServer(s -> cobbie(s).orElseThrow().offerPlan(
                "set the beacon to " + effect + " (" + slot + ")",
                List.of(new ActionIntent(ActionVocabulary.BEACON, effect,
                        beacon.getX(), beacon.getY(), beacon.getZ(), slot))));
    }

    private static void fill(TestServerContext server, BlockPos from, BlockPos to) {
        CobbieTestSupport.command(server, "fill " + from.getX() + " " + from.getY() + " " + from.getZ()
                + " " + to.getX() + " " + to.getY() + " " + to.getZ() + " minecraft:iron_block");
    }

    /** The game measures the pyramid on its own 80-tick beacon tick; poll for its answer. */
    private static void awaitLevels(TestServerContext server, BlockPos beacon, int wanted, int ticks) {
        try {
            server.waitFor(s -> com.rishi.cobbie.station.Beacons.levels(s.overworld(), beacon) >= wanted, ticks);
        } catch (Throwable t) {
            throw new AssertionError("the beacon never reached " + wanted + " level(s); it reads "
                    + server.computeOnServer(s -> com.rishi.cobbie.station.Beacons.levels(s.overworld(), beacon))
                    + " after " + ticks + " ticks", t);
        }
    }

    private static void requireCompleted(TestServerContext server, String what) {
        TaskPlan plan = server.computeOnServer(s -> cobbie(s).orElseThrow().lastPlan());
        if (plan == null || plan.status() != TaskPlan.Status.COMPLETED) {
            throw new AssertionError(what + " did not complete: "
                    + (plan == null ? "no plan" : plan.status() + " :: " + plan.report()));
        }
    }

    private static void requireReport(TestServerContext server, String needle, String what) {
        String report = CobbieTestSupport.lastReport(server);
        if (!report.contains(needle)) {
            throw new AssertionError(what + " does not name " + needle + ": " + report);
        }
    }

    /** The effect the beacon's own saved data holds, read off the block entity, not off the menu. */
    private static void requireStored(TestServerContext server, BlockPos beacon, String key, String effect) {
        String stored = server.computeOnServer(s -> {
            if (!(s.overworld().getBlockEntity(beacon) instanceof BeaconBlockEntity be)) return "no beacon";
            return be.saveWithoutMetadata(s.registryAccess()).getStringOr(key, "none");
        });
        if (!stored.contains(effect)) {
            throw new AssertionError("the beacon's saved " + key + " should name " + effect
                    + " and reads \"" + stored + "\"");
        }
    }

    private static void awaitOwnerEffect(TestServerContext server, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect,
                                         int ticks) {
        try {
            server.waitFor(s -> CobbieTestSupport.owner(s).hasEffect(effect), ticks);
        } catch (Throwable t) {
            throw new AssertionError("the owner never received " + effect
                    + " from the beacon within " + ticks + " ticks. " + CobbieTestSupport.lastReport(server), t);
        }
    }

    private static void awaitHasteTwo(TestServerContext server, int ticks) {
        try {
            server.waitFor(s -> {
                var instance = CobbieTestSupport.owner(s).getEffect(MobEffects.HASTE);
                return instance != null && instance.getAmplifier() >= 1;
            }, ticks);
        } catch (Throwable t) {
            throw new AssertionError("the four-level beacon never raised the owner's haste to II within "
                    + ticks + " ticks", t);
        }
    }

    private static int ingots(TestServerContext server) {
        return server.computeOnServer(s -> cobbie(s).orElseThrow().countItem(INGOT));
    }

    private static java.util.Optional<CobbieEntity> cobbie(MinecraftServer server) {
        return CobbieTestSupport.cobbie(server);
    }
}
