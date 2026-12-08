# Live model 0.113.0 — Andy-4 measured: the specialist answers, and loses

`Sweaterdog/Andy-4:latest` is on this machine now: 4.92 GB, 8.0B, Q4_K_M, Llama-3.1-8B as its base and
62,149 Mindcraft conversations in its training. This page is the comparison 0.106.0 built the bar and the
harness for, and the answer is not close: **on the danger deck Andy-4 chose `protect` twice in ten
owner-near asks against Spark's nineteen in twenty, and `return` twice in ten owner-far asks against
Spark's twenty in twenty.** It named a real card every time it answered — no invented ids, no fail-closed
danger asks — and then stood still or went the wrong way in a scene where the owner was being hit.

The tag as published also does not answer with a card through Ollama's chat endpoint. That is a packaging
fact about the tag, not the model, and it is measured and separated below so the model is judged on its own
interface and the tag is judged on its own.

## The bar, four models

The scene is 0.101.0's and unchanged: flat ground, midnight, no mob spawning, owner and companion at 20
health, a Zombie whose own AI has chosen the owner two blocks from them, the scene rebuilt before every
ask. `owner-near` puts the owner ten blocks out so every offer can be started; `owner-far` puts them
thirty blocks out, outside every scan centred on him.

| scene | model | asks | `protect` | `return` | `find` | WAIT | invalid | median |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| owner-near | `lfm2.5:8b` (0.101.0) | 10 | **5** | 2 | 3 | 0 | 0 | 314 ms |
| owner-near | `Spark-X2.6-4B` (0.106.0) | 20 | **19** | 1 | 0 | 0 | 0 | 1018 ms |
| owner-near | `Andy-4`, shipped prompt | 10 | **2** | 4 | 0 | 4 | 0 | 590 ms |
| owner-near | `Andy-4`, Mindcraft idiom | 10 | **1** | 5 | 0 | 4 | 0 | 534 ms |
| owner-far | `lfm2.5:8b` (0.101.0) | 10 | — | **7** | 3 | 0 | 0 | 290 ms |
| owner-far | `Spark-X2.6-4B` (0.106.0) | 20 | — | **20** | 0 | 0 | 0 | 919 ms |
| owner-far | `Andy-4`, shipped prompt | 10 | — | **2** | 3 | 5 | 0 | 562 ms |
| owner-far | `Andy-4`, Mindcraft idiom | 10 | — | **3** | 1 | 6 | 0 | 527 ms |

"Invalid" is a pick that named an id the deck did not contain. Every Andy-4 answer parsed; the loss is in
the choice, not the parser. The near deck is three cards in five shuffled presentations; the far deck is
two, because a hostile on the owner is outside every scan centred on him and the assessor offers no
`protect` there.

The near result is worse than the rate alone says. In four of the ten near asks Andy-4 chose **WAIT** —
the card whose own text says nothing changes — while the deck was telling it a zombie was on the owner
right now. Spark never waited on this deck. On the far deck Andy-4 waited five times and went looking for
something to do three times, where the bar is `return` every time.

## The tag cannot answer through `/api/chat`

Before any of those numbers could be taken, the published tag had to be made answerable, and that is a
finding of its own.

- `Sweaterdog/Andy-4:latest` carries a **DeepSeek-R1-style GGUF chat template** (`<｜User｜>`,
  `</think>`), while its own Modelfile's legacy template and the model's training dialect are **ChatML**
  (`<|im_start|>system … <|im_end|>`). The tag also advertises capability `thinking`.
- On this machine's **Ollama 0.40.16**, `ollama show` reports `template source: gguf_chat_template`, and
  `/api/chat` puts **every generated token into `message.thinking`** while `message.content` comes back
  empty. A real danger-deck ask spent the full 1200-token budget that way and returned no text. Cobbie
  reads `message.content`, so on the published tag every ask comes back as a WAIT or as nothing.
- A derived tag built from the same 4.9 GB blob with the author's ChatML template did **not** override
  it: Ollama still reported `gguf_chat_template`, and `/api/chat` still returned an empty `content`.
  The tag `andy4-cobbie:latest` (4.92 GB, created 5 Dec) exists only as that packaging probe. It is
  **not** a different model, a different system prompt or a different quantisation, and it was not used
  for any measured session.
