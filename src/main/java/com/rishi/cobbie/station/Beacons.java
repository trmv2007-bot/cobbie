package com.rishi.cobbie.station;

import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Set a beacon's powers through the menu the game builds for it.
 *
 * <p>A beacon is not a block a hand operates: the right-click opens a screen, the screen's payment
 * slot takes one item from the beacon's own tag, and the effect buttons call
 * {@link BeaconMenu#updateEffects}. The menu is the whole mechanism, so this class builds the real
 * one — {@link BeaconBlockEntity#createMenu} over the beacon's own {@code ContainerData} — and lets
 * it decide whether the effect is legal for the pyramid that is actually there.
 *
 * <p>Two rules are deliberately not written here. The level a power needs is found by asking
 * {@link BeaconBlockEntity#validateEffects} at each level from zero up, and the powers a beacon
 * accepts are read from {@link BeaconBlockEntity#BEACON_EFFECTS}. A table of ours would be a second
 * answer to a question the game already answers.
 */
public final class Beacons {

	/**
	 * @param success   whether the game accepted and stored the effect
	 * @param reason    why it did not, or null
	 * @param levels    the pyramid level the beacon's own data reported
	 * @param primary   the primary effect after the call, or null
	 * @param secondary the secondary effect after the call, or null
	 * @param leftover  what is still in the payment slot — empty when the game took the payment
	 */
	public record Outcome(boolean success, String reason, int levels, String primary, String secondary,
			ItemStack leftover) {}

	private Beacons() {}

	/** The four levels a beacon pyramid can have, as the game counts them. */
	private static final int MAX_LEVEL = 4;

	public static Outcome set(CobbieEntity body, ServerLevel level, BlockPos pos, String effectName,
			boolean secondary, ItemStack payment) {
		if (!(level.getBlockEntity(pos) instanceof BeaconBlockEntity beacon)) {
			return new Outcome(false, "there is no beacon at " + pos.toShortString(), 0, null, null, payment);
		}
		if (payment == null || payment.isEmpty()) {
			return new Outcome(false, "I have nothing a beacon takes as payment", 0, null, null,
					payment == null ? ItemStack.EMPTY : payment);
		}
		if (!payment.is(net.minecraft.tags.ItemTags.BEACON_PAYMENT_ITEMS)) {
			return new Outcome(false, "a beacon does not take " + itemName(payment) + " as payment",
					0, null, null, payment);
		}
		Holder<MobEffect> wanted = effectNamed(effectName);
		if (wanted == null) {
			return new Outcome(false, "\"" + effectName + "\" is not a beacon power; it takes "
					+ acceptedNames(), 0, null, null, payment);
		}
		FakePlayer actor = FakeActor.actorFor(level);
		BeaconMenu menu;
		try {
			menu = (BeaconMenu) beacon.createMenu(0, actor.getInventory(), actor);
		} catch (RuntimeException e) {
			return new Outcome(false, "the beacon's menu would not open (" + e.getClass().getSimpleName() + ")",
					0, null, null, payment);
		}
		if (menu == null) {
			return new Outcome(false, "the beacon is locked", 0, null, null, payment);
		}
		int levels = menu.getLevels();
		try {
			menu.getSlot(0).set(payment.copyWithCount(1));
			if (!menu.hasPayment()) {
				return new Outcome(false, "the beacon would not take " + itemName(payment) + " as payment",
						levels, null, null, payment);
			}
			Optional<Holder<MobEffect>> primary;
			Optional<Holder<MobEffect>> second;
			if (!secondary) {
				int needs = requiredLevel(wanted, null);
				if (needs < 0) {
					return new Outcome(false, name(wanted) + " is not a power a beacon can give as its"
							+ " primary effect", levels, null, null, payment);
				}
				if (levels < needs) {
					return new Outcome(false, "the pyramid under that beacon is too small: the game reads "
							+ levels + " level(s) and " + name(wanted) + " needs " + needs,
							levels, null, null, payment);
				}
				primary = Optional.of(wanted);
				second = Optional.empty();
			} else {
				Holder<MobEffect> current = menu.getPrimaryEffect();
				if (current == null) {
					return new Outcome(false, "the game needs a primary effect before a second one;"
							+ " ask me for the primary first", levels, null, null, payment);
				}
				int needs = requiredLevel(current, wanted);
				if (needs < 0) {
					// A beacon's second effect is the same power as the first, or the one power the
					// fourth level adds. The game's own validator says which pairs it takes; this
					// refusal only repeats its answer.
					return new Outcome(false, "the game will not put " + name(wanted) + " beside "
							+ name(current) + "; a second effect is the same power as the first, or "
							+ "regeneration", levels, null, null, payment);
				}
				if (levels < needs) {
					return new Outcome(false, "a second effect needs a " + needs + "-level pyramid and"
							+ " this one reads " + levels, levels, null, null, payment);
				}
				primary = Optional.of(current);
				second = Optional.of(wanted);
			}
			if (!menu.updateEffects(primary, second)) {
				return new Outcome(false, "the beacon refused " + name(wanted) + " at " + levels
						+ " level(s)", levels, null, null, payment);
			}
			ItemStack leftover = menu.getSlot(0).getItem().copy();
			menu.getSlot(0).set(ItemStack.EMPTY);
			Holder<MobEffect> setPrimary = menu.getPrimaryEffect();
			Holder<MobEffect> setSecondary = menu.getSecondaryEffect();
			return new Outcome(true, null, menu.getLevels(), name(setPrimary), name(setSecondary), leftover);
		} finally {
			// The menu's own removal would hand the payment to the actor, whose inventory is not the
			// companion's bag. The caller owns the leftover; the slot is cleared on every ending.
			menu.getSlot(0).set(ItemStack.EMPTY);
		}
	}

	/** The pyramid level the game reports for a beacon right now, read through its own menu data. */
	public static int levels(ServerLevel level, BlockPos pos) {
		if (!(level.getBlockEntity(pos) instanceof BeaconBlockEntity beacon)) return -1;
		try {
			FakePlayer actor = FakeActor.actorFor(level);
			BeaconMenu menu = (BeaconMenu) beacon.createMenu(0, actor.getInventory(), actor);
			return menu == null ? -1 : menu.getLevels();
		} catch (RuntimeException e) {
			return -1;
		}
	}

	/** The first pyramid level at which the game accepts this pair, or -1 when it never does. */
	private static int requiredLevel(Holder<MobEffect> primary, Holder<MobEffect> secondary) {
		for (int level = 0; level <= MAX_LEVEL; level++) {
			if (BeaconBlockEntity.validateEffects(primary, secondary, level)) return level;
		}
		return -1;
	}

	/** A power by the name the owner would say, from the game's own beacon list. */
	private static Holder<MobEffect> effectNamed(String raw) {
		if (raw == null || raw.isBlank()) return null;
		String wanted = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
		if (wanted.startsWith("minecraft:")) wanted = wanted.substring("minecraft:".length());
		String alias = switch (wanted) {
			case "jump", "jumpboost", "jump_boost" -> "jump_boost";
			case "regen" -> "regeneration";
			case "damage_resistance" -> "resistance";
			default -> wanted;
		};
		for (List<Holder<MobEffect>> tier : BeaconBlockEntity.BEACON_EFFECTS) {
			for (Holder<MobEffect> effect : tier) {
				if (name(effect).equals(alias)) return effect;
			}
		}
		return null;
	}

	/** Every power a beacon can hold, in the game's order, for a refusal that names them. */
	private static String acceptedNames() {
		Set<String> names = new LinkedHashSet<>();
		for (List<Holder<MobEffect>> tier : BeaconBlockEntity.BEACON_EFFECTS) {
			for (Holder<MobEffect> effect : tier) names.add(name(effect));
		}
		return String.join(", ", new ArrayList<>(names));
	}

	private static String name(Holder<MobEffect> effect) {
		if (effect == null) return "none";
		var key = BuiltInRegistries.MOB_EFFECT.getKey(effect.value());
		return key == null ? "unknown" : key.getPath();
	}

	private static String itemName(ItemStack stack) {
		var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
		return key == null ? "that" : key.getPath();
	}
}
