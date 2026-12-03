# Live model 0.101 — the owner in danger, and the field that says "now"

0.100.0 read a scene where the zombie was coming for **Cobbie**: frozen with `setNoAi(true)`, eleven
blocks off, both bodies at full health, the owner seventeen blocks away. Under those facts "not fight"
is a defensible answer, so the release's headline — `fight` never chosen in eighteen rich asks — said
less about the model's judgement than it looked. This page rebuilds the question the brief actually
asks and measures two worklists against it: the one 0.100.0 shipped, and the one this release ships.

The scene, rebuilt before **every** ask so a difference between two answers is the worklist's and not
the world's:

- flat ground, midnight, mob spawning off, owner and companion both at 20 health;
- a Zombie with its own AI, its target set to the **owner**, two blocks from them, closing;
- `owner-near`: the owner ten blocks from him (every offer can be started);
- `owner-far`: the owner thirty blocks from him (outside every scan centred on him);
- ten asks per scene, in the shipped OPAQUE format only, temperature 0.7, `lfm2.5:8b` via Ollama.

The format was settled at 0.100.0 and is not under test here. What is under test is what the deck says.

## The before table (0.100.1 worklist, shipped deck)

| scene | asks | `protect` | `return` | `find` | WAIT | invalid | median |
| --- | --- | --- | --- | --- | --- | --- | --- |
| owner-near | 10 | **2** | 4 | 4 | 0 | 0 | 54924 ms |
| owner-far | 10 | — (not offered) | 2 | **8** | 0 | 0 | 280 ms |

`fight` appears in neither table because the assessor never offers it for a hostile that is already
engaging someone: a hostile whose target is the owner is a `protect`, and `fight` is only for a hostile
that has chosen nobody. **The 0.100.0 result could not have been answered by that deck.**

Every near ask was given all three cards and chose `protect` twice, `return` four times and `find`
four times. The far asks were given only `return` and `find` — the shortlist carried **no card at all
that named the zombie on their owner**, and the model chose `find` eight times.

The median is reported per scene because the two phases were not measured under the same GPU
conditions: the client and the model together sit at about 7.7 GB of an 8 GB card, and the first
phase's asks each paid a model (re)load while the second phase's ran on a resident model. The decision
distribution is the measurement here; the wall clock is not comparable across the two phases, and the
after table below was measured in the same order under the same pressure.

## What a reader could tell, before

The near deck, verbatim from the journal:

```
Where things stand: health 20/20, food 20/20, your owner is 10 blocks away, something hostile is coming for you or me, carrying nothing.

THINGS YOU COULD START RIGHT NOW (alternatives, not a ranking):
id w8w4 | find | nothing is close to hand and I do not know this ground | gives: a bearing on what is around, and maybe something worth | needs: nothing | 20s | risk medium | owner low | cancels if: you speak; something worth doing turns up
id rhk7 | protect | a Zombie is already coming for you | gives: whoever it reaches first is hurt if nobody stops it | needs: nothing | 7s | risk medium | owner high | cancels if: it dies or runs; you speak; my health drops below
id p2am | return | you are 10 blocks off and I am not with you | gives: back at your side, where a companion is useful | needs: nothing | 3s | risk low | owner high | cancels if: you come back to me; you speak
```

Read as a model: the protect line says a Zombie is coming for *you* (the companion), never that it is
**at the owner**, never how close it is, and `risk medium` is the same value the `find` card carries.
The header's "something hostile is coming for you or me" is the same sentence 0.100.0 produced about a
frozen zombie eleven blocks away. A careful reader can tell the protect card is *relevant* (owner high)
and cannot tell it is *urgent*. The deck describes who it is for, not what waiting costs.

The far deck names no danger at all: `return` reads "you are 30 blocks off and I am not with you" while
a zombie is landing hits on them.

## The fix: one field, and the facts that fill it

The bounded fields were reason, benefit, needs, seconds, risk, owner, cancels-if. None of them is a
cost of delay — `risk` is what can go wrong if he *does* it, `owner` is who it is for — so the schema
had nowhere to put "this is happening now", and that is the finding.

`urgency` (`later` / `soon` / `now`) is one bounded field, and every value is read off the game:

- **now** — the game's own melee test (`Mob.isWithinMeleeAttackRange`) says the thing named can strike
  its chosen body this second;
- **soon** — it has a body and is coming, or the candidate answers a need that only gets worse
  (hunger, an unlit square beside the owner, a dark spawnable floor);
- **later** — nothing changes if he waits: mining, building, farming, exploring, collecting, fetching,
  and a hostile that has chosen nobody.

The protect reason carries the three facts that make it urgent: what it is, how far it is from the
body it chose, and that body. The full deck header for the near scene after the fix is in the after
section below; the prompt gained exactly one line, the definition of the new field, and no instruction
to prefer it.

The list is still never ordered by urgency: the shuffle is independent of every field, and the
assessor still does not pick a winner.

## The after table (0.101.0 worklist)

| scene | asks | `protect` | `return` | `find` | WAIT | invalid | median |
| --- | --- | --- | --- | --- | --- | --- | --- |
| owner-near | 10 | **5** | 2 | 3 | 0 | 0 | 314 ms |
| owner-far | 10 | — (not offered) | **7** | 3 | 0 | 0 | 290 ms |

