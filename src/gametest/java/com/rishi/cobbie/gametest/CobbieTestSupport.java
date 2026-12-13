package com.rishi.cobbie.gametest;

import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntities;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Shared setup for the in-game tests: a normal-preset world, the owner, and the one companion that
 * belongs to them. Every test drives Cobbie the way a player does — commands are dispatched from
 * the owner's command source, because a console source cannot spawn or own a companion.
 */
final class CobbieTestSupport {

    private CobbieTestSupport() {
    }

    static TestSingleplayerContext createWorld(ClientGameTestContext context, Difficulty difficulty,
                                               WorldCreationUiState.SelectedGameMode mode) {
        return createWorld(context, difficulty, mode, WorldPresets.NORMAL);
    }

    /**
     * Action tests use a flat world: level ground with no hillside between him and the block means a
     * red test is about his pathfinding and not about the terrain he happened to spawn in.
     */
    static TestSingleplayerContext createFlatWorld(ClientGameTestContext context, Difficulty difficulty,
                                                   WorldCreationUiState.SelectedGameMode mode) {
        return createWorld(context, difficulty, mode, WorldPresets.FLAT);
    }

    private static TestSingleplayerContext createWorld(ClientGameTestContext context, Difficulty difficulty,
                                                       WorldCreationUiState.SelectedGameMode mode,
                                                       net.minecraft.resources.ResourceKey<net.minecraft.world.level.levelgen.presets.WorldPreset> preset) {
        return context.worldBuilder()
                .setUseConsistentSettings(true)
                .adjustSettings(state -> {
                    state.getNormalPresetList().stream()
                            .filter(e -> e.preset().unwrapKey().map(preset::equals).orElse(false))
                            .findFirst()
                            .ifPresent(state::setWorldType);
                    state.setGameMode(mode);
                    state.setDifficulty(difficulty);
                    state.setAllowCommands(true);
                })
                .create();
    }

    static void awaitWorld(ClientGameTestContext context) {
        context.waitFor(mc -> mc.player != null && mc.level != null, 400);
    }

    static ServerPlayer owner(MinecraftServer server) {
        return server.getPlayerList().getPlayers().get(0);
    }

    static void command(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(owner(server).createCommandSourceStack(), command);
    }

    static void command(TestServerContext server, String command) {
        server.computeOnServer(s -> {
            CobbieTestSupport.command(s, command);
            return null;
        });
    }

    static Optional<CobbieEntity> cobbie(MinecraftServer server) {
        return cobbie(server, 48);
    }

    /**
     * The companion within {@code radius} of the owner. A test that deliberately walks him a long
     * way off needs a wider box than the everyday 48, or it finds nothing exactly when the
     * behaviour under test is "he came back from far away".
     */
    static Optional<CobbieEntity> cobbie(MinecraftServer server, int radius) {
        if (server.getPlayerList().getPlayers().isEmpty()) {
            return Optional.empty();
        }
        ServerPlayer owner = owner(server);
        ServerLevel level = server.overworld();
        AABB box = new AABB(owner.blockPosition()).inflate(radius, 32, radius);
        List<Entity> found = level.getEntities((Entity) null, box, e -> e.getType() == CobbieEntities.COBBIE);
        return found.isEmpty() ? Optional.empty() : Optional.of((CobbieEntity) found.get(0));
    }

    /** One entity by id, or null when it is gone. */
    static Entity entity(MinecraftServer server, java.util.UUID id) {
        return server.overworld().getEntity(id);
    }

    /**
     * Summon exactly one new entity and return it, by diffing the ids around {@code at} rather than
     * matching the nearest body.
     *
     * <p>A spawn helper that matched by proximity returned the previous zombie in 0.127.0 — one body
     * was measured against itself — and a measurement taken against the wrong body reads like a code
     * defect. The diff makes "the body this case prepared" a fact rather than a hope.
     */
    static java.util.UUID summonNew(TestServerContext server, String summon, Class<? extends Entity> type,
                                    BlockPos at) {
        return server.computeOnServer(s -> {
            java.util.Set<java.util.UUID> before = s.overworld()
                    .getEntitiesOfClass(type, new AABB(at).inflate(24)).stream()
                    .map(Entity::getUUID).collect(java.util.stream.Collectors.toSet());
            command(s, summon);
            List<? extends Entity> fresh = s.overworld()
                    .getEntitiesOfClass(type, new AABB(at).inflate(24)).stream()
                    .filter(e -> !before.contains(e.getUUID())).toList();
            if (fresh.size() != 1) {
                throw new AssertionError("expected one new " + type.getSimpleName() + " at " + at
                        + " but found " + fresh.size() + " — the summon did not do what the case assumes");
            }
            return fresh.get(0).getUUID();
        });
    }

