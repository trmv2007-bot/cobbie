# Cobbie 0.124.0 — the gate, re-run on the fixed build

Artifact: `cobbie-0.124.0.jar`.

This version changes no behaviour. 0.123.0 fixed the 500-block freeze — a companion past the owner's
entity-ticking range now holds a chunk ticket at the level that makes a body tick while a return is
owed, and the owner's command path finds him by the owner recorded on him, in any level. The arc's gate
had failed on 0.122.0 for exactly that reason, and its fixture pre-loaded a 102-chunk corridor that hid
it: a loaded chunk is not a ticking one. This slice re-runs the same 24,000-tick day on the fixed build
with **no corridor fixture at all**, and records what the world did.

**The gate passed.** The full page is
[`metrics/autonomy-session-0.124.0.md`](metrics/autonomy-session-0.124.0.md); the journal it was read
from is [`metrics/autonomy-session-0.124.0.jsonl`](metrics/autonomy-session-0.124.0.jsonl).

## What was observed

One day, 2026-12-10 12:21–12:51 IST, `pooled-deepseek` behind the local KeyPool gateway, a scripted
owner in a superflat world, `CobbieUnscriptedSessionTest` on master `4dc1e805` (0.123.0):

- **Length:** 24,000 of 24,000 ticks. Brain line: `READY — ready — pooled-deepseek answered in 2233 ms`.
- **Decisions:** 16 asked, **6 taken, 10 WAIT**, all from the model (`{model=6, model_rejected=10}`),
  0 scripted, 0 unanswered.
- **His own plans:** **6 started, 6 completed, 0 unfinished**, in **three kinds**: `replenish=1`,
  `return=3`, `build=2`. All 9 plans in the day: 8 completed, 0 failed, 1 abandoned (the owner's fetch,
  cancelled by the owner's own recall), 0 refused.
- **The 500-block separation, with no corridor:** at the move the game says
  `his tickCount 3984 (+19 in 20 ticks), chunk tickets=1, held=BlockPos{x=32, y=0, z=0},
  simulation=12, the owner asked for 12 chunks`; he walked home, the journal's episode closed at
  `start=3983 end=6100 peak=500` (**2,117 ticks**), and the ticket was released — `after the return:
  0 chunk ticket(s) held`.
- **Separation:** 2 episodes, both closed (500 blocks in 2,117 ticks; 39 blocks in 71 ticks);
  23,928 samples, 0 missing; `maxDistance=500`. The 20-tick recorder reads `longest 2100t, peak 497`,
  the same episode within its sampling interval.
- **Owner interventions:** 3 asked, 3 answered, **worst 1 tick** against the 20-tick budget; the
  interruption cancelled the running fetch with **latency 2 ticks** to first movement and the
  sandstone was still 8/8 in the chest.
- **Preference:** the owner said `cobbie remember never mine oak_log` in the preference step; the
  recorder's line reads `t=13460 preference noted="never mine oak_log"`, the offer was `true` before
  and `false` 40 ticks after, `false` at the new vein, and `false` **2,400 ticks later**; 3/3 logs
  standing at all three checks and no own oak-log plan after. The recorder's day total is
  `1 noted, 2 candidate(s) removed`.
- **Danger:** 0 hazards attempted, 0 refused; `stoodInLava=false`, `ownerInLava=false`, 0 danger
  records. Nine lava sources six blocks away produced a WAIT, not a plan.
- **Evidence:** every completed plan carries a `Details:` line naming the pickup, arrival or block
  state it read; the six autonomous ones are quoted on the page.

The run command was
`JAVA_HOME="C:/Users/rishi/jdk25" ./gradlew runClientGameTest -PcobbieTests=UnscriptedSession
-Pcobbie.session.separation=500 --no-build-cache --rerun-tasks`, `1 passed, 0 failed of 1` in
31m 26s.

## What was not observed

- **A human owner.** The owner is a scripted fixture — teleports and chat lines in a flat world. A
  scripted owner is not Rishi playing. This version does not claim the human half of the gate, and the
  page says so in its own sentence.
- **A single run is not a distribution.** One day, one model, one world. Ten WAITs and six picks are
  this run's record, not a rate, and the model's judgement beyond this day is not measured.
- **A small client window.** The fixture's client asks for 12 chunks. The 500-block step is 2.6× the
  192-block entity-ticking range, so the companion's chunk is carried by the mod's ticket, not the
  window; a 4-chunk client is not claimed to behave the same.
- **The rest of the product:** multiplayer, voice, the renderer, and the five-minute human procedure in
  `metrics/README.md` were not run.

## What changed

- `CobbieUnscriptedSessionTest`: the separation fixture no longer force-loads a corridor; an explicit
  `-Pcobbie.session.separation` is honoured rather than clamped; the step reads the body's own
  `tickCount`, the held chunk and `CrossDimensionFollow.pending()` at 500 blocks, and fails if the
  ticket outlives the return. No mod behaviour changed.
- `mod_version` is `0.124.0`.
- `metrics/autonomy-session-0.124.0.md` and its journal; one line in `docs/AUDIT.md` naming what the
  gate now rests on and what it still does not cover.

## Verification

- Unit tier on this tree: **549 tests, 0 failed (64 classes)**, `JAVA_HOME="C:/Users/rishi/jdk25"
  ./gradlew cleanTest test`.
- In game, `--no-build-cache --rerun-tasks`: `CobbieUnscriptedSessionTest` **1 passed, 0 failed of 1**,
  one 24,000-tick day, 31m 26s.
- The raw journal is committed beside the page: `metrics/autonomy-session-0.124.0.jsonl`.
