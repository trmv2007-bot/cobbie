package com.rishi.cobbie.gametest;

import com.rishi.cobbie.action.ActionIntent;
import com.rishi.cobbie.action.ActionVocabulary;
import com.rishi.cobbie.combat.RangedCombat;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/**
 * The ranged suite's shared ground: a lane, a target that cannot be walked to, and the owner's own
 * shot as the oracle.
 *
 * <p>The lane is the same one the melee oracle uses: a body at one end, a zombie at the other, and the
 * owner standing where the companion stood when the number is his. A target held in the air puts it out of
 * the pathfinder's reach without putting it out of sight, which is exactly the case the ranged rule
 * exists for — a skeleton on a ledge.
 */
final class CobbieRangedSupport {

	private CobbieRangedSupport() {}

	static CobbieEntity body(MinecraftServer server) {
		return CobbieTestSupport.cobbie(server).orElseThrow();
	}

	/** Empty his hands and bag and stop whatever he was doing, so each case starts from one state. */
	static void reset(TestServerContext server) {
		server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			cobbie.cancelTask("ranged test reset");
			cobbie.interrupt();
			for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
				cobbie.getInventoryContainer().setItem(slot, ItemStack.EMPTY);
			}
			cobbie.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			cobbie.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
			cobbie.setTarget(null);
			cobbie.setHealth(cobbie.getMaxHealth());
			return null;
		});
	}

	static void standAt(TestServerContext server, BlockPos feet) {
		server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			cobbie.teleportTo(s.overworld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
					java.util.Set.of(), 0.0f, 0.0f, true);
			cobbie.getNavigation().stop();
			return null;
		});
		CobbieTestSupport.elapsed(server, 3);
	}

	/**
	 * A stance in the air that no path reaches.
	 *
	 * <p>NoGravity holds the zombie six blocks up; the air below it has no route for the ground
	 * pathfinder, and the nearest walkable ground puts its eye 4.4 blocks from the zombie's box — outside
	 * the 4.0 reach he has from the ground. Nothing is placed, so nothing intercepts the shot.
	 */
	static BlockPos perch(BlockPos base, int height) {
		return base.above(height);
	}

	static void clearWall(TestServerContext server, BlockPos base, int height, int width) {
		server.computeOnServer(s -> {
			for (int y = 0; y < height; y++) {
				for (int z = 0; z < width; z++) {
					BlockPos at = base.offset(0, y, z);
					CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ()
							+ " minecraft:air");
				}
			}
			return null;
		});
	}

	static void wall(TestServerContext server, BlockPos base, int height, int width) {
		server.computeOnServer(s -> {
			for (int y = 0; y < height; y++) {
				for (int z = 0; z < width; z++) {
					BlockPos at = base.offset(0, y, z);
					CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ()
							+ " minecraft:stone");
				}
			}
			return null;
		});
	}

	/** A zombie that will stand where it was put: no AI, no gravity, no burning, no despawning. */
	static UUID zombie(TestServerContext server, BlockPos feet) {
		// Named by the summon, not by the nearest zombie afterwards: two bodies a block apart used to
		// answer with the previous one, and then a whole ranged case measured a body it did not make.
		UUID id = CobbieTestSupport.summon(server, "zombie", feet,
				"{NoAI:1b,NoGravity:1b,PersistenceRequired:1b,Silent:1b}");
		server.computeOnServer(s -> {
			Entity found = s.overworld().getEntityInAnyDimension(id);
			if (!(found instanceof Zombie zombie)) {
				throw new AssertionError("the zombie " + id + " is not in the world");
			}
			// A zombie carries 2 armour points by its own attributes, which turns a 6-point arrow into
			// 5.904 and makes the oracle look broken. The fixture is a plain body: no armour, no gear.
			if (zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR) != null) {
				zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR).setBaseValue(0.0);
			}
			if (zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS) != null) {
				zombie.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS).setBaseValue(0.0);
			}
			for (EquipmentSlot slot : EquipmentSlot.values()) zombie.setItemSlot(slot, ItemStack.EMPTY);
			return null;
		});
		return id;
	}

	static void clearTargets(TestServerContext server, BlockPos around) {
		server.computeOnServer(s -> {
			for (Entity entity : s.overworld().getEntitiesOfClass(Entity.class,
					new AABB(around).inflate(48),
					e -> e instanceof Zombie || e instanceof AbstractArrow)) {
				entity.discard();
			}
			return null;
		});
	}

	static float health(TestServerContext server, UUID id) {
		return server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(id);
			return found instanceof LivingEntity living ? living.getHealth() : 0.0f;
		});
	}

	static LivingEntity living(TestServerContext server, UUID id) {
		return server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(id);
			return found instanceof LivingEntity living ? living : null;
		});
	}

	static ItemStack enchanted(TestServerContext server, Item item, int count,
			ResourceKey<Enchantment> enchantment, int level) {
		return server.computeOnServer(s -> {
			ItemStack stack = new ItemStack(item, count);
			ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
			mutable.set(s.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), level);
			stack.set(DataComponents.ENCHANTMENTS, mutable.toImmutable());
			return stack;
		});
	}

	static void give(TestServerContext server, ItemStack stack) {
		server.computeOnServer(s -> {
			body(s).addItem(stack.copy());
			return null;
		});
	}

	static void hold(TestServerContext server, ItemStack stack) {
		server.computeOnServer(s -> {
			body(s).setItemInHand(InteractionHand.MAIN_HAND, stack.copy());
			return null;
		});
	}

	/** The first arrow the companion owns, anywhere in the lane, or null. */
	static AbstractArrow cobbieArrow(TestServerContext server, BlockPos around) {
		return server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			return s.overworld().getEntitiesOfClass(AbstractArrow.class, new AABB(around).inflate(48),
							a -> a.getOwner() == cobbie).stream().findFirst().orElse(null);
		});
	}

	static ThrownTrident cobbieTrident(TestServerContext server, BlockPos around) {
		return server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			return s.overworld().getEntitiesOfClass(ThrownTrident.class, new AABB(around).inflate(48),
							t -> t.getOwner() == cobbie).stream().findFirst().orElse(null);
		});
	}

	/** What is actually in his hands and bag, for a failure message that names the real state. */
	static String bag(TestServerContext server) {
		return server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			StringBuilder out = new StringBuilder("hand=").append(cobbie.getMainHandItem())
					.append(" off=").append(cobbie.getOffhandItem()).append(" bag=[");
			for (int slot = 0; slot < cobbie.getInventoryContainer().getContainerSize(); slot++) {
				ItemStack stack = cobbie.getInventoryContainer().getItem(slot);
				if (stack.isEmpty()) continue;
				out.append(stack).append(" @").append(slot).append(", ");
			}
			return out.append("] arrows=").append(cobbie.countItem("minecraft:arrow")).toString();
		});
	}

	static int count(TestServerContext server, String itemId) {
		return server.computeOnServer(s -> body(s).countItem(itemId));
	}

	/**
	 * Ask him to fight one zombie, the way the owner does: one attack intent at the target.
	 *
	 * @return the plan id, so a test can wait for this plan rather than the last one it saw
	 */
	static long attack(TestServerContext server, BlockPos at) {
		return server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			String refusal = cobbie.offerPlan("shoot the zombie", List.of(new ActionIntent(
					ActionVocabulary.ATTACK, "minecraft:zombie", at.getX(), at.getY(), at.getZ(), "")));
			if (refusal != null) throw new AssertionError("the attack was refused: " + refusal);
			return cobbie.latestPlanId();
		});
	}

	/** Wait for the first drop in the target's health and return how large it was. */
	static float awaitDrop(TestServerContext server, UUID target, float before, int ticks) {
		try {
			server.waitFor(s -> {
				Entity found = s.overworld().getEntity(target);
				float now = found instanceof LivingEntity living && living.isAlive() ? living.getHealth() : 0.0f;
				return now < before - 0.0001f;
			}, ticks);
		} catch (Throwable failure) {
			throw new AssertionError("the target's health never dropped from " + before
					+ " (it is now " + health(server, target) + "); arrows: " + arrowReport(server, target)
					+ "; " + CobbieTestSupport.lastReport(server), failure);
		}
		return before - health(server, target);
	}

	/** Where the arrows near the target went, for a failure message. */
	private static String arrowReport(TestServerContext server, UUID target) {
		return server.computeOnServer(s -> {
			Entity found = s.overworld().getEntity(target);
			Vec3 at = found == null ? Vec3.ZERO : found.position();
			StringBuilder out = new StringBuilder();
			for (AbstractArrow arrow : s.overworld().getEntitiesOfClass(AbstractArrow.class,
					new AABB(at.x, at.y, at.z, at.x, at.y, at.z).inflate(32))) {
				if (found != null) {
					out.append(String.format(java.util.Locale.ROOT, "d=%.2f ", Math.sqrt(
							found.getBoundingBox().distanceToSqr(arrow.position()))));
				}
				out.append("at ").append(arrow.position()).append(" v=").append(arrow.getDeltaMovement())
						.append(" removed=").append(arrow.isRemoved()).append("; ");
			}
			return out.toString();
		});
	}

	/** Move the owner out of the firing lane, so a shot is measured against the target and nothing else. */
	static void ownerAside(TestServerContext server, BlockPos lane) {
		server.computeOnServer(s -> {
			ServerPlayer owner = CobbieTestSupport.owner(s);
			owner.teleportTo(s.overworld(), lane.getX() - 6.5, lane.getY(), lane.getZ() + 0.5,
					java.util.Set.of(), 0.0f, 0.0f, true);
			return null;
		});
		CobbieTestSupport.elapsed(server, 2);
	}

	/** Put the owner in the firing spot with this weapon and let them take the shot themselves. */
	static float ownerShot(TestServerContext server, BlockPos feet, UUID target, ItemStack weapon) {
		float before = health(server, target);
		server.computeOnServer(s -> {
			ServerPlayer owner = CobbieTestSupport.owner(s);
			owner.teleportTo(s.overworld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
					java.util.Set.of(), 0.0f, 0.0f, true);
			owner.setItemInHand(InteractionHand.MAIN_HAND, weapon.copy());
			owner.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
			Entity found = s.overworld().getEntity(target);
			if (!(found instanceof LivingEntity living)) throw new AssertionError("the oracle's target is gone");
			Vec3 aimPoint = new Vec3(living.getX(), living.getY() + living.getBbHeight() * 0.55, living.getZ());
			double speed = weapon.getItem() instanceof TridentItem ? 2.5
					: weapon.getItem() instanceof CrossbowItem ? 3.15 : 3.0;
			RangedCombat.Aim aim = RangedCombat.aimAt(owner.getEyePosition(), aimPoint, speed, 0.05);
			owner.setYRot(aim.yaw());
			owner.setXRot(aim.pitch());
			// A living body's view vector reads the head yaw; a crossbow shoots along it, a bow along
			// the body's look angle, so the oracle has to set both or it shoots where it last looked.
			owner.setYHeadRot(aim.yaw());
			if (weapon.getItem() instanceof BowItem) {
				owner.getInventory().add(new ItemStack(Items.ARROW, 3));
				weapon.getItem().releaseUsing(weapon, s.overworld(), owner, 72000 - RangedCombat.fullDrawTicks(weapon));
			} else if (weapon.getItem() instanceof CrossbowItem) {
				owner.getInventory().add(new ItemStack(Items.ARROW, 3));
				// The game loads a crossbow in onUseTick at the end of its charge; releaseUsing is
				// only the gate that asks whether the charge is complete.
				CrossbowItem performer = (CrossbowItem) weapon.getItem();
				performer.onUseTick(s.overworld(), owner, weapon,
						weapon.getUseDuration(owner) - CrossbowItem.getChargeDuration(weapon, owner));
				if (!CrossbowItem.isCharged(weapon)) throw new AssertionError("the owner's crossbow did not load");
				performer.performShooting(s.overworld(), owner, InteractionHand.MAIN_HAND, weapon, 3.15f, 1.0f, null);
			} else if (weapon.getItem() instanceof TridentItem) {
				weapon.getItem().releaseUsing(weapon, s.overworld(), owner,
						72000 - TridentItem.THROW_THRESHOLD_TIME);
			} else {
				throw new AssertionError("no owner oracle for " + weapon);
			}
			return null;
		});
		return awaitDrop(server, target, before, 120);
	}

	/** Stop a measurement before the next shot: the first drop is the number, not the kill. */
	static void stopFighting(TestServerContext server) {
		server.computeOnServer(s -> {
			CobbieEntity cobbie = body(s);
			cobbie.cancelTask("measurement taken");
			cobbie.interrupt();
			cobbie.setTarget(null);
			return null;
		});
	}

	/** A stone floor for a lane, so a test has a lane that is not floating. */
	static void floor(TestServerContext server, BlockPos from, int width, int depth) {
		server.computeOnServer(s -> {
			for (int x = -1; x <= width; x++) {
				for (int z = -2; z <= depth; z++) {
					BlockPos at = from.offset(x, -1, z);
					if (s.overworld().getBlockState(at).is(Blocks.AIR)) {
						CobbieTestSupport.command(s, "setblock " + at.getX() + " " + at.getY() + " "
								+ at.getZ() + " minecraft:stone");
					}
				}
			}
			return null;
		});
	}
}
