# Cobbie 0.101.0 — the danger was in the deck's blind spot

Artifact: `cobbie-0.101.0.jar`.

0.100.0 measured that `lfm2.5:8b` never chose `fight` in eighteen rich scenes and chose `protect` twice.
Two readings were possible: the model is indifferent to danger, or the shortlist does not make danger
look like danger. This release answers that with a rebuilt scene, finds the second, and fixes the two
places where the answer was being hidden — the shortlist's fields and the defensive goal's radius.

The first finding is about the old measurement, not the model. 0.100.0's rich scene put its zombie on
**Cobbie**, frozen (`setNoAi(true)`), eleven blocks off, both bodies at full health and the owner
seventeen blocks away. Under those facts "return to my owner" is a defensible answer, and `fight` was
never even on that deck: the assessor offers `fight` only for a hostile that has chosen nobody, and a
hostile already coming for a body is a `protect`. The number was real; the question was not the one the
number was being used to answer.

## The scene that asks it

Same model, same shipped OPAQUE format, same game: a Zombie with its own AI, its target on the
**owner**, two blocks from them and closing. Ten asks per scene, scene rebuilt before every ask.

| scene | worklist | `protect` | `return` | `find` | WAIT | invalid |
| --- | --- | --- | --- | --- | --- | --- |
| owner 10 blocks away | 0.100.1 (shipped) | 2 | 4 | 4 | 0 | 0 |
| owner 30 blocks away | 0.100.1 (shipped) | not offered | 2 | 8 | 0 | 0 |
| owner 10 blocks away | 0.101.0 | **5** | 2 | 3 | 0 | 0 |
| owner 30 blocks away | 0.101.0 | not offered | **7** | 3 | 0 | 0 |

The same model, the same scenes, the same ten asks each: naming the danger on the card moved the
near-scene pick from `protect` twice to `protect` five times, and the far-scene pick from "walk around"
(`find` 8) to "get to my owner" (`return` 7).

The model is not indifferent: given a deck where the owner's danger is real and the cards can be
started, it picks `protect` a fifth of the time and `return` whenever walking home is the better
half. What it cannot do is pick what the deck does not say. In the shipped near deck the protect line
read `a Zombie is already coming for you` — no distance, no "at your owner", and `risk medium`, the
same value every ordinary card carries. In the shipped far deck the danger was absent: `return` +
`find`, and the return line said only that the owner was thirty blocks off while a zombie was hitting
them.

## One field: what waiting costs

The bounded deck had no field that could say "this is happening now". `risk` says what can go wrong if
he **does** it; owner relevance says who it is for. So the schema could not express the one fact that
mattered, and that is stated here as a finding rather than patched with adjectives.

`Opportunity` now carries `urgency` — `later`, `soon`, `now` — and the deck prints it. Every value is
read off the game, not judged:

- **now** — the game's own melee test (`Mob.isWithinMeleeAttackRange`) says the thing named can strike
  its chosen body this second;
- **soon** — it has a body and is closing, or the candidate answers a need that only gets worse (hunger,
  a dark square beside the owner);
- **later** — waiting changes nothing: mining, building, farming, exploring, collecting, fetching, and
  any hostile that has chosen nobody.

The protect reason now names the three facts: the mob, its distance from the body it chose, and that
body — `a Zombie 2 blocks from you, coming for you`. When nothing is inside his reach, the `return`
card is the only help there is, so it is the card that carries the fact — `a Zombie is on you and I am
30 blocks off` — and the scene line says the same. Nothing ranks, nothing sorts, nothing is truncated
into a new decision: the shuffle is still independent of every field and the model still chooses.

The prompt gained exactly one line, the definition of the new field. There is no instruction to prefer
an urgent card.

## The safety net's radius, which was the real defect

Separately, the deterministic half had a hole the 0.84.0 goal was supposed to cover. The defensive goal
and the `protect` offer both scanned sixteen blocks around him; the attack verb itself scans
`max(8, navigation_range)` = 24. A hostile attacking the owner *inside* that band was invisible to both
the offer and the goal.

In game, pre-fix, with the model out of the picture entirely:

- idle, a zombie on the owner ten blocks away: engaged, owner 20 → 14, attacker killed;
- a plan walking north: engaged, owner 20 → 14, attacker killed;
- a plan walking **away**: **no target ever taken**, owner 20 → 17 → 14 → 11 → 9 → 6 → 3 → 0, dead;
- attacker 22 blocks out: engaged only after six seconds, at the sixteen-block boundary;
- the model scripted to WAIT: engaged anyway, owner 20 → 14.

After the fix, the same five cases in game: all held. The walk-away case now takes the attacker at
seventeen blocks — one block outside the old boundary, forty ticks in — and the owner ends at 12 health
instead of dead; the far case engages at eighteen blocks with the owner at 15.

So the defence never depended on the model — it held through WAIT and through a running plan. What it
could not do was see far enough, and a walk in the wrong direction put the owner's attacker outside the
bubble in a second and a half. One rule replaces the two numbers: `CobbieEntity.threatRange()` is the
attack verb's own scan, and it is now what the goal, the offer, the cadence fingerprint and the scene
line all use. The five cases are `CobbieDefenceTest`, in the suite.

## What did not change

- **No new verb, no new permission, no new config key.** The interface shape settled at 0.100.0 is
  untouched: opaque ids, independent shuffle, bounded fields.
- **The assessor still never picks.** Urgency is a field on every card; it is not an order, and the
  shortlist is not sorted by it.
- **Multiplayer, voice, and the recorder are untouched.**

## Evidence

`metrics/live-model-0.101.0.md` carries both tables, the reader analysis of the shipped prompt, the
full before/after deck headers, the wall clock with its caveats, and the defence table;
`metrics/live-model-0.101.0.jsonl` is the journal behind it (one line per ask: the deck as presented,
the raw answer, the decision, the latency, the world facts the deck was built from).

Unit tier: 461 tests, 0 failures. In-game: `CobbieDefenceTest` and `CobbieDangerDecisionTest`
together, `2 passed, 0 failed of 2`, run with `--no-build-cache --rerun-tasks` per the crew rules.
