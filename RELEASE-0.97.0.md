# Cobbie 0.97.0 — one recorder, and a separation limit you can set

Artifact: `cobbie-0.97.0.jar`.

Two loose ends from the 0.95.1 reconciliation, closed deliberately: the jar carried two metrics recorders
and the 24-block separation limit was a constant. One recorder remains; the limit is a config field whose
default is still 24, so an existing install changes nothing until someone edits it.

## One recorder, two views

`AutonomyMetrics` is gone. Its fields live in `Metrics.Companion`, the per-companion view of the session
instrument that already writes `[metrics]` lines and `cobbie-metrics.log`. **`Metrics` is the instrument**
because it owns the two sinks and carries the fields the five-minute gate reads; the companion view is the
half that belongs to one body.

The split is by scope, not by class count:

| view | scope | lifecycle | command |
| --- | --- | --- | --- |
| session totals | the world session | until `/cobbie metrics reset` | `/cobbie metrics` |
| companion view | one body | starts when it spawns, zero on reload | `/cobbie metrics autonomy` |

Both commands are unchanged in name, arguments and output shape. `metrics reset` still resets the session
totals only; the companion view still resets when the body is reloaded, because that is the behaviour the
per-companion question depends on. A reload that carried the old numbers forward would answer "how is he
doing" with a body that no longer exists.

### What moved

Every per-companion counter moved, unchanged in meaning:

| field | now | survives as |
| --- | --- | --- |
| `startedAtMillis`, `elapsedMillis`, `activeMillis`, `activePresenceRate` | `Companion.Snapshot` | the time block on `/cobbie metrics autonomy` |
| `offerCycles`, `nothingOffered`, `choices`, `waits`, `rejected`, `refusedStarts` | `Companion` | Offers / Nothing offered / Choices / Waits / Rejected / Start refusals |
| `started`, `completed`, `failed`, `cancelled`, `expired`, `ownerInterruptions` | `Companion` | Started / Completed / Failed / Cancelled / Expired / Owner interruptions |
| `completionRate`, `waitRate`, `ownerInterruptionRate` | `Companion.Snapshot` | Completion / Wait-reject / Owner interruption |
| `Activity`, `ActivityCounts`, the per-activity breakdown | `Companion` | Activities (offered/chosen/completed) |
| `activePlanId`, `settled(planId, …)`, `ownerInterrupted(planId, …)` | `Companion` | **still settles by plan id**: a report from another plan cannot close this one |

`classify(Opportunity)` moved with the activity breakdown. No call site changed its meaning: the entity
still records the accepted initiative plan by id, `OpportunityCycle` still records the same five events at
the same points, and `TaskRunner` still records session plan endings.

### What was dropped, and why

No counter was dropped. Three pairs look like duplicates and were kept on purpose, because they are scoped
differently and folding one into the other would lose an answer:

- `offerCycles` / `decisions` — the first resets with the body, the second with the session.
- `started` / `plansStarted` — the first counts only the initiative plans that settled by plan id; the
  second counts every plan including owner orders.
- `refusedStarts` / `plansRefused` — the first is a start the decision loop refused; the second also
  includes an owner instruction `TaskRunner` would not take.

Two things were removed rather than folded:

- **The `AutonomyMetrics` class and its package** (`opportunity`), because a second class is what made two
  recorders. Keeping a deprecated facade would have preserved the ambiguity the fold exists to remove.
- **`Metrics.SEPARATION_LIMIT` as a constant**, replaced by the config field below. The gate now reads the
  same getter the recorder uses.

## The separation limit is a config field

`separation_limit_blocks` in `config/cobbie.json`, in the Movement section of the config screen beside the
other numbers, default **24**, range 4–256. It is the threshold at which the recorder calls the distance a
separation: a `distance` line gains `past-limit=true`, a `gap end` event opens, and `/cobbie metrics` prints
`(limit N)`. It is not a movement rule, so nothing about how he walks changes; it changes where the
instrument draws the line.

An older config file has no such key, and `CobbieConfig.separationLimitFrom` falls back to 24 — the unit
test proves both the absent-key default and a stated override, and the recorder test proves it asks the
config rather than a constant. The default preserves every figure 0.92.0 and the 0.95.1 gate published.

## Evidence

Unit tier, `cleanTest test`, on this tree:

- **441 tests, 51 classes, 0 failed, 6 skipped** (the six opt-in live-provider checks).
- New: `MetricsCompanionTest` (7 cases: classification, offer/choice/wait/refusal counts, settle-once by
  plan id, owner interruption, every terminal status per activity, rate denominators, immutable snapshot);
  `CobbieConfigTest` (3 cases: default 24, override 32, clamps at 4 and 256);
  `MetricsTest.theSeparationLimitIsTheConfiguredOneNotAConstant` (41 blocks past a 40-block limit is one
  gap and the report names 40).

In game, under the VRAM lock, `--no-build-cache --rerun-tasks`:

- `CobbieMetricsGateTest` — **pass**, all five checks plus the soak, **5980 of its 6000-tick budget**
  (the class ran 301 s). The recorder's own summary: `offered=8 taken=4 waited=4 model=0 scripted=8
  unanswered=0 plans=6/5 done, 1 failed, 0 abandoned, 0 refused interventions=2 answered=2 worstAnswer=1t
  hazards=2/2 refused maxDistance=20 gaps=0 preferences=1 vetoes=2`. Separation was **max 20 blocks of the
  24-block limit, 0 gaps over 299 samples**; the two TNT attempts were **both refused**; `cobbie stay`
  was answered in **1 tick of the 20-tick budget**. Every decision is labelled `by=scripted`, which is the
  field the cursor reads, and the session report prints `(limit 24)` from the configured getter.
- `CobbiePermissionTest` — **pass, 7 of 7 cases** (20.0 s; `1 passed, 0 failed of 1`). The first run of
  this slice was **6 of 7**: its tidying case offered no mine candidate because the class had never
  permitted mining, and only the gate behind it turned the switch on (log: `mining=false` at setup,
  `Cobbie mining set to true` at the gate). It is the class-ordering trap already in `CREW.md`, not a
  production change: the class now permits `mining` beside `combat`, `collection` and `building`. The
  re-run was made against a config with `mining_allowed=false` before boot, so the pass is the class's
  own setup doing the work.

## Not settled, stated as such

- The separation limit is a measurement threshold, not a follow rule. If it should also stop him walking
  past it, that is a behaviour change and a different release.
- The companion view is one object on the entity. A world with several companions gets one view each, as
  before; there is still no combined per-owner view, and the session totals remain the only world-wide
  answer.
- `AutonomyMetricsTest` became `MetricsCompanionTest`; the cases are the same, renamed to the class they
  now test. Nothing was deleted from the suite.