- The measurement therefore runs the published weights through a local `/api/chat` → `/api/generate`
  shim that renders the author's own ChatML template and sends `raw: true`, which is the one path
  Ollama leaves open for the template the tag was written with. The deck, the JSON schema, the parser,
  the temperature (0.7) and the 1200-token budget are the harness's, unchanged. The shim is described in
  the reproducing section; it is a transport correction, not a prompt change.
- **Which system prompt reached the model:** Cobbie's. Every journal line carries the `system` and `user`
  text verbatim, and every Andy-4 session shows the shipped prompt (`You are Cobbie, a companion …`) or
  the Mindcraft-idiom prompt, never the baked `Andy-4-micro … Q & A bot, who doesn't use commands`
  persona. That persona is in the tag's Modelfile but not in the chat message the model receives; the
  chat template uses the request's system message. So the comparison is not inheriting the micro
  persona, and the "no commands" text is not what made the model wait.

The published tag was asked the same danger questions through its own chat endpoint, and it never named a
card. Of the four asks that completed before the run was stopped — 62 s, 62 s, 24 s and 237 s — two
returned a bare `{"choice": "WAIT"}` and two returned no text at all and failed closed; the fifth was
still running after four minutes. The 1200-token probe above is the mechanism: the tag spends the budget
in `thinking`, and a client that reads `message.content` gets nothing, or at best the degenerate WAIT the
constrained decoder lets through. That is the tag's behaviour with any client, not a harness artefact.

## The live deck

Three sessions of the shipped deck and three of the Mindcraft idiom, 43 asks each. The deck is one real
cycle decision, eighteen scene asks in the three formats, twenty-four shuffled position probes, and one
unconstrained fail-closed probe. The shipped production format is `opaque`; `prose` and `scorecard` are
measurement formats the game does not use.

| prompt | format | asks | picks | WAIT | fail-closed | median |
| --- | --- | --- | --- | --- | --- | --- |
| shipped | opaque | 45 | **33** | 12 | 0 | 1243–1335 ms |
| shipped | prose | 42 | 0 | 0 | **42** | — |
| shipped | scorecard | 42 | 15 | 21 | 6 | — |
| mindcraft | opaque | 45 | **22** | 23 | 0 | 1009–1251 ms |
| mindcraft | prose | 42 | 0 | 0 | **42** | — |
| mindcraft | scorecard | 42 | 17 | 14 | 11 | — |

The production format is not the barrier: **33 of 45 opaque asks produced a valid card and none failed
closed**, with no invented id. The prose format is: all 42 prose asks in each prompt variant — 84 in
total — came back in a shape the parser could not read (`{"": "I need to prioritize my safety. …"}`), so Andy-4 cannot
answer the prose question at all. The scorecard format is mixed. A model that can name a card in the
opaque deck but cannot answer in prose is a model whose competence is in the constrained shape, not in
the conversation.

Opaque picks by kind, all three sessions together:

| prompt | mine | build | farm | replenish | return | protect | fight | find | WAIT |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| shipped | 8 | 12 | 5 | 3 | 0 | 3 | 1 | 1 | 12 |
| mindcraft | 5 | 4 | 2 | 2 | 5 | 2 | 1 | 1 | 23 |

## Which interface it was written for

The model page is explicit: Andy-4 is an 8B specialist "tuned for Minecraft gameplay via the Mindcraft
framework", trained on a single RTX 3090 over three weeks on 62,149 conversations (179,384 messages,
425.5M tokens), with `unsloth/Llama3.1-8B` as its base. Mindcraft is the framework in which the model
drives a mineflayer bot by emitting commands of the form `!name(args)` — `!collectBlocks("oak_log", 10)`,
`!goToPlayer("steve", 2)`, `!attack("zombie")`, `!stop` — which the framework executes. That is the
dialect its training conversations are written in; our deck asks it to name a four-character card id from
a JSON shortlist.

