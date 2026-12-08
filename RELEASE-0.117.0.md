# Cobbie 0.117.0 — the menu decides where a stack goes

Artifact: `cobbie-0.117.0.jar`.

Two inventory skills a player uses constantly and he did not have: the shift-click, and the anvil's other
two jobs. Both turned out to be the same defect in different clothes — a rule written in this mod that
the game already owns.

## The shift-click, and the furnace bug it was hiding

`put` and `take` moved named things between his bag and a container with a loop that read the slot rules
itself: top up a matching stack, then the first empty slot. For a chest that is the same answer a player's
shift-click gives, which is why it looked right for twenty releases. For a furnace it is not.
`AbstractFurnaceBlockEntity.canPlaceItem(0, stack)` accepts anything, so a cobblestone went into the
**input** slot and would have sat there for ever, and coal went to the input rather than the fuel slot.
Two answers had been diverging since the furnace shipped and no test compared them.

`station/QuickMove.java` builds the menu the game builds at that station — `ChestMenu` for a chest's rows,
`FurnaceMenu` for a furnace's three typed slots, `AnvilMenu` for an anvil's two inputs and its result —
wraps his bag in an `Inventory` subclass so the menu has a player side, and clicks it with
`AbstractContainerMenu.quickMoveStack`. Which slot a stack reaches is the menu's answer. What a transfer
claims is read back off the container, never off the call: `send 3 to the chest` is a container that grew
by three and a bag that shrank by three, or it is a refusal.

| station | the menu | what the menu decides |
| --- | --- | --- |
| chest, barrel, shulker box (9..54 slots) | `ChestMenu`, rows by size | merge into a matching slot, then the first empty one |
| furnace | `FurnaceMenu` | fuel to the fuel slot, a smeltable to the input, everything else nowhere |
| anvil | `AnvilMenu` | both inputs, and the result slot that charges |
| his own bag | the player side of all three | which of the 36 slots a stack lands in, hotbar last |

**A menu's slot order is not the bag's.** Every menu adds the player side with
`addStandardInventorySlots`, which creates the 27 main slots first and the nine hotbar slots last. The
first build of this class assumed container order, so bag slot 0 was looked for at menu slot 27 — which is
bag slot 9 — and every shift-click moved nothing. Seven in-game classes said so in one run, each with a
normal-looking refusal ("I am not carrying anything that fits") and no exception anywhere. Comparing
layouts instead of counts is the only thing that found it.

**The bag is 45 slots and a menu's player side is 36.** `FurnaceMenu` hard-codes its player range as slots
3..39 and `ItemCombinerMenu` derives it as `slots.size() - 36`, so only `ChestMenu` would tolerate extra
slots — and a menu that behaves differently per station is worse than one rule. The first 36 bag slots are
the part a menu can see; a stack in the other nine is moved into view before it is clicked. That is the one
thing here a player has no equivalent for, and it is written down rather than hidden.

## The anvil's three jobs

The anvil applied enchanted books and nothing else. A player also repairs with a material, welds two
damaged tools into one, and renames. All three now go through the same real menu:

- **A book** — unchanged in behaviour, but the item and the book now reach the anvil by shift-click.
- **A repair** — `anvil` with `data = repair` finds the second stack the game's own rules name: a material
  when `ItemStack.isValidRepairItem` accepts it, otherwise a second damaged copy of the same item. The
  durability, the material eaten and the price are the menu's; the grid path (`repairFromBag`) still
  exists for a world with no anvil.
- **A rename** — a new `rename` verb (`target` = the item, `data` = the name) using
  `AnvilMenu.setItemName`. The name is read back off the item he carries, not off the menu's offer.

His level goes into the actor before the result is priced, because the anvil prices against the player's
own level and a richer actor would be offered work he cannot pay for. The take is a real click on the
result slot, so the charge, the "too expensive" refusal and the damage to the anvil itself are the game's.
A refusal names the price: *"that costs 1 level(s) and I have 0"*, never a silent no-op.

**One finder for the gate and the verb.** `anvilWork` answers "is there an anvil, and is there anything on
you this job can be done to" for both `cannotStart` and the run, so a rename with no anvil is refused
where it is read — one sentence, no plan. Inputs still in the menu are drained back into his bag on every
ending, including the refusals that happen after they were put in; the menu's own removal would hand them
to the actor, whose inventory the lease puts back, which is how an item reaches an anvil and is never
seen again.

## Evidence

- Unit tier: **61 classes, 529 tests, 0 failed, 6 skipped**. `ActionContractTest`'s verb table is over 43
  verbs now and `rename` is classified as a world verb; `ActionVocabularyTest` proves the new verb is
  described to the model and normalises to itself.
- In game, `--no-build-cache --rerun-tasks`, the classes this change can affect:
  **7 passed of 7** — `CobbieContainerTest`, `CobbieShiftClickTest`, `CobbieAnvilTest`,
  `CobbieAnvilRenameTest`, `CobbieAnvilRepairTest`, `CobbieAnvilEndTest`, `CobbieStationTest`.
  - `CobbieShiftClickTest` — the owner shift-clicks an identical chest through the real `ChestMenu`; the
    two chests must agree slot for slot, item and count. Both directions: the chest layout after a store,
    and the bag layout after a take (his 36 slots against the owner's). Then a furnace: fuel reaches the
    fuel slot and the ore the input, slot for slot against the owner's. Then a stack in his forty-fifth
    slot reaching the chest, which a player cannot do.
  - `CobbieAnvilRenameTest` — the price is what the owner's own `AnvilMenu.getCost()` asks (1 level for a
    first rename), the name read back off the bag, a dry rename refused with that price in the sentence
    and nothing spent, and a rename with no anvil refused in one sentence with no plan.
  - `CobbieAnvilRepairTest` — an iron ingot on a 200-damage iron pickaxe against the owner's own anvil:
    0 damage for 4 levels and 4 ingots. Two 100-damage swords weld into one at the owner's numbers, 2
    levels. A dry repair names the 1-level price and leaves the pickaxe at 200 damage with the ingot in
    his bag.
  - The two existing anvil classes still pass; `CobbieAnvilEndTest` was updated because the refusal for a
    book an item cannot take now comes from the start gate instead of a failed step, and its assertion
    reads the words from either place.

## What it does not do

- **The crafting grid and his own inventory screen are not menus he drives.** A player's shift-click in a
  crafting table dumps a whole stack into the grid, which is not how a recipe is laid out — `craft` places
  ingredients by count, which is the stronger interface and is unchanged. The `InventoryMenu` would put
  its armour and off-hand slots over the nine bag slots a 45-slot bag has beyond a player's 36, and a
  shift-click there could move a helmet into a pack slot; that is a mapping to invent, not to assume.
- A five-slot hopper and a brewing stand's typed slots still use the plain container transfer: their menus
  are typed or too small for the chest grid, and nothing here drives them yet.
- `fetch` still uses the same plain transfer for its take. It is one errand with a deadline and its own
  code path; converting it is a separate change.
- Smelting XP from the furnace's result slot now lands as orbs at his feet (`FurnaceResultSlot` awards it
  to the actor, who stands where he stands). Nothing here spends it, and nothing checks it.
