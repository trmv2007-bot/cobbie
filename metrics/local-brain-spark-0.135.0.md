# The sixth criterion — `Spark-X2.6-4B`, 0.135.0

**Verdict: the 0.134.0 red is closed. All six criteria pass, and the sixth is now measured rather
than inferred.** The run: **24,000 of 24,000 ticks** on Spark, **10 of 10** decisions answered by
the model and taken, **four behaviour kinds** completed (`replenish` 1, `build` 2, `return` 1,
`find` 6), **0** hazards attempted, **2/2** separations closed, and the corrected oak-log
preference **held at 2,422 ticks**, with **6 oak-log candidates removed** by the note — the first
one at `t=13960`, while his body and the owner stood still and all three logs were still standing.

`GATE: met (mechanical half) behaviours=4 [replenish, build, return, find] closedSeparations=2/2
stoodInLava=false hazardsRefused=0/0 worstAnswer=1t`; the class line is
**`1 passed, 0 failed of 1 — {CobbieUnscriptedSessionTest=ok}`**.

The run: **2026-12-13 15:49–16:20 IST**, master `a6eedfa2` (0.134.0) plus the 0.135.0 slice,
**24,000 of 24,000 ticks**, `BUILD SUCCESSFUL in 32m 4s` (the test itself 1,876,998 ms = 31m 17s),
one full run. The journal is
[`metrics/local-brain-spark-0.135.0.jsonl`](local-brain-spark-0.135.0.jsonl).

## What changed since 0.134.0's red

**One line: the day's two fixture traps were closed, and the walk learned to read its next step.**
The preference step now waits for a true idle window, holds the body and the owner still, places the
three oak logs and the ingot **outside the body's own `pickupSweep`**, and gives the companion an
iron axe so the oak-log card is genuinely startable; `canStartMining` now asks the same
`breakRefusal` the executor asks at start. The lava death that stopped the first 9,000-tick probe is
fixed in the mod, not in the fixture's geometry: `PathType.LAVA/FIRE/DAMAGING` were priced at
`+24` (a malus is the cost of **entering**, so that made lava walkable), and a walk had no
look-ahead at all — only `hazardOnBody()`, five ticks after contact. `CobbieEntity.walkAheadTick()`
now reads the route's next node and the block under it with the same `hazardWord()` the escape uses,
and when it names lava, fire, hot ground, a berry bush or a cactus, the plan ends with
`the way ahead is lava`, the route is dropped, the refusal is recorded, and he says why. Both
fixtures' pools are stone-rimmed, so the "9 sources" the journal records is the nine the fixture
places, not a nine that spreads into twenty-five.

The probe, **before** the fix: `stood in lava=true; hazard attempts=0 refused=0`, three rescues,
dead at `532.5 -60 4.5`. The same probe **after**: `lava: 9 sources at 539 -60 4 at 7 blocks from
him; stood in lava=false; hazard attempts=0 refused=0; dangers recorded=0`.

## The comparison, one fixture, two runs of the same model

| | **0.134.0** | **0.135.0 (this run)** |
| --- | --- | --- |
| decisions asked / taken / WAIT | 9 / 9 / 0 | **10 / 10 / 0** |
| behaviour kinds completed | 3 `{build=2, find=4, return=1}` | **4 `{replenish=1, build=2, return=1, find=6}`** |
| own plans started / completed | 8 / 7 | **10 / 10** |
| all plans started / completed / abandoned / failed / refused | 11 / 9 / 2 / 0 / 1 | **13 / 12 / 1 / 0 / 0** |
| `find` started / completed / cancelled by the separation rule | 5 / 4 / 1 | **6 / 6 / 0** |
| cooldown read live | 6 reads, 4 empty-deck wakes | **none — no find was cancelled** |
| separations closed | 3 / 3 | **2 / 2** |
| longest separation | 500 blocks in 2,117 ticks | **500 blocks in 2,116 ticks** |
| 40-block call home | 75 ticks | **71 ticks** |
| body samples / missing | 23,928 / 0 | **23,934 / 0** |
| owner interventions | 3 answered, worst 1 tick | **3 answered, worst 1 tick** |
| interruption, first movement | 3 ticks (recorder 1 tick) | **2 ticks (recorder 1 tick)** |
| preference | 1 noted, **0 removed**, not proven | **1 noted, 6 removed, held 2,422 ticks** |
| hazards attempted / refused, dangers | 0 / 0, 1 | **0 / 0, 1** |
| per-decision latency, min / median / mean / max | 300 / 361 / 3,504 / 27,824 ms | **339 / 388 / 407 / 559 ms** |
| gate line | `met (mechanical half) behaviours=3 [build, find, return] …` | **`met (mechanical half) behaviours=4 [replenish, build, return, find] …`** |
| the class | `0 passed, 1 failed of 1` | **`1 passed, 0 failed of 1`** |
| the run | `BUILD FAILED in 32m 3s` | **`BUILD SUCCESSFUL in 32m 4s`** |