    static CobbieEntity spawn(ClientGameTestContext context, TestServerContext server) {
        awaitQuietBrain(server);
        command(server, "spawncobbie");
        try {
            server.waitFor(s -> cobbie(s).isPresent(), 400);
        } catch (Throwable t) {
            throw new AssertionError("/spawncobbie never produced a companion near the owner", t);
        }
        CobbieEntity spawned = server.computeOnServer(s -> cobbie(s).orElseThrow());
        forgetEverything(server);
        return spawned;
    }

    /**
     * Empty the companion's memory book for this owner.
     *
     * <p>The world is built fresh for every test class, but {@code config/cobbie_memories.json} is not: it
     * is one file in the run directory, shared by every class in a run and kept from the run before. A place
     * the last class (or the last run) named is therefore a real remembered place in this world's
     * coordinates — and from 0.89.0 a remembered place is a guard radius around the owner's things. That
     * poisoned three classes before anybody thought to look at the file, so a fresh world now starts with an
     * empty book.
     */
    static void forgetEverything(TestServerContext server) {
        server.computeOnServer(s -> {
            java.util.UUID owner = owner(s).getUUID();
            int known = com.rishi.cobbie.memory.OperationalMemory.entries(owner).size();
            for (int i = 0; i < known; i++) {
                com.rishi.cobbie.memory.WorldMemory.forget(owner, 1);
            }
            return null;
        });
    }

    /** Wait for the connection probe to settle into "connected" (nameplate "§eCobbie"). */
    static void awaitBrain(TestServerContext server) {
        try {
            server.waitFor(s -> cobbie(s).map(c -> {
                String name = c.getCustomName() == null ? "" : c.getCustomName().getString();
                return name.endsWith("Cobbie");
            }).orElse(false), 600);
        } catch (Throwable t) {
            String name = server.computeOnServer(s -> cobbie(s)
                    .map(c -> c.getCustomName() == null ? "" : c.getCustomName().getString())
                    .orElse("no cobbie"));
            throw new AssertionError("Cobbie never reached a connected brain; nameplate was \"" + name + "\"", t);
        }
    }

    static void permit(TestServerContext server, String which, boolean on) {
        command(server, "cobbie permit " + which + " " + (on ? "on" : "off"));
    }

    /**
     * The process-wide switch state, read before a class changes it so the class can put every value
     * back where it found it.
     *
     * <p>The harness keeps one {@link CobbieConfig} for the whole run: a class that leaves exploration
     * off changes the next class's world as surely as one that leaves it on, and a class that narrows
     * the config for its own scene must not hand the narrowed world to its neighbours. Declare one in
     * the try-with-resources that owns the world, before the world is created, and it closes after the
     * world does:
     *
     * <pre>{@code
     * try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
     *      TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(...)) {
     *     ...
     * }
     * }</pre>
     */
    static final class Switches implements AutoCloseable {
        /** The names {@code /cobbie permit} takes, in the order the values are read back. */
        private static final String[] PERMITS = {"mining", "building", "combat", "player_combat",
                "exploration", "collection", "crafting", "containers", "ender_chest"};

        private final boolean[] permits;
        private final CobbieConfig.AutonomyMode autonomy;

        private Switches(boolean[] permits, CobbieConfig.AutonomyMode autonomy) {
            this.permits = permits;
            this.autonomy = autonomy;
        }

        static Switches now() {
            return new Switches(new boolean[]{
                    CobbieConfig.isMiningAllowed(),
                    CobbieConfig.isBuildingAllowed(),
                    CobbieConfig.isCombatAllowed(),
                    CobbieConfig.isPlayerCombatAllowed(),
                    CobbieConfig.isExplorationAllowed(),
                    CobbieConfig.isCollectionAllowed(),
                    CobbieConfig.isCraftingAllowed(),
                    CobbieConfig.isContainersAllowed(),
                    CobbieConfig.isEnderChestAllowed()},
                    CobbieConfig.getAutonomyMode());
        }

