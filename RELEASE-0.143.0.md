# Cobbie 0.143.0 — he can look, and say what is not there

Artifact: `cobbie-0.143.0.jar`.

Two releases named this gap and did not close it. Asked *"scan the location and tell me if u find any
caves"*, he says *"let me take a look"* — and there was nothing behind that sentence. 0.142.0 taught him
to answer questions about facts he already holds, and the cave question was the one it could only answer
by talking about the sky above him: *"i am in the open, sky above me - 0 covered spaces within 8
blocks"* is true and is not an answer.

This release is the look. A scan walks the chunks around him, reads the band below and above, queries
the creatures in the same box once, and answers with a count, a distance and a place — or with an
explicit **none within N blocks**. It is wired into the two paths that reach the owner: the fast fact
answers, and a `scan` verb whose step carries the numbers as its evidence.

The rule has not changed: **the game decides, the code does not guess.** Every number in every sentence
below was read out of the world at answer time, and an absence states how much of the world it covers.

## The scan

`world/AreaScan.java`, one class, three shapes, one walk:

| shape | what it is | what he says |
| --- | --- | --- |
| blocks | a named block kind, through the same words the mine and place orders use, or a block tag the game itself names | `4 ore within 24 blocks of me, 16 down and 8 up (3 iron ore, 1 coal ore), nearest 3 blocks out at 4 -62 4 - 16 chunks scanned, 0 unloaded skipped` |
| creatures | one entity query over the box; a named kind, "mobs", or "the hostile ones" | `1 husk within 24 blocks, nearest husk 4 blocks out at 16 -55 2, and it is hostile - 16 chunks scanned, 0 unloaded skipped` |
| caves | an open space: air with rock above it and rock under it, below his feet and under the surface | `1 open space below within 16 blocks, nearest 2 blocks down at 2 -62 2 - 16 chunks scanned, 0 unloaded skipped` |

and the absence, which is the point:

```
no iron ore within 24 blocks of me, 16 down and 8 up - 16 chunks scanned, 0 unloaded skipped
no open space below within 16 blocks - 24 blocks around me, 16 down and 8 up, 16 chunks scanned, 0 unloaded skipped
no stone within 24 blocks of me, 16 down and 8 up - 0 chunks scanned, 16 unloaded skipped
```

The last one is the scan in a part of the nether no player has been: it says it could see **nothing**,
rather than that there is nothing. That is the difference between an answer and a lie, and it is the
first thing this class guarantees.

### It never loads a chunk

Every chunk is asked for with `level.getChunk(x, z, ChunkStatus.FULL, false)`. A null answer means "not
in memory": the chunk is counted as skipped, stepped over, and never fetched. `CobbieScanTest` proves it
by scanning `10000 64 10000` in the nether — where nothing is loaded — and comparing the whole chunk
table before and after: not one chunk was added to the world by the scan, and the answer says `0 chunks
scanned, 16 unloaded skipped`.

The scan is also not a search: it reads the chunks that are already around him, which is why it can run
inside the tick that asked.

### The shapes are the game's, not a guess

- **A block kind** goes through `BlockWords`, the same file the mine and place orders resolve through, so
  "logs", "wood", "iron ore" and "stone" mean exactly what they mean in an order. `BlockWords` gained an
  `Ask` — the words parsed once, since a scan asks its question forty thousand times — and a rule for
  block tags: the tag the owner named is the tag the game has (`minecraft:iron_ores`, `minecraft:logs`,
  `minecraft:flowers`), looked up in the registry rather than written down here. That is what makes
  "flowers" find a dandelion: no block id contains the word.
- **An ore question** asks about the ore it named. "any diamonds near" becomes *diamond ore*, not
  *diamond*, because the block named diamond is a different thing. `ancient debris` is the one exception,
  because nobody calls it ore.
- **A creature** is a `Mob`; **hostile** is `Enemy` or a mob that has taken him as prey; **a named kind**
  resolves through `ItemWords`, the same resolver that turns "iron" into an ingot, so one set of naming
  rules covers what he can hold and what he can see. `EntityWords` owns only the collective words — "any
  mob", "the monsters" — and there is no table of mob ids.
- **"Underground"** is the game's own motion-blocking-no-leaves heightmap, so a space under a tree is not
  a cave, and **rock** for a roof or a floor is that heightmap's own predicate, so grass and bedrock are
  rock and leaves are not.
- **A cave** is at least two squares of air with rock above and rock below: the shortest space he could
  crawl through. A one-square gap in the rock is a gap. The space he is standing in is not under him, so
  a roof over his own head does not count — which the facts test checks by building one.

## The two paths in

### The fast fact answers