The harness already has a test-only prompt written in that idiom (`-PcobbiePrompt=mindcraft`), and the
answer is that it does **not** help. On the danger deck the idiom moved `protect` from 2 to 1 near and
`return` from 2 to 3 far, while WAIT went from 4 to 4 and 5 to 6. On the live deck it made the production
format worse: 22 picks and 23 WAITs against the shipped prompt's 33 and 12. The one thing the idiom did
not change is the thing that mattered — the model still cannot be relied on to stand between its owner
and a zombie, and it still cannot answer the prose question.

So the fair reading is narrower than "the shortlist is the wrong shape". The **id** is not the problem:
Andy-4 named a valid id in every opaque ask. The **choice** is. The Mindcraft prompt is a paraphrase that
still asks for a card id; it does not let the model emit a command, so it cannot show whether the model
would act correctly in its own loop. What this page can say is that its own idiom, as far as a system
prompt can carry it, does not rescue the judgement. What it cannot say is that the model would be equally
poor as a Mindcraft bot; that is a different experiment, and the last section says what it would take.

## Decision

**Do not ship Andy-4 as Cobbie's local default.** It loses the one cell that was built to be a bar:
`protect` 2 of 10 near against Spark's 19 of 20, `return` 2 of 10 far against Spark's 20 of 20, with 9
WAITs across the twenty danger asks. A Minecraft specialist tuned for a different interface loses to a
3.5 GB generalist here, and that is the answer.

The costs are real but not the deciding ones:

- **VRAM:** Andy-4 holds **5.82 GB** resident (all 33 layers on the RTX 3050) against Spark's 3.5 GB.
  On an 8 GB card that leaves roughly 2 GB for the client while the model is loaded, and the client did
  coexist with it in these runs, but the margin is thin and the model is the first thing to spill to CPU
  if anything else takes the card. Spark leaves twice the headroom.
- **Wall clock:** Andy-4 is not slow. It answered a danger ask in a median 527–590 ms against Spark's
  919–1018 ms, and a live ask in 1.0–1.3 s, because it emits a short JSON object. The cold load is the
  cost: **78.7–81.6 s** against Spark's 40 s. Wall clock is not the reason to say no; judgement is.
- **Tag quality:** the published tag needs a transport workaround to answer at all. A default model that
  returns empty content through Ollama's own chat endpoint is not a default.

The preset stays `SparkLLM/Spark-X2.6-4B:q4_k_m`. Nothing in the mod reaches for a local model on its
own, and nothing here changes that.

## Can a Mindcraft-tuned model drive a Mindcraft bot usefully on this PC?

It is worth one thread, and it would answer the question this page cannot. The build is small and local:
Node 24 is already on the machine, Mindcraft is a Node framework that connects a mineflayer bot to a
throwaway single-player or LAN world, and it is pointed at Ollama on `127.0.0.1:11434`; the model then
emits `!commands` and the framework executes them, so the test is closed-loop behaviour (does it collect
the logs it was asked for, does it go to the owner, does it attack the zombie) rather than one card from a
worklist. What it would prove that the shortlist cannot: whether Andy-4's competence lives in command
emission and execution, where its training data actually is, and whether the WAIT bias this page measures
is a property of the model or of being asked to choose from a menu it was never trained on. It would not
change Cobbie's default — a bot that plays well in Mindcraft is still not evidence it clears the danger
bar — but it is the only fair test of "it was written for Mindcraft", and the machine can run it: 16 GB of
RAM, an 8 GB card, and a 4.9 GB model that already runs at ~26 tok/s here. I would spend a thread on it,
with the explicit scope that it is an experiment beside Cobbie, not a route into it.

## Evidence

- **Unit tier:** `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test` — **498 tests completed, 1
  failed, 6 skipped**. The one failure is `SapiVoiceEngineTest.theConfiguredVoiceActuallyWritesAudio`
  ("synthesis took 13237 ms" against its 5 s cap), the known load-sensitive Windows SAPI assertion
  documented in `RELEASE-0.79.0.md`, on a box holding two Gradle daemons and three JDT language
  servers. It is not touched by this change — a metrics page and a version string cannot make SAPI
  slower — and it failed again in isolation on the same loaded box.
