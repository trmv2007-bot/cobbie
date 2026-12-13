# Cobbie 0.129.0 — the harness stops lying

Artifact: `cobbie-0.129.0.jar`.

Four arcs lost hours in `src/gametest/` rather than in the mod: a spawn helper that answered the
previous body because it searched by distance, a placement helper that returned arithmetic it never
read back, a recorder whose clock was the body's own tick count, and a step line that timed a wait's
return instead of the damage. Each one made a case look like it passed or failed for a reason that was
not Cobbie. This version does not add a behaviour. It makes the helpers assert their own premises, and
adds the cases that fail when a premise is dropped.

No production code changed.

## Which helpers lied, and what they assert now

- **`CobbieTestSupport.cobbie(server[, radius])`** answered `getEntities(box).get(0)` — the level's own
  order. Two bodies of the same type in one box made it name whichever the storage returned; a body near
  the owner that was not theirs was equally eligible. It now reads `getOwner()` in the owner's level, and
  **refuses** when two bodies are his, naming each id and position. `radius` stays a distance filter.
- **`CobbieTestSupport.spawn(...)`** waited for "a companion exists near the owner" and returned that
  body. It now records the world's companion ids, runs `/spawncobbie`, requires exactly one new id, and
  answers that body after asserting its UUID, its owner and that it is alive.
- **`CobbieTestSupport.summon(..., id, at, nbt)`** is new: the id set difference around the spot (wider
  before than after), exactly one new body, and the registry id read back off the body. Four test-local
  helpers that summoned and then took `get(0)` now use it: `CobbiePresenceTest.zombieHuntingTheOwner`,
  `CobbieSeparationTest.zombieTargetingTheOwnerBeside`, `CobbieRangedSupport.zombie` and
  `CobbieThrowablesTest.spawnZombie`. `CobbieThreatTest.summonZombie` already used a before-set; it
  shares the one implementation now. `CobbieThrowablesTest.spiderOnGround` was already honest and was
  left alone.
- **`CobbieTestSupport.command(...)`** ran `performPrefixedCommand` and looked at nothing. It now keeps
  the reply and throws on a parser rejection (`Unknown or incomplete command` / `<--[HERE]`). This is
  RIS-217's root: 26.3 renamed every game rule to snake_case, `gamerule advanceTime false` became a chat
  paragraph, and the fixture measured a default world while its setup line claimed midnight.
- **`CobbieTestSupport.rule(server, GameRules.X, value)`** is new and replaces every rule command (66
  call sites, 28 files). It writes through `GameRules.set` — no parser, no string — and throws unless the
  rule reads back what was asked for.
- **`CobbieTestSupport.timeTo(server, marker, ticks)`** runs `time set` and reads the overworld clock
  back (within 20 ticks of the marker).
- **`CobbieTestSupport.waterTank(...)`** returned `ground + depth - 1` without looking. It now checks
  every water cell, the stone wall ring at the top and the open surface, and returns the Y it read.
- **`CobbieTestSupport.stoneAt(...)`** now reads the block back instead of assuming `setblock` landed.
- **`CobbieTestSupport.awaitBrain(...)`** waited for the nameplate to `endsWith("Cobbie")`. That was true
  in 0.17; since the presentation work the tag is `§eCobbie §8· §7idle`, so the predicate could never
  hold again and the failure blamed the brain beside a connected companion. It now waits on
  `CobbieBrain.lastState().healthy()` and reports the state, the detail and the nameplate.
- **`CobbieTestSupport.tickWhen(server, deadline, predicate)`** is new: it answers the server tick on
  which the predicate first held, read inside the predicate. Both session classes' `waitUntil` delegate
  to it, and `CobbieNightSessionTest`'s defence line is built from it — the damage's own tick and the
  answer's own tick, named separately, instead of two clock reads after two waits returned.
- **`CobbieTestSupport.walkAt(...)`** swallowed a short window and returned the partial sample as if the
  whole window had run. A window that does not elapse is now an assertion, and `Walk.observed()` reports
  the ticks actually observed.
