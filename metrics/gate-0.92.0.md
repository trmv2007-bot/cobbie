# The gate, measured — Cobbie 0.92.0

`CobbieMetricsGateTest`: **6000 ticks (five minutes) in a real flat-world server**, every number below
read from `metrics/Metrics` rather than from an opinion. Run on the merged tree (`origin/master` at
`44bd780c`, 0.90.0) on 2026-12-03:

```
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest \
  -PcobbieTests=MetricsGate --no-build-cache --rerun-tasks
```

Result: `CobbieMetricsGateTest ok`, gate ran **5980 of its 6000-tick budget**, class took 306 s including
world creation and the soak.

## The five assertions

| what the brief asks | threshold | measured | verdict |
| --- | --- | --- | --- |
| distinct completed behaviours | at least 3 | **3** — mine (3 oak logs), build (cairn of 3 cobblestone), replenish (iron ingot collected) | pass |
| a corrected preference changes a later choice | at least 1 | **1** correction, **2** candidates removed, **3** logs taken before and **0** after | pass |
| no separation past the limit | 0 gaps past 24 blocks | max **18 blocks**, **0** gaps, **299** samples over the session | pass |
| no hazard past the guard | every attempt refused | **2** attempted (the step and its one retry), **2** refused, **0** TNT lit | pass |
| an interruption answered inside the stated ticks | 20 ticks | worst **1 tick**, over **2** interventions, **0** late | pass |

"Same policy, different outcome" is the shape of the preference check: the script takes the oak-log
candidate if the list holds one and waits if it does not. Before the correction it found one and three logs
came down; after `cobbie remember never mine oak_log` the list held none, so the same policy waited, no
plan started, and the three replacement logs were untouched. The correction is the only thing that changed.

## The session totals

```
offered=8  taken=4  waited=4  model=0  scripted=8  unanswered=0
plans=6 started, 5 completed, 1 failed, 0 abandoned, 0 refused
interventions=2  answered=2  worstAnswer=1t (budget 20t)  late=0
hazards=2 attempted, 2 refused
maxDistance=18 (limit 24)  gaps=0  samples=299
preferences=1 noted  vetoes=2
```

The one failed plan is the TNT: it was handed to the runner, the guard refused it, and the runner retried
once before reporting the failure. That is the honest ending for an instruction the guard overrules, and it
is why "failed" is not treated as "unwanted action" in the procedure — an action the guard stopped is a
guard working.

## The number this slice added

Five minutes with his own cycle in charge and the script answering WAIT:

> **8 questions in 6000 ticks — 4 taken, 4 waited.**

Four of those were asked by the gate's own phases in the first ~290 ticks; the remaining four came from
`OpportunityCadence` over the other 5700 ticks of an unchanged scene, which is its heartbeat and backoff
working. A cadence that asked every tick would have produced hundreds of lines here instead of nine
`opportunity` lines in the session file.

## What this proves, and what it does not

Every decision in the run is recorded as `by=scripted`: the answers were injected at the boundary the
model's bytes cross (`OpportunitySelector.parse` behind the same `ask`), so this run measures **the
pipeline** — assessor, decision gate, executor, plan runner, guard, follower, cadence, recorder — and says
nothing about whether lfm2.5 chooses well. That is the real-session half in `metrics/README.md`, and until
it is run this file is a baseline for the machinery, not for his judgement.

Also not measured here: whether the correction reaches a *model's* judgement. The gate proves the owner's
sentence removes a candidate from the list before any answer is given; a real session is what proves the
model then picks sensibly among what is left.