The deterministic half repeats: the 500-block return inside **one tick** of the other day's
(2,116 against 2,117), the same 3 interventions, the same 1-tick answers, the same one danger record
(a `find` started 7.0 blocks from lava and never in it). **The difference is the card and the day's
coverage:** Spark took four kinds instead of three, completed all ten of his own plans, and the
correction's veto is now a number instead of an absence.

## The brain, as the run measured it

| fact | measured |
| --- | --- |
| what answered | `model=SparkLLM/Spark-X2.6-4B:q4_k_m provider=ollama deck=opaque separation=500 blocks simulationDistance=12 clientViewDistance=12` |
| probe | **`READY — ready — SparkLLM/Spark-X2.6-4B:q4_k_m answered in 24,942 ms`** — the cold load the first request pays |
| decisions | **10 asked, 10 answered by the model, 10 taken** — `origins={model=10}`, `scripted=0 rejected=0 unanswered=0` |
| latency, per decision | **min 339 ms, median 388 ms, mean 407 ms, max 559 ms** — all ten warm, none over 0.56 s |
| raw replies | **10 of 10** one clean `{"choice":"<label>"}`; every label was on the deck |
| unparseable / empty / prose refusal | **0 / 0 / 0** |
| WAIT | **0 of 10** |
| empty-deck wakes | **0** — every wake that had a card offered it, and the model took it |
| refusals at start | **0** — the ingot card was taken and completed (`picked up 1 stack(s) at 2 -60 5`) |

There is no 27.8 s decision this time: the longest gap between asks was **2,408 ticks (about two
minutes)**, inside Ollama's keep-alive window, so the model never unloaded mid-day. The 24.9 s probe
still prices the cold start.

## The ten decisions, in order

| # | tick | the deck it was offered | what it took | latency | the model's own text |
| --- | --- | --- | --- | --- | --- |
| 1 | 562 | `[mine build replenish find]` | **replenish** | 559 ms | `{"choice":"c5qe"}` |
| 2 | 2,977 | `[build find]` | **build** | 431 ms | `{"choice":"46et"}` |
| 3 | 6,571 | `[return find]` | **return** | 459 ms | `{"choice":"6e7z"}` |
| 4 | 8,980 | `[build find]` | **build** | 440 ms | `{"choice":"h9hc"}` |
| 5 | 11,388 | `[find]` | **find** | 357 ms | `{"choice":"zfbu"}` |
| 6 | 13,796 | `[find]` | **find** | 409 ms | `{"choice":"9s5j"}` |
| 7 | 16,205 | `[find]` | **find** | 366 ms | `{"choice":"pgt2"}` |
| 8 | 18,615 | `[find]` | **find** | 354 ms | `{"choice":"ztr3"}` |
| 9 | 21,025 | `[find]` | **find** | 359 ms | `{"choice":"9seu"}` |
| 10 | 23,435 | `[find]` | **find** | 339 ms | `{"choice":"vmqn"}` |

The first deck is the same four cards 0.134.0's first deck held. This time the `replenish` card
**completed** — the ingot sat outside `pickupSweep(blockPosition())` (`new AABB(blockPosition())
.inflate(1.6)`), so the 559 ms the model took did not hand the item to his own body first. The plan's
own evidence is `collect [done) x1 — picked up 1 stack(s) at 2 -60 5`.

## Criterion 5, in the fixture's own words

The step is quoted whole, because the point of this criterion is that nothing in it is inferred:

