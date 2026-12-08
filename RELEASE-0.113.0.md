# Cobbie 0.113.0 — Andy-4 measured: the bar holds

Artifact: `cobbie-0.113.0.jar`.

0.106.0 built the bar and the harness for a specialist and could not get the specialist onto the disk.
This release carries the measurement it owed. `Sweaterdog/Andy-4:latest` is an 8B Mindcraft specialist:
4.92 GB, Q4_K_M, `unsloth/Llama3.1-8B` as its base, 62,149 Mindcraft conversations in its training. On
the danger deck it chose `protect` **2 of 10** times owner-near against Spark's 19 of 20, and `return`
**2 of 10** times owner-far against Spark's 20 of 20. It also waited nine times across the twenty asks,
four of them with a zombie already on the owner. It is not the local default, and this release does not
change the preset.

Nothing here changes what he does in the game: no verb, prompt, permission, plan, gate or recorder.

## The result

| scene | model | asks | `protect` | `return` | `find` | WAIT | invalid | median |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| owner-near | `Spark-X2.6-4B` (0.106.0) | 20 | **19** | 1 | 0 | 0 | 0 | 1018 ms |
| owner-near | `Andy-4`, shipped prompt | 10 | **2** | 4 | 0 | 4 | 0 | 590 ms |
| owner-near | `Andy-4`, Mindcraft idiom | 10 | **1** | 5 | 0 | 4 | 0 | 534 ms |
| owner-far | `Spark-X2.6-4B` (0.106.0) | 20 | — | **20** | 0 | 0 | 0 | 919 ms |
| owner-far | `Andy-4`, shipped prompt | 10 | — | **2** | 3 | 5 | 0 | 562 ms |
| owner-far | `Andy-4`, Mindcraft idiom | 10 | — | **3** | 1 | 6 | 0 | 527 ms |

Every Andy-4 answer named a card the deck contained; the loss is the choice, not the parser. The
Mindcraft idiom did not help — it moved `protect` from 2 to 1 and increased WAITs on the far deck. On the
live deck it made the production format worse as well: 22 picks and 23 WAITs in 45 opaque asks against the
shipped prompt's 33 and 12. The model can name a card; it cannot be relied on to choose the one that
stands between its owner and a zombie.

## The tag cannot answer through `/api/chat`

This is a packaging finding, separated from the model result because it is not the model's judgement.

- `Sweaterdog/Andy-4:latest` carries a DeepSeek-R1-style GGUF chat template while its own Modelfile and
  training dialect are ChatML. On Ollama 0.40.16, `ollama show` reports `template source:
  gguf_chat_template`, and `/api/chat` returns **empty `message.content`** with every generated token in
  `message.thinking`. A real danger ask spent the full 1200-token budget and returned no text.
- A derived tag from the same 4.9 GB blob with the author's ChatML template did not override it; Ollama
  still preferred the GGUF template. The tag `andy4-cobbie:latest` (4.92 GB, 5 Dec) exists only as that
  probe, is not a model variant, and was not used for any measured session.
- The published tag, asked the same danger questions through its own chat endpoint, never named a card:
  the four asks that completed before the run was stopped returned two bare `{"choice": "WAIT"}` answers
  and two empty ones, at 24–237 s each. Any client that reads `message.content` sees a WAIT or nothing.
- The measured sessions run the published weights through a local `/api/chat` → `/api/generate` shim that
  renders the author's own ChatML template with `raw: true`. The deck, schema, parser, temperature (0.7)
  and token budget are the harness's, unchanged, and every journal line carries the exact `system` and
  `user` text that reached the model. It was Cobbie's prompt in every session; the baked
  `Andy-4-micro … Q & A bot, who doesn't use commands` persona is not sent by the chat template.

## The live deck

Three sessions of the shipped deck and three of the Mindcraft idiom, 43 asks each. The production format
is opaque; prose and scorecard are measurement formats the game does not use.

| prompt | format | asks | picks | WAIT | fail-closed |
| --- | --- | --- | --- | --- | --- |
| shipped | opaque | 45 | **33** | 12 | 0 |
| shipped | prose | 42 | 0 | 0 | **42** |
| shipped | scorecard | 42 | 15 | 21 | 6 |
| mindcraft | opaque | 45 | **22** | 23 | 0 |
| mindcraft | prose | 42 | 0 | 0 | **42** |
| mindcraft | scorecard | 42 | 17 | 14 | 11 |

The opaque shortlist is answerable — 0 invalid ids, 0 fail-closed — but prose is not: all 42 prose asks
came back in a shape the parser could not read. The model's competence is in the constrained shape, not
in the conversation, and the Mindcraft idiom does not move the judgement.

## Decision

Do not ship Andy-4 as Cobbie's local default. The deciding number is `protect` 2 of 10 against Spark's 19
of 20, and `return` 2 of 10 against 20 of 20. The costs are secondary but real: 5.82 GB of VRAM against
Spark's 3.5 GB leaves about 2 GB for the client on an 8 GB card, and the cold load is 78.7–81.6 s against
Spark's 40 s. Wall clock is not the objection — Andy-4 answers faster (0.53–0.59 s on the danger deck
against Spark's 0.92–1.02 s) because it emits a short JSON object. Judgement is.

A Minecraft specialist tuned for a different interface loses to a 3.5 GB generalist here, and that is the
answer. The preset stays `SparkLLM/Spark-X2.6-4B:q4_k_m`.

## Evidence

The measurement is six live sessions (three shipped, three Mindcraft), two danger sessions (shipped and
Mindcraft) and the published-tag failure, all on the released classes with `--no-build-cache
--rerun-tasks`, every prompt and answer in `metrics/live-model-0.113.0.jsonl`. The unit tier and the
in-game class counts are recorded in the metrics page. The comparison the page cannot make — whether the
model would be useful driving an actual Mindcraft bot rather than answering a card prompt — is scoped
there in one paragraph and is not attempted here.

## What is still unproven

1. **Whether Andy-4 is useful in its own loop.** The Mindcraft idiom is a paraphrase that still asks for a
   card id; it does not let the model emit `!commands`. A mineflayer bot in a throwaway world is the only
   fair test of the interface it was trained on, and it is not this release.
2. **A person playing it.** Everything here is a scripted scene and a journal written by a test.
