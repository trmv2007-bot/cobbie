# Cobbie 0.120.0 — the switches he could not flick

Artifact: `cobbie-0.120.0.jar`.

The map said the redstone five were done. Four of them were — a lever, a button, a repeater and a note
block all changed through `use` — but the sentence he gave back named the block, not the state, so "I
used the lever" was equally true of a lever he had left alone. Dust and pistons were refused on
principle, and a beacon had no path at all. This slice makes the redstone answer the question the
owner actually asks: *did it change, and to what?*

## The bit, not the block

`useAt` already read the blockstate back before claiming anything; what it printed was
`the block at 1 64 2 is now minecraft:lever`. That is true before and after the click. The report now
names the properties the click changed — `minecraft:lever reads powered=true now`, `delay=2`,
`mode=subtract`, `note=1` — and the evidence sentence carries both full blockstates, before and after,
so a property that did not change (a note block's `instrument`) is still in the record.

The button is why the test reads the world twice: `ButtonBlock` presses with `powered=true` and
schedules its own release at 20 ticks (stone) or 30 (wood). The test reads the press, then waits for
the game to release it and asserts `powered=false` without Cobbie touching it again.

## Dust and a piston

Redstone dust is the block `minecraft:redstone_wire` and the item `minecraft:redstone`, and `place`
counted materials by the block id — so a stack of redstone in his bag read as "I have no
minecraft:redstone_wire". Both the gate and the placement now ask `Block.asItem()` for the item, the
game's own answer, and "redstone" / "redstone dust" resolve to the wire. The connection shape is not
written here either: `RedstoneWireBlock.getStateForPlacement` asks every neighbour, so the test reads
`east`/`west` off the placed wire and then flips the lever he placed beside it. The first wire reads
`power=15`, the next a decayed signal, and the piston at the end of the run extends.

The piston is placed through the same click as a stair: `PistonBaseBlock.getStateForPlacement` takes
`FACING` from the stance, and `CobbieRedstoneWireTest` compares the result with the owner's own
right-click from the same spot, then requires `EXTENDED=true` and the head at the facing after the
lever. No redstone graph model: one lever, two wires and a piston is the run; the signal is the
game's.

## A beacon through its menu

A beacon is not a right-click. `BeaconMenu` wants a payment in its own slot, the effect list depends on
the pyramid the block entity measures, and `updateEffects` is the only thing that stores a power. The
new `beacon` verb builds that menu over the beacon's own `ContainerData`, puts one stack from
`ItemTags.BEACON_PAYMENT_ITEMS` in the slot, and calls `updateEffects`. The level, the legal effect and
the charge are the menu's; the verb reads them back off the beacon's saved data.

Nothing in the verb is a table of powers or levels. An effect's required level is found by asking
`BeaconBlockEntity.validateEffects` at each level from zero up, and the accepted names are read from
`BEACON_EFFECTS`. A pyramid that is too small is refused with the level the game reports, and a second
effect at one level is refused with the four-level rule the same validator produced — with the payment
refunded, because the game did not take it. The four-level behaviour is the game's, too: a different
power beside the first leaves both at level I, while the same power in both slots is the upgrade to
level II.

## Evidence

- Unit tier on the merged head: **64 classes, 549 tests, 0 failed, 6 skipped**.
- In game, `--no-build-cache --rerun-tasks`, the classes this change can affect:
  **5 passed of 5** — `CobbieRedstoneSwitchTest`, `CobbieRedstoneSettingTest`,
  `CobbieRedstoneWireTest`, `CobbieRedstoneNoteTest`, `CobbieRedstoneBeaconTest`.
  - `CobbieRedstoneSwitchTest` — a lever powered off → on → off with `powered` named in the report
    each time; a stone button read `powered=true` at the press and `powered=false` after the game's
    own 20 ticks; a wooden one after 30.
  - `CobbieRedstoneSettingTest` — the repeater's `delay` read off the block through 1 → 2 → 3 → 4 → 1,
    the comparator's `mode` through compare → subtract → compare, each named in the report.
  - `CobbieRedstoneWireTest` — a piston placed and compared property-for-property with the owner's own
    same-stance click; two dust squares placed by the game's connection rules with both neighbours
    `side`; the lever he placed sent 15 then 14, and the piston extended with its head at the facing and
    retracted when the lever went off.
  - `CobbieRedstoneNoteTest` — note 0 → 1 through `use`, the report naming `note=1`, and the evidence
    carrying `instrument=harp` unchanged.
  - `CobbieRedstoneBeaconTest` — a beacon with no pyramid refused before a plan with "0 level(s)"; a
    3×3 pyramid taking haste for exactly one ingot with the owner receiving haste; a second power at
    one level refused with the payment refunded; the four-level pyramid taking regeneration beside
    haste with both effects on the owner; the same power in both slots charged one more and raised the
    owner's haste to II.

## What it does not do

- **No redstone graph model.** He places and powers one lever-wire-piston run; a circuit with many
  sources, gates or loops is still out of scope. The signal in that run is the game's.
- **The beam is not claimed.** A beacon's beam and its cosmetic colour are not part of the verb; the
  effect on a player is.
- **The beacon's saved data is read in place, not through a world reload.** `saveWithoutMetadata` is
  the record the test checks; a save/quit/reload round trip is not exercised here.
- **A comparator's mode, not its arithmetic.** The test proves compare/subtract is the game's setting;
  it does not measure a signal coming out of it.
- **Pressure plates remain incidental.** He stands on one as any entity does; there is no verb and
  nothing claims otherwise.
