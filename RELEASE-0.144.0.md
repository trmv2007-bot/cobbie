# Cobbie 0.144.0 — believe the answer, not the JSON

Artifact: `cobbie-0.144.0.jar`.

**What touched the disk per message.** Before, a message after five idle minutes paid for the local
model again: loading `lfm2.5:8b` read **5,155 MB** off this PC's disk and took **34.5 s** (measured on
the Ollama runner's own process counters, 0 MB written). After, the brain is the hosted gateway and the
message path read **0 B** of the mod's own files across the live calls; in game, one real gateway
message read **0 B** of the mod's files and wrote **3.8 KB** (memory + metrics), while the whole game
JVM read **0 MB** and wrote 1 MB. The gateway process read **0.0 KB** and wrote 0.4 KB for the same
request. A message no longer waits on a multi-gigabyte file. The local path
now asks Ollama to keep the model resident for 30 minutes, so a player who plays in bursts pays that
load at most once per half hour instead of once per message after a pause.

Everything below is the second half of the same complaint: the brain was treated as one local syscall
with one 60-second (here: 150-second) read timeout, and its answer was read as if only one JSON key
existed. A 550-billion-parameter model that answers correctly in a different shape looked like a
failed decision, and a choice that took 12 s sat for the plan's whole budget. Both are fixed at the
seam, not by asking the model to write differently.

## 1. The choice reader believes the card

`OpportunitySelector` accepted exactly one shape: a JSON object with a `choice` key. Measured against
the live KeyPool gateway on 2026-12-15, with a prompt of the size the mod sends, the model answered:

```json
{"card": "op-1", "action": "find", "target": "cave resources"}
```

The card was right. The key was not `choice`. The parser called that a failed decision and the
shortlist was waiting for a reason nobody caused.

The reader now accepts the offered id under `choice`, `card`, `id`, `pick` or `option`; an id embedded
in a short value under one of those keys (`{"card":"I pick c4f2"}`); a bare offered id in a short
reply (`op-2`); and WAIT in words (`wait`, `none`, `nothing`, `skip`, `no`, `no-op`, `hold`,
`standby`, `idle`). **The id is always validated against the list it was given**, so tolerance about
the shape never turns a name nobody offered into a pick. A failure is logged as a failure, with the
raw reply quoted:

```
Cobbie could not read a choice from the model's answer: "{"card":"op-9"}"
```

