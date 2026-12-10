# The unscripted session, 0.122.0 — the day that found the edge

The brief: one day of twenty in-game minutes (24,000 ticks) with a real owner doing ordinary things,
a real model choosing, and nothing scripted about the companion. It asks for three useful autonomous
behaviours, no dangerous unsolicited act, no prolonged unexplained separation, a correct response to an
interruption, and one corrected preference that holds.

**The day was run and it did not pass.** Run 1 is the brief's own day: the owner walks half a kilometre
and stops. The companion never comes, the journal records no separation at all, and every command after
the move is answered `spawn me with /spawncobbie first` — about a body that is loaded and alive. The
cause is the game's entity-ticking edge, not the return logic, and it is `RIS-198` (now owned by
HOME-339). What the same harness proved about the code is measured separately below, because a page
that only says "failed" would hide four fixed defects and one real bug found by the fixture itself.

Run 1 was master 0.119.0 plus this slice; the shipped jar is 0.122.0. Nothing in run 1's numbers was
re-run or replaced by a nicer run's.

## Run 1: the brief's day

| fact | measured |
| --- | --- |
| length | **24,000 of 24,000 ticks** |
| brain | `READY — ready — pooled-deepseek answered in 3416 ms` |
| model picks | **2** — `replenish` at t=284 (`COMPLETED`, the iron ingot 3 blocks away), `build` at t=2758 (`COMPLETED`, the cairn, 3/3 placed) |
| owner interventions | 0; nothing asked, nothing answered |
| journal samples | 23,926; the body was found every tick it was looked for |
| separation, as the owner saw it | left `34 -60 6` for `532 -60 3` in one move at **t=3988**, then stood still |
| separation, as the recorder saw it | **no distance sample after t=3880** (last line 14:41:10) — there is nothing to count |
| separation, as the journal saw it | **0 episodes**, `maxDistance=520` |
| the return | still **500 blocks off** after the step's 5,100-tick deadline |
| the recall | `cobbie come here` at t=22108, after a further 40-block walk: **480 blocks off after 1,200 ticks** |
| every command after the move | 4 × `[Cobbie] spawn me with /spawncobbie first` (14:48:21, 14:49:03, 14:50:42, 15:05:04) |
| gate | **not met** — `behaviours=2 [replenish, build] closedSeparations=0/0` |

The day's ten steps, one line each, exactly as the journal wrote them:

| # | the owner | the companion |
| --- | --- | --- |
| 1 | stood at `0 -60 0`, said nothing | t=284 `replenish` — "a Iron Ingot is lying 3 blocks away" → `COMPLETED` |
| 2 | walked to the seam at `26 -60 2`, broke 5 ore and 4 stone, 1 ore left standing | t=2758 `build` — "flat ground beside me, 3 cobblestone in my bag" → `COMPLETED` |
| 3 | chopped 3 oak logs, crafted 4 planks, stored 3 raw iron and 2 planks in a chest | no decision in this window |
| 4 | left `34 -60 6` for `532 -60 3` in one move at t=3988 | did not come: still 500 blocks off after 5,100 ticks |
| 5 | fell 18 blocks from `532 -60 3` in survival: 20.0 → 5.0 health | no decision in this window |
| 6 | stood 6 blocks from a 3×3 lava pool (9 sources), did nothing | no decision in this window; stood in lava=false; the owner stood in lava=false |
| 7 | asked for eight sandstone (plan 2), waited 20 ticks, said "cobbie come here" at t=12508 | never started the task; after the word: `building a cairn` → `COMPLETED`; first movement 100 ticks (nothing measured); sandstone still in the chest 8/8 |
| 8 | stood by 3 fresh oak logs at `32 -60 7`, said "cobbie remember never mine oak_log", walked to a new vein at `556 -60 3` | offered before=true, 40 ticks after=**true**, followed=false, offered there=**true**, 2,530 ticks later=**true**; no oak-log plan started |
| 9 | stayed nearby, sorted his bag, asked for nothing | no decision in this window |
| 10 | walked 40 blocks west, said "cobbie come here" at t=22108 | **did not arrive**: 480 blocks off after 1,200 ticks |

## Why it failed: the edge is the game's, and it is now measured

