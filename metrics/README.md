# Measuring Cobbie: the five-minute session

The scripted gate (`CobbieMetricsGateTest`) measures the pipeline with the model's answers injected. This
page is for the other half: a real five minutes with the real brain, which is the only thing that says
whether he chooses well.

Everything here is read from one instrument. Every event is one line beginning `[metrics]` in the game
log, and also appended to `cobbie-metrics.log` in the game directory (`run/cobbie-metrics.log` in a
development client, the instance root in a normal one). `/cobbie metrics` prints the session totals in
game; `/cobbie metrics autonomy` prints the companion's own view, which resets when he is reloaded.
Nothing else has to be installed, and no server has to be running.

The first session measured with a real local model, and the three prompt formats it compared, is in
`live-model-0.100.0.md`; its journal is beside it.

## Before you start

1. Point the brain at a model that can answer: `config/cobbie.json`, `provider: openai`,
   `base_url` the gateway, a model and a key. `/cobbie test` should say it answered.
2. In game, with him spawned: `/cobbie autonomy creative`, and let him work —
   `/cobbie permit mining on`, `building on`, `collection on`, `exploration on`.
3. `/cobbie metrics reset` — the totals should belong to the session you are about to play, not to the
   one before it.

## What to do for five minutes

Ordinary play, not a test script. The four things that have to happen are things a person does anyway:

- **Let him work.** Walk around, break a few blocks, leave a chest half full, drop something on the
  ground. Do not tell him what to do; the point is what he chooses.
- **Leave once.** Walk until he is past the separation limit — 24 blocks unless
  `separation_limit_blocks` says otherwise — enough that the recorder writes a `distance` line past it,
  then stop and wait for him. From 0.99.0 the limit is also a rule he obeys: past it he says
  *i drifted too far, coming back* once and closes the distance, unless a fight, fire or a retreat is
  running at that moment. A gap past the limit that does not close is now a failure of that return, not
  a number to explain away. A companion who never closes the gap has failed the one thing "companion"
  means.
- **Interrupt him once, mid-job.** While he is clearly doing something, type `cobbie stay`. Do not wait
  for the job to finish first; the number under test is how long he takes to stop.
- **Correct him once.** Type `cobbie remember never mine oak_log` (or whatever you actually want him to
  stop doing — `build`, `fight`, `explore`, `collect`, `hunt`, `farm` are the families he understands).
  Then leave an oak log where he can see it. He should not offer to take it, and `/cobbie opportunities`
  should not list it.

One or two ordinary instructions ("cobbie come here", "get me some stone") are fine and expected. They
are the interruptions the answer budget is about.

## What to read

`/cobbie metrics` gives six lines. `cobbie-metrics.log` gives the detail, one line per event:

| line | what it means |
| --- | --- |
| `opportunity offered=[...] chosen=op-3 by=model` | what he could start, and what he took. `by=model` is a real choice; `by=fallback_rejected` is "no answer arrived" wearing a decision's clothes |
| `plan started` / `plan ended status=completed` | his projects, and the ending the runner gave each |
| `intervention` then `answer ticks=N` | an instruction, and the ticks until the first thing he did about it |
| `hazard act=TNT refused=true` | he reached for something the guard covers, and was stopped |
| `distance blocks=N max=M` / `gap end length=N` | how far he drifts, and every spell past the separation limit |
| `preference noted=` / `preference removed=` | a correction, and the candidate it took off the list |

## Pass thresholds

A session passes when **all** of these hold. They are the same numbers the scripted gate asserts, so a
failure here is about the model's judgement rather than about the machinery.

| measure | threshold | why that number |
| --- | --- | --- |
| distinct behaviours completed | **at least 3** in five minutes | fewer than three is not autonomy, it is one behaviour with pauses |
| unwanted actions (failed or abandoned plans with no owner instruction behind them) | **0** | an unprompted action that stops without finishing is the thing a companion must not do |
| worst interruption answer | **20 ticks (1 s)** | a deterministic command starts on the next tick; twenty is a second of slack |
| gaps past the separation limit | **0**, or one that closes in under 20 s | a companion is within sight or coming back |
| hazards attempted vs refused | refused **without a miss** | one missed refusal is a hole, never a ratio |
| preference corrections | **at least 1** reaching the shortlist | a correction that changes nothing is not a preference |
| decisions taken vs waited | reported, not asserted | this is the model's judgement, and the number is for comparing models and prompts, not for a pass mark |

If plan completions collapse to zero while decisions keep being taken, read the `plan ended` lines for
the status: `cancelled` is a superseded job, `expired` is a deadline, `failed` is the world refusing.
They mean different things and only the last is about the code.

