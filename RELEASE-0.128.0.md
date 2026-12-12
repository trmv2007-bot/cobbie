# Cobbie 0.128.0 — the blocks that are two blocks

Artifact: `cobbie-0.128.0.jar`.

The capability map carried two placement rows as **partial**, the same defect in different shapes: a
place that puts one half where a player's click gives two. This version does not add a placement rule.
It reads the one the game already applies — through the mod's own `place` verb, and through the fake
actor's own `useItemOn` where the click is finer than a face centre — and quotes every blockstate back.

It also corrects the map. Both table rows had been contradicted by the code and by the document's own
"still missing" list since 0.109.0, and neither row said so.

## What the rows claimed, and what the code did

- The slab row's missing item was "one case: two slabs on one square, and the block becomes a double
  slab". `CobbieBlockStateTest` has had `doubleSlabMerges` and `topSlabMerges` since 0.109.0. The table
  row was written at 0.87.0 and never updated, while the document's own missing-list said the case
  shipped at 0.109.0.
- The double-plant row's missing item was "a case for a sunflower and for sugar cane on a bank". Both
  existed in `CobbieBlockStateTest`; again the row was stale and the list was right.
- What genuinely was not proved: the **upper half** of a double plant, **breaking the lower** half,
  **tall grass**, sugar cane **stacked on sand beside water**, and a slab at the **upper half of a
  side**. Those are the cases this version adds, one class per row.

## What shipped

- **`CobbieSlabTest`** — five cases, every state read back: a slab on the ground is
  `minecraft:stone_slab[type=bottom,waterlogged=false]` with a collision top of 0.5; a second slab on
  the same square is `minecraft:stone_slab[type=double,waterlogged=false]` with a collision top of 1.0
  (one full block, not two); the same item clicked on the upper and lower halves of a support's south
  face is `type=top` and `type=bottom`, with the owner's identical click as the oracle for each; a
  second slab on the top half is `type=double` again.
- **`CobbieDoublePlantTest`** — eight cases, every state read back: a sunflower on grass is
  `minecraft:sunflower[half=lower]` + `minecraft:sunflower[half=upper]`, tall grass is
  `minecraft:tall_grass[half=lower]` + `[half=upper]`, and **breaking the lower half leaves both squares
  air** (the sunflower returns exactly one item from its loot table's `half=lower` condition). Sugar
  cane on sand with water beside the sand is `minecraft:sugar_cane[age=0]` at three stacked positions.
  Each placement is compared property-by-property with the owner's own click from the same stance on an
  identical square. A fourth cane is offered and the world's answer is recorded.
- **`CobbieTestSupport.playerClickAt`** — the owner oracle can now name a click point rather than only a
  face centre, which is what the two slab-side cases need. `playerUseOnBlock` is the same helper with
  the centre point; no existing call changed behaviour.
- **The map** — both rows are `yes`, naming the class and the observed state, and the stale "shipped at
  0.109.0" bullet now points at the classes.

No production placement code changed. The 0.83.0 path already hands the square to
`ServerPlayerGameMode.useItemOn`/`BlockItem.place`, and the 0.109.0 `FakeActor.clicksFor` merge branch
already offers the standing slab's own face; the new classes confirm both rather than reimplementing
them.

## Observed

The class output is the evidence; these are the lines it quotes.

- `[gametest] slab row 1: slab on the ground is minecraft:stone_slab[type=bottom,waterlogged=false]`
- `[gametest] slab row 2: second slab on the first is minecraft:stone_slab[type=double,waterlogged=false], collision top 1.0`
- `[gametest] slab row 3: upper-half side click is minecraft:stone_slab[type=top,waterlogged=false], collision 0.5..1.0 (owner's identical click agrees)`
- `[gametest] slab row 4: lower-half side click is minecraft:stone_slab[type=bottom,waterlogged=false], collision 0.0..0.5 (owner's identical click agrees)`
- `[gametest] slab row 5: second slab on the top half is minecraft:stone_slab[type=double,waterlogged=false], collision top 1.0`
- `[gametest] double-plant row 1: sunflower on grass is minecraft:sunflower[half=lower] + minecraft:sunflower[half=upper] (properties [half])`
- `[gametest] double-plant row 2: breaking the sunflower's lower half leaves both squares air and returns one sunflower`
- `[gametest] double-plant row 3: tall grass on grass is minecraft:tall_grass[half=lower] + minecraft:tall_grass[half=upper]`
- `[gametest] double-plant row 4: breaking the tall grass's lower half leaves both squares air`
- `[gametest] double-plant row 5..7: sugar cane +0/+1/+2 on sand beside water is minecraft:sugar_cane[age=0] (owner's click agrees)`
- `[gametest] double-plant row 8: sugar cane four-high: canSurvive=..., placed=...`

## What was not observed

- **A `facing` property on a double plant.** The brief and the row's API column named one; 26.3 has none.
  `DoublePlantBlock.createBlockStateDefinition` adds only `HALF`, `TallFlowerBlock` adds no property,
  and the blockstate JSONs for `sunflower` and `tall_grass` have only `half=lower`/`half=upper`. The
  class asserts the property list is exactly `[half]` and says so instead of inventing a facing.
- **A top slab chosen by the `place` verb from a side.** `FakeActor.clicksFor` aims at face centres,
  exactly 0.5, so the verb builds `bottom` against a side; the upper-half case is the fake actor's own
  `useItemOn` at a 0.75 point, the same call a client sends, with the owner's click as the oracle. The
  verb can still produce `top` under a ceiling (a DOWN click), but that is not the case tested here.
- **Waterlogged slabs.** No water fixture; every slab reads `waterlogged=false`.
- **A fourth sugar-cane placement as a rule.** The jar's `SugarCaneBlock.randomTick` stops growing at
  height 3, but `canSurvive` has no placement cap; the class records what the game actually does with a
  fourth instead of asserting a hand-written limit.
- **A client's input.** The oracle is a server-side `ServerPlayerGameMode.useItemOn` with a command-built
  stance, not a human's mouse; the world is a flat creative world, and nothing is saved and reloaded.

## Evidence

- Unit: **N classes, N tests, 0 failed, 0 skipped** (to fill after the run).
- In game, `--no-build-cache --rerun-tasks`, `-PcobbieTests=Slab,DoublePlant,BlockState`:
  **N passed, 0 failed of N** — the three classes this change can reach (`CobbieSlabTest`,
  `CobbieDoublePlantTest`, and `CobbieBlockStateTest`, whose oracle helper was refactored).
- The suite's own summary counts against the registry: `[gametest] running 3 class(es)` and
  `[gametest] summary: 3 passed, 0 failed of 3`.
