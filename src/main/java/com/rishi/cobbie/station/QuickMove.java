package com.rishi.cobbie.station;

import com.rishi.cobbie.actor.FakeActor;
import com.rishi.cobbie.entity.CobbieEntity;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * A player's shift-click, done by the game.
 *
 * <p>A shift-click is not a transfer: it is {@code AbstractContainerMenu.quickMoveStack}, and what
 * makes it worth having is that <b>the menu chooses the destination</b>. Coal goes to a furnace's
 * fuel slot and ore to its input; an item and a book go to an anvil's two input slots; a chest fills
 * its first empty row. A loop that reads the slot rules itself is a second copy of that answer, and
 * every one of those copies drifts. So this class builds the real menu the game builds — a
 * {@link ChestMenu} for a chest, a {@link FurnaceMenu} for a furnace, an {@link AnvilMenu} for an
 * anvil — and clicks it.
 *
 * <h2>The player side of the menu is his bag</h2>
 * Every menu wants a {@code Player} inventory. His is a forty-five slot {@code SimpleContainer} with
 * no hotbar selection, so {@link BagInventory} presents it as the 36 slots a player's inventory has
 * — which is the whole of what a menu can address, for a reason: {@code AbstractFurnaceMenu} hard-codes
 * the player range as slots 3..39, and {@code ItemCombinerMenu} derives it from
 * {@code slots.size() - 36}. Only {@code ChestMenu} would tolerate extra slots, and a menu that
 * behaves differently per station is worse than one rule. So the first 36 bag slots are the part of
 * his bag a menu can see, and the last nine are storage the game has no opinion about.
 *
 * <p>That limit is real and this class does not paper over it: a stack in the pack is moved into the
 * visible 36 before it is clicked ({@link #surfaceIntoVisible}), and a take that fills the visible
 * part stops there rather than inventing a destination the game did not choose.
 *
 * <h2>The actor</h2>
 * Everything runs behind {@link FakeActor#lease}, which stands the actor where Cobbie stands,
 * strips {@code instabuild} (a menu that sees it charges nothing), and puts his own inventory,
 * position and abilities back afterwards. The menu's player is the actor, its inventory is his bag;
 * his levels are written into the actor before the click and read back out after it, because the
 * anvil prices against the player's own level.
 */
public final class QuickMove implements AutoCloseable {

	/** The most bag slots a player inventory has, and therefore the most a menu can see. */
	public static final int VISIBLE = 36;

	private final FakeActor.Lease lease;
	private final FakePlayer actor;
	private final AbstractContainerMenu menu;
	private final Container bag;
	private final int playerBase;

	private QuickMove(FakeActor.Lease lease, AbstractContainerMenu menu, Container bag, int playerBase) {
		this.lease = lease;
		this.actor = lease.actor();
		this.menu = menu;
		this.bag = bag;
		this.playerBase = playerBase;
	}

	/**
	 * The menu the game builds for a container, or null when it has none for this shape.
	 *
	 * <p>A furnace's menu is typed (input, fuel, result) and a chest's is a grid of nine-slot rows, so
	 * the question is which one the game would open at this block — the block entity answers it. A
	 * five-slot hopper has a menu, but nothing in this mod drives it yet, so it falls back to the
	 * plain container transfer in {@link Containers} rather than pretending.
	 */
	public static QuickMove ofContainer(CobbieEntity body, ServerLevel level, Container container) {
		if (container == null) return null;
		if (container instanceof net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity) {
			return ofFurnace(body, level, container);
		}
		int size = container.getContainerSize();
		if (size < 9 || size > 54 || size % 9 != 0) return null;
		int rows = size / 9;
		MenuType<ChestMenu> type = switch (rows) {
			case 1 -> MenuType.GENERIC_9x1;
			case 2 -> MenuType.GENERIC_9x2;
			case 3 -> MenuType.GENERIC_9x3;
			case 4 -> MenuType.GENERIC_9x4;
			case 5 -> MenuType.GENERIC_9x5;
			default -> MenuType.GENERIC_9x6;
		};
		FakeActor.Lease lease = FakeActor.lease(body, level, ItemStack.EMPTY, ItemStack.EMPTY, null);
		try {
			Container bag = body.getInventoryContainer();
			ChestMenu menu = new ChestMenu(type, 0, new BagInventory(lease.actor(), bag), container, rows);
			return new QuickMove(lease, menu, bag, rows * 9);
		} catch (RuntimeException e) {
			lease.close();
			throw e;
		}
	}

	/** The furnace's own menu, so fuel goes to the fuel slot because the game puts it there. */
	public static QuickMove ofFurnace(CobbieEntity body, ServerLevel level, Container furnace) {
		FakeActor.Lease lease = FakeActor.lease(body, level, ItemStack.EMPTY, ItemStack.EMPTY, null);
		try {
			Container bag = body.getInventoryContainer();
			// The four data slots are the burn gauge on the screen, not part of a transfer: the furnace's
			// lit state is read from its blockstate (Containers.isLit) rather than from a menu.
			FurnaceMenu menu = new FurnaceMenu(0, new BagInventory(lease.actor(), bag), furnace,
					new SimpleContainerData(4));
			return new QuickMove(lease, menu, bag, 3);
		} catch (RuntimeException e) {
			lease.close();
			throw e;
		}
	}

	/** A real anvil menu over the anvil he is standing at. */
	public static QuickMove ofAnvil(CobbieEntity body, ServerLevel level, BlockPos anvil) {
		FakeActor.Lease lease = FakeActor.lease(body, level, ItemStack.EMPTY, ItemStack.EMPTY, null);
		try {
			Container bag = body.getInventoryContainer();
			AnvilMenu menu = new AnvilMenu(0, new BagInventory(lease.actor(), bag),
					ContainerLevelAccess.create(level, anvil));
			return new QuickMove(lease, menu, bag, 3);
		} catch (RuntimeException e) {
			lease.close();
			throw e;
		}
	}

	public AbstractContainerMenu menu() {
		return menu;
	}

	public AnvilMenu anvilMenu() {
		return (AnvilMenu) menu;
	}

	public FakePlayer actor() {
		return actor;
	}

	public Container bag() {
		return bag;
	}

	/**
	 * The menu index a bag slot occupies, or -1 when it is in the part a menu cannot see.
	 *
	 * <p><b>The menu's slot order is not the bag's.</b> Every menu adds the player side with
	 * {@code addStandardInventorySlots}, which puts the 27 main slots first and the nine hotbar slots
	 * last — so his bag's slots 0..8 are the <em>last</em> nine menu slots, not the first. Reading that
	 * order backwards is how every shift-click in this mod silently moved nothing on the first run.
	 */
	public int bagIndex(int bagSlot) {
		int size = Math.min(VISIBLE, bag.getContainerSize());
		if (bagSlot < 0 || bagSlot >= size) return -1;
		return bagSlot < 9 ? playerBase + 27 + bagSlot : playerBase + bagSlot - 9;
	}

	/**
	 * One shift-click, and how many items left the slot that was clicked.
	 *
	 * <p>The count is a read-back, not the menu's return value: {@code quickMoveStack} answers with a
	 * copy of what was clicked, and a copy is the kind of intermediate answer this codebase stopped
	 * trusting. The slot is read before and after, so "moved three" means three are no longer there.
	 */
	public int shift(int index) {
		if (index < 0 || index >= menu.slots.size()) return 0;
		Slot slot = menu.getSlot(index);
		int before = slot.hasItem() ? slot.getItem().getCount() : 0;
		if (before == 0) return 0;
		menu.quickMoveStack(actor, index);
		int after = slot.hasItem() ? slot.getItem().getCount() : 0;
		return Math.max(0, before - after);
	}

	/**
	 * Shift-click at most {@code most} items out of one menu slot.
	 *
	 * <p>A whole stack moves in one action, so a smaller ask means splitting the stack first and
	 * leaving the rest in the slot — the one thing a player does by hand that a shift-click cannot do
	 * itself. The remainder goes back even when nothing moved, so a refused click leaves the slot
	 * exactly as it was.
	 */
	public int shiftAt(int index, int most) {
		if (index < 0 || index >= menu.slots.size() || most <= 0) return 0;
		Slot slot = menu.getSlot(index);
		if (!slot.hasItem()) return 0;
		ItemStack full = slot.getItem().copy();
		ItemStack keep = ItemStack.EMPTY;
		if (full.getCount() > most) {
			keep = full.copyWithCount(full.getCount() - most);
			slot.set(full.copyWithCount(most));
		}
		int moved = shift(index);
		if (!keep.isEmpty()) {
			ItemStack left = slot.getItem();
			if (left.isEmpty()) {
				slot.set(keep);
			} else if (ItemStack.isSameItemSameComponents(left, keep)) {
				left.grow(keep.getCount());
			} else {
				// The click replaced the slot's contents: the remainder has nowhere of its own to go.
				Containers.insert(bag, keep);
			}
		}
		return moved;
	}

	/** Shift-click at most {@code most} items out of one of his bag slots. */
	public int shiftFromBag(int bagSlot, int most) {
		return shiftAt(bagIndex(bagSlot), most);
	}

	/**
	 * Give a stack from the pack a slot a menu can see, because the game's menus only address 36.
	 *
	 * @return the bag slot that now holds it, or -1 when the visible part of the bag is full and
	 *         nothing could be moved
	 */
	public int surfaceIntoVisible(int bagSlot) {
		int size = bag.getContainerSize();
		if (bagSlot < 0 || bagSlot >= size) return -1;
		if (bagSlot < Math.min(VISIBLE, size)) return bagSlot;
		ItemStack stack = bag.getItem(bagSlot);
		if (stack.isEmpty()) return -1;
		int limit = Math.min(VISIBLE, size);
		for (int i = 0; i < limit; i++) {
			ItemStack existing = bag.getItem(i);
			if (existing.isEmpty() || !ItemStack.isSameItemSameComponents(existing, stack)) continue;
			int space = Math.min(existing.getMaxStackSize(), stack.getMaxStackSize()) - existing.getCount();
			if (space < stack.getCount()) continue;
			existing.grow(stack.getCount());
			bag.setItem(bagSlot, ItemStack.EMPTY);
			return i;
		}
		for (int i = 0; i < limit; i++) {
			if (!bag.getItem(i).isEmpty()) continue;
			bag.setItem(i, stack.copy());
			bag.setItem(bagSlot, ItemStack.EMPTY);
			return i;
		}
		return -1;
	}

	/**
	 * Put whatever is still in the menu's input slots back in his bag before the menu closes.
	 *
	 * <p>A player who closes an anvil gets the leftovers back; the menu's own {@code removed} would
	 * hand them to the actor's inventory instead, which the lease then restores out of existence.
	 */
	public void drainInputsToBag(int from, int toExclusive) {
		for (int i = from; i < toExclusive; i++) {
			Slot slot = menu.getSlot(i);
			if (!slot.hasItem()) continue;
			ItemStack stack = slot.getItem();
			Containers.insert(bag, stack);
			if (stack.isEmpty()) {
				slot.set(ItemStack.EMPTY);
			} else if (actor.level() instanceof ServerLevel level) {
				// His bag had no room: what is left goes on the ground at his feet rather than into the
				// actor's inventory, which the lease puts back — the one way an item on an anvil could
				// reach the world and never be seen again.
				net.minecraft.world.entity.item.ItemEntity pile = new net.minecraft.world.entity.item.ItemEntity(
						level, actor.getX(), actor.getY() + 0.4, actor.getZ(), stack.copy());
				pile.setDefaultPickUpDelay();
				if (level.addFreshEntity(pile)) slot.set(ItemStack.EMPTY);
			}
		}
	}

	@Override
	public void close() {
		try {
			// Balanced against ChestMenu's startOpen, and the drop of an anvil's leftovers: inputs are
			// drained by the caller first, so anything left here was genuinely homeless.
			menu.removed(actor);
		} finally {
			lease.close();
		}
	}

	/**
	 * His bag, presented as the 36 slots a player's inventory has.
	 *
	 * <p>{@code Inventory} is a real container class the menus build their player slots over, so this
	 * is a subclass rather than a reimplementation: every read and write is his bag's. Slots past the
	 * bag's own size are empty and refuse placement, which is what stops a 36-slot menu over a
	 * nine-slot bag from writing an item into nothing.
	 */
	private static final class BagInventory extends Inventory {

		private final Container bag;

		private BagInventory(Player player, Container bag) {
			super(player, new EntityEquipment());
			this.bag = bag;
		}

		private boolean has(int slot) {
			return slot >= 0 && slot < this.bag.getContainerSize() && slot < VISIBLE;
		}

		@Override
		public int getContainerSize() {
			return Math.min(VISIBLE, bag.getContainerSize());
		}

		@Override
		public boolean isEmpty() {
			for (int i = 0; i < getContainerSize(); i++) {
				if (!bag.getItem(i).isEmpty()) return false;
			}
			return true;
		}

		@Override
		public ItemStack getItem(int slot) {
			return has(slot) ? bag.getItem(slot) : ItemStack.EMPTY;
		}

		@Override
		public void setItem(int slot, ItemStack stack) {
			if (has(slot)) bag.setItem(slot, stack == null ? ItemStack.EMPTY : stack);
		}

		@Override
		public ItemStack removeItem(int slot, int count) {
			return has(slot) ? bag.removeItem(slot, count) : ItemStack.EMPTY;
		}

		@Override
		public ItemStack removeItemNoUpdate(int slot) {
			return has(slot) ? bag.removeItemNoUpdate(slot) : ItemStack.EMPTY;
		}

		@Override
		public boolean canPlaceItem(int slot, ItemStack stack) {
			return has(slot);
		}

		@Override
		public void setChanged() {
			bag.setChanged();
		}

		@Override
		public boolean stillValid(Player player) {
			return true;
		}

		@Override
		public void clearContent() {
			for (int i = 0; i < getContainerSize(); i++) bag.setItem(i, ItemStack.EMPTY);
		}
	}
}