- **`SessionJournal.sample(...)`** took its clock from the body. It now sets `tick` from
  `MinecraftServer.getTickCount()` before it looks for the body, so a period in which the body does not
  tick still advances the clock; `tick()` and `missingSamples()` are readable.
- `CobbieTestSupport.elapsed(...)` was already measured start-to-finish from the server clock and is
  end-to-end; it was left alone.

## What shipped that fails when a premise is dropped

`CobbieHarnessTest` (registered in `CobbieGameTests`):

- **two bodies, one block apart** — two zombies 1.00 blocks apart, two distinct ids, and each body holds
  its own target. The 0.127 Threat failure in miniature: if the helper named one body twice, the second
  `setTarget` would overwrite the first and this case would fail.
- **two companions are never one answer** — a second owned body makes `cobbie()` throw with both ids in
  the message; after the decoy is removed the helper answers the original id again.
- **the recorder keeps the server clock** — the body is moved 500 blocks out, its own `tickCount` stays
  put across 200 server ticks, and the journal's clock advances 200. Pre-fix, the clock froze with the
  body, which is how 200 entity ticks across 24 wall minutes read as a quiet spell.
- **a step line names the tick the fact happened** — damage scheduled on the game's own task queue
  records its own tick, the wait answers within five ticks of it and never before it, and the line is
  built 100 ticks later: it reads `+1`, while a clock read at print time would say `+101`.

## Measured

- Unit tier: **568 tests, 0 failures, 0 errors, 6 skipped** (the opt-in live checks), 65 classes.
- In game, `--no-build-cache --rerun-tasks`, registry `running 8 class(es)`:
  `summary: 5 passed, 3 failed of 8` — `CobbieThreatTest`, `CobbieReflexTest`, `CobbieBucketsTest`,
  `CobbiePresenceTest`, `CobbieSlabTest` green; `CobbieUnscriptedSessionTest`, `CobbieNightSessionTest`
  red on the provider only (see below), `CobbieHarnessTest` red on a fixture premise that was fixed.
- Second boot, `running 20 class(es)`: `summary: 18 passed, 2 failed of 20`, with `CobbieHarnessTest=ok`
  and the four lines quoted in "What shipped". `CobbieWeaponTest` red on
  `Resistance V did not block Cobbie's outgoing thorns damage` — **also red on master at 3a17ad611**,
  reproduced in a clean worktree (1 class, 0 passed 1 failed of 1), so it is not this version's.
  `CobbieSmokeTest` red on the provider after the `awaitBrain` fix:
  `never reached a healthy brain: DISCONNECTED (no API key yet …); nameplate was "§eCobbie §8· §7idle"`.
- Third boot after the `awaitBrain` fix: `CobbieSmokeTest` alone still red with that honest state.

## What was not measured, and why

- **The harness is proved independently of any model.** `CobbieHarnessTest` is not a session day and
  needs no provider: it holds the recorder's clock across a period with no entity tick and the tick a
  scheduled fact landed on, which is the machinery the session classes quote. The two session classes
  below could not add to that on this machine, and neither they nor the mod were the reason.
- **`CobbieUnscriptedSessionTest` and `CobbieNightSessionTest` could not be measured on this machine.**
  Both red only on model-availability checks: `the model never answered a question: 26 asked, model=0,
  rejected=0, unanswered=26 (brain DISCONNECTED — no API key yet)` and, at night,
  `29 asked … DISCONNECTED` plus `the correction removed no candidate at night: vetoes=0`. The run's
  config points at Groq with a key the API rejects (`brain: KEY_REJECTED`); the local gateway on 8787
  answers 401 without `KEYPOOL_GATEWAY_KEY`, which is not in the machine environment; Ollama is not
  listening on 11434. No key was read, changed or written.
- The night day's own numbers from this run are quoted nowhere as evidence: they ran against a dead
  brain. Its defence line printed `zombie taken at t=5107 (0 ticks after the first damage …); first blow
  t=5176 (69t after the first damage)`, which is now the observation of each fact rather than a clock
  read after a wait.
