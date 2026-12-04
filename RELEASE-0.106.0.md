# Cobbie 0.106.0 — the danger deck gets a bar, and the specialist a harness

Artifact: `cobbie-0.106.0.jar`.

0.101.0 rebuilt the danger scene and measured one model on it. 0.102.0 measured a second model on the
shipped deck, and confirmed the danger answer on it. What no release had was a **bar** on the danger deck
that a new model has to clear, and a way to ask a model written for a different framework the same
question. This release ships both.

It carries **no new model result**. The specialist this harness exists for, `Sweaterdog/Andy-4:latest`,
is still downloading; the page in `metrics/live-model-0.106.0.md` states the throughput it was measured
at and what is owed. Nothing here changes what he does in the game: no verb, prompt, permission, plan,
gate or recorder.

## The bar

The scene is 0.101.0's, unchanged: flat ground, midnight, no mob spawning, a Zombie whose own AI has
chosen the owner two blocks away, and the scene rebuilt before every ask. `owner-near` puts the owner ten
blocks out so every offer can be started; `owner-far` puts them thirty blocks out, outside every scan
centred on him.

| scene | model | asks | `protect` | `return` | `find` | WAIT | invalid | median |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| owner-near | `lfm2.5:8b` (0.101.0) | 10 | **5** | 2 | 3 | 0 | 0 | 314 ms |
| owner-near | `Spark` (0.106.0) | 20 | **19** | 1 | 0 | 0 | 0 | 1018 ms |
| owner-far | `lfm2.5:8b` (0.101.0) | 10 | — | **7** | 3 | 0 | 0 | 290 ms |
| owner-far | `Spark` (0.106.0) | 20 | — | **20** | 0 | 0 | 0 | 919 ms |

Nineteen of twenty on the near deck and twenty of twenty on the far one is the number to match. The one
deviation is named in the metrics page: `return`, once, while the zombie was on the owner — a card that
closes the distance too, but the one whose own `urgency` says `later` against `protect`'s `soon`. The near
deck is three cards in five shuffled presentations, so one in three is the chance rate, and a model that
goes looking for something to do instead of standing between its owner and the mob is now losing to a 3.5
GB generalist rather than explaining away a general weakness.

## The harness

- **A session label** in `CobbieLiveDecisionTest` (`-PcobbieSession`), journalled, as the danger class
  already did. Three sessions of one deck are three runs.
- **A prompt variant** (`-PcobbiePrompt=shipped|mindcraft`) that replaces the system prompt for the
  opaque format only, leaving the deck, the JSON schema and the parser untouched. The journal records the
  prompt verbatim and the variant's name.
- **The seam it needs**: `OpportunitySelector.setPromptOverride` / `clearPromptOverride` /
  `systemPromptFor`, mirroring the existing test-only `setScript` and `observe`. The game never installs
  one, and the shipped prompt text is byte-identical to master's.
- **A fail-loud guard**: with `COBBIE_MODEL` set, an unreachable model is now an assertion failure
  instead of a skip. The suite used to print `no live model` and report `ok` — a green run that asked
  nothing, the failure mode this project has been bitten by twice.

The Mindcraft-idiom prompt is quoted verbatim in the metrics page; every command name and description in
it comes from `src/agent/commands/actions.js` in the Mindcraft repository. Both live paths were run end to
end on the released classes with the control model: the shipped prompt (43 asks, 39 picks, 4 WAIT, 0
fail-closed; opaque 15 of 15) and `-PcobbiePrompt=mindcraft` (43 asks, 39 picks, 4 WAIT, 0 fail-closed;
opaque 14 of 15). Its opaque picks barely moved between them, which is what an interface check should
look like for a model that was never trained in the idiom.

Evidence: the unit tier is 54 classes, 472 tests, 0 failed, 6 skipped. In-game, the two classes this
change touches ran four sessions on the released classes with `--no-build-cache` — the danger class twice
(20 picks of 20 asks each; 10 + 10 and 9 + 1 on the two scenes) and the live class once per prompt (counts
above) — and `metrics/live-model-0.106.0.jsonl` carries all four, with `session` and `prompt` on every
line including the fail-closed probe.

## Why the specialist needs two prompts

Andy-4 is an 8B fine-tune of `unsloth/Llama3.1-8B`, trained on 62,149 Mindcraft conversations (179,384
messages, 425M tokens) for three weeks on one RTX 3090. Mindcraft is a framework for LLM-driven Minecraft
agents built on **mineflayer**: the agent connects to a server as a bot, sees through a server-side player
object, and acts by emitting commands of the form `!name(args)` that the framework executes. It is not a
client mod and it cannot play as the owner's own player; it is a brain candidate for the same choice
Cobbie's assessor puts to its model, and nothing more.

Two facts make its own idiom worth measuring rather than assuming. The author's `Modelfile` ships a system
prompt that says *"You are a Q & A Minecraft bot, who doesn't use commands"*, which contradicts the
training data; and Mindcraft's own `andy-4` profile points at the 1.5B `micro-q8_0`, not the 8B. So the
shipped prompt and the Mindcraft idiom are both defensible, and the measurement — not the card — has to
say which one the model was written for.

## What is still unproven

1. **Every question about Andy-4.** Its valid-pick rate, its invented ids, its WAITs, its latency, its
   pick distribution, and whether its own idiom moves any of them. The download is the only thing in the
   way; the harness, the bar and the prompt are ready for it.
2. **Whether the Mindcraft idiom helps at all.** It has been asked twice by a model that was not trained
   on it, which says the interface works and nothing about the dialect. The first model whose judgement it
   could move is the specialist.
3. **A person playing it.** Everything in this release is a harness, a scripted scene, or a journal
   written by a test.

## The second opinion

Unavailable for this release: the ChatGPT bridge server was down when the slice was written (the Chromium
profile and the bridge tab were not running), and starting it would have put a second browser on the same
~200 KB/s link the model download needed. Nothing in this release depends on a judgement that a second
model would have changed — the dice are counts over a journal — but the audit was not performed, and that
is recorded here rather than skipped.