What is still rejected, one test per shape: a JSON array; a `choice`/`card` that is not text (an
array or object under the answer key); an id that was not offered; two ids in one short reply
(ambiguous, not a pick); a long paragraph with an id in it (prose, not an answer); an object with no
recognised key (`{"answer":"op-1"}` is the plan's answer field, not a card name).

Against the live gateway, the exact measured shape is now read as a decision:

```
[live-wire] card choice ok in 2827 ms: {"card": "op-1", "action": "find", "target": "cave resources"}
```

## 2. The plan reader believes the plan

`ActionParser` already survived prose, fences and a sentence in front of the object. It now also
descends once into an object-valued wrapper when the wrapper is the one carrying `actions`, so
`{"plan":{"actions":[...]}}`, `{"result":{...}}` and `{"response":{...}}` are plans, not silent
answers. A plan whose actions are right but whose `answer` is an object or whose `doing` is a word
keeps its actions: the extra fields are not the plan, and they are not allowed to drop it.

The actions themselves are validated exactly as before — an unknown verb, a missing coordinate, the
all-zero placeholder, the action cap. Tolerance about the wrapper never becomes tolerance about the
contents.

```
[live-wire] wrapped plan ok in 2288 ms: {"plan": {"answer": "waving hello", "actions": [{"action": "wave"}], "confidence": "high"}}
```

## 3. One deadline per purpose, and the numbers

`config/cobbie.json` now states four budgets and three retry counts. The old `read_timeout` and
`max_retries` are still written so a downgrade finds a number, but the new keys govern:

| key | default | retry | local floor | what it protects |
| --- | --- | --- | --- | --- |
| `connect_timeout` | **5 s** | — | — | a dead socket is not a wait |
| `choice_timeout` | **20 s** | **1** | none | a tiny answer and a shortlist; the live 550B prompt measured 11.8 s |
| `chat_timeout` | **30 s** | **1** | 120 s | a short, user-visible reply |
| `plan_timeout` | **60 s** | **1** | 120 s | a plan may legitimately take longer |

`choice_retries`, `chat_retries` and `plan_retries` are separate. A pre-0.144.0 file that has only
`read_timeout` maps it to `plan_timeout` (the longest of the three) rather than ignoring it; the
hosted 150 s that shipped before therefore stays a plan budget until it is edited, and never applies
to a choice. A local provider keeps the 120 s floor on chat and plan because its first request
includes a model load; a choice keeps its short deadline even locally — a cold card choice that
misses it becomes WAIT, the model is loaded by the time the next cycle asks, and the alternative is
the 120 s blocking this release removes.

A timed-out choice falls back to **WAIT** immediately — the assessor must never pick the winner — and
the decision line names the budget that expired:

```
[opportunity] offered [op-1(mine) op-2(build)] -> wait ("the choice request failed: timeout: choice 1s budget expired") [fallback_rejected]
```

In the in-game gate the stub answers after 6 s, the choice budgets are 1 s with one retry, and the
fallback lands in **2,410 ms**; the measured line is quoted in Evidence below. The default 20 s budget
has the live gateway's 11.8 s worst measured prompt inside it with 8 s of headroom, and a timeout
costs 20 s, not the plan's 60.

`ollama_keep_alive` (default `30m`) is sent on every Ollama request, so the local model is not
unloaded after Ollama's five-minute default.

## 4. The disk, measured rather than argued

Instrumentation: `metrics/DiskIO` counts bytes and calls for the mod's own persistence — config,
conversation memory, operational memory, skills, metrics log. A message's delta is the mod's
contribution, not the game's texture and chunk traffic.

| | before (local `lfm2.5:8b`, after idle) | after (gateway) |
| --- | --- | --- |
| mod file reads for the message | 0 B (the mod never loaded the model) | **0 B** across two live calls |
| model weights read | **5,155 MB** (`llama-server.exe` process counter) | 0 B local — the weights are hosted |
| gateway process read/write | — | **0.0 KB / 0.4 KB** per request |
| wall time for that message | **34.5 s** cold load, then the answer | **2.8 s** card choice, **2.3 s** wrapped plan |
| per-message writes | memory JSON (~5 KB) | **3.8 KB** in game (memory + metrics) |

The 5,155 MB is what one cold request reads; the file is 5.16 GB on disk. The fix is not that the
read got faster — it is that the message path no longer has a multi-gigabyte file in it, and the local
path that did have one now keeps the model resident.

## Evidence

`./gradlew cleanTest test` (whole unit tier):

```
668 tests, 9 skipped, 0 failed
```

The nine skips are the opt-in live classes (the six that were already there plus the three new live
wire checks). Run alone with `-Dcobbie.live=1`:

```
[live-wire] card choice ok in 2827 ms: {"card": "op-1", "action": "find", "target": "cave resources"}
[live-wire] wrapped plan ok in 2288 ms: {"plan": {"answer": "waving hello", "actions": [{"action": "wave"}], "confidence": "high"}}
[live-wire] mod disk across two live requests: read=0 B, wrote=0 B
3 tests, 0 skipped, 0 failed
```

New without a game: `ChoiceReaderTest` (every accepted key, the embedded id, the bare id, WAIT in
words, and one rejection per shape above), the four nested-plan lines in `ActionParserTest`, three
per-purpose budget tests in `LlmClientTest` (a 1 s choice times out while a 5 s plan on the same
server succeeds; a choice retries once at its own count), and the config arithmetic in
`CobbieConfigTest`.

In game: `./gradlew runClientGameTest -PcobbieTests=CobbieWireTest --no-build-cache --rerun-tasks`
with the live gateway in `config/cobbie.json`:

```
[wire] card choice ok: raw={"card": "op-1", "action": "find", "target": "cave resources"} -> op-1
[wire] wrapped plan ok: raw={"plan": {"answer": "waving hello", "actions": [{"action": "wave"}], "confidence": "high"}} -> wave ("waving hello")
[wire] timeout fallback ok: 2410 ms, line="offered [op-1(mine) op-2(build)] -> wait (the choice request failed: timeout: choice 1s budget expired) [fallback_rejected]"
[wire] disk across one message (6464 ms): mod read=0 B (0 reads), mod wrote=3.8 KB (6 writes)
[wire] disk across the same message: whole JVM read=0 MB, wrote=1 MB (process counters)
[gametest] summary: 1 passed, 0 failed of 1 - {CobbieWireTest=ok}
```

The classes this change can reach, run in one client:

```
[gametest] summary: 3 passed, 0 failed of 3 — {CobbiePlanTest=ok, CobbieChatTest=ok, CobbieDangerDecisionTest=ok}
```

`CobbieChatTest` is the end-to-end live gateway reply through the new plan/chat budgets. `CobbiePlanTest`
is the plan runner. `CobbieDangerDecisionTest`'s scripted half passed; its live half skipped itself
because its warm-up probe sends an Ollama-shaped `/api/generate` to an OpenAI-compatible gateway and got
HTTP 400 — a pre-existing test probe, not a reader failure, and named here rather than counted as green.


## What this does not do

- **It does not change the provider, the prompt's content, the verbs, multiplayer or voice.** The
  prompt still asks for `{"choice":"<id or WAIT>"}`; the reader simply no longer calls a correct
  answer wrong when the model uses another word for the same field.
- **It does not retry a chat or a plan timeout.** Only a choice gets its own retry; a user-visible
  reply that has already been waited for twice should fail honestly, and a plan budget is long
  enough on its own.
- **It does not make the first local message after a 30-minute idle free.** That one still loads the
  model. The measurement above is that load; the change is that it no longer happens after every
  five-minute gap.
- **The fallback is WAIT, not a deterministic card.** The assessor may offer a shortlist; it must
  never pick the winner. A timeout resumes the cycle on its next cadence instead of spending the
  model's authority on a guess.