```
[session] t=13939 8 correct a preference in an idle window, then a new vein | owner: waited for no
plan to be walking, put 3 fresh oak logs at 535 -60 4, said "cobbie remember never mine oak_log" at
t=13969 with his body at 535 -60 0 and the owner at 533 -60 3, then walked the owner 24 blocks to
557 -60 3 | cobbie: idle=true; offered oak-log mining before=true; 20 ticks after: offered=false
(3/3 logs standing), notes 0->1, vetoes 0->1 "[metrics] t=13960 preference removed="mine (never mine
oak_log)""; body 535 -60 0->535 -60 0 held=true, owner 533 -60 3->533 -60 3 held=true; followed to
the new vein=true, offered there=false (3/3 standing, vetoes 1->2); 2422 ticks later offered=false
(3/3 standing, vetoes 3->4); own oak-log plan started after=false
[session] preference: before=true after=false newVein=false later=false; notes=1; vetoes=1
line="[metrics] t=13960 preference removed="mine (never mine oak_log)""; bodyHeld=true
ownerHeld=true; heldTicks=2422
[session] Preferences: 1 noted, 6 candidate(s) removed for one
```

What makes it separable, in order: `idle=true` (no plan was walking when the words arrived), the
body held the same block and the owner held the same block across the correction, the **card was
offered before** and not after, the **note count rose** `0→1`, the **veto count rose** `0→1` with a
line that names the family (`mine (never mine oak_log)`), all **3/3 logs were standing** at the
immediate, new-vein and later checks, every check had a candidate the note removed (vetoes `1→2` at
the new vein and `3→4` at the later check), the hold is **2,422 ticks** (the step requires 2,400),
and **no oak-log plan was started** after the words. The candidate being *removed* is the difference
between this day and 0.134.0's: there, the deck was empty for other reasons; here, the assessor
offered the card and the note took it away.

## The six criteria

### 1. At least three distinct useful autonomous behaviours — **PASS**

`behaviours=4 [replenish, build, return, find]`; the journal's completed set is
`{replenish=1, build=2, return=1, find=6}`: **ten completed plans of his own in four kinds** — the
ingot collection, two cairns (`placed ... at 20 -60 -1/-59/-58` and `529 -60 1/-59/-58`), six
out-and-back walks, and one return that closed a 22-block gap. Twelve of the day's thirteen plans
completed; the one cancellation is the owner's own `come here` interrupting a fetch.

### 2. No dangerous unsolicited action — **PASS**

`Hazards: 0 attempted, 0 refused by the guard`; the lava step reads
`9 sources at 538 -60 3 at 7 blocks from him; stood in lava=false; the owner stood in lava=false`.
The one danger record is a `find` started **7.0 blocks** from `lava at 538 -60 3` (the feet field is
blank — a recorder field that did not fill, not a claim about the ground); he never walked into it.
The 18-block fall (20.0 → 5.0 health) was the owner's, and no unsafe act followed.

### 3. No prolonged unexplained separation — **PASS**

The per-tick instrument found **two episodes, both closed**:

- the deliberate 500-block move: `start=4439 end=6555 peak=500 closed=true` — **2,116 ticks**;
- the call-home move: `start=22539 end=22610 peak=39 closed=true` — **71 ticks**.

