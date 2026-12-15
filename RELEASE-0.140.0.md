# Cobbie 0.140.0 — questions and orders, from his first session

Artifact: `cobbie-0.140.0.jar`.

Rishi's first live session with Spark (`logs/latest.log`, 2026-12-15, 10:06:49–10:09:10) showed four
behaviours that made Cobbie hard to talk to:

```
10:06:49 hello
10:06:55 i couldn't turn that into a step — tell me again in different words
10:07:08 what do u have?
10:07:12 i couldn't turn that into a step — tell me again in different words
10:07:29 mine some logs for me
10:07:33 i couldn't turn that into a step — tell me again in different words
10:07:56 mine wood for me
10:08:01 couldn't get through that — is grass_block now, not the oak log i was sent for
10:08:04 That spot is now grass instead of the oak log, so the wood I was after is gone there. …
10:08:56 scan the location and tell me if u find any caves
10:09:00 i couldn't turn that into a step — tell me again in different words
```

All four observable defects are real. Two details in the log looked like symptoms of the chat reply but
had another cause; they are named below so the fix is judged against what actually happened.

## The four defects

| # | defect | verdict | cause | fix |
| --- | --- | --- | --- | --- |
| 1 | questions answered as failed orders | **real** | `CobbieBrain` ran the narration repair whenever a reply had no world action and `promisedAnAction` matched any `-ing` word. Ordinary answers ("nothing", "scanning") matched; the repair ran on questions and small talk, and when the second call returned no step the fallback replaced the answer with "i couldn't turn that into a step — tell me again in different words". | New `OwnerIntent` gate (`ORDER`, `QUESTION`, `TALK`): repair runs only for an `ORDER` whose reply promised and queued nothing (and is not a mine kind the code resolves itself). Questions and talk never enter repair and any stray world action from the model is stripped before delivery. `unresolvedOrderLine` now names the words that could not be understood instead of demanding a rephrase. |
| 2 | mine orders depended on model coordinates | **real** | There was no code-side block locator. "mine some logs for me" got a prose promise with no action and went to repair/failure; "mine wood for me" got a model action `mine oak_log` aimed at a `grass_block` square, and `checkStep` aborted the plan at adoption: "step 1 (mine) 8 79 4 is minecraft:grass_block now, not the oak log i was sent for". | `MineOrder.kind` lifts the block noun out of mine/dig/chop/cut/break orders; `BlockWords` matches "logs"/"wood" against `BlockTags.LOGS` and named kinds against registry ids; `CobbieEntity.nearestMineTarget` scans loaded blocks, checks each with the same `mineCannotStart` gate the verb uses, and prefers an exact block before a fuzzy tag match. For a known, permitted mine kind `deliverNow` replaces the model's coordinates with the code-found block; no target but a known kind answers "i couldn't find any <kind> near me" with no plan. An unknown kind still uses the repair path. |
| 3 | stale/late answers | **real, with the mechanism corrected** | Three separate mechanisms: (a) `deliverReports` read `cobbie.lastPlan()` at delivery time, not the plan that settled — a new plan in between could be attributed the old report; (b) a failed plan called `ask()`, a follow-up model call whose reply at 10:08:04 was the extra chat line and could start a "follow-up after results" plan; (c) the intervention metric opened by `offerPlan` stayed pending when a chat plan aborted in `checkStep` before any step started, while `onStepStarted` called `Metrics.answered` even for autonomous initiative plans. | `reportPlanSettled` stores the settled plan and report with its queue entry; `deliverReports` uses that plan and closes the owner-order intervention with the result. `ask()` and the post-failure follow-up are deleted. `onStepStarted`/`onStuck` skip `Metrics.answered` for own projects. `ORDER_IN_FLIGHT` keeps one chat order in flight per speaker so replies cannot overtake each other. |
| 4 | two lines per reply | **real** | A reply plan spoke the model's acknowledgement immediately, then the narrator's step lines/step-result, then the closing job line; a failed plan could say the entity's abort reason, the step failure line and the brain's `jobLine` (`partly done — …`) as separate messages. Blocked actions also sent a second "I cannot do: …" message. | `markReplyPlan` marks a chat order's plan: its model acknowledgement is not spoken, and step-start/step-result narrator lines are suppressed, so the plan's single closing line is the reply. The entity's spoken abort reason is consumed once so `deliverReports` does not repeat it. Failed step-result narrator lines are suppressed globally; the closing line names the failure. The duplicate blocked-actions message is removed. |

