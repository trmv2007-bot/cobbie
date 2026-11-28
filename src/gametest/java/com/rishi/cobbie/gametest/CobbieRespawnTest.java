package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.Difficulty;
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
                return null;
            });

            CobbieTestSupport.command(server, "kill @e[type=cobbie:cobbie]");
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isEmpty(), 100);
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not die", t);
            }
            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).isPresent(), 200);
            } catch (Throwable t) {
                throw new AssertionError("Cobbie did not respawn after death", t);
            }

            List<CobbieEntity> alive = server.computeOnServer(s -> s.overworld()
                    .getEntitiesOfClass(CobbieEntity.class, new net.minecraft.world.phys.AABB(
                            CobbieTestSupport.owner(s).blockPosition()).inflate(48)));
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
            if (ownerDiamonds != 5 || returnedDiamonds != 0) {
                throw new AssertionError("Death items duplicated or vanished: owner=" + ownerDiamonds
                        + " returned=" + returnedDiamonds);
            }
            System.out.println("[gametest] respawn ok: same owner/name/XP, items remain with owner");
        }
    }
}
