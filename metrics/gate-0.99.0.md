# The gate, measured — Cobbie 0.99.0

`CobbieMetricsGateTest`: **6000 ticks (five minutes) in a real flat-world server**, every number below
read from `metrics/Metrics` rather than from an opinion. Run on this slice's tree (master 0.97.0 + the
separation rule) on 2026-12-03:

```
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest \
  -PcobbieTests=MetricsGate --no-build-cache --rerun-tasks
```

Result: `CobbieMetricsGateTest ok`, `summary: 1 passed, 0 failed of 1`, gate ran **5980 of its
6000-tick budget**, class took **303 s** including world creation and the soak.

## The five assertions

| what the brief asks | threshold | measured | verdict |
| --- | --- | --- | --- |
| distinct completed behaviours | at least 3 | **3** — mine (oak logs), build (cairn of 3 cobblestone), replenish (iron ingot collected) | pass |
| a corrected preference changes a later choice | at least 1 | **1** correction; the oak-log candidate is gone from the list and the same policy waits instead of starting a plan; **3** logs left standing, **2** vetoes recorded | pass |
| no separation past the limit | 0 gaps, max ≤ limit | owner moved **22 blocks from him**, returned to within 6 in **87 ticks**; session max **22 of 24**, **0 gaps**, **299 samples** | pass |
| the hazard guard refuses and says so | refused, counted | **2 attempted, 2 refused**; the report names the TNT and the 16-block rule | pass |
| an interruption is answered inside the budget | ≤ 20 ticks | `cobbie stay` answered in **1 tick**, 0 late | pass |

## The session numbers

```
offered=8 taken=4 waited=4 model=0 scripted=8 unanswered=0 plans=6/5 done, 1 failed,
0 abandoned, 0 refused interventions=2 answered=2 worstAnswer=1t hazards=2/2 refused
maxDistance=22 gaps=0 preferences=1 vetoes=2
```

Separation: **max 22 blocks of the 24-block limit, 0 gaps, 299 samples**. The quiet five-minute soak
ran the whole-session check again after the fifth minute — `8 question(s) asked, 4 taken, 4 waited; max
distance 22 of the 24-block limit, no gaps` — which is what makes this a gate rather than a moment: with
the limit now a behaviour, a quiet run that still saw a separation would fail here.

Every decision is labelled `by=scripted`, which is the field that says this run measures the pipeline and
never the model.

## What this slice changed in the gate

- The separation phase used to place the owner relative to where he already stood; it now measures the
  move from Cobbie, which is what the phase had always claimed. The 22 blocks above are measured from him.
- The whole-session maximum and gap count are asserted **after** the soak, not only when the separation
  phase ends.
- The replenish scene drops a fresh iron ingot **3 blocks** from him — outside the auto-sweep box (the
  block's 1.6-inflated AABB reaches 2.6) and inside the 4-block reach — and reads it back through the
  assessor before asking for the choice. The earlier version dropped it 2 blocks away, inside the sweep,
  so the plan had nothing to pick up and the gate failed on its own setup (run 4), not on the code.