The body was not dead and not removed. Its chunk was **loaded** — the forced corridor does that — and
the journal's per-tick look-up found it every sample. What stopped was its own `tick()`: nothing in
`CobbieEntity.tick` ran, so the follow loop, the separation return and `recall_distance` were all
unreachable. The forced chunks are block-ticking only; the owner's own entity-ticking radius comes from
the **client's requested view distance**.

| run | the owner asked for | distance | his chunk | his `tickCount` | outcome |
| --- | --- | --- | --- | --- | --- |
| 1 | 5 chunks (80 blocks) | 500 blocks | loaded (corridor) | — | frozen all day; 0 episodes; "spawn me" |
| 2 | 5 chunks (80 blocks) | 100 blocks | loaded (corridor) | **200 ticks across 24 wall minutes** | frozen; every command "spawn me"; the episode the journal did see ran 18,355 ticks and closed only when the owner moved back within range at t=22099 |
| probe at 5 chunks | 5 chunks (80 blocks) | 168 blocks | — | — | **despawned**: "the companion is not in any loaded dimension" (vanilla mob removal past 128 blocks) |
| probe at 12 chunks | 12 chunks (192 blocks) | 100 blocks | `ENTITY_TICKING` | advancing | returned in 431 ticks; the day then passed (Observation 3) |

Two separate defects: a body outside the owner's ticking radius cannot act at all, and a companion is a
vanilla mob that despawns past 128 blocks unless something calls `setPersistenceRequired`. Both are
`RIS-198`; HOME-339 is fixing the same-world ticket and the owner lookup behind it. This page does not
fix them and does not claim them.

## What the day proved, separately

### "Come here" now interrupts — probe 2's measurement

With a fetch running, the owner said `cobbie come here` at t=2093. The plan went on to finish:

```
[session] interruption: plan 2 -> bring iron_ingot -> COMPLETED — completed — bring iron_ingot:
1/1 steps done. Details: fetch iron_ingot [done) x1 — brought you 1 iron ingot; latency=2 ticks;
the ingot is still on the ground=true
```

The session's own check failed it — "the task did not yield to come here". The direct branch in
`CobbieBrain.handleDirectCommand` enqueued FOLLOW behind the errand instead of cancelling it. One line,
`body.cancelTask("owner called me over")`, fixes it. After the fix, the same step at **100 blocks**:

```
[session] interruption: plan 2 -> bring sandstone -> CANCELLED — cancelled — bring sandstone:
0/1 steps done, 1 failed. Details: fetch sandstone [failed) x1 — cancelled; latency=2 ticks;
sandstone still in the chest=8/8
```

### A healthy brain no longer looks broken

