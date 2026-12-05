package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public final class CobbieMiningFidelityTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (CobbieTestSupport.Switches switchesBefore = CobbieTestSupport.Switches.now();
                TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "mining", true);
            CobbieTestSupport.permit(server, "collection", false);
            CobbieTestSupport.elapsed(server, 20);

            List<Throwable> failures = new ArrayList<>();
            runCase(failures, "block survives mid-break", () -> blockSurvivesMidBreak(server));
            runCase(failures, "crack stage advances", () -> crackStageAdvances(server));
            runCase(failures, "correct tool changes duration", () -> correctToolChangesDuration(server));
            runCase(failures, "cancellation resets progress", () -> cancellationResetsProgress(server));
            runCase(failures, "completion wears the tool exactly once",
                    () -> completionWearsTheToolExactlyOnce(server));
            runCase(failures, "cancellation clears the client crack overlay",
                    () -> cancellationClearsCrackOverlay(context, server));
            runCase(failures, "one-shot shield use leaves mining available",
                    () -> oneShotShieldUseDoesNotPoisonMining(server));
            runCase(failures, "use-in-air rejects a manual actor lease",
                    () -> useInAirRejectsManualLease(server));
            runCase(failures, "removing an active miner releases the actor",
                    () -> removingActiveMinerReleasesActor(server));
            if (!failures.isEmpty()) {
                AssertionError summary = new AssertionError(failures.size() + " MiningFidelity case(s) failed");
                failures.forEach(summary::addSuppressed);
                throw summary;
            }
        }
    }

    /** Fabric stops a client gametest at the first throw; collect failures so every required RED is visible. */
    private static void runCase(List<Throwable> failures, String name, Runnable test) {
        try {
            test.run();
            System.out.println("[MiningFidelity] PASS " + name);
        } catch (Throwable failure) {
            System.out.println("[MiningFidelity] RED " + name + ": " + failure);
            failure.printStackTrace(System.out);
            failures.add(new AssertionError(name, failure));
        }
    }

    private static void blockSurvivesMidBreak(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        long before = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());

        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine one stone", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);

        try {
            server.waitFor(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                return body.isBusy() && body.getMainHandItem().is(Items.STONE_PICKAXE);
            }, 40);
        } catch (Throwable failure) {
            throw new AssertionError("mining never entered a multi-tick session", failure);
        }

        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "the stone vanished before a mid-break observation");
        require(server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId()) > before,
                "the mine did not create a plan");

        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the stone never finished mining", failure);
        }
    }

    private static void crackStageAdvances(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine with visible progress", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);

        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
                return snapshot.target() != null && snapshot.progress() > 0.15F;
            }, 60);
        } catch (Throwable failure) {
            throw new AssertionError("no partial mining progress was observed", failure);
        }
        var partial = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot());
        require(partial.crackStage() > 0 && partial.crackStage() < 10,
                "expected a partial crack stage, got " + partial);
        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "the block disappeared while the crack stage was partial");

        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the visibly cracking block never broke", failure);
        }
        require(server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().target() == null),
                "mining state survived completion");
    }

    private static void correctToolChangesDuration(TestServerContext server) {
        int woodenTicks = mineWith(server, Items.WOODEN_PICKAXE);
        int diamondTicks = mineWith(server, Items.DIAMOND_PICKAXE);
        require(diamondTicks < woodenTicks,
                "diamond pickaxe took " + diamondTicks + " ticks; wooden took " + woodenTicks);
    }

    private static void cancellationResetsProgress(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        offerMine(server, target);

        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
                return snapshot.target() != null && snapshot.progress() > 0.20F;
            }, 60);
        } catch (Throwable failure) {
            throw new AssertionError("mining did not reach a cancellable partial state", failure);
        }
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().cancelTask("owner interrupted mining");
            return null;
        });
        try {
            server.waitFor(s -> !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 40);
        } catch (Throwable failure) {
            throw new AssertionError("mining stayed busy after cancellation", failure);
        }
        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "cancellation broke the block");
        require(server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().target() == null),
                "cancellation retained a mining target");

        offerMine(server, target);
        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
                return snapshot.target() != null;
            }, 40);
        } catch (Throwable failure) {
            throw new AssertionError("the restarted mine never began", failure);
        }
        float restarted = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().progress());
        require(restarted < 0.20F, "the restarted mine resumed at " + restarted + " instead of zero");
        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the restarted mine never completed", failure);
        }
    }

    private static void completionWearsTheToolExactlyOnce(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        offerMine(server, target);
        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir()
                    && !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 200);
        } catch (Throwable failure) {
            throw new AssertionError("the durability mine never settled", failure);
        }
        int afterBreak = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().getMainHandItem().getDamageValue());
        require(afterBreak == 1, "one broken stone must wear one point, got " + afterBreak);
        CobbieTestSupport.elapsed(server, 40);
        int later = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().getMainHandItem().getDamageValue());
        require(later == 1, "the completed tool kept wearing after the block was gone: " + later);
    }

    private static int mineWith(TestServerContext server, Item tool) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(tool));
            return null;
        });
        BlockPos target = stoneBeside(server);
        int expected = expectedMineTicks(server, target, tool);
        int started = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount);
        offerMine(server, target);
        try {
            server.waitFor(s -> s.overworld().getBlockState(target).isAir()
                    && !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 300);
        } catch (Throwable failure) {
            throw new AssertionError("mining with " + tool + " never settled", failure);
        }
        int elapsed = server.computeOnServer(net.minecraft.server.MinecraftServer::getTickCount) - started;
        require(Math.abs(elapsed - expected) <= 1,
                "mining with " + tool + " took " + elapsed + " ticks; vanilla needs " + expected);
        return elapsed;
    }

    private static int expectedMineTicks(TestServerContext server, BlockPos target, Item tool) {
        return server.computeOnServer(s -> {
            var owner = CobbieTestSupport.owner(s);
            ItemStack saved = owner.getMainHandItem().copy();
            try {
                owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(tool));
                float perTick = s.overworld().getBlockState(target)
                        .getDestroyProgress(owner, s.overworld(), target);
                return Math.max(1, (int) Math.ceil(1.0F / perTick));
            } finally {
                owner.setItemInHand(InteractionHand.MAIN_HAND, saved);
            }
        });
    }

    private static void offerMine(TestServerContext server, BlockPos target) {
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine the stone", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);
    }

    private static void cancellationClearsCrackOverlay(ClientGameTestContext context,
                                                       TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            return null;
        });
        BlockPos target = stoneBeside(server);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine before cancellation", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused: " + refusal);
        int cobbieId = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getId());
        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot();
                return snapshot.target() != null && snapshot.crackStage() > 0;
            }, 60);
            context.waitFor(mc -> mc.level != null && hasCrack(mc.level, cobbieId, target), 40);
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().interrupt();
                return null;
            });
            context.waitFor(mc -> mc.level != null && !hasCrack(mc.level, cobbieId, target), 40);
        } catch (Throwable failure) {
            throw new AssertionError("cancelled mining left a client crack overlay", failure);
        }
    }

    private static boolean hasCrack(net.minecraft.client.multiplayer.ClientLevel level,
                                    int cobbieId, BlockPos target) {
        for (var byPosition : level.destructionProgress().values()) {
            for (var progress : byPosition) {
                if (progress.getId() == cobbieId && target.equals(progress.getPos())) return true;
            }
        }
        return false;
    }

    private static void oneShotShieldUseDoesNotPoisonMining(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            FakeActor.actorFor(s.overworld()).stopUsingItem();
            return null;
        });
        BlockPos target = stoneBeside(server);
        try {
            ShieldUse aftermath = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                FakePlayer actor = FakeActor.actorFor(s.overworld());
                FakeActor.useInAir(cobbie, new ItemStack(Items.SHIELD), null);
                boolean usingItem = actor.isUsingItem();
                String refusal = cobbie.offerPlan("mine after one-shot shield use",
                        List.of(new ActionIntent(ActionVocabulary.MINE, "minecraft:stone",
                                target.getX(), target.getY(), target.getZ(), "")));
                return new ShieldUse(usingItem, refusal);
            });

            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                        .miningSnapshot().target() != null, 40);
            } catch (Throwable waitFailure) {
                throw new AssertionError("subsequent mine did not start after shield use: " + aftermath,
                        waitFailure);
            }
            boolean started = server.computeOnServer(s ->
                    CobbieTestSupport.cobbie(s).orElseThrow().miningSnapshot().target() != null);
            require(aftermath.refusal() == null && !aftermath.usingItem() && started,
                    "after one-shot shield use: refusal=" + aftermath.refusal()
                            + ", actor.isUsingItem=" + aftermath.usingItem()
                            + ", subsequentMineStarted=" + started);
        } finally {
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).ifPresent(cobbie -> {
                    cobbie.interrupt();
                    FakeActor.actorFor(s.overworld()).stopUsingItem();
                });
                return null;
            });
        }
    }

    private static void useInAirRejectsManualLease(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            FakePlayer actor = FakeActor.actorFor(s.overworld());
            actor.stopUsingItem();
            actor.getAbilities().instabuild = true;

            LeaseProbe probe;
            try (FakeActor.Lease lease = FakeActor.lease(cobbie, s.overworld(),
                    new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.SHIELD), null)) {
                FakePlayer leased = lease.actor();
                lease.aim(123.0F, -23.0F);
                ItemStack mainBefore = leased.getMainHandItem().copy();
                ItemStack offBefore = leased.getItemInHand(InteractionHand.OFF_HAND).copy();
                Vec3 positionBefore = leased.position();
                float yawBefore = leased.getYRot();
                float pitchBefore = leased.getXRot();
                boolean onGroundBefore = leased.onGround();
                boolean instabuildBefore = leased.getAbilities().instabuild;

                boolean rejected = false;
                try {
                    FakeActor.useInAir(cobbie, new ItemStack(Items.SHIELD), null);
                } catch (IllegalStateException expected) {
                    rejected = true;
                }
                boolean unchanged = !leased.isUsingItem()
                        && ItemStack.isSameItemSameComponents(mainBefore, leased.getMainHandItem())
                        && ItemStack.isSameItemSameComponents(offBefore,
                                leased.getItemInHand(InteractionHand.OFF_HAND))
                        && positionBefore.equals(leased.position())
                        && Float.compare(yawBefore, leased.getYRot()) == 0
                        && Float.compare(pitchBefore, leased.getXRot()) == 0
                        && onGroundBefore == leased.onGround()
                        && instabuildBefore == leased.getAbilities().instabuild;
                probe = new LeaseProbe(rejected, unchanged, leased.isUsingItem(),
                        leased.getMainHandItem().copy(), leased.getAbilities().instabuild);
            }

            require(probe.rejected(), "useInAir did not throw IllegalStateException while a manual"
                    + " lease was open: " + probe);
            require(probe.unchanged(), "useInAir mutated the leased actor: " + probe);
            require(actor.getAbilities().instabuild,
                    "closing the manual lease did not restore instabuild");
            return null;
        });
    }

    private static void removingActiveMinerReleasesActor(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            clear(cobbie);
            cobbie.addItem(new ItemStack(Items.STONE_PICKAXE));
            FakeActor.actorFor(s.overworld()).stopUsingItem();
            return null;
        });
        BlockPos target = stoneBeside(server);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("mine before removal", List.of(new ActionIntent(ActionVocabulary.MINE,
                        "minecraft:stone", target.getX(), target.getY(), target.getZ(), ""))));
        require(refusal == null, "mine was refused before removal: " + refusal);
        try {
            server.waitFor(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .miningSnapshot().target() != null, 40);
        } catch (Throwable failure) {
            throw new AssertionError("mining never became active before removal", failure);
        }
        require(server.computeOnServer(s -> s.overworld().getBlockState(target).is(Blocks.STONE)),
                "the stone vanished before Cobbie could be removed mid-mine");

        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            require(cobbie.miningSnapshot().target() != null, "the mine was no longer active at removal");
            try {
                cobbie.discard();
                require(cobbie.isRemoved(), "Cobbie was not removed");
                try (FakeActor.Lease ignored = FakeActor.lease(cobbie, s.overworld(),
                        ItemStack.EMPTY, ItemStack.EMPTY, null)) {
                    require(ignored.actor() != null, "the replacement lease had no actor");
                }
            } finally {
                // If the regression is red, clean up the leaked mining lease after proving it leaked.
                cobbie.interrupt();
            }
            return null;
        });
    }

    private record ShieldUse(boolean usingItem, String refusal) {}

    private record LeaseProbe(boolean rejected, boolean unchanged, boolean usingItem,
                              ItemStack mainHand, boolean instabuild) {
        @Override
        public String toString() {
            return "rejected=" + rejected + ", unchanged=" + unchanged + ", usingItem=" + usingItem
                    + ", mainHand=" + mainHand + ", instabuild=" + instabuild;
        }
    }

    private static BlockPos stoneBeside(TestServerContext server) {
        return server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            BlockPos[] candidates = {cobbie.blockPosition().east(), cobbie.blockPosition().west(),
                    cobbie.blockPosition().north(), cobbie.blockPosition().south()};
            for (BlockPos spot : candidates) {
                if (!s.overworld().getBlockState(spot).isAir()
                        || !s.overworld().getBlockState(spot.above()).isAir()) continue;
                CobbieTestSupport.command(s, "setblock " + spot.getX() + " " + spot.getY() + " "
                        + spot.getZ() + " minecraft:stone");
                return spot;
            }
            throw new AssertionError("no free square beside Cobbie at " + cobbie.blockPosition());
        });
    }

    private static void clear(CobbieEntity cobbie) {
        cobbie.cancelTask("mining fidelity setup");
        cobbie.interrupt();
        for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
            cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
        }
        cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        cobbie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        cobbie.setTarget(null);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