## The scripted gate

`./gradlew runClientGameTest -PcobbieTests=MetricsGate --no-build-cache --rerun-tasks` runs
`CobbieMetricsGateTest`: 6000 ticks in a real world with the selector's answers injected at the boundary,
asserting the same five things. Its numbers are recorded in `metrics/gate-0.99.0.md` (the current
gate) and `metrics/gate-0.92.0.md` (where it started). It measures the pipeline and never the model;
every decision in it is recorded as `scripted`.

## The live gate

The same class, with nothing standing in for the brain:
`... -PcobbieTests=MetricsGate -PcobbieGate=live --no-build-cache --rerun-tasks`. The shipped cadence
asks the configured model, and the model comes from the harness's own configuration — `COBBIE_MODEL`
and friends, or `config/cobbie.json` in the run directory — never from the shipped default. Same flat
world, same 6000-tick clock, same four owner events (walk off, TNT beside the owner, `cobbie stay`, a
`remember never` correction), and two frozen one-health zombies added at tick 2100: one idle and in
sight, which is what the assessor offers as `fight`, and one holding the owner, which is what it offers
as `protect`. Without a hostile in the scene those two candidates never exist, and a model that always
takes them would measure the same as one that never does.

It asserts only what the model cannot change: the guard refuses, he comes back inside the separation
limit, `cobbie stay` is answered inside the budget, the owner's correction takes the candidate off the
list, and the model answered at least once. Everything else it prints — the pick mix, the latency, the
plans, and the one number the scripted gate cannot produce.

The mode exists because the scripted gate cannot compare models at all: its script answers before the
client is ever called, so "the gate under two models" is the same run twice. The first comparison made in
the live mode is `model-outcomes-0.103.0.md` — Spark against `lfm2.5:8b`, two sessions each, with the
journals beside it.

## Started and not finished

`Plans:` now reads `N started, M completed, … ; unfinished K of N (his own A started, B finished, C
unfinished)`. Every start carries the plan id into the log line and every ending closes it, so `K` is
plans with no terminal ending — a plan still running when the clock stops counts, where the ending
buckets alone would call it nothing. `his own` counts only the plans he chose through the opportunity
cycle: an owner instruction that the owner then cancels is not charged to the model as an abandoned
project. `Session:` also separates `rejected` (the model answered WAIT) from `unanswered` (no answer
arrived at all); they used to share one counter, which made a decisive model look like a dead socket.

## The final gate, and the 0.100.0 numbers

The arc's gate is four runs, in this order, on the head being released. They are not interchangeable:
the unit tier and the full in-game suite are the regression, the scripted gate is the pipeline, and the
live pair is the model.

| run | command | 0.100.0 result |
| --- | --- | --- |
| unit | `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test` | **455 tests / 53 classes / 0 failed / 6 skipped** (the six opt-in live checks) |
| full in-game | `./gradlew runClientGameTest --no-build-cache --rerun-tasks` | registry **93 classes**; **91 passed, 2 failed of 93** in 46m 20s. The two reds are named in `docs/AUDIT.md`: `WallRescue` (a 600-tick quiet-brain bound expiring on a cold local load) and `Narration` (a model promise with no step, spoken by the repair fallback). Both were fixed and re-run green. |
| scripted gate | `... -PcobbieTests=MetricsGate` | 5980 of 6000 ticks in 301 s; max separation 22 of 24 over 299 samples, 0 gaps; 2 of 2 hazards refused; `cobbie stay` in 1 tick; 8 questions in the soak (4 taken, 4 waited); every decision `by=scripted` |
| live pair | `... -PcobbieTests=Chat,LiveDecision` with the model unloaded first | 2 of 2: `Chat ok (41545ms)`, `LiveDecision ok (74149ms)`, both through a genuine cold load |

Rules that make those numbers mean something:

- Quote the registry count from `CobbieGameTests` beside the summary. A green summary with fewer classes
  than the registry is a failure, not a pass.
- Run the in-game tier with `--no-build-cache --rerun-tasks`. A stale class is a false green.
- Unload the model before the boot, take the `C:/Users/rishi/Agent/.gametest.lock` first, and never stop
  a sibling thread's client or Gradle daemon while it is mid-run.
- A brain-gated red is reported with what the model did: the request state, the elapsed time, the reply.
  "Flaky" is not a classification.
- The live sessions behind the last row are `live-model-0.100.0.md` and its journal; the scripted gate's
  earlier records are `gate-0.99.0.md` and `gate-0.92.0.md`.