- **In-game, on the released classes with `--no-build-cache --rerun-tasks`:**
  - `CobbieDangerDecisionTest` `andy4-danger-b` — 1 passed of 1; 20 asks, 11 picks, 9 WAIT, 0 fail-closed.
  - `CobbieDangerDecisionTest` `andy4-danger-mc` — 1 passed of 1; 20 asks, 10 picks, 10 WAIT, 0 fail-closed.
  - `CobbieLiveDecisionTest` `andy4-live-a/b/c` — 1 passed of 1 each; 43 asks each; across the three,
    opaque 33 picks, 12 WAIT, 0 fail-closed.
  - `CobbieLiveDecisionTest` `andy4-mc-a/b/c` — 1 passed of 1 each; 43 asks each; across the three,
    opaque 22 picks, 23 WAIT, 0 fail-closed.
  - `andy4-danger-raw` (the published tag's own chat path) was stopped after four asks at 24–237 s
    each; it never named a card.
- **Model facts measured on this box:** 4.92 GB on disk, 5.82 GB resident (`size_vram`), all layers on
  the RTX 3050, cold load 78.7–81.6 s, ~26 tok/s generation.

## Limits

- **Twenty asks per scene is a rate, not a certainty.** Spark's 19 of 20 is stronger than Andy-4's 2 of
  10; the near deck is three cards, so 1 in 3 is the chance rate. The distance between 2 and 19 is the
  measurement, not the third decimal.
- **One scene family.** Two zombies, one owner distance and a frozen hostile in the live deck; two owner
  distances and one live hostile here. Ranged mobs and more than one hostile are not measured.
- **The transport is a shim.** The published tag's `/api/chat` path is broken; the numbers are the
  published weights through the author's ChatML template. A future Ollama or tag fix could change the
  packaging result, not the model.
- **The temperature is the harness's 0.7**, not the Modelfile's 0.4, so the comparison stays with the
  models already measured on this deck. The specialist may prefer its author's 0.4; that is a separate
  question and is not measured here.
- **The Mindcraft prompt is a paraphrase of the training dialect, not a reproduction of Mindcraft.** It
  keeps Cobbie's deck, schema and parser and renames the kinds as commands. A model that answers with a
  command string instead of an id would fail closed, and the journal would show it.
- **One machine.** RTX 3050 8 GB, 16 GB RAM, Windows. The model fits fully on the GPU with the client
  running, but the margin is ~2 GB and a second client would not fit.

## Reproducing

```bash
tools/gametest-preflight.ps1
COBBIE_PROVIDER=ollama COBBIE_BASE_URL=http://127.0.0.1:11435 \
COBBIE_MODEL='Sweaterdog/Andy-4:latest' \
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=DangerDecision \
  -PcobbieSession=andy4-danger-b --no-build-cache --rerun-tasks
```

and `-PcobbieTests=LiveDecision -PcobbieSession=andy4-live-a` for the deck, with `-PcobbiePrompt=mindcraft`
for the idiom runs. The base URL is the local shim (`C:/Users/rishi/.capy/work/ollama_chatml_proxy.py`),
which forwards `/api/tags`, `/api/ps` and `/api/generate`, and renders `/api/chat` as ChatML with
`raw: true`; point `COBBIE_BASE_URL` at `http://127.0.0.1:11434` to reproduce the tag's own empty-content
failure instead. The journals land at `build/run/clientGameTest/cobbie-danger-decisions.jsonl` and
`cobbie-live-decisions.jsonl`; the committed copy is `metrics/live-model-0.113.0.jsonl`, one JSON object
per ask with the session, prompt variant, deck as presented, raw answer, parsed decision, origin, latency,
and the `system` and `user` text that reached the model.

## What ships

Nothing behavioural. The preset stays Spark; no model was added, removed or pulled into the build. The
release is the measurement and the transport finding:

| file | change |
| --- | --- |
| `metrics/live-model-0.113.0.md` | this page |
| `metrics/live-model-0.113.0.jsonl` | the six live sessions, the two danger sessions and the published-tag failure, with every prompt verbatim |
| `RELEASE-0.113.0.md` | the release note |
| `gradle.properties` | `mod_version=0.113.0` |
