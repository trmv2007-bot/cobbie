package com.rishi.cobbie.gametest;

import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/**
 * The refusal: ice over the water, no way up where he is, and what he does instead of drowning quietly.
 *
 * <p>Half of a four-by-twenty-two tank is iced over flush with the water and half is open. He starts under
 * the ice with a full lung and you on the far bank, so nothing about the goal points at the open half —
 * the only thing that does is the rule. The reads are: the line naming what stopped him, said once; a
 * column with air above it at the end; his eyes out of the water; and his health untouched, because a
 * companion who reports an escape and takes the drown damage anyway has not escaped.
 *
 * <p>The ice is placed with a command because a test world has no freeze cycle; the water under it is real
 * water and the lid is a real block, so the lid is read by the same code a frozen lake would be.
 *
 * Run with {@code ./gradlew runClientGameTest -PcobbieTests=Surface}.
 */
public final class CobbieSurfaceRefusalTest implements FabricClientGameTest {

    private static final int LID = 10;
    private static final int LENGTH = 22;
    private static final int DEPTH = 4;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);

            BlockPos start = server.computeOnServer(s -> CobbieTestSupport.owner(s).blockPosition());
            int ground = start.getY();
            int x = start.getX() + 8;
            int z = start.getZ() + 8;
            int top = CobbieTestSupport.waterTank(server, x, z, ground, 4, LENGTH, DEPTH);

            // The lid over the near half only.
            server.computeOnServer(s -> {
                CobbieTestSupport.command(s, "fill " + (x - 1) + " " + (top + 1) + " " + z + " "
                        + (x + 4) + " " + (top + 1) + " " + (z + LID - 1) + " minecraft:ice");
                return null;
            });
            boolean ready = server.computeOnServer(s -> s.overworld().getBlockState(
                    new BlockPos(x + 1, top + 1, z + 1)).is(Blocks.ICE)
                    && s.overworld().getBlockState(new BlockPos(x + 1, top + 1, z + LID + 2)).isAir()
                    && s.overworld().getFluidState(new BlockPos(x + 1, top, z + 1)).isSource());
            if (!ready) throw new AssertionError("Setup failed: the tank is not iced over its first half and "
                    + "open over its second");

            server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                cobbie.teleportTo(s.overworld(), x + 1.5, ground, z + 1.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                cobbie.setAirSupply(300);
                return null;
            });
            // You beside the open half, close enough that no separation return fires and far enough that
            // following is a reason to swim along the tank and not to surface where he is — the lid is the
            // only thing that decides this.
            server.computeOnServer(s -> {
                CobbieTestSupport.owner(s).teleportTo(s.overworld(), x + 6.5, ground, z + LID + 4.5,
                        java.util.Set.of(), 0.0F, 0.0F, true);
                return null;
            });
            long startTick = server.computeOnServer(MinecraftServer::getTickCount);
            float healthBefore = health(server);

            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s)
                        .map(c -> c.saidRecently("so i am going to open water")).orElse(false), 160);
            } catch (Throwable t) {
                throw new AssertionError("He was under a lid with a lungful of air and never said what stopped "
                        + "him; he said " + lines(server) + ", he is at " + where(server), t);
            }

            try {
                server.waitFor(s -> CobbieTestSupport.cobbie(s).map(c -> {
                    BlockPos at = c.blockPosition();
                    return com.rishi.cobbie.survival.Breath.surfaceOpen(s.overworld(), at)
                            && !c.isEyeInFluid(FluidTags.WATER);
                }).orElse(false), 600);
            } catch (Throwable t) {
                throw new AssertionError("He stayed under the ice instead of swimming to the open half; he is at "
                        + where(server) + ", " + describe(server), t);
            }

            long ticks = server.computeOnServer(MinecraftServer::getTickCount) - startTick;
            float healthAfter = health(server);
            if (healthAfter < healthBefore - 0.001F) {
                throw new AssertionError("He found open water but took " + (healthBefore - healthAfter)
                        + " damage on the way; he said " + lines(server));
            }
            int said = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
                if (cobbie == null) return 0;
                return (int) cobbie.recentLines().stream()
                        .filter(l -> l.contains("so i am going to open water")).count();
            });
            if (said != 1) {
                throw new AssertionError("The refusal line was said " + said + " times, not once; he said "
                        + lines(server));
            }
            // His eye dips in and out at the lid, so the low-air line is the one that used to repeat: the
            // episode ends after a second of quiet, not on a single calm tick.
            int lowAir = server.computeOnServer(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElse(null);
                if (cobbie == null) return 0;
                return (int) cobbie.recentLines().stream()
                        .filter(l -> l.contains("my air is running out")).count();
            });
            if (lowAir > 1) {
                throw new AssertionError("The low-air line was said " + lowAir + " times in one escape, not "
                        + "once; he said " + lines(server));
            }

            System.out.println("[gametest] surface refusal ok: iced over z=" + z + ".." + (z + LID - 1)
                    + ", eyes out at " + where(server) + " after " + ticks + " ticks, health " + healthBefore
                    + " -> " + healthAfter + ", one line: " + lines(server));
        }
    }

    private static float health(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().getHealth());
    }

    private static String describe(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(com.rishi.cobbie.survival.Breath::describe).orElse("no cobbie"));
    }

    private static List<String> lines(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(CobbieEntity::recentLines).orElse(List.of()));
    }

    private static String where(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s)
                .map(c -> c.blockPosition().toShortString() + " surfaceOpen="
                        + com.rishi.cobbie.survival.Breath.surfaceOpen(s.overworld(), c.blockPosition()))
                .orElse("nowhere near the owner"));
    }
}
