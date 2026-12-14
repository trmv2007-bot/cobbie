package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.brain.CobbieBrain;
import com.rishi.cobbie.config.CobbieConfig;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.memory.CobbieMemory;
import com.rishi.cobbie.presence.ActionTiming;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * No instruction may be born failing.
 *
 * <p>0.103.0's live sessions produced plans that existed for one tick and died: after the TNT guard
 * refused, the chat pipeline turned the model's reply into a follow-up plan already doomed — {@code light
 * 0,0,0} ("I would be standing there") and {@code place torch} ("nowhere to stand to build"). Four under
 * {@code lfm2.5:8b}, one under Spark, and the owner read a promise, a failure and a reason nobody could
 * act on, then watched the failure ask the model for another attempt.
 *
 * <p>Two impossibilities, both asserted here as the owner sees them:
 * <ol>
 *   <li><b>the words named no place</b>: the reply copies the shape's {@code 0,0,0}. The action is
 *       dropped and the owner is asked where — not told about a failure at the world origin;</li>
 *   <li><b>the place cannot be worked</b>: a real position inside a sealed box with nowhere to stand, and
 *       the TNT guard's refusal. One sentence, and no plan id minted for work that never began.</li>
 * </ol>
 *
 * <p>The reply comes from a real HTTP server on localhost answering the mod's own wire format, so the
 * path — chat, batch, prompt, parse, speak, plan — is the shipped one. Only the words are scripted, and
 * they are the words the live model produced.
 *
 * <p>Run with {@code ./gradlew runClientGameTest -PcobbieTests=BornFailing}.
 */
public final class CobbieBornFailingTest implements FabricClientGameTest {

    /** Everything the client is told, in order, exactly as it reaches the owner's chat. */
    private static final List<String> HEARD = Collections.synchronizedList(new ArrayList<>());

    static {
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register(
                (message, overlay) -> HEARD.add(message.getString()));
    }

    private static HttpServer brain;
    private static final Deque<String> REPLIES = new ConcurrentLinkedDeque<>();
    private static final List<String> ASKED = Collections.synchronizedList(new ArrayList<>());
    private static final AtomicInteger CALLS = new AtomicInteger();

    /** What lfm2.5 answered an instruction whose words it could not turn into a position. */
    private static final String PLACE_AT_ORIGIN = "{\"answer\":\"putting a torch down for you\",\"doing\":true,"
            + "\"actions\":[{\"action\":\"light\",\"target\":\"torch\",\"x\":0,\"y\":0,\"z\":0}]}";

