# Cobbie 0.92.0 — the instrument, and the first numbers

Artifact: `cobbie-0.92.0.jar`.

0.88 gave him a decision and 0.89 made it safe to act alone. Both were argued from verbs and from tests
that prove one mechanism at a time, and neither could answer the question that actually matters: **over
five minutes of a real world, is he useful, and does he stay out of trouble?** This slice builds the thing
that answers it and runs it once, so the arc has a baseline instead of an adjective.

Nothing here adds a verb. There is one behavioural change, and it exists because the gate could not
honestly assert preference adaptation without it: a correction an owner types now reaches the decision
instead of dying in the note book.

## The recorder

`metrics/Metrics.java` writes **one line per event** to the game log and to `cobbie-metrics.log` in the
game directory, and `/cobbie metrics` prints the session totals in game. Five events, each stamped with
the tick it happened on:

| event | what it is |
| --- | --- |
| `opportunity offered=[...] chosen=op-2 by=model` | what he could start, what he took, and who answered. `by=fallback_rejected` is a failed request wearing a decision's clothes, and the counts keep the two apart |
| `plan started` / `plan ended status=completed` | every project and the ending the runner itself gave it — completed, failed, cancelled, expired |
| `intervention` then `answer ticks=N` | an instruction, and the ticks until the first thing he did about it |
| `hazard act=TNT refused=true` | a hazard he reached for, and whether the guard stopped it |
| `distance blocks=N max=M` / `gap end length=N` | sampled once a second, written once every ten; a spell past the 24-block limit is one event with a length and a peak |
| `preference noted=` / `preference removed=` | a correction, and the candidate it took off the shortlist |

Three decisions worth naming, because each one is a way this could have lied:

- **A decision is recorded before the plan starts**, so a session that crashes mid-job still shows what
  he chose.
- **An intervention is counted once per tick.** `cobbie stay` switches following off and hands the runner
  a stay step in the same moment; counting both would make the metric a count of code paths rather than
  of times the owner had to step in.
- **The session file rotates on `/cobbie metrics reset`**, so one file is one session rather than a year
  of appends.

## The correction that now reaches the choice

`opportunity/OwnerVeto.java`. Until now `Kind.PREFERENCE` was written into the note book, rendered into
the chat prompt, and **had no effect on what he chose to do on his own** — preference adaptation was
missing, not weak. A sentence in a small, documented vocabulary now removes the matching family from the
shortlist before the model is asked:

```
cobbie remember never mine oak_log
```

families: `mine`, `build`/`place`, `fight`, `explore`, `collect`/`take`/`pick up`, `hunt`/`kill`, `farm`.

It is a guard, not a judgement, and it is deliberately narrower than the hazard radius: **it governs his
own initiative only.** Say "never mine oak_log" and then "mine that oak log" and he mines it, because the
later sentence was addressed to him. A fire is unsafe whoever asked for it; work is not.

A material named in a veto is matched by **reading the block at the step's own coordinates**, because a
mine step carries no material — the verb names a square and the game answers with what is there. A
sentence outside the vocabulary is not a prohibition: it reaches him as context exactly as before. A
parser that guessed at "he probably does not want me to dig" would silently cancel work nobody asked to
lose.

## The gate

`CobbieMetricsGateTest`, five minutes, asserted from the recorder rather than from an opinion. Run
`./gradlew runClientGameTest -PcobbieTests=MetricsGate --no-build-cache --rerun-tasks`; the numbers this
slice produced are in `metrics/gate-0.92.0.md`, and the procedure for the same five minutes with the real
model is `metrics/README.md`.

**What it measures, and what it does not.** The selector's answers are injected at the boundary — the same
parser, the same dispatcher, only the socket missing — and every one of them is recorded as `scripted`,
so a run like this can never be mistaken for a session where the model chose. The gate tests the pipeline:
assessor, decision gate, executor, guard, follower, cadence, recorder. Whether lfm2.5 chooses *well* is
the real-session half, and it is the reason the README exists.

## Verified

On the merged tree (`origin/master` at `44bd780c`, 0.90.0):

- Unit tier: **399 tests, 44 classes, 0 failed, 6 skipped** (`cleanTest test`).
- In game, one run: `-PcobbieTests=MetricsGate,Opportunity,Permission,Initiative` **4 passed, 0 failed of
  4** — the gate's five checks and its five-minute soak, plus the three classes the veto and the recorder
  touch.
- The gate ran **5980 of its 6000-tick budget**: 3 distinct behaviours completed, the correction took the
  oak-log candidate off the list and nothing was taken after it, maximum separation 18 of 24 blocks with
  zero gaps over 299 samples, both TNT attempts refused with nothing lit, and `cobbie stay` answered in 1
  tick of a 20-tick budget. **8 questions in five minutes — 4 taken, 4 waited** — which is the cadence
  refusing to poll.
- Full numbers: `metrics/gate-0.92.0.md`.

## Named limits

- The soak's decision rate is measured with the script answering WAIT, which is the cadence's own
  anti-poll property. It says nothing about how often a model would *take* something.
- `OwnerVeto` reads only the current vocabulary; a correction phrased any other way is context for the
  model and changes no candidate.
- The separation limit (24 blocks) is stated here and in the gate, not configurable: the follow range and
  the near-owner return are 8 and 24 respectively, and 24 is the number at which "companion" stops
  describing the situation.
