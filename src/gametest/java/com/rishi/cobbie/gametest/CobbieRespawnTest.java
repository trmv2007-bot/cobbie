package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.UUID;

public final class CobbieRespawnTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            var ownerId = server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID());
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.renameTo("Cob");
                body.setExperience(3, 0.25f);
                body.addItem(new ItemStack(Items.DIAMOND, 5));
                body.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                return null;
            });

            int killTick = server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "kill @e[type=cobbie:cobbie]");
                return s.getTickCount();
            });
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isEmpty(), 20);
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not die", t);
            }
            try {
                // waitFor evaluates its predicate up to the budget, one tick per failed evaluation, so a
                // wait for `killTick + 39` needs at least 39 of them: a 20-tick budget could only pass
                // when the preceding death wait happened to burn the other twenty.
                server.waitFor(s -> s.getTickCount() >= killTick + 39, 40);
                if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).isPresent())) {
                    throw new AssertionError("Cobbie respawned before the 40-tick delay elapsed");
                }
                server.waitFor(s -> s.getTickCount() >= killTick + 40, 20);
                if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).isEmpty())) {
                    throw new AssertionError("Cobbie did not respawn at the 40-tick boundary");
                }
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not respawn on schedule", t);
            }

            List<CobbieEntity> alive = server.computeOnServer(s -> {
                List<CobbieEntity> found = new java.util.ArrayList<>();
                for (net.minecraft.server.level.ServerLevel level : s.getAllLevels()) {
                    for (Entity entity : level.getAllEntities()) {
                        if (entity instanceof CobbieEntity cobbie) found.add(cobbie);
                    }
                }
                return found;
            });
            if (alive.size() != 1) throw new AssertionError("Expected one respawned Cobbie, got " + alive.size());
            CobbieEntity returned = alive.get(0);
            if (!ownerId.equals(returned.getOwner())) throw new AssertionError("Owner identity changed");
            if (!"Cob".equals(returned.companionName())) throw new AssertionError("Name changed: " + returned.companionName());
            if (returned.experienceLevel() != 3 || Math.abs(returned.experienceProgress() - 0.25f) > 0.001f) {
                throw new AssertionError("XP changed: " + returned.experienceLevel() + "/" + returned.experienceProgress());
            }
            int ownerDiamonds = server.computeOnServer(s -> CobbieTestSupport.owner(s)
                    .getInventory().countItem(Items.DIAMOND));
            int returnedDiamonds = server.computeOnServer(s -> returned.countItem("minecraft:diamond"));
            int ownerChestplates = server.computeOnServer(s -> CobbieTestSupport.owner(s)
                    .getInventory().countItem(Items.DIAMOND_CHESTPLATE));
            int returnedChestplates = server.computeOnServer(s -> returned
                    .getItemBySlot(EquipmentSlot.CHEST).getCount());
            if (ownerDiamonds != 5 || returnedDiamonds != 0
                    || ownerChestplates != 1 || returnedChestplates != 0) {
                throw new AssertionError("Death items duplicated or vanished: ownerDiamonds=" + ownerDiamonds
                        + " returnedDiamonds=" + returnedDiamonds + " ownerChestplates=" + ownerChestplates
                        + " returnedChestplates=" + returnedChestplates);
            }
            CobbieTestSupport.command(server, "kill @e[type=cobbie:cobbie]");
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isEmpty(), 20);
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isPresent(), 100);
            } catch (Throwable failure) {
                throw new AssertionError("Cobbie did not respawn after a repeated death", failure);
            }
            int afterSecondDeath = server.computeOnServer(s -> {
                int count = 0;
                for (net.minecraft.server.level.ServerLevel level : s.getAllLevels()) {
                    for (Entity entity : level.getAllEntities()) {
                        if (entity instanceof CobbieEntity) count++;
                    }
                }
                return count;
            });
            int diamondsAfterSecondDeath = server.computeOnServer(s -> CobbieTestSupport.owner(s)
                    .getInventory().countItem(Items.DIAMOND));
            if (afterSecondDeath != 1 || diamondsAfterSecondDeath != 5) {
                throw new AssertionError("Repeated death duplicated or lost state: cobbie="
                        + afterSecondDeath + ", diamonds=" + diamondsAfterSecondDeath);
            }
            System.out.println("[gametest] respawn ok: same owner/name/XP, items remain with owner");
        }
        pendingRespawnDoesNotCrossWorlds(context);
        unloadedCompanionBlocksDuplicateRespawn(context);
    }

    private static void unloadedCompanionBlocksDuplicateRespawn(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieEntity distant = server.computeOnServer(s -> {
                CobbieEntity fresh = com.rishi.cobbie.entity.CobbieEntities.COBBIE.create(
                        s.overworld(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                if (fresh == null) throw new AssertionError("Could not create the distant Cobbie fixture");
                fresh.setOwner(CobbieTestSupport.owner(s).getUUID());
                fresh.renameTo("Distant");
                BlockPos at = CobbieTestSupport.owner(s).blockPosition().offset(160, 0, 160);
                fresh.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
                net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.invoker()
                        .onLoad(fresh, s.overworld());
                return fresh;
            });
            server.computeOnServer(s -> {
                distant.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_UNLOAD.invoker()
                        .onUnload(distant, s.overworld());
                return null;
            });
            if (!distant.isRemoved()
                    || distant.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK) {
                throw new AssertionError("The distant Cobbie fixture did not unload as expected: "
                        + distant.getRemovalReason());
            }
            CobbieTestSupport.command(server, "kill @e[type=cobbie:cobbie]");
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isEmpty(), 20);
                CobbieTestSupport.elapsed(server, 100);
            } catch (Throwable failure) {
                throw new AssertionError("Could not queue the nearby Cobbie respawn", failure);
            }
            if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).isPresent())) {
                throw new AssertionError("A living Cobbie in an unloaded chunk did not block duplicate respawn");
            }
            System.out.println("[gametest] respawn ok: unloaded living companion blocked a duplicate");
        }
    }

    private static void pendingRespawnDoesNotCrossWorlds(ClientGameTestContext context) {
        UUID firstOwner = null;
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            firstOwner = server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID());
            CobbieTestSupport.command(server, "kill @e[type=cobbie:cobbie]");
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isEmpty(), 20);
            } catch (Throwable failure) {
                throw new AssertionError("Cobbie did not die before the world closed", failure);
            }
        }
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            UUID secondOwner = server.computeOnServer(s -> CobbieTestSupport.owner(s).getUUID());
            if (!firstOwner.equals(secondOwner)) {
                throw new AssertionError("Cross-session fixture owner UUID changed; leak proof would be invalid");
            }
            CobbieTestSupport.elapsed(server, 100);
            if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).isPresent())) {
                throw new AssertionError("A pending respawn leaked into a different server session");
            }
            System.out.println("[gametest] respawn ok: pending state did not cross server sessions");
        }
    }
}
