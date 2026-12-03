# Cobbie 0.95.0 — he keeps the night off you

Artifact: `cobbie-0.95.0.jar`.

Everything up to 0.93.0 makes him do jobs. A companion also watches the room: the two things a player
cannot do for themselves while their hands are full are *see what is behind them* and *light the square
they are not standing in*. This slice is those two, and nothing else — no new verbs, no combat changes,
no metrics.

## The rule

> **When something is coming for the owner and they have not seen it, he says one line naming it and the
> side it is on. When the ground by the owner is dark enough for the game to spawn on and he carries
> torches, he lights it — a few times a night, never a carpet.**

## Warn before it lands

**Both halves of "unseen" are read, because either one alone is wrong.** `hasLineOfSight` alone calls a
zombie six blocks behind the owner "seen" — the ground between them is clear and it is. The owner's look
vector alone calls a zombie through a wall "seen" — it is dead ahead. So the threat counts as unseen when
the game's line of sight is blocked **or** the threat is outside the owner's own cone of attention, and
the cone is read from their `getViewVector` on the server. The only number this mod owns in that sentence
is the cone's width: sixty degrees either side of the look, which is wider than any field-of-view setting
(70° vertical is about 51° horizontally at 16:9) so a monster at the edge of the screen still counts as
seen, and a person looking straight down at the block they are mining counts as looking down — which is
the "at night while they mine" case stated in the brief.

**"Closing on the owner" is the game's own answer**: `Mob.getTarget() == owner`. Nothing here measures
approach speed or invents an aggro radius.

**One line, once.** `presence/ThreatWatch` remembers the entity id it has warned about, so a zombie that
stands behind the owner for a minute is one sentence, not sixty. The sentence is built from the game's
own name for the mob and the owner's own right hand: "a zombie behind you", "a skeleton on your left",
"a creeper ahead of you" (only when sight is blocked), "close by" when they are looking straight down.

**This is the one thing he may say without a plan**, and the exception is deliberate: a warning that
waits for the assessor, a model round trip and the plan runner arrives after the bite. The words are the
whole behaviour and they are one sentence long. What he may *do* about the same threat is still an
opportunity — the hostile coming for the owner is already offered as a `protect` through the same
assessor and the same model as everything else.

## Light what is dark

**The darkness is the game's spawning numbers, read from the level.** `world/SpawnLight` reads the
dimension's own `monster_spawn_block_light_limit` (0 in the overworld — any block light at all stops a
spawn) and the highest roll of its `monster_spawn_light_level` (7 there), and asks
`getMaxLocalRawBrightness` for the square. That last call already has the sky's darken subtracted, so
night on the surface and a cave at noon are one reading and there is no separate "is it night" question
anywhere in the behaviour.

**The square is chosen by the gates the placement will run**: inside six blocks of the owner, inside
`Hazards.RADIUS` — the sixteen blocks the fire and tidying guards already keep around the owner's
respawn point and the places they named — free, nobody standing in it, and the torch's own
`canSurvive` says it would stand there. The candidate is a `help`, and the executor is the `light` verb
that already existed; a torch placement now carries the light it makes in its evidence ("its own light is
14 against a spawn ceiling of block light 0"), so a placement that changed nothing would not be a
success.

**He does not carpet the ground.** `presence/NightLight` states the two numbers: **twenty seconds between
unprompted torches, four a night**, counted against the game's own overworld clock (`getOverworldClockTime
/ 24000`), so a portal cannot reset the cap and a companion who dies does not leave a spent one behind. A
torch counts when he sets out to place one, not when it lands, so a night cannot be spent retrying the
same refused placement.

## Evidence

`CobbiePresenceTest`, in a flat survival world at midnight with natural spawning off, in 58 s:

| What | Measured |
| --- | --- |
| A zombie 6 blocks **behind** the owner, clear ground, the owner facing east | one line, `"a zombie behind you"`, in 40 ticks — and no repeat from the same zombie |
| The same zombie 6 blocks **in front** of the same owner | no warning at all in 40 ticks |
| A dark square with 12 torches in his bag | `help` offered, and the game read **block light 0, raw brightness 4** there before the placement — the ceiling is 0 and the light test tops out at 7 |
| After he lights it | block light **14** read back at that square, against the overworld's ceiling of **0** |
| The next assessment, right after that torch | no `help` at all — one torch lights the whole six-block radius, so a lit square gets nothing |
| Torches 2, 3 and 4 across the night | placed and read back identically at 14, after 205-tick waits that let the cooldown expire |
| A fifth dark square, past the cooldown, `canSpawn()` still true | **offered nothing**, and 8 of 12 torches left in the bag |

The test refuses to measure anything it cannot first prove: the owner's facing is read back from
`getViewVector`, and the zombie's target is read back after `setTarget` — the first run of this class
failed with zero warnings because the world was creative, and the game refuses to let a mob target a
creative player. That is the check that turned a confusing red into one sentence.

Unit tier: **414 tests / 47 classes / 0 failures / 6 skipped**. In game:
`-PcobbieTests=Presence,Opportunity,Initiative,Threat,Narration --no-build-cache --rerun-tasks`
**5 passed of 5** — the four neighbours chosen because they touch the shortlist, the autonomy cycle, a
hostile already coming for the owner, and everything he says. `Narration`'s live-model half is skipped for
want of a key, which is the same skip it has on every head.

## What it does not do

No wall torches, lanterns or campfires: the `light` verb places a floor torch, and the candidate only
offers a square where that torch's own `canSurvive` says it will stand. The warning speaks for a hostile
whose AI has already chosen the owner — a mob that has not noticed them is not yet "coming", and saying
so would be guessing about a future. There is one warning per threat for the life of that entity (the
ledger forgets only past 128 threats, and is dropped rather than saved), so a very long night with the
same zombie is one sentence. The cap is four torches a night at most, and a night means one turn of the
overworld clock, which underground is still the counter that resets. Nothing here is measured against a
live model: that a real model prefers the torch on this shortlist needs a played session.