`Facts.ORE` and `Facts.CAVE` are the scan now, in the tick the question arrives, with no prompt, no plan
and no provider. The cave question that started all this — nine words, and the one the 0.142.0 word
bound was tuned for — is answered by it:

```
you:   cobbie are there caves here
him:   9 open spaces below within 16 blocks, nearest 4 blocks down at 12 -59 2 - 16 chunks scanned, 0 unloaded skipped
you:   cobbie is there any iron ore near     (a control area, sixty blocks from the fixture)
him:   no iron ore within 24 blocks of me, 16 down and 8 up - 16 chunks scanned, 0 unloaded skipped
```

### The verb, and the order that becomes a plan

`scan` joins the action vocabulary (`survey`, `sweep`, `prospect`, `scout` are its aliases) with a target
that is a block kind, a creature, or caves; blank means the caves under him. It changes nothing and loads
nothing, so it has no permission of its own to switch off.

A short order in plain words runs it as **one step of a real plan**, so the count lands in the report the
owner reads:

```
you:   cobbie scan around for lava
plan:  completed — scan for lava: 1/1 steps done.
       Details: scan lava [done) x1 — no lava within 24 blocks of me, 16 down and 8 up -
       16 chunks scanned, 0 unloaded skipped
       evidence: "no lava within 24 blocks of me, … ; visited 32274 block positions in 16 chunks
       (0 unloaded skipped) in 1.7 ms"
```

The evidence is the observation, not the intent: a scan that finds nothing still carries its count. A
scan that could see **no chunk at all** is a failure with the reason, because "0 of 16 chunks are not
loaded" is not a fact about the world.

`Facts` keeps the question shapes and `Imperatives` takes the order shapes, which is the same split the
companion already used: a line that opens with a look and is no more than a few words is an order; a
sentence that happens to open with the word is a question, and is answered in the tick it arrives.

## The budget, measured

The scan is bounded by construction and by measurement. `AreaScan.RADIUS` is 24 blocks, `DOWN` is 16 and
`UP` is 8, and every sentence names them, so "no ore within 24 blocks" is a claim with a boundary rather
than a boast.

| | |
| --- | --- |
| squares visited in a full band | **44,825** — 1,793 columns inside the circle × 25 layers |
| squares visited where he stood in a flat world | **23,309** — the band is clipped by the world floor |
| chunks walked per scan | **16** when he is not exactly on a chunk boundary (the radius spans four chunk columns each way), 9 when he is |
| block scan, full band, median of 20 | **1.996 ms** (worst 4.397 ms) |
| cave scan of the same band, median of 10 | **1.570 ms** (worst 1.829 ms) |
| block scan where he stands, median of 20 | **1.042 ms** (worst 1.609 ms) — 23,309 squares |
| one tick | 50 ms |

Seven to twenty-five times cheaper than the tick it runs in, and it never runs twice for one answer. The
scan test fails if the median of twenty scans passes 25 ms (half a tick), so a future radius or an extra
per-square read has to argue with a number rather than with a comment.

The whole fast-pass set — all seventeen shapes, two of which are now scans — answers in **6,329 µs**,
still inside one tick.

### The corner of the radius

The scan is a **cylinder**, not the square box it walks. `CobbieScanTest` places six iron ore around him
and asks once:

| ore at | distance | counted |
| --- | --- | --- |
| `+24, 0, 0` | 24.0 | yes |
| `0, 0, -24` | 24.0 | yes |
| `+16, 0, +16` | 22.6 | yes |
| `+17, 0, +17` | 24.04 | no — the corner of the square is outside the circle |
| `+18, 0, +18` | 25.5 | no |
| `0, 0, +25` | 25.0 | no |

```
3 iron ore within 24 blocks of me, 16 down and 8 up, nearest 23 blocks out at -112 -60 -122 -
16 chunks scanned, 0 unloaded skipped
```

Blocks in the next chunk along, inside the circle, are counted: the chunk walk covers every chunk the
circle touches, and the circle is clipped column by column inside each of them. The band has corners the
same way — a block 24 out and 16 down is 28.8 blocks away and is still inside the claim, because the
claim is a cylinder of that band, not a sphere.

## Evidence

`./gradlew cleanTest test` (unit tier, the whole suite):

```
638 tests, 6 skipped, 0 failed
```