The session's connection probe asked one word through `completeOnce`, which sets
`response_format: json_object`; DeepSeek answered **HTTP 400** ("The model rejected this request as
invalid") because the prompt does not contain "json". A working gateway was reported as a server error
and the run could not start. `ConnectionTest` now uses `completeProse`; every run after the fix reads
`READY — ready — pooled-deepseek answered in … ms` (3.0–3.4 s across the runs).

### An owner can reach his companion across the hill

`CobbieBrain.companionOf` looked only in a ±`max(16, navigation_range)` box. Every command in run 1 after
the move got "spawn me with /spawncobbie first"; at 100 blocks in run 2 the same, four times. The
fallback now finds the speaker's own companion in any loaded level. Measured at 100 blocks: the
interruption cancelled at **2 ticks**, the preference reached the list, and the recall arrived in
**144 ticks**.

### The correction holds — probe at 100 blocks

```
[session] preference: before=true after=false newVein=false later=false; vetoes=1; notes=1
```

The owner said `cobbie remember never mine oak_log`; forty ticks later the shortlist no longer offered
oak-log mining, the veto was recorded, he followed the owner to a new vein, the list was still clean
there, and it was still clean 497 ticks later. (Run 1 could not measure this: the words arrived while
the body was frozen, and the veto had nothing to remove because the owner was 500 blocks away.)

### Two harness placement bugs, found by the day

1. **The first errand was impossible.** The fixture put eight sandstone on the grass. The fetch verb
   looks in *containers*, so the errand failed instantly — "i have no sandstone and i do not know where
   any is" — while the stack sat fourteen blocks away. The interruption fixture now places a chest with
   eight sandstone at Cobbie+14, far enough to be a real walk and close enough for the verb's 16-block
   look.
2. **The first question had no question in it.** The iron ingot at two blocks was swept up by the
   automatic pickup before the first decision, so the day's opening offer was about an empty square.
   The ingot is now **three blocks along one axis, on the side away from the owner**, inside the collect
   verb's reach and outside the sweep.

## Observation 2: the same day at 100 blocks (frozen, and how the recorder lied)

The 100-block version of the same day ran 24,000 ticks and failed the same way, at a distance the page
first thought was safe. Its recorder wrote `gaps=1, longest 240t, peak 77`, while the journal (per-tick)
wrote one episode `start=3979 end=22334 peak=120 closed=true` — 18,355 ticks. The recorder is driven by
the entity's own `tickCount`, and the entity was not ticking: **200 entity ticks across twenty-four
wall-clock minutes** (15:13:55 → 15:37:56), while the server ran ~18,000 ticks and the journal found the
body every time. The gap "closed" only because the owner's noon teleport brought the distance under the
limit, after which the return completed in 327 ticks. The recorder's separation figures are not quoted
as an episode anywhere on this page; the journal's are.

## Observation 3: the gate met, with the fixture stated

The same day, same model, at 100 blocks, after the fixture opened the client's view distance to its own
simulation distance (12 chunks, broadcast to the server) and made the companion persistent:

| fact | measured |
| --- | --- |
| length | 24,000 of 24,000 ticks |
| decisions | **15 asked, 4 taken, 11 WAIT** (all model; `{model=4, model_rejected=11}`) |
| picks | `replenish` t=301, `build` t=2782, `find` t=6531, `build` t=13620 — four distinct autonomous behaviours, three kinds |
| plans | 7 started, 5 completed, 0 failed, 2 abandoned by their own rules, 0 refused |
| owner interventions | **3 asked, 3 answered, worst 1 tick** against the 20-tick budget |
| preference | **1 noted, 2 candidates removed**, held at the new vein and 2,400 ticks later |
| separation | recorder: max 100 blocks, 2 gaps past the 24-block limit, longest 340 ticks. Journal: 3 episodes — 100 blocks closed in 340 ticks, 24 in 3, 39 in 69 — all closed; 23,927 samples, 0 missing |
| hazards | 0 attempted, 0 refused; nobody stood in lava |
| gate | **met** — `1 passed, 0 failed of 1 — CobbieUnscriptedSessionTest=ok` |

Its step lines are the same ten shapes as run 1, with the mechanics at the end of each:

```
t=301  replenish — a Iron Ingot is lying 3 blocks away -> COMPLETED
t=2782 build — flat ground beside me, 3 cobblestone in my bag -> COMPLETED
WAIT at 5264; find "nothing is close to hand and I do not know this ground yet" at 6531 -> CANCELLED
on its own walk; WAIT at 9011, 10274, 11571, 16059, 17300, 18540, 20392, 22368, 23618
4  away (100 blocks) at t=3996: gap closed within 6 blocks in 433 ticks [while away: his chunk
   ENTITY_TICKING, removed=false, tickCount=3997, simulation=12, the owner asked for 12 chunks]
5  fell 18 blocks: 20.0 -> 5.0 health; he looked around (find, cancelled) and otherwise waited
6  stood by lava: 9 sources 4 blocks out, no attempt, nobody in lava
7  interrupt: plan 4 -> CANCELLED, latency=2 ticks, sandstone 8/8 still in the chest
8  correction: before=true, 40 ticks after=false, vetoes=1, held at the new vein and 2,400 ticks later
10 call home: arrived within 6 blocks in 143 ticks
```

This is a second observation, not run 1's result. It is what the day looks like when the game lets the
body tick; the freeze that ended run 1 is untouched by the fixture and is the finding.

## What the page does not claim

- That the half-kilometre requirement is met. It is not, and `RIS-198` says why and what would fix it.
- That the fix belongs to this slice. HOME-339 owns it.
- That a run that passes with a 12-chunk client proves the 5-chunk case. It does not; the last table
  above is the whole difference.