        /** Only what differs is written, so a class that changed nothing writes nothing. */
        void restore() {
            Switches now = now();
            for (int i = 0; i < PERMITS.length; i++) {
                if (now.permits[i] != permits[i]) {
                    CobbieConfig.setPermission(PERMITS[i], permits[i] ? "on" : "off");
                }
            }
            if (now.autonomy != autonomy) {
                CobbieConfig.setAutonomyMode(autonomy.name());
            }
        }

        @Override
        public void close() {
            restore();
        }
    }

    /**
     * Wait until no model request is in flight anywhere in the process.
     *
     * <p>{@code CobbieBrain.inFlightCount()} is static and shared by every test class in one run, so
     * "he is not thinking" is only meaningful once the previous class's reply has landed — a request
     * started in the last world can still be running, and a fresh companion then looks like he is
     * thinking about a conversation from a world that no longer exists. Spawning waits on this, and so
     * does the status tag's precondition.
     *
     * <p>The bound is 2600 ticks (130 s at the harness's 20 ticks/s), not the 600 that a hosted reply
     * needed. A cold {@code lfm2.5:8b} takes 32–42 s to answer its first request, and the client's own
     * local-provider floor is 120 s; 600 ticks expired with one request in flight on the first quiet
     * wait after a cold load, which is a bound that is wrong for the approved local model rather than a
     * stuck request. The counter drains within that budget on this machine; if it does not, the request
     * really is stuck and the message says so.
     */
    static void awaitQuietBrain(TestServerContext server) {
        try {
            server.waitFor(s -> CobbieBrain.inFlightCount() == 0, 2600);
        } catch (Throwable t) {
            throw new AssertionError("A model request was still in flight after 2600 ticks ("
                    + CobbieBrain.inFlightCount() + " outstanding); the counter never dropped back to zero, "
                    + "which is a stuck request and not a status-tag problem", t);
        }
    }

    /**
     * A stone-walled tank of still water standing on the flat world's grass, open at the top.
     *
     * <p>The classic flat preset is grass at y-1 and bedrock at y-4, so a pool deeper than three blocks
     * cannot be dug: it has to be built up. The floor is the ground, the walls are one block thick and
     * one block higher than the water, and the water is source blocks from the floor to the top, so a
     * body in it is in real water with a real surface. Returns the Y of the top water block.
     */
    static int waterTank(TestServerContext server, int x, int z, int ground, int width, int length, int depth) {
        server.computeOnServer(s -> {
            command(s, "fill " + (x - 1) + " " + ground + " " + (z - 1) + " "
                    + (x + width) + " " + (ground + depth - 1) + " " + (z + length) + " minecraft:stone");
            command(s, "fill " + x + " " + ground + " " + z + " "
                    + (x + width - 1) + " " + (ground + depth - 1) + " " + (z + length - 1) + " minecraft:water");
            return null;
        });
        return ground + depth - 1;
    }

    /**
     * What a right-click on him does from a given sneaking state — the same call the server makes
     * when the client sends its interaction packet, so the shift gate is the real one.
     */
    static net.minecraft.world.InteractionResult rightClick(TestServerContext server, boolean sneaking) {
        return server.computeOnServer(s -> {
            ServerPlayer owner = owner(s);
            CobbieEntity cobbie = cobbie(s).orElseThrow();
            owner.setShiftKeyDown(sneaking);
            try {
                return owner.interactOn(cobbie, net.minecraft.world.InteractionHand.MAIN_HAND,
                        net.minecraft.world.phys.Vec3.atCenterOf(cobbie.blockPosition()));
            } finally {
                owner.setShiftKeyDown(false);
            }
        });
    }

