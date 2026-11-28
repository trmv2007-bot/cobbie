package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Real vehicle proof: Cobbie drives and stops through vanilla vehicle behavior. */
public final class CobbieRideTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        boatMountMoveDismount(context);
        boatStopAndTurn(context);
    }

    private void boatMountMoveDismount(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            assertMounted(server, fixture.boat());

            Vec3 before = position(server, fixture.boat());
            BlockPos destination = fixture.anchor().offset(6, 0, 0);
            offer(server, "drive east across the water", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", destination.getX(), destination.getY(),
                    destination.getZ(), ""));
            Vec3 after = position(server, fixture.boat());

            if (horizontalDistance(before, after) < 4.0) {
                throw new AssertionError("Cobbie asked the boat to drive but it moved only "
                        + horizontalDistance(before, after) + " blocks: " + before + " -> " + after);
            }
            assertMounted(server, fixture.boat());

            offer(server, "get out of the boat",
                    new ActionIntent(ActionVocabulary.DISMOUNT, "boat", 0, 0, 0, ""));
            assertDismounted(server, fixture.boat());

            System.out.println("[gametest] boat ok: mounted, self-drove "
                    + String.format("%.1f", horizontalDistance(before, after))
                    + " blocks, and dismounted through vanilla placement");
        }
    }

    private void boatStopAndTurn(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            BlockPos far = fixture.anchor().offset(14, 0, 0);
            long driveId = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""), false);
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The boat never reached driving speed", failure);
            }

            long stopId = startPlan(server, "stop the boat", new ActionIntent(
                    ActionVocabulary.STOP_VEHICLE, "boat", 0, 0, 0, ""), true);
            awaitPlan(server, stopId, 200);
            assertPlanCompleted(server, stopId);

            String oldDrive = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(driveId).status().name());
            if (!"CANCELLED".equals(oldDrive)) {
                throw new AssertionError("A stop command left the old drive able to resume: " + oldDrive);
            }

            Vec3 stoppedAt = position(server, fixture.boat());
            context.waitTicks(20);
            Vec3 stillAt = position(server, fixture.boat());
            if (horizontalDistance(stoppedAt, stillAt) > 0.2
                    || velocity(server, fixture.boat()).horizontalDistance() > 0.01) {
                throw new AssertionError("The stop command did not hold the boat still: "
                        + stoppedAt + " -> " + stillAt + ", velocity "
                        + velocity(server, fixture.boat()));
            }
            assertMounted(server, fixture.boat());

            float yawBefore = yaw(server, fixture.boat());
            BlockPos north = new BlockPos((int) Math.floor(stillAt.x),
                    (int) Math.floor(stillAt.y), (int) Math.floor(stillAt.z) - 6);
            offer(server, "drive north", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", north.getX(), north.getY(), north.getZ(), ""));
            Vec3 northAt = position(server, fixture.boat());
            float yawAfter = yaw(server, fixture.boat());
            float turned = Math.abs(net.minecraft.util.Mth.wrapDegrees(yawAfter - yawBefore));

            if (northAt.z > stillAt.z - 3.0 || turned < 45.0f) {
                throw new AssertionError("The boat did not turn and drive north: z "
                        + stillAt.z + " -> " + northAt.z + ", yaw " + yawBefore + " -> " + yawAfter);
            }
            assertMounted(server, fixture.boat());

            System.out.println("[gametest] boat ok: urgent stop held position, then turned "
                    + String.format("%.0f", turned) + " degrees and drove north");
        }
    }

    private record BoatFixture(Entity boat, BlockPos anchor) {}

    private static TestSingleplayerContext createVehicleWorld(ClientGameTestContext context) {
        return context.worldBuilder()
                .setUseConsistentSettings(true)
                .adjustSettings(state -> {
                    state.getNormalPresetList().stream()
                            .filter(e -> e.preset().unwrapKey().map(WorldPresets.FLAT::equals).orElse(false))
                            .findFirst()
                            .ifPresent(state::setWorldType);
                    state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
                    state.setDifficulty(Difficulty.PEACEFUL);
                    state.setAllowCommands(true);

                    WorldCreationContext settings = state.getSettings();
                    state.setSettings(new WorldCreationContext(
                            settings.options(),
                            settings.datapackDimensions(),
                            settings.selectedDimensions(),
                            settings.worldgenRegistries(),
                            settings.dataPackResources(),
                            settings.dataConfiguration().expandFeatures(
                                    FeatureFlagSet.of(FeatureFlags.MINECART_IMPROVEMENTS)),
                            settings.initialWorldCreationOptions()));
                })
                .create();
    }

    private static BoatFixture spawnBoat(TestServerContext server) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos owner = CobbieTestSupport.owner(s).blockPosition();
            int y = owner.getY() - 1;
            CobbieTestSupport.command(s, "fill " + (owner.getX() + 2) + " " + y + " "
                    + (owner.getZ() - 10) + " " + (owner.getX() + 20) + " " + y + " "
                    + (owner.getZ() + 20) + " minecraft:water");

            Entity boat = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
            if (boat == null) throw new AssertionError("The world refused to create an oak boat");
            boat.setPos(owner.getX() + 4.5, owner.getY(), owner.getZ() + 4.5);
            if (!level.addFreshEntity(boat)) throw new AssertionError("The world refused the boat fixture");
            return new BoatFixture(boat, boat.blockPosition());
        });
    }

    private static void offer(TestServerContext server, String request, ActionIntent intent) {
        long planId = startPlan(server, request, intent, false);
        awaitPlan(server, planId, 1200);
        assertPlanCompleted(server, planId);
    }

    private static long startPlan(TestServerContext server, String request,
                                  ActionIntent intent, boolean urgent) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            String refusal = urgent
                    ? cobbie.offerUrgentPlan(request, List.of(intent))
                    : cobbie.offerPlan(request, List.of(intent));
            if (refusal != null) throw new AssertionError("Vehicle plan refused: " + refusal);
            return cobbie.latestPlanId();
        });
    }

    private static void awaitPlan(TestServerContext server, long planId, int ticks) {
        try {
            server.waitFor(s -> {
                var plan = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
                return plan != null && plan.isFinished();
            }, ticks);
        } catch (Throwable failure) {
            String state = server.computeOnServer(s -> {
                var plan = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
                return plan == null ? "missing plan" : plan.status() + ": " + plan.report();
            });
            throw new AssertionError("Vehicle plan " + planId + " did not settle: " + state, failure);
        }
    }

    private static void assertPlanCompleted(TestServerContext server, long planId) {
        String state = server.computeOnServer(s -> {
            var plan = CobbieTestSupport.cobbie(s).orElseThrow().planById(planId);
            return plan == null ? "missing plan" : plan.status() + ": " + plan.report();
        });
        if (!state.startsWith("COMPLETED")) {
            throw new AssertionError("Vehicle plan did not complete: " + state);
        }
    }

    private static void assertMounted(TestServerContext server, Entity vehicle) {
        boolean mounted = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Entity craft = s.overworld().getEntity(vehicle.getUUID());
            return craft != null && cobbie.getVehicle() == craft
                    && craft.getFirstPassenger() == cobbie
                    && craft.getPassengers().contains(cobbie);
        });
        if (!mounted) throw new AssertionError("Cobbie is not the first passenger of " + vehicle);
    }

    private static void assertDismounted(TestServerContext server, Entity vehicle) {
        boolean dismounted = server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            Entity craft = s.overworld().getEntity(vehicle.getUUID());
            return cobbie.getVehicle() == null && craft != null
                    && !craft.getPassengers().contains(cobbie)
                    && cobbie.position().distanceTo(craft.position()) <= 4.0;
        });
        if (!dismounted) throw new AssertionError("Dismount did not leave Cobbie safely on foot");
    }

    private static Vec3 velocity(TestServerContext server, Entity vehicle) {
        return server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current == null ? null : current.getDeltaMovement();
        });
    }

    private static float yaw(TestServerContext server, Entity vehicle) {
        return server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current == null ? null : current.getYRot();
        });
    }

    private static Vec3 position(TestServerContext server, Entity vehicle) {
        Vec3 found = server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current == null ? null : current.position();
        });
        if (found == null) throw new AssertionError("The vehicle fixture disappeared");
        return found;
    }

    private static double horizontalDistance(Vec3 first, Vec3 second) {
        return Math.hypot(first.x - second.x, first.z - second.z);
    }
}
