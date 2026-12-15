package com.rishi.cobbie.gametest;

import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.config.CobbieConfig;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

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

    /**
     * Run a slash command as the owner, and refuse to let the parser drop it silently.
     *
     * <p>{@code performPrefixedCommand} answers nothing: a command the dispatcher cannot parse writes
     * "Unknown or incomplete command" and marks the offending word with {@code <--[HERE]}, and the
     * fixture carries on with the world in its default state. That is how twelve classes measured a
     * default world while their setup line said otherwise — 26.3 renamed every game rule to snake_case
     * and {@code gamerule advanceTime false} became a paragraph in chat (RIS-217). Anything that sets a
     * rule goes through {@link #rule} now; this check is what catches the next renamed id before a case
     * is built on it.
     *
     * <p>Only the parse rejection is an assertion: a command that parses and then declines ("already at
     * that time", "no entity was found") is a different fact and is left to the caller's own read-back,
     * which is where the premise belongs.
     */
    static void command(MinecraftServer server, String command) {
        StringBuilder said = new StringBuilder();
        server.getCommands().performPrefixedCommand(
                owner(server).createCommandSourceStack().withSource(sink(said)), command);
        String reply = said.toString();
        if (reply.contains("<--[HERE]") || reply.contains("Unknown or incomplete command")) {
            throw new AssertionError("/" + command + " was rejected by the command parser: " + reply.trim()
                    + ". The fixture ran with the world it did not ask for");
        }
    }

    /**
     * Summon a mob at a point and answer the body the game made.
     *
     * <p>The failure this exists for: a spawn helper that summons and then asks "which zombie is near
     * that square" finds a body that was already there, so two calls name one zombie and the case
     * measures a body against itself. The identity is the set difference of entity ids around the spot —
     * taken wider before than after, so a body already standing just outside the post box cannot be
     * mistaken for the new one — and the type is read back off the body, so a summon the game refused
     * cannot answer with a neighbour of another kind.
     *
     * @param entityId registry id, with or without the {@code minecraft:} namespace
     * @param nbt      the command's NBT (an empty string for none)
     */
    static UUID summon(TestServerContext server, String entityId, BlockPos at, String nbt) {
        String id = entityId.contains(":") ? entityId : "minecraft:" + entityId;
        return server.computeOnServer(s -> {
            Set<UUID> before = idsNear(s, at, 8.0);
            String full = "summon " + id + " " + (at.getX() + 0.5) + " " + at.getY() + " "
                    + (at.getZ() + 0.5) + (nbt == null || nbt.isBlank() ? "" : " " + nbt);
            command(s, full);
            List<Entity> fresh = new ArrayList<>();
            for (Entity body : s.overworld().getEntitiesOfClass(Entity.class, new AABB(at).inflate(2.0))) {
                if (!before.contains(body.getUUID())) {
                    fresh.add(body);
                }
            }
            if (fresh.size() != 1) {
                throw new AssertionError("/" + full + " produced " + fresh.size() + " new bodies ("
                        + fresh.stream().map(e -> e.getUUID() + " " + e.getName().getString()).toList()
                        + "); the helper cannot say which one it made");
            }
            Entity made = fresh.get(0);
            String madeId = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                    .getKey(made.getType()).toString();
            if (!madeId.equals(id)) {
                throw new AssertionError("/" + full + " made " + madeId + " (" + made.getUUID()
                        + ") instead of " + id);
            }
            return made.getUUID();
        });
    }

    private static Set<UUID> idsNear(MinecraftServer server, BlockPos at, double radius) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (Entity body : server.overworld().getEntitiesOfClass(Entity.class, new AABB(at).inflate(radius))) {
            ids.add(body.getUUID());
        }
        return ids;
    }

    /**
     * Set a game rule the way the game keeps it, and read it back.
     *
     * <p>Two lies live in the old shape. The command parser accepts a rule id only if 26.3 knows it, and
     * a rejected one leaves the default in place; and a fixture that sets a rule it depends on never
     * looked at the value afterwards. This writes through {@code GameRules.set} — no parser, no string —
     * and throws unless the rule reads back what was asked for, so a rule this level's ruleset does not
     * carry is a failure at the setup line rather than a quiet default.
     */
    static <T> void rule(TestServerContext server, GameRule<T> rule, T value) {
        server.computeOnServer(s -> {
            GameRules rules = s.overworld().getGameRules();
            rules.set(rule, value, s);
            T now;
            try {
                now = rules.get(rule);
            } catch (Throwable missing) {
                throw new AssertionError("the overworld's rule set does not carry " + rule.id()
                        + ", so the fixture's scene cannot be set", missing);
            }
            if (!Objects.equals(now, value)) {
                throw new AssertionError("gamerule " + rule.id() + " reads " + rule.serialize(now)
                        + " after being set to " + rule.serialize(value));
            }
            return null;
        });
    }

    /**
     * Move the overworld clock to a named marker ({@code day}, {@code noon}, {@code midnight}) and
     * check the clock is there.
     *
     * <p>{@code time set} is a parse-checked command again, but "already at that time" is a legal
     * decline and a clock that never moved is what a night fixture would then measure. The read-back is
     * the premise: the clock must be within a second of the marker.
     */
    static void timeTo(TestServerContext server, String marker, long markerTicks) {
        command(server, "time set " + marker);
        long now = server.computeOnServer(s -> s.overworld().getOverworldClockTime());
        long inDay = Math.floorMod(now, 24000L);
        long distance = Math.abs(inDay - markerTicks);
        distance = Math.min(distance, 24000L - distance);
        if (distance > 20L) {
            throw new AssertionError("time set " + marker + " left the overworld clock at " + inDay
                    + " ticks of the day (" + now + " absolute), not " + markerTicks);
        }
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
     * The companion this owner owns, within {@code radius} of them — and never a body picked out of a
     * list because it happened to come first.
     *
     * <p>This used to answer with {@code getEntities(box).get(0)}: a proximity search whose order is the
     * level's own, so two bodies of the same type inside one box made the helper name whichever the
     * storage returned. {@code CobbieThreatTest} lost a case to exactly that reading one zombie twice,
     * and a second relationship (a body near the owner that is not theirs) is not a body this helper
     * may ever return. Identity is {@code getOwner()}, in the level he is standing in. More than one is an
     * ambiguity the harness refuses to resolve silently — a case that says "the companion" would
     * otherwise measure an arbitrary one of them.
     *
     * <p>{@code radius} is a distance filter, not the identity: the vertical half-height stays at the
     * old 32 blocks so a companion below a cliff is still his.
     */
    static Optional<CobbieEntity> cobbie(MinecraftServer server, int radius) {
        if (server.getPlayerList().getPlayers().isEmpty()) {
            return Optional.empty();
        }
        ServerPlayer owner = owner(server);
        List<CobbieEntity> mine = ownedCompanions(owner);
        if (mine.size() > 1) {
            throw new AssertionError("the owner has " + mine.size() + " companions (" + namesOf(mine)
                    + "); \"the companion\" is ambiguous, and answering it with the first one in the"
                    + " level's list is how a case measures a body it did not mean");
        }
        if (mine.isEmpty()) {
            return Optional.empty();
        }
        CobbieEntity only = mine.get(0);
        return within(only, owner, radius) ? Optional.of(only) : Optional.empty();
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

    /**
     * Every live, unremoved companion whose owner is this player, in the level the owner is in.
     *
     * <p>One level, not all of them: two dimensions share a coordinate space, and a body at the same x/y/z
     * in the nether is not the one standing beside them in the overworld.
     */
    private static List<CobbieEntity> ownedCompanions(ServerPlayer owner) {
        UUID ownerId = owner.getUUID();
        List<CobbieEntity> mine = new ArrayList<>();
        if (!(owner.level() instanceof ServerLevel level)) {
            return mine;
        }
        for (CobbieEntity cobbie : level.getEntities(EntityTypeTest.forClass(CobbieEntity.class),
                e -> ownerId.equals(e.getOwner()))) {
            if (!cobbie.isRemoved() && cobbie.isAlive()) {
                mine.add(cobbie);
            }
        }
        return mine;
    }

    private static Set<UUID> companionIds(MinecraftServer server) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (CobbieEntity cobbie : level.getEntities(EntityTypeTest.forClass(CobbieEntity.class), e -> true)) {
                ids.add(cobbie.getUUID());
            }
        }
        return ids;
    }

    private static CobbieEntity companionById(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity found = level.getEntity(id);
            if (found instanceof CobbieEntity cobbie) {
                return cobbie;
            }
        }
        return null;
    }

    private static boolean within(CobbieEntity cobbie, ServerPlayer owner, int radius) {
        return Math.abs(cobbie.getX() - owner.getX()) <= radius + 0.5
                && Math.abs(cobbie.getY() - owner.getY()) <= 32.5
                && Math.abs(cobbie.getZ() - owner.getZ()) <= radius + 0.5;
    }

    private static String namesOf(List<CobbieEntity> bodies) {
        List<String> lines = new ArrayList<>();
        for (CobbieEntity cobbie : bodies) {
            lines.add(cobbie.getUUID() + " at " + cobbie.blockPosition().toShortString());
        }
        return String.join(", ", lines);
    }

    /**
     * Spawn his companion and answer the body the command actually made.
     *
     * <p>The old version waited for "a companion exists near the owner" and returned whatever that box
     * found. It is one call, so the two usually agree — which is why the lie survived. It only takes a
     * leftover body from an earlier case, or a second companion, for the helper to return a body it did
     * not spawn, and then every assertion after it is about the wrong entity. This records the world's
     * companion ids before the command, requires exactly one new id, and answers that body by UUID,
     * asserting it is alive, present and owned by the player the command ran for.
     */
    static CobbieEntity spawn(ClientGameTestContext context, TestServerContext server) {
        awaitQuietBrain(server);
        UUID ownerId = server.computeOnServer(s -> owner(s).getUUID());
        Set<UUID> before = server.computeOnServer(CobbieTestSupport::companionIds);
        command(server, "spawncobbie");
        try {
            server.waitFor(s -> companionIds(s).stream().anyMatch(id -> !before.contains(id)), 400);
        } catch (Throwable t) {
            throw new AssertionError("/spawncobbie never produced a new companion for the owner; the world"
                    + " holds " + server.computeOnServer(CobbieTestSupport::companionIds), t);
        }
        List<UUID> fresh = server.computeOnServer(s -> companionIds(s).stream()
                .filter(id -> !before.contains(id)).toList());
        if (fresh.size() != 1) {
            throw new AssertionError("/spawncobbie made " + fresh.size() + " new bodies (" + fresh
                    + "); the harness cannot say which one the test is about");
        }
        UUID id = fresh.get(0);
        CobbieEntity spawned = server.computeOnServer(s -> companionById(s, id));
        if (spawned == null) {
            throw new AssertionError("the body /spawncobbie made (" + id + ") is not in any loaded level");
        }
        if (!id.equals(spawned.getUUID())) {
            throw new AssertionError("the helper returned a companion whose id is " + spawned.getUUID()
                    + ", not the one the command made (" + id + ")");
        }
        if (!ownerId.equals(spawned.getOwner())) {
            throw new AssertionError("the new companion is owned by " + spawned.getOwner()
                    + ", not by the player the command ran for (" + ownerId + ")");
        }
        if (spawned.isRemoved() || !spawned.isAlive()) {
            throw new AssertionError("the new companion is dead or removed at " + spawned.blockPosition());
        }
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

    /**
     * Wait until the connection probe reaches a state where the provider answered.
     *
     * <p>The premise used to be the nameplate: {@code name.endsWith("Cobbie")}. That was true in 0.17,
     * when the connected tag was just the name. Since the presentation work the tag is
     * {@code "§eCobbie §8· §7idle"} — it ends with the status word — so the predicate could never hold
     * again, and a class that waited on it failed with "never reached a connected brain" beside a
     * perfectly connected companion. The state is the fact: {@link CobbieBrain#lastState()} is what the
     * probe wrote, and {@code healthy()} is the same condition the connected tag was standing in for.
     */
    static void awaitBrain(TestServerContext server) {
        try {
            server.waitFor(s -> CobbieBrain.lastState().healthy(), 600);
        } catch (Throwable t) {
            String name = server.computeOnServer(s -> cobbie(s)
                    .map(c -> c.getCustomName() == null ? "" : c.getCustomName().getString())
                    .orElse("no cobbie"));
            throw new AssertionError("Cobbie never reached a healthy brain: " + CobbieBrain.lastState()
                    + " (" + CobbieBrain.lastStateDetail() + "); nameplate was \"" + name + "\"", t);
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
        private final CobbieConfig.ChatMode chatMode;

        private Switches(boolean[] permits, CobbieConfig.AutonomyMode autonomy,
                         CobbieConfig.ChatMode chatMode) {
            this.permits = permits;
            this.autonomy = autonomy;
            this.chatMode = chatMode;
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
                    CobbieConfig.getAutonomyMode(), CobbieConfig.getChatMode());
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
            if (now.chatMode != chatMode) {
                CobbieConfig.setChatMode(chatMode.name());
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
        int top = ground + depth - 1;
        server.computeOnServer(s -> {
            command(s, "fill " + (x - 1) + " " + ground + " " + (z - 1) + " "
                    + (x + width) + " " + (ground + depth - 1) + " " + (z + length) + " minecraft:stone");
            command(s, "fill " + x + " " + ground + " " + z + " "
                    + (x + width - 1) + " " + (ground + depth - 1) + " " + (z + length - 1) + " minecraft:water");
            // Read the tank back: the returned Y used to be arithmetic, so a fill the game refused left a
            // test measuring a pool that was never built. Every cell that has to be water is water, every
            // wall cell at the top is stone, and the top is open.
            for (int dx = x; dx < x + width; dx++) {
                for (int dz = z; dz < z + length; dz++) {
                    for (int y = ground; y <= top; y++) {
                        BlockPos cell = new BlockPos(dx, y, dz);
                        BlockState state = s.overworld().getBlockState(cell);
                        if (!state.is(Blocks.WATER)) {
                            throw new AssertionError("the water tank is " + stateText(state) + " at " + cell
                                    + ", not water");
                        }
                    }
                }
            }
            for (int dx = x - 1; dx <= x + width; dx++) {
                for (int dz : new int[]{z - 1, z + length}) {
                    BlockPos wall = new BlockPos(dx, top, dz);
                    if (!s.overworld().getBlockState(wall).is(Blocks.STONE)) {
                        throw new AssertionError("the tank's wall is " + stateText(s.overworld().getBlockState(wall))
                                + " at " + wall + ", not stone");
                    }
                }
            }
            for (int dz = z - 1; dz <= z + length; dz++) {
                for (int dx : new int[]{x - 1, x + width}) {
                    BlockPos wall = new BlockPos(dx, top, dz);
                    if (!s.overworld().getBlockState(wall).is(Blocks.STONE)) {
                        throw new AssertionError("the tank's wall is " + stateText(s.overworld().getBlockState(wall))
                                + " at " + wall + ", not stone");
                    }
                }
            }
            for (int dx = x; dx < x + width; dx++) {
                for (int dz = z; dz < z + length; dz++) {
                    BlockPos above = new BlockPos(dx, top + 1, dz);
                    if (!s.overworld().getBlockState(above).isAir()) {
                        throw new AssertionError("the tank is not open at the top: "
                                + stateText(s.overworld().getBlockState(above)) + " at " + above);
                    }
                }
            }
            return null;
        });
        return top;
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
            s.getCommands().performPrefixedCommand(owner(s).createCommandSourceStack().withSource(sink(out)),
                    command);
            return out.toString();
        });
    }

    /** A source that keeps what a command says instead of putting it in the owner's chat window. */
    private static CommandSource sink(StringBuilder out) {
        return new CommandSource() {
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

    /** Put a block in the world through the command system, and check the block is there. */
    static void stoneAt(TestServerContext server, BlockPos pos) {
        command(server, "setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:stone");
        BlockState placed = server.computeOnServer(s -> s.overworld().getBlockState(pos));
        if (!placed.is(Blocks.STONE)) {
            throw new AssertionError("the arena is " + stateText(placed) + " at " + pos + ", not stone");
        }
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

    /**
     * Wait until the condition first holds, and answer the server tick it held on — or -1 if the
     * deadline came first.
     *
     * <p>This is the difference between a duration and a wait. A caller that reads
     * {@code getTickCount()} <em>after</em> the wait returns is measuring how long the wait took to
     * come back, not the moment the fact happened: the two are the same tick only when nothing else was
     * pending. The night day printed "0 ticks after the first damage" for a reaction 85 ticks later
     * because of exactly that, and a negative can pass for the same reason. The tick is read inside the
     * predicate, on the tick the fact was true.
     */
    static int tickWhen(TestServerContext server, int deadline, Predicate<MinecraftServer> done) {
        int now = server.computeOnServer(MinecraftServer::getTickCount);
        if (now >= deadline) {
            return -1;
        }
        final int[] happened = {-1};
        try {
            server.waitFor(s -> {
                if (done.test(s)) {
                    happened[0] = s.getTickCount();
                    return true;
                }
                return s.getTickCount() >= deadline;
            }, deadline - now + 400);
        } catch (Throwable never) {
            return -1;
        }
        return happened[0];
    }

    /**
     * Remove every body of one type from every loaded level, through the world API.
     *
     * <p>{@code kill @e[type=...]} was the fixture's cleanup, and it fails when there is nothing to
     * kill — a legal refusal this harness deliberately does not assert on. Cleaning up is not a claim,
     * so it goes through the entity storage, and the count comes back so a caller that cares can say
     * how many bodies its scene started with.
     */
    static <T extends Entity> int removeAll(TestServerContext server, Class<T> type) {
        return server.computeOnServer(s -> {
            int removed = 0;
            for (ServerLevel level : s.getAllLevels()) {
                for (T body : new ArrayList<>(level.getEntities(EntityTypeTest.forClass(type), e -> true))) {
                    body.discard();
                    removed++;
                }
            }
            return removed;
        });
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
        } catch (Throwable short_) {
            // The window is the claim: a walk observed for fewer ticks is a partial path, and returning
            // it as if the whole window had run is how "he never climbed" gets measured on a walk that
            // was cut off. The shortest/farthest reading would look the same either way.
            throw new AssertionError("the " + ticks + "-tick walk window did not elapse; only "
                    + (server.computeOnServer(MinecraftServer::getTickCount) - start)
                    + " tick(s) were observed", short_);
        }
        walk.observed(server.computeOnServer(MinecraftServer::getTickCount) - start);
        return walk;
    }

    /** What a walk saw while it was happening: the lowest point, how far, and what the body did. */
    static final class Walk {
        private double lowest;
        private double farthest;
        private boolean airborne;
        private boolean crawling;
        private boolean sneaked;
        private int observed;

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

        void observed(int ticks) {
            this.observed = ticks;
        }

        /** The window the sample covers, in server ticks — measured, not the number that was asked for. */
        int observed() {
            return observed;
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
