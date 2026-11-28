package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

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
                server.waitFor(s -> s.getTickCount() >= killTick + 39, 20);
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
    }

    private static void pendingRespawnDoesNotCrossWorlds(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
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
            CobbieTestSupport.elapsed(server, 100);
            if (server.computeOnServer(s -> CobbieTestSupport.cobbie(s).isPresent())) {
                throw new AssertionError("A pending respawn leaked into a different server session");
            }
            System.out.println("[gametest] respawn ok: pending state did not cross server sessions");
        }
    }
}