New without a game: `EntityWordsTest` (the group words and the one name a word resolves to),
`AreaScanReadingTest` (the wording of every answer above, the absence first, plus the arithmetic of the
band: 1,793 columns × 25 layers), and 30 new lines in `BlockWordsTest`, `FactsTest`, `ImperativesTest`
(the tag names, the ore question's material, the order/paragraph split, and `scan` as an order).

`./gradlew runClientGameTest -PcobbieTests=Scan,Facts --no-build-cache --rerun-tasks`:

```
[gametest] summary: 2 passed, 0 failed of 2 — {CobbieFactsTest=ok, CobbieScanTest=ok}
```

`CobbieScanTest` is the class the brief asked for: a fixture with known contents, and each answer
checked against the squares the test placed rather than against the sentence the scan produced.

```
[gametest] scan ore: "4 ore within 24 blocks of me, 16 down and 8 up (3 iron ore, 1 coal ore), nearest 3 blocks out at 14 -57 4 - 16 chunks scanned, 0 unloaded skipped" (placed 3 iron at 15 -57 2.. and 1 coal; nearest 3 blocks)
[gametest] scan caves: "9 open spaces below within 16 blocks, nearest 4 blocks down at 12 -59 2 - 16 chunks scanned, 0 unloaded skipped" (nearest trench square 12 -59 2)
[gametest] scan control: "no iron ore within 24 blocks of me, 16 down and 8 up - 16 chunks scanned, 0 unloaded skipped" | "no open space below within 16 blocks - 24 blocks around me, 16 down and 8 up, 16 chunks scanned, 0 unloaded skipped" | "no mobs within 16 blocks"
[gametest] scan order (found): completed — scan for husk: 1/1 steps done. … 1 husk within 24 blocks, nearest husk 4 blocks out at 16 -55 2, and it is hostile …
[gametest] scan order (absent): completed — scan for lava: … no lava within 24 blocks of me, 16 down and 8 up - 16 chunks scanned, 0 unloaded skipped — evidence: "… ; visited 32274 block positions in 16 chunks (0 unloaded skipped) in 1.7 ms"
[gametest] scan corner: "3 iron ore within 24 blocks of me, … nearest 23 blocks out at -112 -60 -122 …" (6 ore placed: 24, 24, 22.6 inside; 24.04 corner, 25.5 diagonal, 25 axis outside)
[gametest] scan ordinary ground: "1 open space below within 16 blocks, nearest 6 blocks down at -122 -62 -138 - 16 chunks scanned, 0 unloaded skipped"
[gametest] scan unloaded: at 10000 64 10000 in the nether: 0 chunks scanned, 16 unloaded skipped, said "no stone within 24 blocks of me, 16 down and 8 up - 0 chunks scanned, 16 unloaded skipped"
[gametest] scan cost: block scan at a full band (y=100): 44825 squares in 16 chunks (16 loaded), median 1.9959 ms, worst 4.397 ms | cave scan of the same band: median 1.5698 ms, worst 1.8293 ms, 44825 squares | block scan where he stands: 23309 squares (band clipped by the world floor), median 1.0418 ms, worst 1.6091 ms | one tick is 50 ms
```

How each number is checked, so none of them can be right by accident:

- **The ore.** Three iron and one coal are placed at named squares; the test recounts the whole band with
  `getBlockState` and requires the count, both kind counts and the nearest distance to agree with what it
  placed. The fixture is read back before it is asked about, so a wrong answer is about the scan.
- **The cave.** The flat world is four layers deep, so the test fills a block of stone, stands him on it
  and carves a 3 × 3 × 2 trench under his feet. The answer must count nine — one per column — and name
  the nearest square, which the test computes itself. A second pocket in ordinary ground (grass above,
  bedrock below) checks the same rule without the stone the test placed.
- **The control.** Sixty blocks from everything, where the only answers are none; the test also recounts
  that area to be sure there is nothing to find before it asks.
- **The mob.** A husk with `NoAI` at a known square; the answer must name it, at the game's own distance.
- **The plan.** A chat order, the plan it made, and the first step's `ActionEvidence` — which must be
  about the world and must carry the count. Both orders run without a model call: the run's own config has
  no provider key, and `CobbieFactsTest` asserts `model calls=0` on every answer it takes.
- **The budget.** Twenty timed scans and ten cave scans on the server thread, asserting the square count
  against 1,793 × 25 and the median against half a tick.

## What this does not do

- **It does not load a chunk**, so it cannot see further than the world already is. A companion standing
  at the edge of the loaded area says so instead of walking the world into memory.
- **It does not search the world.** No x-ray, no structures, no "where is the nearest village".
- **It does not go to what it finds.** A scan is not a fetch: finding lava is not walking to it. The
  `find` card's job is still the `find` card's.
- **Water and lava questions still use the eight-block box.** `Facts.WATER` and `Facts.LAVA` are the old
  `Nearby` read; only ore and caves moved to the scan in this release. Two questions with two radii is a
  loose end worth naming, not a claim.
- **No prompt change** beyond the verb's own one-line entry in the vocabulary list the prompt is built
  from, no multiplayer, no voice, and no live session with Rishi in the chair. Everything above is a
  scripted owner in a gametest.