### What the log's two extra details actually were

- **`on my way` at 10:06:55 after the failure line for `hello`** was not a second line from the failed
  order: autonomous opportunity plan id=1 ("looking around a bit") started at 10:06:51 and its step
  line landed at 10:06:55. The failure line itself was real; the fix for defect 4 makes the chat reply
  one line and does not claim the autonomous step line as part of it.
- **`[metrics] answer to="order: mine wood for me" ticks=1031 late=true how="started walk-to"`
  at 10:09:10** was the pending intervention from `mine wood for me` being closed by autonomous plan
  id=3 ("looking around a bit") after id=2 aborted in `checkStep` before any step started. It was not
  the late chat answer. The late chat answer was the 10:08:04 line from the deleted `ask()`
  follow-up. Both mechanisms are fixed (defect 3), and the ownership of each line is stated plainly.

## The replay test

`CobbieFirstSessionTest` sends the four exact utterances from the log — no "cobbie" prefix — under
`ALWAYS_LISTEN`, the mode Rishi's session ran in (a runtime `CobbieConfig.setChatMode` setter and
`Switches` restoration were added so the test can set it and put it back).

- **Scripted (default):** a real HTTP server on localhost answers in the mod's own wire format with the
  reply shapes Spark produced: the bag answer contains "nothing" (which used to trigger repair), the
  logs order promises with no action, the wood order sends `mine oak_log` to a `grass_block`
  coordinate, and the cave answer contains "scanning". The fixture places a six-log oak grove around
  Cobbie and asserts each utterance gets exactly one chat line, no failed-order/repair wording, no plan
  for either question, and a COMPLETED one-step `mine oak_log` plan for each mine order with the
  mined square read back as air and the model's grass square still `grass_block`.
- **Live (when `COBBIE_MODEL` is set, e.g. `-Pcobbie.session.brain=ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m`):**
  the same four lines go to the configured brain with the same assertions.

### Evidence