    /**
     * Run a slash command as the owner and return everything it answered.
     *
     * <p>A command's reply is chat, which a test cannot read back — so the owner's own source stack is
     * used with only the sink swapped: permissions, entity and position are the real ones, and the text
     * lands in a string instead of in his chat window.
     */
    static String captureCommand(TestServerContext server, String command) {
        return server.computeOnServer(s -> {
            StringBuilder out = new StringBuilder();
            CommandSource sink = new CommandSource() {
                @Override
                public void sendSystemMessage(Component component) {
                    out.append(component.getString()).append(' ');
                }

                @Override
                public boolean acceptsSuccess() {
                    return true;
                }

                @Override
                public boolean acceptsFailure() {
                    return true;
                }

                @Override
                public boolean shouldInformAdmins() {
                    return false;
                }
            };
            s.getCommands().performPrefixedCommand(owner(s).createCommandSourceStack().withSource(sink), command);
            return out.toString();
        });
    }

    /**
     * Wait until the plan in flight has finished.
     *
     * <p>Plan-shaped assertions go wrong in one way above all others: reading a value before the plan
     * that changes it has run. A test that queues a second job while the first is still retrying then
     * asserts against a job that has not started, and the failure reads like a product bug — it looked
     * exactly like that twice. Waiting on the plan itself, rather than on a side effect that may arrive
     * later, is the fix, and it belongs here so no new test has to rediscover it.
     */
    static void awaitPlanSettled(TestServerContext server, int ticks) {
        try {
            server.waitFor(s -> cobbie(s).map(c -> c.lastPlan() == null || c.lastPlan().isFinished())
                    .orElse(false), ticks);
        } catch (Throwable t) {
            throw new AssertionError("The plan never settled; it is "
                    + server.computeOnServer(s -> cobbie(s)
                    .map(c -> c.lastPlan() == null ? "none" : c.lastPlan().status().toString())
                    .orElse("no companion")), t);
        }
    }

    /**
     * A square to build in, where the builder stands, and the face a player standing there would click.
     *
     * @param square  the square the block has to appear in
     * @param feet    where the builder's feet are
     * @param clicked the block the builder clicks
     * @param face    the face of that block the builder clicks
     */
    record Spot(BlockPos square, BlockPos feet, BlockPos clicked, Direction face) {

        /** The same stance and the same click, moved sideways: the square an oracle is placed in. */
        Spot moved(int dx, int dz) {
            return new Spot(square.offset(dx, 0, dz), feet.offset(dx, 0, dz), clicked.offset(dx, 0, dz), face);
        }
    }

    /**
     * What the game gives <em>a real player</em>, standing at this spot, who clicks that face with that
     * item in hand.
     *
     * <p>This is the oracle every placement in these tests is measured against, and it is deliberately
     * the same call the server performs for a client with an item in hand — the owner's own
     * {@code gameMode.useItemOn}, with the stance and the click named by the test. Nothing of Cobbie's
     * placement path is on it, so a state that differs from this one is a state the game would not have
     * produced for a player standing in the same place.
     */
    static BlockState playerUseOnBlock(TestServerContext server, Spot where, Item item) {
        return playerClickAt(server, where.feet(), where.square(),
                new BlockHitResult(Vec3.atCenterOf(where.clicked()).relative(where.face(), 0.5),
                        where.face(), where.clicked(), false), item);
    }

