# Cobbie 0.138.0 — the three that were real

Artifact: `cobbie-0.138.0.jar`.

The 0.137.0 full suite named eleven reds: eight fixtures and **three defects in the mod**
([`metrics/full-suite-0.137.0.md`](metrics/full-suite-0.137.0.md), RIS-262, RIS-263, RIS-264). This
slice is those three. Two of them were not what the page said they were, and saying so is part of the
fix; none of the three needed a new capability, a model change, or a fixture re-roll.

## RIS-262 — the promise was never delivered; the memory said it was

`CobbieNarrationTest:228`, `"cobbie shear that sheep" -> no new plan | he said: "I'll shear that
sheep for wool."` Under Spark the same line was reproduced on this tree and the log at `t=736` shows
what actually happened:

```
[metrics] plan refused request="cobbie shear that sheep" reason="there are no leaves or vines near me to shear"
[Cobbie] there are no leaves or vines near me to shear
```

The reply carried a `shear` action, so the 0.100.1 repair correctly did not fire: there was an action
to offer. The offer refused it at the start gate, and the owner heard the refusal. What was wrong is
the **turn stored in conversation memory**: `deliver` remembered `plan.answer()` — the model's
promise — while the owner heard `first`, the refusal. The narration gate reads memory, so it scored a
lie he never told. `CobbieBrain.deliver` now remembers the line it actually delivered (`CobbieBrain.java`,
`rememberTurn(speakerId, said, first)`), so a promise replaced by a refusal no longer survives in
history as if it had been spoken. The same is true of a reply that named no place: the owner heard
"where exactly?", not the sentence that guessed one.

`CobbieBornFailingTest` case 2b is the deterministic reproduction: the sealed box's reply promises
"building it in there", the offer refuses it, and the turn he remembers must be the refusal. Before
the fix it remembered the promise, so the case fails.

This tree's run: `Narration ok "cobbie shear that sheep" -> no new plan … | he said: "there are no
leaves or vines near me to shear"`, `Narration summary: 6 of 6 plain requests carried a plan or an
honest blocker`.

## RIS-263 — the guard did not ask again; memory maintenance did

`CobbieBornFailingTest:606`, `the refusal asked the model again 2 times`. The second request was not
a follow-up plan. It was a **conversation summary**, the background `completeProse` call
`ConversationSummary` makes once every three exchanges:

```
brain request 9: TestPlayer says: cobbie write hello on that sign
brain request 10: MEMORY SO FAR: (nothing yet)  TURNS LEAVING THE CONTEXT: owner: cobbie put a torch
down here companion: putting a torch down for you …
[timing] … steps=0 model calls=1
```

The instruction's own `[timing]` line said `model calls=1`; the class counted every request the
scripted brain received, so it charged the instruction for memory upkeep. The summary landed on the
TNT ask in the full suite and on the write row in the probe — whichever ask was waiting when the
history crossed the threshold. The class now asserts the mod's own per-instruction counter,
`ActionTiming.last().modelCalls()`, which is the number `[timing]` prints and the one "one ask, one
call" names. Verdict: **fixture**; the guard refusal itself was already one call, no plan and one
sentence.

## RIS-264 — the ingot was placed in the scene's built axis, measured from his block

`CobbieMetricsGateTest:187`, `replenish plan 3 did not complete … nothing to pick up around here`.
0.134.0 had already diagnosed this exact trap in the session fixture and filed it as RIS-253: an
ingot placed three blocks from `cobbie.blockPosition()` reads as two from his body when his
fractional position is lucky, and the body's own pickup sweep runs every 20 ticks. 0.135.0 fixed the
session fixture by placing the ingot **3.5 blocks from `cobbie.position()` along the empty axis and
asserting it against the mod's own `pickupSweep`**. The metrics gate kept the old placement: three
from the block, along **x**, which carries the log wall and the cairn, with no assertion about the
sweep or the cell. This slice gives the gate the same discipline:

- the ingot is placed 3.5 blocks from his body along the scene's empty z-axis (inside the collect
  verb's 4-block reach, so the step takes it where he stands and never races a walk);
- the fixture asserts `outsideSweep=true`, `scanned=true` (the shipped `nearestLooseItem()` sees it)
  and `freeCell=true` before it offers anything;
- the run's own line: `[metrics-gate] ingot beside him: outsideSweep=true scanned=true freeCell=true
  fromBody=3.5 …`, then `[metrics-gate] three behaviours completed: [MINE, BUILD, REPLENISH]`.

Verdict: **fixture** — the gate placed its item where the scene builds and measured the distance from
his block, which is RIS-253's lesson one class over. The 0.135.0 chunk's exact removal cannot be
recovered from that log (there was no item probe), and does not reproduce on this tree; what this
slice fixes is the fixture that made the red possible.

The same class had a second stale-origin fixture, surfaced by this slice's own run: the preference
check placed its three oak logs four blocks from the **spawn origin**, while the assessor scans six
blocks around his **current** feet — and the two behaviours before it walk him to the log wall. The
red was `the scene has three oak logs and no mine candidate is offered: op-1(build) op-2(find)`, an
empty deck measuring distance instead of the veto. It now places the logs from the body, once before
the correction and once after, and reads the standing count from the square it wrote. Same fix as the
ingot: measure from the body, not from a stale origin.

## Verification

- Unit tier on this tree: **68 classes, 592 tests, 0 failed, 6 skipped** (`cleanTest test`).
- In game, one client at a time, `--no-build-cache --rerun-tasks`,
  `C:/Users/rishi/Agent/.gametest.lock` held, brain
  `ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m`:
  - `-PcobbieTests=Narration,BornFailing` — **2 passed, 0 failed of 2**
    (`{CobbieNarrationTest=ok, CobbieBornFailingTest=ok}`). Narration printed
    `Narration summary: 6 of 6 plain requests carried a plan or an honest blocker`, and the sheep ask
    printed `he said: "there are no leaves and vines near me to shear"` — the refusal. BornFailing
    printed `2b. the refused promise is remembered as the refusal -> there's nowhere for me to stand
    and build that`, the case that fails on the old `deliver`.
  - `-PcobbieTests=MetricsGate`, a separate clean run after the preference-fixture fix —
    **1 passed, 0 failed of 1**, `gate ticks=5980 of 6000`, `ok: three behaviours complete`,
    `ok: a corrected preference changes the next choice`, `ok: five quiet minutes are quiet`,
    and `ingot beside him: outsideSweep=true scanned=true freeCell=true fromBody=3.5057… fromBlock=3.0`.
- `metrics/full-suite-0.137.0.md` is untouched: it is the record of the run that found all three.

## What this does not claim

- **RIS-264's original removal is not reproduced.** The 0.135.0 log has no item probe; the placement
  is fixed to the geometry 0.134.0/0.135.0 already prescribed, and the class is green on this tree.
- **A model's verb choice.** The sheep ask needs a `shear` the verb does not support (leaves and
  vines). This slice makes the refusal truthful in history; it does not teach the model the verb's
  domain.
- **A distribution over models and days.** One Spark run, one world, one seed.