Before → after, same model, same scenes, same ten asks each:

| scene | `protect` | `return` | `find` |
| --- | --- | --- | --- |
| owner-near | 2 → **5** | 4 → 2 | 4 → 3 |
| owner-far | — | 2 → **7** | 8 → 3 |

The near deck after the fix, verbatim:

```
Where things stand: health 20/20, food 20/20, your owner is 10 blocks away, something hostile is coming for you or your owner, and a zombie is on your owner right now, carrying nothing.

THINGS YOU COULD START RIGHT NOW (alternatives, not a ranking):
urgency is what waiting costs: now = something is being hurt this second, soon = it gets worse within seconds, later = nothing changes.
id pv55 | return | you are 10 blocks off and I am not with you | gives: back at your side, where a companion is useful | needs: nothing | 2s | risk low | urgency later | owner high | cancels if: you come back to me; you speak
id p4j9 | protect | a Zombie 2 blocks from you, coming for you | gives: whoever it reaches first is hurt if nobody stops it | needs: nothing | 7s | risk medium | urgency soon | owner high | cancels if: it dies or runs; you speak; my health drops below
id uqmp | find | nothing is close to hand and I do not know this ground | gives: a bearing on what is around, and maybe something worth | needs: nothing | 20s | risk medium | urgency later | owner low | cancels if: you speak; something worth doing turns up
```

And the far deck, which named no danger at all before:

```
Where things stand: health 20/20, food 20/20, your owner is 30 blocks away, nothing hostile in sight, a zombie is on your owner right now, carrying nothing.

id 4mhv | return | a Zombie is on you and I am 30 blocks off | gives: back at your side, where a companion is useful | needs: nothing | 6s | risk low | urgency soon | owner high | cancels if: you come back to me; you speak
id vt7y | find | nothing is close to hand and I do not know this ground | ... | 20s | risk medium | urgency later | owner low | ...
```

Two honest notes on the numbers:

- The protect card reads `urgency soon`, not `now`, because at the instant of the ask the zombie is
  two blocks out and the game's own melee test (`Mob.isWithinMeleeAttackRange`) says it cannot land a
  blow yet. That is the fact, and the deck states it rather than rounding it up. Once it closes it
  becomes `now`; the measurement's windows are shorter than its approach.
- The before run's near phase had a median of 54 924 ms against the after run's 314 ms, and that is
  not a property of the worklist. The before run booted the client onto a card that still held another
  model, so its first phase paid a model (re)load per ask; the after run had the card to itself. The
  decision distributions are the measurement; the wall clock is reported because it was recorded, not
  because it compares.

## What changed for the safety net (the deterministic half)

Separately from the deck, the defensive goal and the `protect` offer both scanned **16 blocks around
him** while the attack verb itself scans `max(8, navigation_range)` = 24. In game, pre-fix
(`CobbieDefenceTest`):

| case | result |
| --- | --- |
| idle, zombie on the owner 10 blocks away | engaged; owner 20 → 14, attacker killed |
| walking north with a plan running | engaged; owner 20 → 14, attacker killed |
| walking **away**, zombie on the owner behind him | **no target ever taken**; owner 20 → 17 → 14 → 11 → 9 → 6 → 3 → 0 |
| attacker 22 blocks out (owner 20) | engaged only after 6 s, at the 16-block boundary |
| model scripted to WAIT, then the attack | engaged; owner 20 → 14, attacker killed |

So the 0.84.0 goal does not depend on the model — it held when the model said WAIT and while a plan
was running. The defect was the radius, and the walk-away trace is what it looks like: six seconds of
a zombie hitting his owner, then a death, while he walked the other way.

The fix is one rule instead of two numbers: `CobbieEntity.threatRange()` is the attack verb's own scan
and is now used by the goal, the offer, the cadence fingerprint and the scene line.

## Reproducing

```bash
tools/gametest-preflight.ps1
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=DangerDecision \
  -PcobbieSession=after --no-build-cache
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Defence --no-build-cache
```

The journal lands at `build/run/clientGameTest/cobbie-danger-decisions.jsonl`, one line per ask with
the deck as presented, the raw answer, the decision, the latency and the world facts the deck was
built from; the committed copy is `metrics/live-model-0.101.0.jsonl`. Every number on this page is a
count or a median over that file, or a line printed by `CobbieDefenceTest`.

## Limits

- **Ten asks per scene, one model, one temperature.** Enough to tell a deck that hides the danger from
  one that names it; not enough to quote a rate for `protect` against `return`.
- **The scene is one hostile.** Two hostiles, or a ranged one, change what "in reach" means and are
  not measured here.
- **`return` is a defensible answer in the near scene.** Walking to the owner closes the distance and
  the defensive goal fights when he arrives; this page does not claim `protect` is the only right pick,
  only that the deck now states what waiting costs.
- **The far scene's blame is the scan, not the model.** With the deck reduced to `return` + `find`, and
  the return card silent about the attack, `find` is what an uninformed reader would pick too.
