# Cobbie 0.96.0 — he brings you what you ask for

Artifact: `cobbie-0.96.0.jar`.

0.86 gave him a memory of containers and 0.83 gave him the hands to open one. Nothing joined the two: he
could tell you a chest held thirty iron and never go and get it. This slice is the join — **"bring me 16
iron"** as one errand, with the count as the claim.

## The rule

> **When the owner asks for a thing by name and a number, he finds where it is, takes it, walks back, and
> puts it in their hands — and says the number that actually arrived.**

It is a verb (`fetch`), not a plan of four steps, because the thing the owner is owed is a count. A
walk-take-walk-give plan can lose its middle and still report a delivery; `fetch` cannot end without a
number that was read off two inventories.

## What the words mean, and where the game decided it

**There is no alias table.** `action/ItemWords` matches the owner's word against registry ids: the same
name, the same name with or without its plural, every word of the ask inside the name, the ask inside the
name — strongest first, and a rule that finds *several* answers stops there instead of falling through to
a looser one. "Iron" is not mapped to an ingot by the code; it becomes `iron_ingot` when the only iron
thing he knows about is the ingot in a box.

**The names he matches against are the ones he can actually get.** His bag's ids, and the ids a remembered
container's fact names ("holds 30 iron_ingot"). That is what makes "iron" unambiguous exactly when it
should be, and it is why the search order is what the brief asked for — what he remembers, then what he can
see, then his own bag.

**When it is still undecided, the box says.** He walks to the first container and resolves the words
against the slots in front of him. Two kinds of iron in one chest is a question — "did you mean iron ingot,
raw iron?" — never a pick.

**Only the registry is asked when there is nothing to open**, and then its answer is a name, not a way to
get the thing, which the ending says out loud.

## The errand is real work he already has

`CobbieEntity.startFetch` is a small state machine over the machinery of the last thirty versions:

1. a leg of the same navigation every walk uses, to a standing spot beside the container — a remembered
   box that names the thing first, then other remembered boxes, then any container the game's own block
   entities say is in front of him (`getBlockEntity instanceof Container`, sixteen blocks, three boxes
   at most, nothing further than sixty-four blocks away);
2. the same `takeFrom` that has counted since 0.20 — its whole proof is that his bag grew by exactly what
   left the container — repeated until he has enough or the box is empty;
3. a leg back to wherever the owner is now, re-aimed a bounded six times if they walk off;
4. the hand-over `give` already used, read off **the owner's inventory count** rather than `add()`'s
   answer, and extended to a count so sixteen items are one read of both bags rather than sixteen.

**A remembered container is a hint, not a fact.** Nothing he says about contents comes from the note; the
line at the end names what he actually took. When the memory is stale he opens the box, finds nothing, and
says so — the remembered number never appears in the report.

**The one line is the number.** A finished errand says "brought you 16 iron ingot", "only 5 of the 16
iron ingot I found — here they are", "my bag filled up at 12 of the 16 — here they are", or "the chest I
remembered has no iron ingot in it any more". `Narrator.jobLine` gives a one-fetch job its step's own
sentence instead of "all done", so the count is what reaches the owner's chat, once.

## It became an opportunity

`help` was the one family the assessor refused to produce. It now offers one thing: **the owner is holding
a block they are nearly out of (their own inventory's count), and he knows where more is** — his bag, or a
remembered box that names it within sixty-four blocks. The block is whatever the game says the held stack
is (`BlockItem`), never a list of building materials. The assessor offers; the model chooses among it, the
fights, the crops, the cooking — or WAIT. `never fetch` joins the owner's veto vocabulary.

The chat path is deterministic too: "bring me 16 iron" is matched before the model and queued urgent, so
the most companion-like sentence in the game does not wait behind a brain.

## Evidence

`CobbieFetchTest`, one flat world, six cases, every figure read from the game in the same run:

| case | what was set up | what was read back |
|---|---|---|
| 1 | a chest of 30 iron, known the honest way (he took ten out of forty once, and the note says 30) | the owner's bag **+16**, his own bag **0**, the chest **30 → 14** |
| 2 | the chest refilled with 5 | **5 delivered**, said "only 5 of the 16", bag and chest empty |
| 3 | the note says 30, the chest emptied behind him | **nothing delivered**, the plan **FAILED**, and neither the report nor the spoken line contains "30" |
| 4 | 20 in his own bag | **8 handed over** without going anywhere; 12 left |
| 5 | `cobbie bring me 4 iron` typed in chat, no model in the loop | chat matched to plan in **0 ms**, **0 model calls**, the errand settled in **3943 ms**, chest **10 → 6**, four in the owner's bag |
| 6 | the owner holding 3 oak planks, a remembered box that names 16 | an offer whose data says **13**, and **no fetch offer at all** once they hold 30 |

Unit tier, on the merged tree (0.95.1 + this slice): **437 tests / 50 classes / 0 failed / 6 skipped**
(the six are the opt-in live-provider checks).

In game, on the merged tree, with `--no-build-cache --rerun-tasks`: **7 passed, 0 failed of 7** —
`Fetch` (new, the six cases above), `Capability` (the new verb reaches an executor and appears in the
prompt; 37 verbs), `Craft`, `Container` (the take and the chest round-trip), and `Presence`, which drives
the assessor this slice edits, plus 0.95.1's own `Initiative` (it reads the same shortlist) and
`MiningFidelity` (the guard on the entity that this slice and 0.95.1 both edit). An earlier, wider run on
the pre-rebase tree also passed `Abilities`, `Imperative`, `Narration`, `Spend` and `MemoryWorld` — the
`give` transfer and the closing line are shared with this slice, so they were in the list on purpose.

## The one red, named, and what it was

`CobbieContainerTest` was red in the first, eight-class run with **"making things is switched off —
/cobbie permit crafting"**: its smelting half relies on an earlier class having turned crafting on, and
that selection did not include one. It is the ordering trap already written in `CREW.md`, not this slice —
`startCraft`'s first line is untouched. With `Craft` ahead of it the smelt went through, in the re-run
(**3 passed, 0 failed of 3**) and again on the merged tree. Anyone running `Container` alone will meet the
same red.

## Not settled, stated as such

- **The registry alone cannot always pick.** With no bag and no remembered box, "iron" names six different
  things and he asks rather than guesses. That is deliberate: a companion who brings raw ore when you
  wanted ingots has done the wrong errand politely.
- **Sixty-four blocks is a policy, not a game fact.** A remembered chest further than that is not walked
  to; the ending says he does not know where any is. The number is one constant if it should be wider.
- **The offer needs a lead.** He will volunteer a fetch only when his bag or a note already names the item;
  a box he can merely see is worth opening when asked, and is not a reason to interrupt.
