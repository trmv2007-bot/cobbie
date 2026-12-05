# Cobbie 0.99.0 — too far means he comes back

Artifact: `cobbie-0.99.0.jar`.

0.97.0 made the separation limit a number the recorder reads. It was only ever the instrument's
threshold: he could walk out to the far side of a cave and stand there while the log counted a gap, and
the code tolerated it. From this version the limit is a rule the body obeys.

## The rule, in the order it is asked

`presence/SeparationReturn` is the whole decision — pure Java, no world reads, unit-tested — and the
entity measures the distance and states what owns his feet. The comparison is the recorder's own strict
`>` against the same configured number (`separation_limit_blocks`), so the behaviour and the instrument
cannot draw the line in two places. One state per episode:

| state | when | what he does |
| --- | --- | --- |
| `NEAR` | inside the limit | nothing; the episode ends silently, and a later drift may speak once more |
| `SUSPENDED` | past it, something urgent is running | nothing; the instincts own his feet |
| `HOLDING` | past it, an owner's plan is in flight | nothing; the plan finishes first |
| `BLIND` | past it, the owner's chunk is not loaded | nothing; there is no world to walk into to say he is walking into it |
| `SPEAK` | past it, free to act, episode opens | one line — *i drifted too far, coming back* — and the return starts on the same tick |
| `RETURN` | past it, line already said | keep coming back; one fresh aim every 60 ticks |

The 60 ticks is not new: it is `FOLLOW_GAVE_UP_RETRY`, the same three-second quiet retry `FollowSight`
already gives a path it cannot walk. An owner who walks back inside the limit ends the episode without
being told anything, and a second separation is a new episode that may speak once more. The line is said
once per episode, never once per tick.

## What "urgent" means: one stated list

`CobbieEntity.urgentBusiness()` is the list, and nothing else is on it:

1. `isRetreating()` — the 0.82.0 retreat drives the navigation itself;
2. `isOnFire() || hazardOnBody() != null` — fire, lava, a campfire, a cactus, hot ground, a berry bush,
   a wither rose: the 0.82.0 escape is a teleport, and a body that is burning has a nearer problem than
   distance;
3. `getTarget() != null || engagingThreat() != null` — a fight: his own target, or a hostile whose own
   AI has chosen him or his owner, inside the twelve blocks the 0.82.0 combat rule already reads.

Nothing else is urgent. In particular "I am busy" is not: that is `separationWork()` and it produces at
most a wait, never a reason to stay away.

## Which work yields, and which does not

The brief asks which of the two I implemented. **Both, split by who asked for the work.**

**A plan the owner gave is finished first.** It is `HOLDING`: the line is not said while it runs,
because saying "coming back" and not coming back is the kind of small lie this project exists to remove.
When the plan ends and he is still past the limit, the return begins and the line is said then. A long
instruction that ends out past the limit therefore ends with the owner's work done, then the return — the
in-game case walks three legal legs to 35 blocks, ends `COMPLETED 3/3`, and only then speaks and comes
home.

**A project he chose himself yields.** It is dropped where it stands with the new `TaskRunner.abandon`:
the running plan only, so an owner instruction queued behind it still runs; and the recorder counts a
cancelled plan rather than an owner interruption, because nobody asked him to stop. The narrator's
generic closing line for a cancelled job — *stopped, like you asked* — is suppressed for that one plan
by id, because in this ending nobody asked.

The only self-chosen walk that legally goes out past the limit is the assessor's FIND/EXPLORE
opportunity: the wander aims 55–100% of `exploration_radius` from the owner (26–48 blocks at the
default), and the walk verb allows that reach only for a step carrying the "explore" mark. That wander
used to be started as a *second* plan through `offerPlan`, which cancelled the very plan he had chosen
and lost the initiative marking; it is now appended to the chosen plan's own steps. One project, one
ending, and the return can drop it. The in-game class drives this through the assessor's door, not
around it.

## Stay is the owner's word

The rule lives inside following. `cobbie stay` turns following off, and the return is a form of
following, so a companion told to stay stays; the recorder will show the distance and that is the
owner's instruction, not a drift. The same is true of a stay-like plan: it is an owner's plan and is
finished first.

## The recorder and the behaviour are one number

Both read `CobbieConfig.getSeparationLimitBlocks()` and both use a strict `>`. The five-minute gate now
re-asks the whole-session question after its soak — **maximum distance inside the limit, zero gaps, or
the gate fails** — and its separation phase places the owner exactly 22 blocks from him instead of 22
blocks from where the owner happened to stand, which is what its name had always claimed.

## Evidence

Unit tier (`cleanTest test`): **451 tests / 52 classes / 0 failed / 6 skipped** (the six opt-in
live-provider checks). New: `SeparationReturnTest` (9 cases: NEAR, one line per episode, silent end and a
second episode, SUSPENDED without opening, HOLDING, BLIND, the recorder's strict `>`, the 60-tick aim
gate, a live limit change) and `TaskRunnerTest.abandoningTheProjectDropsItAndLeavesTheOwnersNextJobWaiting`.

In game (`--no-build-cache --rerun-tasks`): `CobbieSeparationTest`, one class, **5 cases pass**.

| case | measured |
| --- | --- |
| nothing running | owner moved to **30 blocks**, the line at 30, back to **6**; exactly **one** line; a second separation said it again |
| his own choice | a 40-block own walk started through `startOpportunity` was dropped at the **24-block** limit, ended **CANCELLED** ("abandoned"), and he returned |
| the owner's instruction | three walk legs out to **35 blocks**, **COMPLETED 3/3**, the state `HOLDING` the whole way past the limit; then the line and the return |
| a threat outranks it | past the limit with a zombie that had taken the owner as its target beside him: state **SUSPENDED**, **no line in 100 ticks**, the walk still not cancelled; after the kill the line and the return |
| the assessor's own wander | the shipped FIND opportunity, started through `startOpportunity`: **1/3 steps done** (explore done, the far walk abandoned, the walk home skipped), `CANCELLED`, and he returned |

The wander case sets `exploration` on in its own setup and puts every switch it narrows back where it
found it. Six other classes switch exploration off and the harness keeps one config for the whole run, so
the case it drives — the assessor's FIND door — is asserted rather than inherited. That is not cosmetic:
the first final-tree run of this class failed its precondition because the class before it had left
exploration off in the shared config.

`CobbieMetricsGateTest`: **pass** — all five assertions, one class, 5980 of its 6000-tick budget in
303 s: three behaviours (MINE, BUILD, REPLENISH), the corrected preference, `maxDistance=22 gaps=0`
against the 24-block limit over 299 samples (the owner moved 22 blocks from him and he was back inside 6
in 87 ticks), 2 of 2 hazards refused, and a `cobbie stay` answered in 1 tick. The whole-session check is
re-run after the five-minute soak and still reads max 22, no gaps. Full record in
`metrics/gate-0.99.0.md`.

## Not settled, stated as such

- The live model. The assessor's opportunity is started through the shipped door, but whether a hosted
  model would choose the wander is not claimed by a suite with no model in it.
- The wander's target is random. The class proves the wander yields when it crosses the limit; it always
  aims past it, but terrain that blocks the path could keep him inside and the rule would never fire.
- `cobbie stay` outranks the return by design, and the recorder will show that distance. That is the
  owner's word, not a failure of the rule.
