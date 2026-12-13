# Cobbie 0.132.0 — the card that can finish

Artifact: `cobbie-0.132.0.jar`.

The 0.131.0 day measured the brain Rishi actually runs: `lfm2.5:8b` answered all ten decisions, took
`find` eight times, and **all eight `find` plans were cancelled by the companion's own 24-block return
rule 120–140 ticks after starting**. That was not the model choosing badly. With the shipped
`exploration_radius` of 48, the nearest square the old wander could pick was **26.4 blocks** from the
owner, and the rule cancels past **24**: every `find` was born failing. The assessor checked that a
card could start, never that it could finish.

## What shipped

### 1. The assessor asks whether a card can finish

`opportunity/Completability` is the second question, in arithmetic: the runner's `plan_step_limit`, the
plan's `task_timeout_seconds` in ticks, and the furthest square the card's own steps name from the
owner against `separation_limit_blocks`. A card whose steps exceed the runner's ceiling, whose estimate
outlives the plan's deadline, or whose last step would stand at or past the separation line is not
offered. The separation check keeps a **one-block guard** because the return rule compares distance to
the owner with a strict `>` and the body stands half a block off its block position.

Three families are exempt because their own rule outranks the return: `return` is the remedy for the
separation, and `protect`/`fight` are threats, for which `SeparationReturn` suspends the return instead
of cancelling the plan. Every other family is dropped, and the assessor's own log line names the
numbers that dropped it.

### 2. `find` carries its own bounded walks

`OpportunityAssessor.finding` no longer hands the executor a bare `explore` step whose target is picked
later. It computes the errand's radius from the numbers already in the mod —

```
radius = min(separation_limit_blocks - 1,
             max(navigation_range, exploration_radius) - distance_from_owner)
```

— with the wander verb's own eight-block minimum, picks a real square with `wanderTargetNear` (the
same ground rules the chat `explore` verb uses), validates it with `canExploreTo` (the same gate its
first step will run), and offers the two `walk-to` steps itself: out to the target and back to the
owner. What the model chooses is exactly what runs. If no square fits the radius, no card is offered.
With the shipped numbers the card aims **12.6–23 blocks** from the owner, inside the 24-block rule,
where the old card's *nearest* possible target was 26.4.

### 3. A rule cancellation leaves a mark

`opportunity/RuleCooldowns` remembers a card family that a rule cancelled after it started. **What is
remembered:** the family, the owner's block position where the rule cancelled it, and the tick the
cooldown ends. **How long:** 6,000 ticks — five minutes at twenty a second. **What counts as the same
situation:** the owner still within `separation_limit_blocks` of that position. **What is bounded:** one
mark per family (twelve at most), held on the companion body rather than in a static map, and expired on
read. `return` is never withheld: the card that answers the rule must not be suppressed by it.

This is what makes an unanticipated recall teach the assessor something. The eight identical starts in
the measured day are the evidence that nothing remembered the first seven.

## What a person on `lfm2.5:8b` will see differently

When the model picks `find` — eight of its ten decisions on his configuration — the companion now walks
roughly 13–23 blocks out, looks, and walks back, and the plan completes. Before, the same pick walked
him to the 24-block line and the project was dropped every time. After a `find` is recalled by the rule,
that card is absent for five minutes at that spot, so the deck may be empty and he waits instead of
repeating the same doomed errand. The model still chooses; the assessor still does not.

## Evidence

**Unit tier:** `./gradlew cleanTest test` — **67 classes / 585 tests / 0 failures / 6 skipped** (the
opt-in live provider checks). Two new classes pin the arithmetic: `CompletabilityTest` (the radius at
every distance, the one-block guard, the step/time ceilings, the three exemptions) and
`RuleCooldownsTest` (the 6,000-tick hold checked at 5,999, expiry at 6,000, a different family, a moved
owner, one mark per family, no kind).

**The forced worst case, in game:** `CobbieFindBoundTest` makes the shipped chooser pick `find` every
time (`OpportunitySelector.setScript`, labelled `scripted`) and shows the three facts:

```
[assessor] find offered bounded: 18, -60, 6 is 15 block(s) from you, inside the 24-block separation limit and the 48-block wander
[opportunity] offered [op-1(find)] -> op-1 [scripted]
completed — looking around a bit: 2/2 steps done. Details: walk-to [done) x1 — arrived at 18 -60 6 | walk-to [done) x1 — arrived at 4 -60 2
[find-bound] furthest step 14.6 blocks from the owner, inside the 24-block rule; the old card's nearest possible target was 26.4
```

Then the same card at a distance that cannot finish, and the mark a cancellation leaves:

```
[assessor] find not offered: you are 26 blocks off, past the 24-block line, so the errand would be cancelled before it began
[find-bound] cancelled: the old unbounded wander -> CANCELLED — cancelled — the old unbounded wander: 0/1 steps done, 1 failed. Details: walk-to [failed) x1 — abandoned
[assessor] find not offered: the separation rule cancelled one at 5 2 here; 6000 ticks of the 6000-tick cooldown left
[assessor] find not offered: the separation rule cancelled one at 5 2 here; 5903 ticks of the 6000-tick cooldown left
[assessor] find offered bounded: 34, -60, -14 is 16 block(s) from you, inside the 24-block separation limit and the 48-block wander
```

The last line is the same card after the owner walked more than the separation limit away from the
square the rule cancelled at: the memory is a situation, not a ban. `CobbieFindBoundTest` reports
`1 passed, 0 failed of 1`.

**Affected in-game classes:** `CobbieOpportunityTest` (the shortlist contract and every candidate's
own start gate), `CobbieInitiativeTest` (the cycle starts and finishes an own plan),
`CobbieSeparationTest` (the rule; its assessor-wander case now asserts the shipped card completes
instead of crossing the line), `CobbieExploreTest` (the refactored `wanderTargetNear`),
`CobbieThreatTest` and `CobbieReflexTest` (the protect/fight exemptions). Result: **6 passed, 0 failed
of 6**.

## What this does not claim

- **The model's judgement.** `find` being chosen eight times in ten is still the model's preference;
  this makes the card finishable, not chosen better. No prompt, model, or gate changed.
- **Every path.** The bound is checked against the card's own step targets, not every node of the A*
  path. A walk that detours past the limit can still be cancelled — that is exactly the case the mark
  now covers, and it is not claimed as impossible.
- **Per-card memory.** The cooldown is per family, not per individual card; five minutes at a spot
  withholds every `find` there, not just the square that failed.
- **A new local-brain day.** The 0.131.0 measurement was not rerun for this note; the forced class is
  the proof, and a full day is an observation for a later slice.