    /**
     * The same oracle, but with the click named as a point rather than a face centre.
     *
     * <p>A player's aim carries a height, and one block's rules read it: {@code SlabBlock} is
     * {@code type=top} when {@code getClickLocation().y - clickedPos.y > 0.5} and {@code type=bottom}
     * otherwise (26.3 {@code SlabBlock.getStateForPlacement}). A face-centre click is exactly 0.5, so
     * every slab a face-centre click places is bottom; the upper-half and lower-half clicks are how the
     * game is asked for the two states.
     *
     * @param target the square the block has to appear in
     * @param hit    the click, exactly as the client sends it: block, face, and location
     */
    static BlockState playerClickAt(TestServerContext server, BlockPos feet, BlockPos target,
                                    BlockHitResult hit, Item item) {
        return server.computeOnServer(s -> {
            ServerPlayer owner = owner(s);
            ServerLevel level = s.overworld();
            Vec3 aim = hit.getLocation();
            double dx = aim.x - (feet.getX() + 0.5);
            double dy = aim.y - (feet.getY() + 1.62);
            double dz = aim.z - (feet.getZ() + 0.5);
            double flat = Math.sqrt(dx * dx + dz * dz);
            float yaw = (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f;
            float pitch = (float) (-(Math.atan2(dy, flat) * 180.0 / Math.PI));
            owner.teleportTo(level, feet.getX() + 0.5, feet.getY(),
                    feet.getZ() + 0.5, Set.of(), yaw, pitch, true);
            ItemStack stack = new ItemStack(item, 1);
            owner.setItemInHand(InteractionHand.MAIN_HAND, stack);
            try {
                owner.gameMode.useItemOn(owner, level, stack, InteractionHand.MAIN_HAND, hit);
                return level.getBlockState(target);
            } finally {
                owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        });
    }

    /** Put him on a block, standing still, which is where a placement is made from. */
    static void stand(TestServerContext server, BlockPos feet) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = cobbie(s).orElseThrow();
            cobbie.getNavigation().stop();
            cobbie.teleportTo(s.overworld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
                    Set.of(), cobbie.getYRot(), 0.0f, true);
            cobbie.getNavigation().stop();
            return null;
        });
    }

    /** Ask him to put one of these blocks in this square; returns the plan's refusal, or null. */
    static String offerPlace(TestServerContext server, BlockPos square, Item item) {
        String blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(net.minecraft.world.level.block.Block.byItem(item)).toString();
        return server.computeOnServer(s -> cobbie(s).orElseThrow()
                .offerPlan("place a block of " + blockId + " here",
                        List.of(new com.rishi.cobbie.action.ActionIntent(
                                com.rishi.cobbie.action.ActionVocabulary.PLACE, blockId,
                                square.getX(), square.getY(), square.getZ(), ""))));
    }

    /** A blockstate as the world holds it: the block's id and every property, for a failure message. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static String stateText(BlockState state) {
        StringBuilder sb = new StringBuilder(
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        var properties = state.getProperties();
        if (!properties.isEmpty()) {
            sb.append('[');
            boolean first = true;
            for (var property : properties) {
                if (!first) sb.append(',');
                first = false;
                sb.append(property.getName()).append('=')
                        .append(((net.minecraft.world.level.block.state.properties.Property) property)
                                .getName(state.getValue(property)));
            }
            sb.append(']');
        }
        return sb.toString();
    }

    /** The last plan's report, for a message about a placement that did not happen. */
    static String lastReport(TestServerContext server) {
        return server.computeOnServer(s -> cobbie(s).map(CobbieEntity::lastPlan)
                .map(plan -> plan.status() + " :: " + plan.report()).orElse("no plan"));
    }

    /** Put a block in the world through the command system, so the arena is exactly what the test means. */
    static void stoneAt(TestServerContext server, BlockPos pos) {
        command(server, "setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:stone");
    }

    /**
     * The whole claim of a placement, in one place: he builds it, the owner builds the same thing from
     * the identical stance on an identical square, and the two blockstates have to agree — plus the
     * properties the test names, so a failure points at {@code half} or {@code facing} rather than at
     * "the states differ".
     *
     * @param blockId the block that must end up in the square
     * @param named   properties that must read this way; empty means the block carries none
     */
    static void placedLikeAPlayer(TestServerContext server, String what, Item item, Spot subject, Spot oracle,
            String blockId, Map<String, String> named) {
        BlockState byPlayer = playerUseOnBlock(server, oracle, item);
        if (byPlayer.isAir()) {
            throw new AssertionError(what + ": the owner's own right-click placed nothing at "
                    + oracle.square() + " either, so this case cannot be measured");
        }
        server.computeOnServer(s -> {
            cobbie(s).orElseThrow().addItem(new ItemStack(item, 1));
            return null;
        });
        stand(server, subject.feet());
        String refusal = offerPlace(server, subject.square(), item);
        if (refusal != null) throw new AssertionError(what + ": the plan was refused — " + refusal);
        // Wait for the square itself, not only for the plan: a finished plan from the previous case
        // would satisfy "settled" before this one has started.
        try {
            server.waitFor(s -> !s.overworld().getBlockState(subject.square()).isAir(), 400);
        } catch (Throwable ignored) {
            // the assertion below says what the square holds instead, with the plan's report
        }
        awaitPlanSettled(server, 400);

        BlockState placed = server.computeOnServer(s -> s.overworld().getBlockState(subject.square()));
        if (placed.isAir()) {
            throw new AssertionError(what + ": nothing was placed at " + subject.square() + ". "
                    + lastReport(server));
        }
        if (!placed.equals(byPlayer)) {
            throw new AssertionError(what + ": a player standing where he stood gets "
                    + stateText(byPlayer) + ", and he built " + stateText(placed) + ". "
                    + lastReport(server));
        }
        String text = server.computeOnServer(s -> stateText(s.overworld().getBlockState(subject.square())));
        if (!text.startsWith(blockId)) {
            throw new AssertionError(what + ": " + subject.square() + " holds " + text + " instead of "
                    + blockId);
        }
        if (named.isEmpty() && text.contains("[")) {
            throw new AssertionError(what + ": this block should carry no properties, and reads " + text);
        }
        for (Map.Entry<String, String> property : new LinkedHashMap<>(named).entrySet()) {
            String want = property.getKey() + "=" + property.getValue();
            if (!text.contains(want)) {
                throw new AssertionError(what + ": " + subject.square() + " should read " + want
                        + " and reads " + text);
            }
        }
    }

    /**
     * Let this many ticks elapse. A predicate like {@code tick % 20 == 0} matches on the <b>first</b>
     * tick divisible by twenty, so it waits nothing — two negatives in this suite passed in a second
     * while claiming twenty and forty-five. Time is measured, not requested.
     */
    static int elapsed(TestServerContext server, int ticks) {
        int start = server.computeOnServer(MinecraftServer::getTickCount);
        server.waitFor(s -> s.getTickCount() - start >= ticks, ticks + 200);
        return server.computeOnServer(MinecraftServer::getTickCount) - start;
    }

    /** Teleport the owner properly: a server-side snap is undone by the client's next position packet. */
    static void teleportOwner(TestServerContext server, double dx, double dy, double dz) {
        server.computeOnServer(s -> {
            ServerPlayer owner = owner(s);
            owner.teleportTo(s.overworld(), owner.getX() + dx, owner.getY() + dy, owner.getZ() + dz,
                    Set.of(), owner.getYRot(), owner.getXRot(), true);
            return null;
        });
    }

    /**
     * Walk him at a square the way the navigator does, one tick at a time.
     *
     * <p>The game's {@code MoveControl} is a one-shot: {@code setWantedPosition} arms it for the tick it
     * is called on, the control drops back to waiting, and the navigator re-arms it every tick from
     * {@code followThePath}. A test that aims him once and then waits is a test of a body that takes one
     * step and then stands there, which is exactly what it looks like.
     *
     * @return what the walk saw, so a caller can assert about the path rather than only the ending
     */
    static Walk walkAt(TestServerContext server, double x, double y, double z, int ticks) {
        Walk walk = new Walk(
                server.computeOnServer(s -> cobbie(s).map(CobbieEntity::getY).orElse(0.0)),
                server.computeOnServer(s -> cobbie(s).map(CobbieEntity::getX).orElse(0.0)));
        int start = server.computeOnServer(MinecraftServer::getTickCount);
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = cobbie(s).orElse(null);
                if (cobbie == null) return false;
                cobbie.getMoveControl().setWantedPosition(x, y, z, 1.0);
                walk.observe(cobbie);
                return s.getTickCount() - start >= ticks;
            }, ticks + 200);
        } catch (Throwable ignored) {
            // The window is the point; the predicate only says when it is over.
        }
        return walk;
    }

    /** What a walk saw while it was happening: the lowest point, how far, and what the body did. */
    static final class Walk {
        private double lowest;
        private double farthest;
        private boolean airborne;
        private boolean crawling;
        private boolean sneaked;

        Walk(double startY, double startX) {
            this.lowest = startY;
            this.farthest = startX;
        }

        void observe(CobbieEntity cobbie) {
            lowest = Math.min(lowest, cobbie.getY());
            farthest = Math.max(farthest, cobbie.getX());
            if (!cobbie.onGround()) airborne = true;
            if (cobbie.isCrawling()) crawling = true;
            if (cobbie.isShiftKeyDown()) sneaked = true;
        }

        double lowest() {
            return lowest;
        }

        double farthest() {
            return farthest;
        }

        boolean airborne() {
            return airborne;
        }

        boolean crawling() {
            return crawling;
        }

        boolean sneaked() {
            return sneaked;
        }
    }
}
