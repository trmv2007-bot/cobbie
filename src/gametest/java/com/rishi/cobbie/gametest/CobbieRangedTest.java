package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import com.rishi.cobbie.task.TaskPlan;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class CobbieRangedTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = CobbieTestSupport.createFlatWorld(context,
                Difficulty.PEACEFUL, WorldCreationUiState.SelectedGameMode.SURVIVAL)) {
            CobbieTestSupport.awaitWorld(context);
            TestServerContext server = world.getServer();
            CobbieTestSupport.spawn(context, server);
            CobbieTestSupport.command(server, "cobbie autonomy assistive");
            CobbieTestSupport.permit(server, "building", true);
            CobbieTestSupport.permit(server, "collection", false);
            CobbieTestSupport.elapsed(server, 20);

            bowChargesReleasesAndCancelsCleanly(server);
            crossbowLoadsAndConsumesChargedProjectilesOnce(server);
            tridentThrowsItselfAtWhatHeAimedAt(server);
            throwablesGoWhereHeThrewThemAndCostOneEach(server);
        }
    }

    private static void bowChargesReleasesAndCancelsCleanly(TestServerContext server) {
        BlockPos anchor = reset(server);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(new ItemStack(Items.BOW));
            cobbie.addItem(new ItemStack(Items.ARROW, 10));
            return null;
        });
        UUID targetId = zombie(server, anchor.east(6));
        float healthBefore = server.computeOnServer(s -> {
            Entity target = entity(s, targetId);
            return target instanceof Zombie zombie ? zombie.getHealth() : 20.0F;
        });
        ActorState actorBefore = actorState(server);

        offerUse(server, Items.BOW, anchor.east(6), "charge=20");
        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot();
                return snapshot != null && snapshot.elapsedTicks() >= 5;
            }, 60);
        } catch (Throwable failure) {
            throw new AssertionError("the bow never charged across ticks", failure);
        }
        require(count(server, "minecraft:arrow") == 10,
                "charging consumed an arrow");
        require(projectiles(server).stream().noneMatch(Arrow.class::isInstance),
                "an arrow appeared before release");

        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().cancelTask("owner interrupted the draw");
            return null;
        });
        try {
            server.waitFor(s -> !CobbieTestSupport.cobbie(s).orElseThrow().isBusy(), 40);
        } catch (Throwable failure) {
            throw new AssertionError("the cancelled draw stayed busy", failure);
        }
        require(count(server, "minecraft:arrow") == 10,
                "cancellation consumed ammunition");
        require(actorState(server).equals(actorBefore),
                "cancelled FakePlayer session leaked state: before=" + actorBefore
                        + " after=" + actorState(server));
        require(server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot() == null),
                "cancelled use state survived");

        long before = offerUse(server, Items.BOW, anchor.east(6), "charge=20");
        TaskPlan plan = awaitPlan(server, before, 200);
        require(plan.status() == TaskPlan.Status.COMPLETED,
                "the released bow did not complete: " + plan.report());
        require(count(server, "minecraft:arrow") == 9,
                "one shot must consume exactly one arrow");
        Arrow arrow = projectiles(server).stream()
                .filter(Arrow.class::isInstance)
                .map(Arrow.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no arrow was spawned"));
        CobbieEntity owner = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
        require(arrow.getOwner() == owner,
                "the arrow is owned by " + arrow.getOwner() + ", not Cobbie");
        require(owner.getMainHandItem().getDamageValue() == 1,
                "the released bow wore " + owner.getMainHandItem().getDamageValue() + " instead of once");
        try {
            server.waitFor(s -> {
                Entity target = entity(s, targetId);
                return target == null || !target.isAlive()
                        || (target instanceof Zombie zombie && zombie.getHealth() < healthBefore);
            }, 200);
        } catch (Throwable failure) {
            throw new AssertionError("the aimed arrow did not hit the intended zombie", failure);
        }
    }

    private static void crossbowLoadsAndConsumesChargedProjectilesOnce(TestServerContext server) {
        BlockPos anchor = reset(server);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.addItem(new ItemStack(Items.CROSSBOW));
            cobbie.addItem(new ItemStack(Items.ARROW, 3));
            return null;
        });
        UUID targetId = zombie(server, anchor.east(6));

        long before = offerUse(server, Items.CROSSBOW, anchor.east(6), "charge=30");
        try {
            server.waitFor(s -> {
                var snapshot = CobbieTestSupport.cobbie(s).orElseThrow().useSnapshot();
                return snapshot != null && snapshot.charged() && snapshot.elapsedTicks() < 30;
            }, 80);
        } catch (Throwable failure) {
            throw new AssertionError("the crossbow never reached a loaded partial-charge state", failure);
        }
        require(count(server, "minecraft:arrow") == 3,
                "loading exposed ammunition in Cobbie's bag before commit");
        TaskPlan plan = awaitPlan(server, before, 100);
        require(plan.status() == TaskPlan.Status.COMPLETED,
                "the loaded crossbow did not fire: " + plan.report());
        require(count(server, "minecraft:arrow") == 2,
                "a single loaded crossbow shot must consume one arrow");
        CobbieEntity cobbie = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
        require(!CrossbowItem.isCharged(cobbie.getMainHandItem()),
                "the crossbow retained its charged component after firing");
        require(cobbie.getMainHandItem().getDamageValue() == 1,
                "the crossbow did not wear exactly once");
        Arrow arrow = projectiles(server).stream()
                .filter(Arrow.class::isInstance).map(Arrow.class::cast).findFirst()
                .orElseThrow(() -> new AssertionError("the crossbow spawned no arrow"));
        require(arrow.getOwner() == cobbie, "the crossbow arrow is not owned by Cobbie");
        try {
            server.waitFor(s -> {
                Entity target = entity(s, targetId);
                return target == null || !target.isAlive()
                        || (target instanceof Zombie zombie && zombie.getHealth() < 20.0F);
            }, 200);
        } catch (Throwable failure) {
            throw new AssertionError("the crossbow arrow did not hit its aimed target", failure);
        }

        reset(server);
        server.computeOnServer(s -> {
            CobbieEntity body = CobbieTestSupport.cobbie(s).orElseThrow();
            ItemStack precharged = new ItemStack(Items.CROSSBOW);
            precharged.set(DataComponents.CHARGED_PROJECTILES,
                    ChargedProjectiles.of(new ItemStackTemplate(Items.ARROW)));
            body.addItem(precharged);
            body.addItem(new ItemStack(Items.ARROW, 3));
            return null;
        });
        BlockPos secondAnchor = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().blockPosition());
        long secondBefore = offerUse(server, Items.CROSSBOW, secondAnchor.east(6), "");
        TaskPlan second = awaitPlan(server, secondBefore, 40);
        require(second.status() == TaskPlan.Status.COMPLETED,
                "the precharged crossbow did not fire immediately: " + second.report());
        require(count(server, "minecraft:arrow") == 3,
                "firing a precharged crossbow consumed bag ammunition");
        CobbieEntity secondBody = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
        require(!CrossbowItem.isCharged(secondBody.getMainHandItem()),
                "the precharged component was not cleared");
        require(secondBody.getMainHandItem().getDamageValue() == 1,
                "the precharged shot did not wear exactly once");
        require(projectiles(server).stream().anyMatch(Arrow.class::isInstance),
                "the precharged crossbow spawned no arrow");
    }

    private static void tridentThrowsItselfAtWhatHeAimedAt(TestServerContext server) {
        BlockPos anchor = reset(server);
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.TRIDENT));
            return null;
        });
        UUID targetId = zombie(server, anchor.east(6));

        long before = offerUse(server, Items.TRIDENT, anchor.east(6), "charge=20");
        TaskPlan plan = awaitPlan(server, before, 200);
        require(plan.status() == TaskPlan.Status.COMPLETED,
                "the trident never went: " + plan.report());

        ThrownTrident trident = projectiles(server).stream()
                .filter(ThrownTrident.class::isInstance)
                .map(ThrownTrident.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("throwing a trident spawned no projectile"));
        CobbieEntity thrower = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
        require(trident.getOwner() == thrower,
                "the trident is owned by " + trident.getOwner() + ", not Cobbie");
        require(thrower.getMainHandItem().isEmpty(),
                "he still holds a trident that is in the air: " + thrower.getMainHandItem());
        require(count(server, "minecraft:trident") == 0,
                "the thrown trident was still counted in his bag");
        require(trident.getWeaponItem().is(Items.TRIDENT),
                "the flying trident carries " + trident.getWeaponItem() + ", not his trident");
        try {
            server.waitFor(s -> {
                Entity target = entity(s, targetId);
                return target == null || !target.isAlive()
                        || (target instanceof Zombie zombie && zombie.getHealth() < 20.0F);
            }, 200);
        } catch (Throwable failure) {
            throw new AssertionError("the thrown trident missed the zombie it was aimed at", failure);
        }
    }

    private static void throwablesGoWhereHeThrewThemAndCostOneEach(TestServerContext server) {
        BlockPos anchor = reset(server);
        server.computeOnServer(s -> {
            CobbieTestSupport.cobbie(s).orElseThrow().addItem(new ItemStack(Items.SNOWBALL, 3));
            return null;
        });
        long snow = offerUse(server, Items.SNOWBALL, anchor.east(4), "");
        try {
            server.waitFor(CobbieRangedTest::snowballInFlight, 20);
        } catch (Throwable failure) {
            throw new AssertionError("the snowball never left his hand", failure);
        }
        Snowball ball = projectiles(server).stream()
                .filter(Snowball.class::isInstance).map(Snowball.class::cast).findFirst().orElseThrow();
        CobbieEntity thrower = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow());
        require(ball.getOwner() == thrower, "the snowball is owned by " + ball.getOwner() + ", not Cobbie");
        TaskPlan snowPlan = awaitPlan(server, snow, 60);
        require(snowPlan.status() == TaskPlan.Status.COMPLETED,
                "the snowball throw did not complete: " + snowPlan.report());
        require(count(server, "minecraft:snowball") == 2,
                "one throw must cost exactly one snowball, he holds "
                        + count(server, "minecraft:snowball"));

        anchor = reset(server);
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            ItemStack splash = new ItemStack(Items.SPLASH_POTION);
            splash.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.HARMING));
            cobbie.addItem(splash);
            return null;
        });
        UUID potionTarget = zombie(server, anchor.east(4));
        float healthBefore = server.computeOnServer(s -> {
            Entity target = entity(s, potionTarget);
            return target instanceof Zombie zombie ? zombie.getHealth() : 20.0F;
        });
        long pot = offerUse(server, Items.SPLASH_POTION, anchor.east(4), "");
        TaskPlan potionPlan = awaitPlan(server, pot, 60);
        require(potionPlan.status() == TaskPlan.Status.COMPLETED,
                "the potion never went: " + potionPlan.report());
        require(count(server, "minecraft:splash_potion") == 0,
                "one lobbed potion must cost exactly one, he holds "
                        + count(server, "minecraft:splash_potion"));
        try {
            server.waitFor(s -> {
                Entity target = entity(s, potionTarget);
                return target == null || !target.isAlive()
                        || (target instanceof Zombie zombie && zombie.getHealth() < healthBefore);
            }, 200);
        } catch (Throwable failure) {
            throw new AssertionError("the harming potion did not touch the zombie at "
                    + anchor.east(4).toShortString() + "; it still has " + healthBefore + " health", failure);
        }
    }

    private static BlockPos reset(TestServerContext server) {
        server.computeOnServer(s -> {
            CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
            cobbie.cancelTask("ranged test reset");
            cobbie.interrupt();
            for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
                cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
            }
            cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            cobbie.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            cobbie.setTarget(null);
            for (Entity entity : s.overworld().getEntitiesOfClass(Entity.class,
                    new AABB(CobbieTestSupport.owner(s).blockPosition()).inflate(48),
                    candidate -> candidate instanceof Projectile || candidate instanceof Zombie)) {
                entity.discard();
            }
            return null;
        });
        BlockPos anchor = server.computeOnServer(s ->
                CobbieTestSupport.owner(s).blockPosition().offset(-2, 0, 0));
        CobbieTestSupport.stand(server, anchor);
        CobbieTestSupport.elapsed(server, 5);
        return anchor;
    }

    private static UUID zombie(TestServerContext server, BlockPos at) {
        return server.computeOnServer(s -> {
            Zombie zombie = new Zombie(EntityTypes.ZOMBIE, s.overworld());
            zombie.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            zombie.setNoAi(true);
            if (!s.overworld().addFreshEntity(zombie)) {
                throw new AssertionError("the target zombie could not be added to the world");
            }
            return zombie.getUUID();
        });
    }

    private static long offerUse(TestServerContext server,
                                 net.minecraft.world.item.Item item, BlockPos aim, String data) {
        long before = server.computeOnServer(s ->
                CobbieTestSupport.cobbie(s).orElseThrow().latestPlanId());
        String refusal = server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow()
                .offerPlan("use " + item + " at the target", List.of(new ActionIntent(
                        ActionVocabulary.USE, item.toString(), aim.getX(), aim.getY(), aim.getZ(), data))));
        require(refusal == null, "use was refused: " + refusal);
        return before;
    }

    private static TaskPlan awaitPlan(TestServerContext server, long since, int ticks) {
        try {
            server.waitFor(s -> {
                CobbieEntity cobbie = CobbieTestSupport.cobbie(s).orElseThrow();
                TaskPlan plan = cobbie.planAfter(since);
                return plan != null && plan.isFinished();
            }, ticks);
        } catch (Throwable failure) {
            throw new AssertionError("the ranged plan never settled: "
                    + CobbieTestSupport.lastReport(server), failure);
        }
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().planAfter(since));
    }

    private static boolean snowballInFlight(net.minecraft.server.MinecraftServer server) {
        for (Entity entity : ((ServerLevel) server.overworld()).getAllEntities()) {
            if (entity instanceof Snowball) return true;
        }
        return false;
    }

    private static List<Projectile> projectiles(TestServerContext server) {
        return server.computeOnServer(s -> {
            List<Projectile> projectiles = new ArrayList<>();
            for (Entity entity : ((ServerLevel) s.overworld()).getAllEntities()) {
                if (entity instanceof Projectile projectile) projectiles.add(projectile);
            }
            return List.copyOf(projectiles);
        });
    }

    private static int count(TestServerContext server, String itemId) {
        return server.computeOnServer(s -> CobbieTestSupport.cobbie(s).orElseThrow().countItem(itemId));
    }

    private static Entity entity(net.minecraft.server.MinecraftServer server, UUID id) {
        return ((ServerLevel) server.overworld()).getEntity(id);
    }

    private static ActorState actorState(TestServerContext server) {
        return server.computeOnServer(s -> {
            FakePlayer actor = FakeActor.actorFor(s.overworld());
            List<String> inventory = new ArrayList<>();
            for (int slot = 0; slot < actor.getInventory().getContainerSize(); slot++) {
                inventory.add(actor.getInventory().getItem(slot).toString());
            }
            return new ActorState(actor.isUsingItem(),
                    actor.getMainHandItem().toString(),
                    actor.getOffhandItem().toString(),
                    List.copyOf(inventory),
                    actor.getAbilities().instabuild,
                    actor.getAbilities().invulnerable,
                    actor.getAbilities().mayfly,
                    actor.getAbilities().flying,
                    actor.getCooldowns().isOnCooldown(new ItemStack(Items.BOW)),
                    actor.getX(), actor.getY(), actor.getZ(), actor.getYRot(), actor.getXRot());
        });
    }

    private record ActorState(boolean using, String main, String off, List<String> inventory,
                              boolean instabuild, boolean invulnerable, boolean mayFly,
                              boolean flying, boolean cooldown,
                              double x, double y, double z, float yaw, float pitch) {}

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