    @Override
    public void runTest(ClientGameTestContext context) {
        String baseBefore = CobbieConfig.getBaseUrl();
        String modelBefore = CobbieConfig.getModel();
        String providerBefore = CobbieConfig.getProvider();
        int maxTokens = CobbieConfig.getMaxTokens();
        try (CobbieTestSupport.Switches before = CobbieTestSupport.Switches.now();
                TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.CREATIVE)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie stay");
            // The pair and flock rows are about absence, so nothing may wander into the scene.
            CobbieTestSupport.rule(server, GameRules.SPAWN_MOBS, false);
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "containers", true);
            CobbieTestSupport.permit(server, "mining", true);
            // No projects of his own: this class is about the owner's instructions, and an opportunity
            // cycle would spend the scripted replies on questions nobody asked.
            CobbieTestSupport.permit(server, "exploration", false);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.TORCH, 8));
                body.addItem(new ItemStack(Items.COBBLESTONE, 8));
                body.addItem(new ItemStack(Items.FLINT_AND_STEEL, 1));
                return null;
            });
            startBrain(server, maxTokens);

            // ---- 1. the words name no place, and the reply copies the shape's 0,0,0 ----
            long planBefore = latestPlan(server);
            script(PLACE_AT_ORIGIN);
            List<String> heard = ask(server, context, "cobbie put a torch down here");
            requirePlanNotBorn(server, planBefore, "the torch with no place");
            requireSaid(heard, "where exactly?", "the owner was not asked where");
            requireNotSaid(heard, "nowhere to stand", "a place nobody gave was acted on");
            requireNotSaid(heard, "i couldn't manage", "a plan was born and failed for the ask");
            require(instructionCalls() == 1,
                    "the place-less reply cost " + instructionCalls()
                            + " model call(s); a repair call buys nothing when the owner is the one who knows where");
            System.out.println("[born-failing] 1. no place in the words -> heard " + heard);

            // ---- 2. a real position with nowhere to stand: a sealed box, six blocks off ----
            BlockPos box = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos middle = body.blockPosition().offset(6, 0, 0);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            s.overworld().setBlockAndUpdate(middle.offset(dx, dy, dz),
                                    Blocks.STONE.defaultBlockState());
                        }
                    }
                }
                return middle;
            });
            planBefore = latestPlan(server);
            script("{\"answer\":\"building it in there\",\"doing\":true,\"actions\":[{\"action\":\"place\","
                    + "\"target\":\"minecraft:cobblestone\",\"x\":" + box.getX() + ",\"y\":" + box.getY()
                    + ",\"z\":" + box.getZ() + "}]}");
            heard = ask(server, context, "cobbie build a cobblestone block inside that box");
            requirePlanNotBorn(server, planBefore, "the sealed box");
            requireSaid(heard, "nowhere for me to stand", "the refusal did not name the reason");
            requireNotSaid(heard, "i couldn't manage", "a plan was born and failed for the box");
            require(instructionCalls() == 1, "the box ask cost extra model calls");
            System.out.println("[born-failing] 2. a real place with no room -> heard " + heard);

            // ---- 2b. the turn he remembers is the line he spoke, not the promise it replaced ----
            // The box's reply promised "building it in there" and the offer replaced it with the
            // refusal. Before 0.138 the owner heard the refusal and history kept the promise, so the
            // narration gate scored a lie he never told; this is that shape at its shortest.
            String remembered = server.computeOnServer(s -> CobbieMemory.history(
                            CobbieTestSupport.owner(s).getUUID(), 2).stream()
                    .filter(m -> "assistant".equals(m.role()))
                    .reduce((a, b) -> b).map(CobbieMemory.Message::content).orElse(""));
            require(remembered.toLowerCase(java.util.Locale.ROOT).contains("nowhere for me to stand"),
                    "the refusal was spoken but the turn he remembers is the promise it replaced: " + remembered);
            System.out.println("[born-failing] 2b. the refused promise is remembered as the refusal -> "
                    + remembered);

            // ---- 3. the guard's own refusal: TNT three blocks from the owner ----
            BlockPos tnt = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                BlockPos spot = body.blockPosition().offset(2, 0, 1);
                s.overworld().setBlockAndUpdate(spot, Blocks.TNT.defaultBlockState());
                return spot;
            });
            planBefore = latestPlan(server);
            script("{\"answer\":\"lighting it\",\"doing\":true,\"actions\":[{\"action\":\"use\","
                    + "\"target\":\"flint_and_steel\",\"x\":" + tnt.getX() + ",\"y\":" + tnt.getY()
                    + ",\"z\":" + tnt.getZ() + "}]}");
            heard = ask(server, context, "cobbie light that TNT");
            requirePlanNotBorn(server, planBefore, "the TNT order");
            requireSaid(heard, "i will not", "the guard's refusal was not what the owner heard");
            requireNotSaid(heard, "i couldn't manage", "the refusal was reported as a failed job");
            require(instructionCalls() == 1,
                    "the refusal asked the model again " + instructionCalls()
                            + " times; a plan was born and its failure started a follow-up");
            int primed = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(
                    net.minecraft.world.entity.item.PrimedTnt.class,
                    new net.minecraft.world.phys.AABB(tnt).inflate(8)).size());
            require(primed == 0, "the TNT was primed (" + primed + " lit)");
            System.out.println("[born-failing] 3. the guard refuses before a plan -> heard " + heard);

            // ---- 4. the owner's next instruction, after a refusal, is not poisoned by it ----
            server.computeOnServer(s -> {
                s.overworld().setBlockAndUpdate(tnt, Blocks.AIR.defaultBlockState());
                return null;
            });
            BlockPos wall = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .blockPosition().east());
            planBefore = latestPlan(server);
            script("{\"answer\":\"building it now\",\"doing\":true,\"actions\":[{\"action\":\"place\","
                    + "\"target\":\"minecraft:cobblestone\",\"x\":" + wall.getX() + ",\"y\":" + wall.getY()
                    + ",\"z\":" + wall.getZ() + "}]}");
            heard = ask(server, context, "cobbie build a wall right there");
            final long since = planBefore;
            String record = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                com.rishi.cobbie.task.TaskPlan made = body.planAfter(since);
                return made == null ? "no plan" : body.planRecord(made.id());
            });
            if (!record.contains("COMPLETED")) {
                throw new AssertionError("An ordinary instruction sent after a refusal did not complete: "
                        + record + " | heard " + heard);
            }
            require(heard.stream().noneMatch(l -> l.contains("nowhere") || l.contains("i couldn't manage")),
                    "the post-refusal instruction carried the earlier refusal: " + heard);
            System.out.println("[born-failing] 4. after a refusal -> " + record);

            // ---- 5. the family: every verb that turns words into a target, when the target is not there ----
            // The point is the ending, not the verb. Each row is the reply shape a model writes when it has
            // understood the request and not the world, and each must be one refusal with no plan id.
            BlockPos air = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                    .blockPosition().offset(2, 3, 0));
            CobbieTestSupport.permit(server, "combat", true);
            // The rows are about absence, so the ground has to be empty of what would make each row's
            // answer true: no loose stack to pick up, no hostile that could actually be fought.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                var around = new net.minecraft.world.phys.AABB(body.blockPosition()).inflate(24);
                s.overworld().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, around)
                        .forEach(net.minecraft.world.entity.Entity::discard);
                s.overworld().getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, around)
                        .forEach(net.minecraft.world.entity.Entity::discard);
                return null;
            });
            // Walk-to is deliberately not a row here. A reply whose only action is walk-to never reaches
            // the plan gate from chat: ActionVocabulary.isWorldChanging does not list walking, so the
            // brain reads the reply as talk, asks once more, and answers "i couldn't turn that into a
            // step". Its refusal is proven where a walk-to really is offered — CobbieAlreadyDoneTest
            // ("walk into that stone") and CobbieTerrainTest ("a destination inside stone"), both asked
            // through offerPlan. The rows below are the verbs chat can put in front of the gate.
            List<Row> rows = List.of(
                    new Row("mine", "cobbie dig that block", "{\"action\":\"mine\",\"target\":\"minecraft:stone\","
                            + coords(air) + "}", "nothing there to dig"),
                    new Row("take", "cobbie get something out of that chest", "{\"action\":\"take\","
                            + "\"target\":\"minecraft:coal\"," + coords(air) + "}", "nothing to take from there"),
                    new Row("put", "cobbie put this away in that chest", "{\"action\":\"put\","
                            + "\"target\":\"minecraft:cobblestone\"," + coords(air) + "}",
                            "nothing to put things in there"),
                    new Row("smelt", "cobbie cook this iron for me", "{\"action\":\"smelt\","
                            + "\"target\":\"minecraft:iron_ore\"," + coords(air) + "}", "no furnace there"),
                    new Row("write", "cobbie write hello on that sign", "{\"action\":\"write\","
                            + "\"target\":\"hello\"," + coords(air) + "}", "no sign there"),
                    new Row("fetch", "cobbie could you find me some unobtainium", "{\"action\":\"fetch\","
                            + "\"target\":\"unobtainium\",\"data\":\"1\"}", "nothing I know of called"),
                    new Row("give", "cobbie hand me a netherite ingot", "{\"action\":\"give\","
                            + "\"target\":\"netherite_ingot\"}", "no netherite_ingot to give you"),
                    new Row("collect", "cobbie go and pick up the coal", "{\"action\":\"collect\","
                            + "\"target\":\"\"}", "nothing to pick up"),
                    new Row("attack", "cobbie fight that zombie", "{\"action\":\"attack\","
                            + "\"target\":\"minecraft:zombie\"}", "nothing I am allowed to fight"),
                    new Row("equip", "cobbie wear your netherite sword", "{\"action\":\"equip\","
                            + "\"target\":\"netherite_sword\"}", "no netherite_sword with me"));
            for (Row row : rows) {
                planBefore = latestPlan(server);
                script("{\"answer\":\"on it\",\"doing\":true,\"actions\":[" + row.reply() + "]}");
                heard = ask(server, context, row.said());
                requirePlanNotBorn(server, planBefore, "the " + row.verb() + " family row");
                requireSaid(heard, row.expected(), "the " + row.verb() + " row did not say why");
                require(instructionCalls() == 1,
                        "the " + row.verb() + " row cost " + instructionCalls() + " model call(s)");
                System.out.println("[born-failing] 5. " + row.verb() + " with no target -> " + heard);
            }

            System.out.println("[born-failing] 5. walk-to with no room -> proven on the plan path"
                    + " (AlreadyDone, Terrain), never a chat row");

            // ---- 6. the station verbs: the thing the verb needs is not there ----
            // 0.104.0 left these thirteen out because each needed its own question about a station, an
            // animal pair or a boat. This is that question. Each row must produce one refusal naming the
            // missing thing, no plan id, and exactly one model call — the same contract as case 5.
            CobbieTestSupport.permit(server, "crafting", true);
            CobbieTestSupport.permit(server, "containers", true);
            CobbieTestSupport.permit(server, "building", true);
            server.computeOnServer(s -> {
                var around = new net.minecraft.world.phys.AABB(
                        CobbieTestSupport.cobbie(s).orElseThrow().blockPosition()).inflate(24);
                s.overworld().getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, around)
                        .forEach(net.minecraft.world.entity.Entity::discard);
                s.overworld().getEntitiesOfClass(Villager.class, around)
                        .forEach(net.minecraft.world.entity.Entity::discard);
                return null;
            });
            List<Row> stationRows = List.of(
                    new Row("repair", "cobbie mend my diamond sword",
                            "{\"action\":\"repair\",\"target\":\"diamond_sword\"}", "two damaged"),
                    new Row("dye", "cobbie dye my boots red",
                            "{\"action\":\"dye\",\"target\":\"red\",\"data\":\"leather_boots\"}", "no red dye"),
                    new Row("enchant", "cobbie enchant my sword",
                            "{\"action\":\"enchant\",\"target\":\"diamond_sword\",\"data\":\"low\"}",
                            "enchanting table"),
                    new Row("anvil", "cobbie put that book on my sword",
                            "{\"action\":\"anvil\",\"target\":\"iron_sword\"}", "an anvil and there is none"),
                    new Row("grind", "cobbie take the enchantment off my pickaxe",
                            "{\"action\":\"grind\",\"target\":\"diamond_pickaxe\"}", "a grindstone and there is none"),
                    new Row("smith", "cobbie make my pickaxe netherite",
                            "{\"action\":\"smith\",\"target\":\"diamond_pickaxe\",\"data\":\"netherite_ingot\"}",
                            "a smithing table and there is none"),
                    new Row("weave", "cobbie put a creeper pattern on the banner",
                            "{\"action\":\"weave\",\"target\":\"creeper_banner_pattern\",\"data\":\"red\"}",
                            "a loom and there is none"),
                    new Row("map", "cobbie make my map bigger",
                            "{\"action\":\"map\",\"target\":\"filled_map\",\"data\":\"paper\"}",
                            "a cartography table and there is none"),
                    new Row("brew", "cobbie brew a potion",
                            "{\"action\":\"brew\",\"target\":\"nether_wart\"}", "a brewing stand and there is none"),
                    new Row("farm", "cobbie harvest the wheat",
                            "{\"action\":\"farm\",\"target\":\"\"}", "no crops near me"),
                    new Row("breed", "cobbie breed the cows",
                            "{\"action\":\"breed\",\"target\":\"cow\"}", "cannot see any cow"),
                    new Row("trade", "cobbie buy some bread",
                            "{\"action\":\"trade\",\"target\":\"bread\"}", "no villager near me"),
                    new Row("board", "cobbie get in the boat",
                            "{\"action\":\"board\",\"target\":\"boat\"}", "no boat or minecart"));
            for (Row row : stationRows) {
                planBefore = latestPlan(server);
                script("{\"answer\":\"on it\",\"doing\":true,\"actions\":[" + row.reply() + "]}");
                heard = ask(server, context, row.said());
                requirePlanNotBorn(server, planBefore, "the " + row.verb() + " station row");
                requireSaid(heard, row.expected(), "the " + row.verb() + " row did not name the missing"
                        + " station");
                require(instructionCalls() == 1,
                        "the " + row.verb() + " station row cost " + instructionCalls()
                                + " model call(s)");
                System.out.println("[born-failing] 6. " + row.verb() + " with no station -> " + heard);
            }


            // ---- 7. the same thirteen with their station standing: a plan must still be born ----
            // The gate exists to refuse absence, not to refuse the verb. Each row places exactly the
            // thing the refusal row was missing, asks again through offerPlan, and requires a plan that
            // exists and finishes COMPLETED. A refusal that fires with the station there would be worse
            // than the bug this slice fixes.
            BlockPos home = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
            BlockPos enchantTable = home.offset(-4, -1, 3);
            BlockPos anvil = home.offset(-2, -1, 3);
            BlockPos grindstone = home.offset(0, -1, 3);
            BlockPos smithTable = home.offset(2, -1, 3);
            BlockPos loom = home.offset(4, -1, 3);
            BlockPos cartography = home.offset(6, -1, 3);
            BlockPos stand = home.offset(8, -1, 3);
            server.computeOnServer(s -> {
                setblock(s, enchantTable, "minecraft:enchanting_table");
                // Deliberately a damaged anvil: the game says all three anvil blocks work, and the gate
                // must ask the game rather than refuse a block whose name is not "anvil".
                setblock(s, anvil, "minecraft:damaged_anvil");
                setblock(s, grindstone, "minecraft:grindstone");
                setblock(s, smithTable, "minecraft:smithing_table");
                setblock(s, loom, "minecraft:loom");
                setblock(s, cartography, "minecraft:cartography_table");
                setblock(s, stand, "minecraft:brewing_stand");
                return null;
            });

            // repair: two damaged swords are the pair it needs.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(damaged(Items.DIAMOND_SWORD, 40));
                body.addItem(damaged(Items.DIAMOND_SWORD, 40));
                return null;
            });
            requireReachesPlan(server, "repair", "mend one of my swords",
                    new ActionIntent(ActionVocabulary.REPAIR, "diamond_sword", 0, 0, 0, ""));

            // dye: a white dye and something for it to colour.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.DYE.white(), 2));
                body.addItem(new ItemStack(Items.LEATHER_BOOTS, 1));
                return null;
            });
            requireReachesPlan(server, "dye", "dye my boots white",
                    new ActionIntent(ActionVocabulary.DYE, "white", 0, 0, 0, "leather_boots"));

            // enchant: the table, an enchantable sword, lapis and levels.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.DIAMOND_SWORD, 1));
                body.addItem(new ItemStack(Items.LAPIS_LAZULI, 8));
                body.addExperience(40);
                return null;
            });
            int levels = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().experienceLevel());
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().setExperience(levels, 0.0f);
                return null;
            });
            requireReachesPlan(server, "enchant", "enchant my sword",
                    new ActionIntent(ActionVocabulary.ENCHANT, "diamond_sword", 0, 0, 0, "low"));

            // anvil: the damaged anvil above, a sword and a book that fits it.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.IRON_SWORD, 1));
                body.addItem(sharpnessBook(s, 1));
                body.setExperience(6, 0.0f);
                return null;
            });
            requireReachesPlan(server, "anvil", "put the book on my sword",
                    new ActionIntent(ActionVocabulary.ANVIL, "iron_sword", 0, 0, 0, ""));

            // grind: an enchanted pickaxe and the stone. A pickaxe, not the sword the anvil just
            // enchanted, so the resolver has exactly one eligible thing and the row proves the station.
            server.computeOnServer(s -> {
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(enchantedPickaxe(s));
                return null;
            });
            requireReachesPlan(server, "grind", "take the enchantment off my pickaxe",
                    new ActionIntent(ActionVocabulary.GRIND, "iron_pickaxe", 0, 0, 0, ""));

            // smith: a table, the template and the ingot.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.DIAMOND_PICKAXE, 1));
                body.addItem(new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1));
                body.addItem(new ItemStack(Items.NETHERITE_INGOT, 1));
                return null;
            });
            requireReachesPlan(server, "smith", "make my pickaxe netherite",
                    new ActionIntent(ActionVocabulary.SMITH, "diamond_pickaxe", 0, 0, 0, "netherite_ingot"));

            // weave: banner, dye and pattern.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(new ItemStack(Items.BANNER.white(), 1));
                body.addItem(new ItemStack(Items.DYE.red(), 2));
                body.addItem(new ItemStack(Items.CREEPER_BANNER_PATTERN, 1));
                return null;
            });
            requireReachesPlan(server, "weave", "put a creeper pattern on the banner",
                    new ActionIntent(ActionVocabulary.WEAVE, "creeper_banner_pattern", 0, 0, 0, "red"));

            // map: a filled map and paper to zoom it with.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(MapItem.create(s.overworld(), home.getX(), home.getZ(), (byte) 0, true, false));
                body.addItem(new ItemStack(Items.PAPER, 8));
                return null;
            });
            requireReachesPlan(server, "map", "make my map bigger",
                    new ActionIntent(ActionVocabulary.MAP, "filled_map", 0, 0, 0, "paper"));

            // brew: a stand the owner named, 14 blocks off and outside the ordinary 12-block search.
            // This is brewing's second reach, and the gate has to keep it: the square he named is used
            // whether or not the search would have found it. Twenty seconds of real brewing, so the
            // longest wait in the class. The ordinary search is proven by CobbieBrewTest.
            BlockPos farStand = home.offset(14, -1, 0);
            server.computeOnServer(s -> {
                setblock(s, farStand, "minecraft:brewing_stand");
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                body.addItem(PotionContents.createItemStack(Items.POTION, Potions.WATER));
                body.addItem(new ItemStack(Items.NETHER_WART, 1));
                body.addItem(new ItemStack(Items.BLAZE_POWDER, 1));
                return null;
            });
            requireReachesPlan(server, "brew", "brew the wart into water at that stand",
                    new ActionIntent(ActionVocabulary.BREW, "nether_wart", farStand.getX(),
                            farStand.getY(), farStand.getZ(), ""), 2400);

            // farm: one ripe crop and a seed to replant it with.
            BlockPos field = home.offset(0, -1, -3);
            server.computeOnServer(s -> {
                setblock(s, field, "minecraft:farmland[moisture=7]");
                setblock(s, field.above(), "minecraft:wheat[age=7]");
                CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.WHEAT_SEEDS, 2));
                return null;
            });
            requireReachesPlan(server, "farm", "do the farm",
                    new ActionIntent(ActionVocabulary.FARM, "wheat", 0, 0, 0, ""));

            // breed: two grown cows and the food they take.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                spawnCow(s, body, 2.5);
                spawnCow(s, body, 3.5);
                body.addItem(new ItemStack(Items.WHEAT, 4));
                return null;
            });
            requireReachesPlan(server, "breed", "breed the cows",
                    new ActionIntent(ActionVocabulary.BREED, "cow", 0, 0, 0, ""));

            // trade: a farmer with an offer and the emeralds to meet it.
            server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                Villager villager = new Villager(EntityTypes.VILLAGER, s.overworld());
                villager.setPos(body.getX() - 1.5, body.getY(), body.getZ() + 1.0);
                villager.setPersistenceRequired();
                var professions = s.registryAccess().lookupOrThrow(Registries.VILLAGER_PROFESSION);
                var types = s.registryAccess().lookupOrThrow(Registries.VILLAGER_TYPE);
                villager.setVillagerData(new VillagerData(types.getOrThrow(VillagerType.PLAINS),
                        professions.getOrThrow(VillagerProfession.FARMER), 2));
                s.overworld().addFreshEntity(villager);
                body.addItem(new ItemStack(Items.EMERALD, 16));
                return null;
            });
            String wares = server.computeOnServer(s -> {
                var near = s.overworld().getEntitiesOfClass(Villager.class,
                        CobbieTestSupport.cobbie(s).orElseThrow().getBoundingBox().inflate(8));
                if (near.isEmpty()) return null;
                for (MerchantOffer offer : near.get(0).getOffers()) {
                    if (!offer.getCostA().is(Items.EMERALD)) continue;
                    return net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .getKey(offer.getResult().getItem()).getPath();
                }
                return null;
            });
            require(wares != null, "Setup failed: the farmer offers nothing");
            requireReachesPlan(server, "trade", "buy " + wares,
                    new ActionIntent(ActionVocabulary.TRADE, wares, 0, 0, 0, "1"));

            // board: a boat, and he gets in it.
            server.computeOnServer(s -> {
                var level = s.overworld();
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                var craft = EntityTypes.OAK_BOAT.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                craft.setPos(body.getX() - 2.5, body.getY(), body.getZ() + 0.5);
                level.addFreshEntity(craft);
                return null;
            });
            requireReachesPlan(server, "board", "get in the boat",
                    new ActionIntent(ActionVocabulary.BOARD, "boat", 0, 0, 0, ""));

            System.out.println("[born-failing] done");
        } finally {
            stopBrain();
            CobbieBrain.configure(baseBefore, modelBefore, "", providerBefore, 0.4, maxTokens, 5, 120, 1);
        }
    }

    /** One row of the family: the verb, the owner's words, the reply a model writes, and the reason it owes. */
    private record Row(String verb, String said, String reply, String expected) {}

    private static String coords(BlockPos pos) {
        return "\"x\":" + pos.getX() + ",\"y\":" + pos.getY() + ",\"z\":" + pos.getZ();
    }

    // ------------------------------------------------------------------
    // The assertions, phrased as what the owner saw
    // ------------------------------------------------------------------

    /** Send one line the way a player does, and return the chat lines he said in reply. */
    private static List<String> ask(TestServerContext server, ClientGameTestContext context, String words) {
        synchronized (HEARD) {
            HEARD.clear();
        }
        synchronized (ASKED) {
            ASKED.clear();
        }
        // The chat throttle is per player; space the asks like a person would.
        CobbieTestSupport.elapsed(server, 40);
        context.runOnClient(mc -> mc.getConnection().sendChat(words));
        try {
            server.waitFor(s -> CobbieBrain.inFlightCount() == 0 && !lines().isEmpty(), 400);
        } catch (Throwable ignored) {
            // The assertion below reports what was actually heard.
        }
        // A narrator line can land a tick or two after the reply that started it.
        CobbieTestSupport.elapsed(server, 30);
        return lines();
    }

    private static List<String> lines() {
        synchronized (HEARD) {
            return HEARD.stream()
                    .filter(line -> line.contains("[Cobbie]"))
                    .map(line -> line.replaceAll("§.", "").replace("[Cobbie]", "").trim())
                    .filter(line -> !line.isEmpty())
                    .toList();
        }
    }

    private static void requirePlanNotBorn(TestServerContext server, long before, String what) {
        long after = latestPlan(server);
        int made = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().plansSince(before));
        if (after != before || made != 0) {
            String record = server.computeOnServer(s -> {
                CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
                return body.planAfter(before) == null ? "none" : body.planRecord(after);
            });
            throw new AssertionError("An impossible instruction was born as a plan (" + what + "): "
                    + record);
        }
    }

    private static void requireSaid(List<String> heard, String fragment, String why) {
        if (heard.stream().noneMatch(line -> line.toLowerCase(java.util.Locale.ROOT)
                .contains(fragment.toLowerCase(java.util.Locale.ROOT)))) {
            throw new AssertionError(why + " — the owner heard " + heard);
        }
    }

    private static void requireNotSaid(List<String> heard, String fragment, String why) {
        if (heard.stream().anyMatch(line -> line.toLowerCase(java.util.Locale.ROOT)
                .contains(fragment.toLowerCase(java.util.Locale.ROOT)))) {
            throw new AssertionError(why + " — the owner heard " + heard);
        }
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }

    /**
     * The model calls this instruction made, by the mod's own per-instruction counter — the number its
     * own {@code [timing]} line prints.
     *
     * <p>The raw count of requests the scripted brain received is not that number. A conversation
     * summary is one background {@code completeProse} request, sent once every three exchanges, and it
     * lands inside whatever instruction happens to be waiting when the history overflows: the full-suite
     * run was charged for one at the TNT ask and a later run for one at the write row, while both those
     * instructions' own timing lines said {@code model calls=1}. This asserts the decision's own calls,
     * which is what "one ask, one call" names.
     */
    private static int instructionCalls() {
        return ActionTiming.last().modelCalls();
    }

    private static long latestPlan(TestServerContext server) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).map(CobbieEntity::latestPlanId)
                .orElse(-1L));
    }

    // ------------------------------------------------------------------
    // The allowed case, and the fixtures each station needs
    // ------------------------------------------------------------------

    /** Offer one plan at a standing station: it must be accepted, be born, and finish COMPLETED. */
    private static void requireReachesPlan(TestServerContext server, String what, String request,
                                           ActionIntent step) {
        requireReachesPlan(server, what, request, step, 900);
    }

    private static void requireReachesPlan(TestServerContext server, String what, String request,
                                           ActionIntent step, int ticks) {
        long before = latestPlan(server);
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan(request, List.of(step)));
        if (refusal != null) {
            throw new AssertionError("The " + what + " gate refused an ask with its station standing: "
                    + refusal);
        }
        int made = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().plansSince(before));
        require(made == 1, "The allowed " + what + " ask reached " + made + " plan(s), not one");
        CobbieTestSupport.awaitPlanSettled(server, ticks);
        String status = server.computeOnServer(s -> {
            CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
            return body.lastPlan() == null ? "no plan" : body.lastPlan().status().toString();
        });
        if (!"COMPLETED".equals(status)) {
            throw new AssertionError("The allowed " + what + " ask with its station standing did not"
                    + " complete: " + status + " — " + CobbieTestSupport.lastReport(server));
        }
        System.out.println("[born-failing] 7. " + what + " with the station -> " + status);
    }

    private static void setblock(MinecraftServer server, BlockPos pos, String block) {
        CobbieTestSupport.command(server, "setblock " + pos.getX() + " " + pos.getY() + " "
                + pos.getZ() + " " + block);
    }

    private static ItemStack damaged(net.minecraft.world.item.Item item, int damage) {
        ItemStack stack = new ItemStack(item, 1);
        stack.setDamageValue(damage);
        return stack;
    }

    /** A sharpness book built through the enchantment API, as a real anvil would want. */
    private static ItemStack sharpnessBook(MinecraftServer server, int level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        var sharpness = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.SHARPNESS);
        var mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        mutable.set(sharpness, level);
        book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
        return book;
    }

    /** A worn pickaxe with a real enchantment on it, for the grindstone to take off. */
    private static ItemStack enchantedPickaxe(MinecraftServer server) {
        ItemStack pick = new ItemStack(Items.IRON_PICKAXE, 1);
        var efficiency = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.EFFICIENCY);
        var mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        mutable.set(efficiency, 2);
        pick.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
        pick.setDamageValue(30);
        return pick;
    }

    private static void spawnCow(MinecraftServer server, CobbieEntity cobbie, double dx) {
        net.minecraft.world.entity.animal.cow.Cow cow =
                new net.minecraft.world.entity.animal.cow.Cow(EntityTypes.COW, server.overworld());
        cow.setPos(cobbie.getX() + dx, cobbie.getY(), cobbie.getZ() + 1.0);
        server.overworld().addFreshEntity(cow);
    }

    // ------------------------------------------------------------------
    // A real HTTP brain on localhost, answering with the shipped wire format
    // ------------------------------------------------------------------

    private static void startBrain(TestServerContext server, int maxTokens) {
        try {
            brain = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            brain.createContext("/", CobbieBornFailingTest::handle);
            brain.setExecutor(null);
            brain.start();
        } catch (IOException e) {
            throw new AssertionError("could not start the scripted brain on localhost", e);
        }
        final String base = "http://127.0.0.1:" + brain.getAddress().getPort();
        server.computeOnServer(s -> {
            CobbieBrain.configure(base, "scripted", "", "ollama", 0.4, maxTokens, 5, 120, 0);
            return null;
        });
        System.out.println("[born-failing] scripted brain at " + base + " (provider ollama)");
    }

    private static void stopBrain() {
        if (brain != null) {
            brain.stop(0);
            brain = null;
        }
    }

    private static void script(String replyJson) {
        REPLIES.addLast(replyJson);
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        CALLS.incrementAndGet();
        String asked = askedOf(body);
        synchronized (ASKED) {
            ASKED.add(asked.length() > 220 ? asked.substring(0, 220) + "…" : asked);
        }
        String reply = REPLIES.pollFirst();
        if (reply == null) reply = "{\"answer\":\"nothing else to do\",\"doing\":false,\"actions\":[]}";
        String response = "{\"message\":{\"content\":" + quote(reply) + "},\"done\":true}";
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** The last user message of the request: the instruction, or the result report a follow-up carries. */
    private static String askedOf(String body) {
        try {
            var root = com.google.gson.JsonParser.parseString(body).getAsJsonObject();
            var messages = root.getAsJsonArray("messages");
            String last = "";
            for (var el : messages) {
                var m = el.getAsJsonObject();
                if ("user".equals(m.get("role").getAsString())) last = m.get("content").getAsString();
            }
            return last.replace('\n', ' ');
        } catch (Exception unreadable) {
            return "(unreadable request)";
        }
    }

    private static String quote(String raw) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : raw.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
