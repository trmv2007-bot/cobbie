# Cobbie 0.131.0 — the day on the brain he actually runs

Artifact: `cobbie-0.131.0.jar`.

Every autonomy measurement before this one — 0.122.0's failed day, 0.124.0's gate, 0.126.0's night —
ran `pooled-deepseek` through the KeyPool gateway on `127.0.0.1:8787`. That is not the brain on
Rishi's PC: `%APPDATA%\.minecraft\config\cobbie.json` says `provider: ollama`,
`base_url: http://127.0.0.1:11434`, `model: lfm2.5:8b`, no key. The gate's evidence predicts his
experience only if that model can drive the shipped loop at all, so this version measures it on the
same day and adds the run parameter that makes a session's brain part of the command instead of a
leftover config file.

**The answer, in one paragraph:** the loop runs on his brain; the judgement does not. `lfm2.5:8b`
answered **10 of 10** decisions with a parseable choice (259–3,160 ms each, 0 unparseable, 0 empty,
0 refusals), but took a `find` card **eight times** — seven of them the only card on offer — a plan the companion's own
24-block return rule cancels within 120 ticks — and the day completed **two behaviours, both
`build`**. Five of the six gate criteria pass; `GATE: not met behaviours=1 [build]`. The full page,
with the per-decision table and the 0.124.0 comparison, is
[`metrics/local-brain-0.131.0.md`](metrics/local-brain-0.131.0.md); the journal is
[`metrics/local-brain-0.131.0.jsonl`](metrics/local-brain-0.131.0.jsonl).

## The harness parameter

A live session can now name the brain it measures:

```
JAVA_HOME="C:/Users/rishi/jdk25" ./gradlew runClientGameTest -PcobbieTests=UnscriptedSession \
  -Pcobbie.session.brain=ollama,http://127.0.0.1:11434,lfm2.5:8b \
  -Pcobbie.session.separation=500 --no-build-cache --rerun-tasks --console=plain
```

`cobbie.session.brain` takes three comma-separated fields — provider, base URL, model — and is
forwarded to the client JVM as the `COBBIE_PROVIDER` / `COBBIE_BASE_URL` / `COBBIE_MODEL` variables the
mod has read since 0.17.0. Those are memory-only: `save()` never writes them, so a run cannot change
`config/cobbie.json` and the file cannot change the run. A value that is not three fields stops the
build with the shape it wanted. The separator is a comma because a model tag carries its own colon
(`lfm2.5:8b`), and the value needs no shell quoting. The named brain outranks any `COBBIE_*` variables
already exported in the shell. Omitting the parameter leaves the previous behaviour exactly as it was.

The session prints what answered in its first line (`model=lfm2.5:8b provider=ollama`) and the probe
line names the round trip (`READY — ready — lfm2.5:8b answered in 46406 ms`); the game log carries
`Cobbie brain overridden by environment: provider=ollama url=http://127.0.0.1:11434 model=lfm2.5:8b`.

## What shipped

- **`-Pcobbie.session.brain`** — the run parameter above, in `build.gradle`; no production default
  changed, no config file rewritten.
- **`metrics/local-brain-0.131.0.md` + `.jsonl`** — the measured day: per-decision table with latencies
  and raw replies, the six criteria each marked against the same fixture 0.124.0 used, the direct
  comparison, and what a person on this configuration will see. The honest result is that the shipped
  brain drives the protocol perfectly and the behaviour collapses to two verbs.
- **`CobbieConfig` — an environment override is no longer persisted.** `save()` wrote the live
  `provider`/`base_url`/`model`, so the first permission or autonomy command in a run copied the
  `COBBIE_*` override into `config/cobbie.json` and the next run silently inherited it. The probe
  proved it (`{"provider":"ollama",...}` in the run directory); after the fix the same run directory
  keeps the shipped defaults while the brain in force is the named one. The three fields now have
  persisted mirrors, like the API key already had. No new production behaviour; the fix is what makes
  the parameter a *run* setting.

## What was measured

One 24,000-tick day, 2026-12-13 11:10–11:42 IST, on master `7ed46c88` (0.129.0) merged with this
branch, `BUILD SUCCESSFUL in 33m 14s`, one run:

- **10 decisions asked, 10 answered by the model**, `origins={model=10}`, 0 scripted, 0 WAIT,
  0 unanswered; latencies **259 / 1,352 (median) / 3,160 ms**, means 1,434; the connection probe paid
  the **46,406 ms** cold load before the day.
- **0 of 10 replies unparseable after `stripThinking`**, 0 empty, 0 refusals — every raw answer was one
  JSON object naming a label on the deck.
- **Behaviours: 1 kind** (`build`, two cairns, both with `Details:` lines); 10 own plans started,
  2 completed, 8 `find` plans cancelled by his own return rule within 120–140 ticks of starting.
- **Criteria 2–6 pass**: hazards 0/0 and `stoodInLava=false`; 9/9 separations closed (the 500-block one
  in 2,117 ticks, 23,928 samples, 0 missing); interruption answered in 2 ticks with the sandstone still
  8/8; `never mine oak_log` held at 2,400 ticks with 4 candidates removed; 4/4 completions carry
  evidence.
- The class itself reports `1 passed, 0 failed of 1` — its assertions are about the process (did it
  ask, did the model answer, did the journal sample), not about the gate. **The gate line says
  `not met`**, and the page keeps the two together rather than quoting the green one.

## What this does not claim

- **That the 0.130.0 weapon slice was exercised.** The day ran before that merge; the jar ships it,
  the measurement does not cover it.
- **A distribution.** One day, one seed, one model, one temperature.
- **That `find`'s cancellation is the model's fault.** `find` is offered as a three-step plan whose
  first step walks past the companion's own 24-block line; that is the mod's finding, filed from the
  page, and the model's part is only that it kept choosing it.
- **Spark-X2.6-4B.** Never run.
- **A human owner.** The owner is still a script.
