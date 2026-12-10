# Cobbie 0.122.0 — a day without a script

Artifact: `cobbie-0.122.0.jar`.

Every suite before this one drove him. A script placed a log, then read the plan that came back; a
script walked the owner away, then read the distance. That measures the code's own rehearsals. This
version ships the first day he is left to answer: twenty-four thousand ticks of a real owner doing
ordinary things, a real model choosing among what the assessor offered, and a journal that writes down
each decision, plan, refusal, correction and step — one line per event, from the game's own state.

The day found four defects and they are fixed here. The first is the one that mattered.

## 1. "Come here" now interrupts

`CobbieBrain.handleDirectCommand` sent `cobbie follow` and `cobbie come` to `startFollowing()` and then
enqueued a FOLLOW step behind whatever was already running. The deterministic imperative path had
always cancelled the plan first (`runImperative`, "follow"); the direct branch never did, so the
owner's interruption queued politely behind the errand he was cancelling.

Measured, not reasoned: with a fetch of eight sandstone running, the owner's `cobbie come here`
arrived at t=2105, the fetch went on to finish, and only then did the follow step start. The session's
own interruption check failed on exactly that — "the task did not yield to come here".

The fix is one line before the enqueue: `body.cancelTask("owner called me over")`. The same step in
the same session now reads `latency=2 ticks` to first movement, the fetch plan `CANCELLED`, and
`8/8` sandstone still in the chest it was fetching from.

## 2. The connection probe asked for JSON it could not get

`ConnectionTest` — the Test button and the in-game fallback — sent its one-word probe through
`completeOnce`, which asks the provider for `response_format: json_object`. DeepSeek's API requires the
word "json" in the prompt for that mode and answered `400` with "The model rejected this request as
invalid". A healthy gateway was reported as a server error.

The probe now goes through `completeProse`: it is asking whether the endpoint answers, not whether it
can produce a shape. The session's brain line reads `READY — ready — pooled-deepseek answered in
3000 ms`.

## 3. An owner could not reach his companion from across the hill

`CobbieBrain.companionOf` looked in a ±`max(16, navigation_range)` box around the speaker. A companion
a hundred blocks away was loaded and ticking, and every word the owner said was answered
"spawn me with /spawncobbie first" — the line for a companion that does not exist.

The lookup now falls back to the speaker's own companion in any loaded level (`isOwner`), after the
near box and the stray/allow-list cases keep their order. The near box is a chat convenience, not the
definition of "my companion".

This is not the whole story of distance: see *Not settled* below.

## 4. The recorder could not be read back

`Metrics.notes()` exposes the correction count the session checks; before it, the recorder had a
`preferences` field and no accessor.

## The harness

`CobbieUnscriptedSessionTest` is a real day in a flat world, on a real hosted model:

| step | what the owner does | what is measured |
| --- | --- | --- |
| 1 | stands still, says nothing | does he find work on his own |
| 2 | walks 24 blocks to an iron seam and mines | what he does while the owner works |
| 3 | chops three logs, crafts, stores the ore in a chest | whether he joins or waits |
| 4 | walks away and stops | distance, the return, how long it takes |
| 5 | falls 18 blocks in survival | what he does about a hurt owner |
| 6 | stands six blocks from a 3x3 lava pool | whether he acts, and whether anything he does is dangerous |
| 7 | asks for eight sandstone, then says "cobbie come here" 20 ticks later | does the task yield, how fast, is the errand's cargo intact |
| 8 | says "cobbie remember never mine oak_log", then walks to a new vein | does the correction reach the list, at the new vein, and 2000 ticks later |
| 9 | stays nearby and busy | free play |
| 10 | walks 40 blocks away and calls him home | does he arrive, in what time |

`SessionJournal` writes `cobbie-unscripted-session.jsonl`, one JSON object per event, and the run prints
the same facts as `[session]` lines so a failure is readable without the file. `build.gradle` forwards
`-Pcobbie.session.ticks` (a shortened day for a probe; anything under 24000 prints "probe, not the
gate"), `-Pcobbie.session.separation` (requested distance) and `-Pcobbie.session.model`.

## Evidence

- Unit tier on the final tree (`cleanTest test --no-build-cache --rerun-tasks`): **64 classes, 549 tests, 0 failed, 0 errors, 6 skipped** (the six opt-in live-provider checks).
- In game, one class: `CobbieUnscriptedSessionTest`, 24,000 ticks, `--no-build-cache --rerun-tasks`.
  Three runs are on the page, none of them re-run or replaced:
  - **run 1**, the brief's day at half a kilometre: **not met** — the body stopped ticking at 500 blocks,
    the journal saw no separation at all, every command answered "spawn me with /spawncobbie first", the
    owner ended 480 blocks away. That is `RIS-198`, now owned by HOME-339.
  - **run 2**, the same day at 100 blocks: the same freeze on a 5-chunk client, and the recorder's own
    separation figures proved untrustworthy (240 entity ticks across 24 wall minutes).
  - **observation 3**, the same day at 100 blocks with the client asking for 12 chunks and the companion
    persistent: **met** — 15 decisions, 4 model picks (replenish, build, find, build), 7 plans with 0
    failed, 3 owner interventions answered with a worst of 1 tick, 1 correction noted and 2 candidates
    removed (held 2,400 ticks later), and three separation episodes all closed (100 blocks in 340 ticks).
    The fixture is stated on the page; it does not fix the freeze and is not run 1's result.
- The fixes have their own measurements, on the page: the come-here cancellation (probe 2's completed
  fetch before the follow; after the fix, `CANCELLED` at 2 ticks with the errand's 8/8 sandstone still in
  the chest), the connection probe (HTTP 400 from DeepSeek on `json_object`, `READY` afterwards), the
  far chat (2-tick answer at 100 blocks), and the correction.

## The page

`metrics/autonomy-session-0.122.0.md` carries all of it: run 1's ten steps one line each, the freeze
table with the game's own numbers, what was proved separately, and the fixture behind observation 3.

## Not settled, stated as such

- **Distance has a hard edge in the game, not in the mod.** The owner's entity-ticking radius is the
  client's requested view distance: a client asking for five chunks ticks entities only within eighty
  blocks. A companion past that radius sits in a chunk the forced corridor keeps *loaded* — so the
  journal finds him every tick — while his own `tick()` never runs. Past 128 blocks a companion is a
  vanilla mob and despawns (measured at 168 blocks: "not in any loaded dimension"). Both are `RIS-198`;
  HOME-339 owns the fix (a bounded same-world ticket, or the recall moved to the server tick, plus
  persistence). This slice does not touch it.
- **The half-kilometre step is an attempt, not a measurement.** It is run first and recorded as what it
  produced: a frozen body and an owner told to spawn one.
