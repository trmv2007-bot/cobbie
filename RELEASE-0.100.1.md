# Cobbie 0.100.1 — the suite run whole, and the two lies it found

Artifact: `cobbie-0.100.1.jar`.

The arc from 0.87.0 to 0.100.0 shipped slice by slice, and each slice ran only its own classes. This
release is the one whole run that closes the arc — 93 registered in-game classes, no filter — plus the
two defects that run surfaced and the harness leak that had already cost a thread an afternoon.

## The run

On `043399bb` (0.100.0), with `--no-build-cache --rerun-tasks` under the VRAM lock:

| tier | result |
|---|---|
| unit, `cleanTest test` | 455 tests / 53 classes / 0 failed / 6 skipped |
| in game, whole registry | **91 passed, 2 failed of 93** in 46m 20s; the registry's count and the summary agree |

## The two reds

**`CobbieWallRescueTest` failed a precondition, not its behaviour.** `CobbieTestSupport.awaitQuietBrain`
waits for `CobbieBrain.inFlightCount()` to reach zero before spawning; the bound was 600 ticks (30 s at
the harness's 20 ticks/s). The first class to spawn after a cold model load carries one request that a
cold `lfm2.5:8b` answers in 32–42 s, so the wait expired with one request in flight. The counter drained
immediately after (every later class spawned), which is what separates a bound that is wrong for the
approved local model from a stuck request. The bound is now 2600 ticks (130 s), matching the client's
120 s local-provider floor.

**`CobbieNarrationTest` failed on a promise with no step behind it.** For
`"cobbie zoom my map out with paper"` the model answered `"On it."` with `doing=false` and no action.
Two holes showed up:

- the promise predicate trusted the model's `doing` declaration over its words
  (`declared != null ? declared : promisesAnAction(...)`), so a sentence that says "On it." while
  declaring no action skipped the repair entirely;
- when the single repair call also returned no action, the fallback delivered the promise and then said
  "I could not turn that into a step".

The predicate is now `promisedAnAction(plan)`: a declaration can add a promise the phrase list would
miss, but it cannot remove one — the player reads the sentence. The fallback delivers only
`"i couldn't turn that into a step — tell me again in different words"`, which carries no claim.

The class also credited any new plan id to the ask. A follow-up from the previous exchange can start
inside the window and move the id — that is how the zoom ask passed once while saying "On it." with no
plan. The wait now requires a plan whose request starts with the ask's own words; the chat path names a
plan with the owner's sentence.

Re-run after the fixes: `-PcobbieTests=Terrain,WallRescue,Narration` → **3 passed, 0 failed of 3**;
`Narration` alone → **6 of 6**, with two asks (shear, zoom) answered by the honest line and counted as
honest blockers rather than lies.

## The harness leak

The in-game harness keeps one `CobbieConfig` for the whole run, and nine classes narrowed it for their
own scene without putting it back. Measured on master with a clean config,
`-PcobbieTests=MiningFidelity,Unseen` left `mining_allowed=true`, `exploration_allowed=false`,
`collection_allowed=false`; with `CobbieTestSupport.Switches` the same pair leaves every value where it
found it (`mining=false`, `exploration=true`, `collection=true`, autonomy `ASSISTIVE`).

`Switches` reads the nine `/cobbie permit` switches plus the autonomy mode and restores only the values
that differ, after the world closes. The nine classes that declared it: `CobbieAlreadyDoneTest`,
`CobbieEndingsTest`, `CobbieEvidenceTest`, `CobbieFollowProbeTest`, `CobbieLifecycleTest`,
`CobbieMiningFidelityTest`, `CobbieStalePlanTest`, `CobbieUnsatTest`, `CobbieUnseenTest`.

## Verified

- Unit: **458 tests / 53 classes / 0 failed / 6 skipped**. Three new `PromiseTest` cases: a declared
  action is a promise, the words beat `doing=false`, and an honest reply is still not a promise.
- `Terrain,WallRescue,Narration` 3 of 3; `Narration` 1 of 1 after the attribution fix; the leak pair
  before/after as above; `compileJava` and `compileGametestJava` clean.
- All nine leak classes were re-run. Beyond the pair above,
  `-PcobbieTests=AlreadyDone,Endings,Evidence,FollowProbe,Lifecycle,StalePlan,Unsat` → **7 passed, 0
  failed of 7**, and the config they left was the config they found (building/crafting/containers on from
  the preceding class, mining/exploration/collection unchanged) — the restore puts back the entry state,
  not a default.

## Not done

- The whole suite was not re-run after these fixes. It ran once on the head that is master, which is the
  number this release records; the changed classes were re-run, and both reds are green.
- No live session and no human play were added; the three things still unproven are unchanged and are
  stated in the closing section of `docs/AUDIT.md`.
