package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.task.TaskPlan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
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
        minecartRailDrive(context);
        playerDrivenVehiclesKeepVanillaControl(context);
        worldChangeAndTargetLossCleanup(context);
        deathReleasesVehicle(context);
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

    private void minecartRailDrive(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CartFixture fixture = spawnCart(server);

            if (!(fixture.cart() instanceof AbstractMinecart cart)
                    || !(cart.getBehavior() instanceof NewMinecartBehavior)) {
                throw new AssertionError("The fixture did not enable NewMinecartBehavior: "
                        + fixture.cart().getClass().getName());
            }

            offer(server, "get in the minecart",
                    new ActionIntent(ActionVocabulary.BOARD, "minecart", 0, 0, 0, ""));
            Vec3 before = position(server, fixture.cart());
            float yawBefore = yaw(server, fixture.cart());
            BlockPos firstStop = fixture.end().offset(0, 0, 10);

            long curveDriveId = startPlan(server, "follow the rails north", new ActionIntent(
                    ActionVocabulary.DRIVE, "minecart", firstStop.getX(), firstStop.getY(),
                    firstStop.getZ(), ""), false);
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.cart().getUUID());
                    return craft != null && horizontalDistance(craft.position(),
                            Vec3.atCenterOf(fixture.corner())) < 1.5;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The minecart never passed the curved rail corner", failure);
            }
            awaitPlan(server, curveDriveId, 1200);
            assertPlanCompleted(server, curveDriveId);
            Vec3 afterCurve = position(server, fixture.cart());
            float yawAfterCurve = yaw(server, fixture.cart());
            float curveTurn = Math.abs(net.minecraft.util.Mth.wrapDegrees(yawAfterCurve - yawBefore));

            if (horizontalDistance(before, afterCurve) < 7.0
                    || afterCurve.z > before.z - 4.0 || curveTurn < 60.0f) {
                throw new AssertionError("The minecart did not follow the curved rail: "
                        + before + " -> " + afterCurve + ", yaw " + yawBefore + " -> " + yawAfterCurve);
            }
            if (!onRails(server, fixture.cart())) {
                throw new AssertionError("The driven minecart left the rail fixture");
            }
            assertMounted(server, fixture.cart());

            long driveId = startPlan(server, "continue north", new ActionIntent(
                    ActionVocabulary.DRIVE, "minecart", fixture.end().getX(), fixture.end().getY(),
                    fixture.end().getZ(), ""), false);
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.cart().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The minecart never reached driving speed", failure);
            }

            long stopId = startPlan(server, "stop the minecart", new ActionIntent(
                    ActionVocabulary.STOP_VEHICLE, "minecart", 0, 0, 0, ""), true);
            awaitPlan(server, stopId, 200);
            assertPlanCompleted(server, stopId);
            String oldDrive = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(driveId).status().name());
            if (!"CANCELLED".equals(oldDrive)) {
                throw new AssertionError("The minecart stop left the old drive able to resume: " + oldDrive);
            }

            Vec3 stoppedAt = position(server, fixture.cart());
            context.waitTicks(20);
            if (horizontalDistance(stoppedAt, position(server, fixture.cart())) > 0.2
                    || velocity(server, fixture.cart()).horizontalDistance() > 0.01) {
                throw new AssertionError("The minecart stop did not hold its position");
            }
            if (!onRails(server, fixture.cart())) {
                throw new AssertionError("The stopped minecart is not on rails");
            }
            assertMounted(server, fixture.cart());

            offer(server, "get out of the minecart",
                    new ActionIntent(ActionVocabulary.DISMOUNT, "minecart", 0, 0, 0, ""));
            assertDismounted(server, fixture.cart());

            System.out.println("[gametest] minecart ok: self-drove around a "
                    + String.format("%.0f", curveTurn)
                    + " degree rail turn, stayed on rails, stopped, and dismounted");
        }
    }

    private void playerDrivenVehiclesKeepVanillaControl(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture boat = spawnBoat(server);
            CartFixture cart = spawnCart(server);

            float boatYaw = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                Entity craft = s.overworld().getEntity(boat.boat().getUUID());
                if (!(craft instanceof AbstractBoat boatEntity) || !owner.startRiding(boatEntity)) {
                    throw new AssertionError("The owner could not take the driving seat of the boat");
                }
                owner.setLastClientInput(Input.EMPTY);
                owner.setYRot(0.0f);
                boatEntity.setInput(true, false, true, false);
                return boatEntity.getYRot();
            });
            context.waitTicks(10);

            boolean boatUntouched = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                Entity craft = s.overworld().getEntity(boat.boat().getUUID());
                return craft != null && owner.getVehicle() == craft
                        && craft.getControllingPassenger() == owner
                        && Math.abs(net.minecraft.util.Mth.wrapDegrees(craft.getYRot() - boatYaw)) < 0.001f
                        && craft.getDeltaMovement().horizontalDistance() < 1.0E-9;
            });
            if (!boatUntouched) {
                throw new AssertionError("Cobbie's boat hook changed a player-authoritative boat");
            }
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).setLastClientInput(Input.EMPTY);
                CobbieTestSupport.owner(s).stopRiding();
                return null;
            });

            Vec3 cartBefore = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                Entity craft = s.overworld().getEntity(cart.cart().getUUID());
                if (craft == null || !owner.startRiding(craft)) {
                    throw new AssertionError("The owner could not take the driving seat of the minecart");
                }
                owner.setYRot(-90.0f);
                owner.setLastClientInput(new Input(true, false, false, false,
                        false, false, false));
                return craft.position();
            });
            server.computeOnServer(s -> {
                Entity craft = s.overworld().getEntity(cart.cart().getUUID());
                if (!(craft instanceof AbstractMinecart minecart)) {
                    throw new AssertionError("The player minecart fixture disappeared");
                }
                ServerPlayer owner = CobbieTestSupport.owner(s);
                for (int i = 0; i < 40; i++) {
                    owner.setYRot(-90.0f);
                    owner.setLastClientInput(new Input(true, false, false, false,
                            false, false, false));
                    minecart.getBehavior().tick();
                }
                if (craft.getX() <= cartBefore.x + 0.5) {
                    throw new AssertionError("Vanilla ServerPlayer input no longer drives the minecart");
                }
                return null;
            });
            Vec3 cartAfter = position(server, cart.cart());
            if (horizontalDistance(cartBefore, cartAfter) < 0.5) {
                throw new AssertionError("The player-driven minecart did not move far enough");
            }
            boolean cobbieClear = server.computeOnServer(s -> {
                ServerPlayer owner = CobbieTestSupport.owner(s);
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                return owner.getVehicle() == s.overworld().getEntity(cart.cart().getUUID())
                        && cobbie.getVehicle() == null;
            });
            if (!cobbieClear) {
                throw new AssertionError("The player-driven cart and Cobbie share vehicle control");
            }
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).setLastClientInput(Input.EMPTY);
                CobbieTestSupport.owner(s).stopRiding();
                return null;
            });

            System.out.println("[gametest] vehicle isolation ok: player-first boat and minecart "
                    + "kept vanilla control");
        }
    }

    private void worldChangeAndTargetLossCleanup(ClientGameTestContext context) {
        try (TestSingleplayerContext world = createVehicleWorld(context)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            BoatFixture fixture = spawnBoat(server);

            offer(server, "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            BlockPos far = fixture.anchor().offset(14, 0, 0);
            long worldChangeDrive = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""), false);
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The boat never reached driving speed", failure);
            }

            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().onWorldChanged();
                return null;
            });
            awaitPlan(server, worldChangeDrive, 200);
            String changedState = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(worldChangeDrive).status().name());
            if (!"CANCELLED".equals(changedState)) {
                throw new AssertionError("World change did not cancel the drive: " + changedState);
            }
            assertDismounted(server, fixture.boat());
            if (velocity(server, fixture.boat()).horizontalDistance() > 0.01) {
                throw new AssertionError("World change left the boat moving");
            }

            offer(server, "get back in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            long removalDrive = startPlan(server, "drive east again", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", far.getX(), far.getY(), far.getZ(), ""), false);
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The boat never reached driving speed before target removal", failure);
            }
            server.computeOnServer(s -> {
                s.overworld().getEntity(fixture.boat().getUUID()).discard();
                return null;
            });
            awaitPlan(server, removalDrive, 400);
            String removalState = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .planById(removalDrive).status().name());
            if (!"FAILED".equals(removalState)) {
                throw new AssertionError("Removing the target vehicle did not fail the drive: " + removalState);
            }
            boolean clearOfRemovedCart = server.computeOnServer(s ->
                    CobbieTestSupport.cobbie(s).orElseThrow().getVehicle() == null);
            if (!clearOfRemovedCart) {
                throw new AssertionError("Cobbie is still attached to a removed vehicle");
            }

            BoatFixture third = spawnBoat(server);
            offer(server, "get in the fresh boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));
            long interruptedDrive = startPlan(server, "drive east", new ActionIntent(
                    ActionVocabulary.DRIVE, "boat", third.anchor().offset(14, 0, 0).getX(),
                    third.anchor().getY(), third.anchor().offset(14, 0, 0).getZ(), ""), false);
            try {
                server.waitFor(s -> {
                    Entity craft = s.overworld().getEntity(third.boat().getUUID());
                    return craft != null && craft.getDeltaMovement().horizontalDistance() > 0.05;
                }, 200);
            } catch (Throwable failure) {
                throw new AssertionError("The fresh boat never reached driving speed", failure);
            }
            boolean cancelled = server.computeOnServer(s ->
                    CobbieTestSupport.cobbie(s).orElseThrow().cancelTask("the owner interrupted the drive"));
            if (!cancelled) throw new AssertionError("There was no active drive to cancel");
            awaitPlan(server, interruptedDrive, 200);
            assertDismounted(server, third.boat());
            if (velocity(server, third.boat()).horizontalDistance() > 0.01) {
                throw new AssertionError("Owner interruption left the boat moving");
            }
            long stay = startPlan(server, "stay here",
                    new ActionIntent(ActionVocabulary.STAY, "", 0, 0, 0, ""), false);
            awaitPlan(server, stay, 200);
            assertDismounted(server, third.boat());

            System.out.println("[gametest] lifecycle ok: world change, target removal, and owner "
                    + "interruption released vehicle control");
        }
    }

    private void deathReleasesVehicle(ClientGameTestContext context) {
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

            // The body that dies is the one both questions are about. Since 0.129.0
            // CobbieTestSupport.cobbie() answers only with a living companion, and the respawned one is a
            // new entity with its own plan store, so asking the world for "the companion" after death
            // can answer neither the release nor the plan. The TaskPlan is held instead: it is the same
            // object for as long as the runner keeps it, and death has to mark it CANCELLED.
            TaskPlan drive = server.computeOnServer(s ->
                    CobbieTestSupport.cobbie(s).orElseThrow().planById(driveId));
            if (drive == null) {
                throw new AssertionError("The drive had no plan " + driveId + " to cancel");
            }
            if (drive.id() != driveId) {
                throw new AssertionError("The captured plan is " + drive.id() + ", not the drive " + driveId);
            }
            String deathState = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.setHealth(0.0F);
                cobbie.die(s.overworld().damageSources().genericKill());
                Entity craft = s.overworld().getEntity(fixture.boat().getUUID());
                boolean released = !cobbie.isAlive() && cobbie.getVehicle() == null
                        && craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat boat
                        && boat.getPassengers().isEmpty()
                        && boat.getDeltaMovement().horizontalDistance() <= 0.01
                        && !boat.getPaddleState(net.minecraft.world.entity.vehicle.boat.AbstractBoat.PADDLE_LEFT)
                        && !boat.getPaddleState(net.minecraft.world.entity.vehicle.boat.AbstractBoat.PADDLE_RIGHT);
                if (released) return "released";
                return "alive=" + cobbie.isAlive() + " vehicle=" + cobbie.getVehicle()
                        + " passengers=" + (craft == null ? "none" : craft.getPassengers())
                        + " velocity=" + (craft == null ? "none" : craft.getDeltaMovement())
                        + " paddles=" + (craft instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat boat
                        ? boat.getPaddleState(net.minecraft.world.entity.vehicle.boat.AbstractBoat.PADDLE_LEFT)
                                + "/" + boat.getPaddleState(net.minecraft.world.entity.vehicle.boat.AbstractBoat.PADDLE_RIGHT)
                        : "not-a-boat");
            });
            if (!"released".equals(deathState)) {
                throw new AssertionError("Death left Cobbie controlling or riding the boat: " + deathState);
            }
            try {
                server.waitFor(s -> drive.isFinished(), 200);
            } catch (Throwable failure) {
                String state = server.computeOnServer(s -> drive.status() + ": " + drive.report());
                throw new AssertionError("Vehicle plan " + driveId + " did not settle after death: "
                        + state, failure);
            }
            String planState = server.computeOnServer(s -> drive.status().name());
            if (!"CANCELLED".equals(planState)) {
                throw new AssertionError("Death did not cancel the active drive: " + planState);
            }

            System.out.println("[gametest] lifecycle ok: death cancelled the drive and released the boat");
        }
    }

    private record BoatFixture(Entity boat, BlockPos anchor) {}

    private record CartFixture(Entity cart, BlockPos start, BlockPos corner, BlockPos end) {}

    private static CartFixture spawnCart(TestServerContext server) {
        return server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            BlockPos owner = CobbieTestSupport.owner(s).blockPosition();
            int x = owner.getX();
            int y = owner.getY() - 1;
            int z = owner.getZ() - 5;

            CobbieTestSupport.command(s, "fill " + (x - 2) + " " + y + " " + z + " "
                    + (x + 9) + " " + y + " " + z + " minecraft:rail[shape=east_west]");
            CobbieTestSupport.command(s, "setblock " + (x + 10) + " " + y + " " + z
                    + " minecraft:rail[shape=north_east]");
            CobbieTestSupport.command(s, "fill " + (x + 10) + " " + y + " " + (z - 1) + " "
                    + (x + 10) + " " + y + " " + (z - 20)
                    + " minecraft:rail[shape=north_south]");

            Entity cart = EntityTypes.MINECART.create(level, EntitySpawnReason.COMMAND);
            if (cart == null) throw new AssertionError("The world refused to create a minecart");
            cart.setPos(x + 1.5, y + 1.0, z + 0.5);
            cart.setDeltaMovement(Vec3.ZERO);
            if (!level.addFreshEntity(cart)) throw new AssertionError("The world refused the cart fixture");

            return new CartFixture(cart, cart.blockPosition(), new BlockPos(x + 10, y, z),
                    new BlockPos(x + 10, y, z - 20));
        });
    }

    private static boolean onRails(TestServerContext server, Entity vehicle) {
        return server.computeOnServer(s -> {
            Entity current = s.overworld().getEntity(vehicle.getUUID());
            return current instanceof AbstractMinecart cart && cart.isOnRails();
        });
    }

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
            server.waitFor(s -> CobbieTestSupport.cobbie(s)
                    .map(cobbie -> cobbie.planById(planId))
                    .map(plan -> plan.isFinished())
                    .orElse(false), ticks);
        } catch (Throwable failure) {
            String state = server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                    .map(cobbie -> {
                        var plan = cobbie.planById(planId);
                        return plan == null ? "missing plan" : plan.status() + ": " + plan.report();
                    })
                    .orElse("no companion — dead, awaiting respawn, or gone"));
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