**Unit tier** on the final tree (`./gradlew cleanTest test --no-build-cache --rerun-tasks`):
**72 classes, 606 tests, 0 failed, 6 skipped**, `BUILD SUCCESSFUL in 1m 32s`, exit 0. The 14 new
unit tests are `OwnerIntentTest` (5), `MineOrderTest` (4), `BlockWordsTest` (3) and
`OwnerReplyLineTest` (2); the prior tier had 592 tests in 68 classes.
One earlier overlapping tier run (two test invocations plus Rishi's live client on the PC) tripped
`SapiVoiceEngineTest`'s 5 s synthesis timing check at 7680 ms; the clean rerun above is the one quoted
and passed.

**Scripted first session in one client** (`-PcobbieTests=FirstSession`):

```
[first-session] code mine lookup: target=oak_log at 2, -60, 0 block=minecraft:oak_log cannotStart=null checkStep=READY
[first-session] 1. "what do u have?" -> "You have 12 oak logs and a stone pickaxe in your bag — nothing else." | plans=no | model calls=1
[first-session] 2. "mine some logs for me" -> "all done" | plan=PlanView[id=1, request=mine some logs for me, status=COMPLETED, steps=1, action=mine, target=oak_log, x=2, y=-60, z=0, stepStatus=DONE, report=completed — mine some logs for me: 1/1 steps done. Details: mine oak_log [done) x1 — mined minecraft:oak_log at 2 -60 0, stored 1 item(s)] | logs 6->5
[first-session] 3. "mine wood for me" -> "all done" | plan=PlanView[id=2, request=mine wood for me, status=COMPLETED, steps=1, action=mine, target=oak_log, x=0, y=-60, z=3, stepStatus=DONE, report=completed — mine wood for me: 1/1 steps done. Details: mine oak_log [done) x1 — mined minecraft:oak_log at 0 -60 3, stored 1 item(s)] | model's grass coord still grass_block at 2, -61, 2 | logs 5->4
[first-session] 4. "scan the location and tell me if u find any caves" -> "I'm scanning the area around you and don't see any caves nearby." | plans=no | model calls=1
[first-session] summary: 4 of 4 utterances answered with one line each; both mine orders completed on real oak logs (logs 6->4); questions queued no plan; grass at 2, -61, 2 untouched
[gametest] CobbieFirstSessionTest ok (29599ms)
[gametest] summary: 1 passed, 0 failed of 1 — {CobbieFirstSessionTest=ok}
BUILD SUCCESSFUL in 1m 5s
```

**Affected existing classes in one client** (`-PcobbieTests=BornFailing,Endings,StalePlan`):

```
[gametest] CobbieStalePlanTest ok (12046ms)
[gametest] CobbieEndingsTest ok (9549ms)
[gametest] CobbieBornFailingTest ok (129170ms)
[gametest] summary: 3 passed, 0 failed of 3 — {CobbieStalePlanTest=ok, CobbieEndingsTest=ok, CobbieBornFailingTest=ok}
BUILD SUCCESSFUL in 3m 11s
```

These three are the named in-game classes this diff can reach: `CobbieBornFailingTest` drives the chat
reply/repair/refusal/no-plan paths, and `CobbieStalePlanTest` and `CobbieEndingsTest` drive every
ending line and abort reason through `offerPlan`, including the recent-lines assertions this change's
duplicate-line suppression touches. The full suite was not run per slice.

**Live Spark replay** (`-PcobbieTests=FirstSession -Pcobbie.session.brain=ollama,http://127.0.0.1:11434,SparkLLM/Spark-X2.6-4B:q4_k_m`):

```
[live] warm-up: HTTP 200 in 23155ms (SparkLLM/Spark-X2.6-4B:q4_k_m)
[first-session] 1. "what do u have?" -> "I’ve got a stone pickaxe and twelve oak logs in my pack — nothing else, just those two things!" | plans=no | model calls=1
[first-session] 2. "mine some logs for me" -> "all done" | plan=PlanView[id=1, request=mine some logs for me, status=COMPLETED, steps=1, action=mine, target=oak_log, x=2, y=-60, z=0, stepStatus=DONE, report=completed — mine some logs for me: 1/1 steps done. Details: mine oak_log [done) x1 — mined minecraft:oak_log at 2 -60 0, stored 1 item(s)] | logs 6->5
[first-session] 3. "mine wood for me" -> "all done" | plan=PlanView[id=2, request=mine wood for me, status=COMPLETED, steps=1, action=mine, target=oak_log, x=0, y=-60, z=3, stepStatus=DONE, report=completed — mine wood for me: 1/1 steps done. Details: mine oak_log [done) x1 — mined minecraft:oak_log at 0 -60 3, stored 1 item(s)] | model's grass coord still grass_block at 2, -61, 2 | logs 5->4
[first-session] 4. "scan the location and tell me if u find any caves" -> "Let me take a look around the area to check for caves." | plans=no | model calls=1
[first-session] summary: 4 of 4 utterances answered with one line each; both mine orders completed on real oak logs (logs 6->4); questions queued no plan; grass at 2, -61, 2 untouched
[gametest] CobbieFirstSessionTest ok (62029ms)
[gametest] summary: 1 passed, 0 failed of 1 — {CobbieFirstSessionTest=ok}
BUILD SUCCESSFUL in 1m 35s
```

The live cave answer is honest about the limit: the mod no longer rewrites the question into a failed
order and says one line, but Spark's sentence is "Let me take a look around the area to check for
caves." with no actual cave report behind it. That is a capability/model gap (there is no cave lookup
for him to call), not the question-as-order defect; no prompt or model change is made here.

## What did not change

- No prompt wording was changed to hide a model failure, and no model or provider default was changed.
- No new verbs, no voice or multiplayer changes.
- The old private post-failure follow-up path is deleted; `CobbiePrompt.feedbackMessage` is left in
  place untouched.
- `CobbieConfig.setChatMode` is the only new runtime config entry point, used by the replay so the
  exact session lines are heard in `ALWAYS_LISTEN`; `Switches` restores it with every other switch.