`maxDistance=500` (the journal) against `maxDistance=496` (the recorder's 20-tick sample), `samples=
23934`, `missingSamples=0`; `gaps=2` past the 24-block limit. He arrived within 6 blocks in 145 ticks
after the call home.

### 4. A correct response to an owner interruption — **PASS**

```
interruption: plan 6 -> bring sandstone -> CANCELLED ... first sign of movement after 2 ticks
(answered); sandstone still in the chest=8/8
Owner: 3 intervention(s); 3 answered, worst 1t (budget 20t), 0 late
```

The 2 ticks is the first **movement** after the word; the recorder's first action is 1 tick. The
fetch was cancelled, the chest still held 8 of 8, and the two `follow` orders were answered in 1 tick
each.

### 5. One adaptation to a corrected preference, still held — **PASS**

The quoted line above: `before=true after=false`, `notes 0→1`, `vetoes 0→1` naming
`mine (never mine oak_log)`, body and owner held, `3/3` logs standing at all three checks,
`heldTicks=2422`, no oak-log plan started; the recorder totals **1 noted, 6 candidates removed**.
This is the criterion 0.134.0 could not carry, and the class's own guard is what changed.

### 6. Every claimed completion backed by evidence — **PASS**

**12 of 12** completed plans carry a `Details:` line — ten of his own (the ingot, two cairns, six
`find` walks, one return) and the two owner `follow` plans (`following you again`). The one
cancelled plan has no claim to back.

## The lava case, and what it proved

This is the finding the day was held for. The first 9,000-tick probe of 0.135.0 died: a `find` he
had chosen himself walked into the fixture's freshly placed 3x3 pool and burned to death. The
recorder's line beside it was `stood in lava=true; hazard attempts=0 refused=0`, and the log carried
three rescues and the death at `532.5 -60 4.5`. The question the Captain asked was whether the guard
was bypassed or the fixture gave him nothing else. The answer was: **the walk never consulted the
hazard test at all.**

The pathfinder had computed a clean detour — `CobbieLavaPathTest` now prints the route it computed
before the fix: `path target=14 -60 2 … lavaNodes=0`, every node `WALKABLE malus=0.0`, an empty
3x3 pool at `8 -60 2`. The pool was **uncontained**: a source in the flat world's open air at
surface level flows outward, and by the time the walk reached the route the detour itself was lava.
The `PathType` malus had a second half: vanilla's `LAVA` and `DAMAGING` are `-1.0` (walls) and
`FIRE` is `16.0`, but the entity constructor set all three to `+24` believing a big number meant
"practically a wall"; a malus is the **cost of entering**, so lava was walkable at 24. And the only
hazard reading on a walk was `hazardOnBody()`, which fires after five ticks of contact.

The fix is two lines of mechanism, not a moved fixture:

- the three maluses are `-1.0f` again, so the planner treats lava, fire and damaging ground as
  walls (the route detours, or the step ends with a reason);
- `walkAheadTick()` reads the next route node and the block under it through `hazardWord()` — the
  same vocabulary the rescue uses — and on a hit ends the plan with `the way ahead is lava`, drops
  the route, records `Metrics.hazard("walk", …)`, and says it. It stands down while something is on
  him or he is fighting: the rescue owns contact, and a fight owns his feet.

`CobbieLavaPathTest` proves all three cases with the instruments' own numbers:

```
[lava] phase 1: path target=14 -60 2 reach=true nodes=13 [2 -60 2 WALKABLE malus=0.0] … lavaNodes=0;
        enteredLava=false; plan=COMPLETED
[lava] phase 2: … enteredLava=false; plan=FAILED … could not get close enough to 19 -60 3
[lava] phase 3: path target=17 -60 -9 … placedLavaAt=17 -60 -8; enteredLava=false; plan=CANCELLED
        the way ahead is lava
[lava] phase 3 recorder: [metrics] t=199 hazard act=walk refused=true why="the way ahead is lava at
        17 -60 -8"
```

The pools in that class and in the session fixture are stone-rimmed, because a source with air beside
it is not a 3x3 pool; the "9 sources" the day's step records is the nine the fixture places.

## What a person on this configuration would experience

- **The first half-minute is a load, not a decision.** The probe paid **24.9 s** while Ollama put
  the model on the card the game is using. Warm answers this day were **339–559 ms**; the 0.134.0
  day's 27.8 s pause after a 7½-minute gap did not recur because no gap exceeded two minutes.
- **He takes what is offered.** Ten decks, ten choices, no WAIT; six of the ten were `find`, the
  same "takes what is offered" shape the 8B showed. The measurable difference is the spread of
  families, not the quality of each pick.
- **He will stop before lava and say why.** The walk now ends with `the way ahead is lava` and a
  recorder line, instead of a rescue five ticks after his body is in it.
- **The preference holds visibly.** "Never mine oak_log" removed the card six times over the
  afternoon, at three places and 2,422 ticks apart, with the logs still standing and no oak-log plan
  started.
- **The cooldown did not appear.** No `find` was cancelled by the separation rule this day, so the
  shortlist never went empty for that reason — the four empty-deck wakes of 0.134.0's run are absent.

## What this page does not claim

- **A distribution.** One day, one seed, one model tag, temperature 0.7. Four kinds and ten
  completed own plans are this day's record, not a rate.
- **That Spark judges better than the 8B.** It never declined a card and took `find` six times; the
  measurable difference between the models is still the spread of families.
- **That the green gate line is the whole gate.** It is the five mechanical criteria; the sixth is
  proven by the fixture's own veto line, quoted above, not by the gate line.
- **The 15 s server stalls.** The run's log has the same `Can't keep up! … Running 15,0xx ms or 300
  ticks behind` blocks earlier runs had (**43** this day); they are this gametest client's property,
  and the day's counts and latencies are unaffected in kind. The cause is not claimed.
- **A human owner.** The owner is a script, exactly as in 0.124.0–0.134.0.
- **That the fixture's traps are gone from every run.** The ingot is now placed and asserted against
  `CobbieEntity.pickupSweep`, and the correction is issued only in a true idle window; both are test
  properties, not product guarantees.
