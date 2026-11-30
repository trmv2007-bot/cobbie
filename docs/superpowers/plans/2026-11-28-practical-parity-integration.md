# Cobbie practical player parity integration plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver all non-structural practical player-parity work through four parallel tracks and five verified local releases, then consult ChatGPT about remaining gaps.

**Architecture:** Track agents work in isolated git worktrees and own disjoint new files/tests. The main thread alone integrates shared files, merges release branches into `master`, runs full verification, builds, installs, and records rollback points. Remote push is out of scope.

**Tech Stack:** Java 25, Fabric Loader 0.19.5, Fabric API 0.162.0+26.3, Minecraft 26.3, Gradle wrapper, JUnit 5, Fabric client gametests, Mixin where vanilla server control is missing.

**Spec:** `docs/superpowers/specs/2026-11-28-practical-parity-design.md`

## Global Constraints

- Baseline: `master` at `1f14873` (`Plan Cobbie practical player parity`), with 0.90.0 already committed.
- Minecraft `26.3`; Java `25`; use `JAVA_HOME=C:/Users/rishi/jdk25` for every Gradle command.
- Never edit Gradle wrapper files.
- No remote push, publication, paid model call, or KeyPool credential change.
- Every success requires world/body evidence; a narrated or intermediate success is not enough.
- Shared files are integrated by the main thread only: `CobbieEntity.java`, `ActionIntent.java`, `ActionVocabulary.java`, `CobbieGameTests.java`, `build.gradle`, `fabric.mod.json`, `gradle.properties`.
- Structural player-only features, multiplayer, and voice remain out of scope.
- Full suite may retain only the two known brain-gated failures (`CobbieSmokeTest`, `CobbieChatTest`) when no brain is configured.
- Builds are installed after successful verification; outgoing jars are parked, never deleted.

---

### Task 1: Create isolated track worktrees

**Files:**

- Create worktrees under `C:/Users/rishi/Agent/cobbie-worktrees/`.
- Branches: `parity/track-a-mining`, `parity/track-a-ranged`, `parity/track-b-vehicles`, `parity/track-c-survival`, `parity/track-d-lifecycle`.

**Interfaces:**

- Consumes: clean `master` at `1f14873`.
- Produces: five independent working directories, one per implementation branch.

- [ ] **Step 1: Verify the baseline and parent directory**

```bash
cd /c/Users/rishi/Agent/cobbie
git status --short
git rev-parse --short HEAD
ls -ld /c/Users/rishi/Agent
```

Expected: clean tree, `1f14873`, and the Agent directory exists.

- [ ] **Step 2: Create the worktree parent and branches**

```bash
mkdir -p /c/Users/rishi/Agent/cobbie-worktrees
cd /c/Users/rishi/Agent/cobbie
git worktree add -b parity/track-a-mining /c/Users/rishi/Agent/cobbie-worktrees/track-a-mining master
git worktree add -b parity/track-a-ranged /c/Users/rishi/Agent/cobbie-worktrees/track-a-ranged master
git worktree add -b parity/track-b-vehicles /c/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles master
git worktree add -b parity/track-c-survival /c/Users/rishi/Agent/cobbie-worktrees/track-c-survival master
git worktree add -b parity/track-d-lifecycle /c/Users/rishi/Agent/cobbie-worktrees/track-d-lifecycle master
git worktree list
```

- [ ] **Step 3: Commit the worktree ledger**

Create `docs/superpowers/plans/2026-11-28-worktrees.md` with the five paths, branches, and baseline hash, then:

```bash
cd /c/Users/rishi/Agent/cobbie
git add docs/superpowers/plans/2026-11-28-worktrees.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Track practical parity worktrees"
```

### Task 2: Execute Track A — mining and ranged

**Files:**

- Plan: `docs/superpowers/plans/2026-11-28-track-a-hands-ranged.md`
- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-a-mining`
- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-a-ranged`

**Interfaces:**

- Consumes: Task 1 worktrees and the Track A plan.
- Produces: `parity/track-a-mining` and `parity/track-a-ranged`, each with focused tests green and a read diff.

- [ ] **Step 1: Dispatch the mining implementer**

Use a fresh general-purpose subagent with the Track A plan, restricted to the mining worktree. Require TDD, focused gametests, no shared-file integration, and a concise diff receipt.

- [ ] **Step 2: Review the mining result**

Read the actual diff and test output. Reject missing cancellation reset, missing crack/timing evidence, creative instant-break behavior, or durability charged before completion.

- [ ] **Step 3: Dispatch the ranged implementer**

Use a second fresh subagent in the ranged worktree after the continuous-use interfaces in the Track A plan are stable. Require charge/release, ammunition, cooldown, aim, owner reconciliation, and no FakePlayer state leak.

- [ ] **Step 4: Review the ranged result**

Read the actual diff and test output. Reject success based only on stack shrink, missing projectile/body evidence, or a FakePlayer owner that never reaches the world.

### Task 3: Execute Track B — vehicles

**Files:**

- Plan: `docs/superpowers/plans/2026-11-28-track-b-vehicles.md`
- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-b-vehicles`

**Interfaces:**

- Consumes: Task 1 worktree and the Track B plan.
- Produces: `parity/track-b-vehicles` with server-authoritative boat/minecart control and focused tests.

- [ ] **Step 1: Dispatch the vehicle implementer**

Use a fresh general-purpose subagent restricted to the vehicle worktree. Require the minimal mixin/config work described by the plan, no teleport-based movement, and no change to player-controlled vehicles.

- [ ] **Step 2: Review the vehicle result**

Read the mixin config, injection target, actual diff, and gametest output. Reject client-only `setInput`, fake movement, or a mixin that changes vanilla player behavior.

### Task 4: Execute Track C — survival

**Files:**

- Plan: `docs/superpowers/plans/2026-11-28-track-c-survival.md`
- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-c-survival`

**Interfaces:**

- Consumes: Task 1 worktree and the Track C plan.
- Produces: `parity/track-c-survival` with mending, material repair, and cook-chain tests.

- [ ] **Step 1: Dispatch the survival implementer**

Use a fresh general-purpose subagent restricted to the survival worktree. Require XP remainder proof, exact material consumption, raw-food auto-eat control, and a real kill → raw → cook → eat gametest.

- [ ] **Step 2: Review the survival result**

Read the actual diff and test output. Reject invented repair costs, lost XP, duplicated food, or a cook chain that only smelts pre-placed cooked items.

### Task 5: Execute Track D — lifecycle and evidence

**Files:**

- Plans: `docs/superpowers/plans/2026-11-28-track-d1-respawn.md` and `docs/superpowers/plans/2026-11-28-track-d2-evidence-narration.md`
- Worktree: `C:/Users/rishi/Agent/cobbie-worktrees/track-d-lifecycle`

**Interfaces:**

- Consumes: Task 1 worktree and the two Track D plans.
- Produces: `parity/track-d-lifecycle` with duplication-safe respawn, proof-gap, placement, and narration tests.

- [ ] **Step 1: Dispatch the respawn implementer**

Use a fresh general-purpose subagent restricted to the lifecycle worktree and D1 plan. Require same owner/name/XP, exactly one return, and no item duplication.

- [ ] **Step 2: Review the respawn result**

Read the actual diff and test output. Reject duplicate bag/entity restoration or a respawn that changes identity/progression.

- [ ] **Step 3: Dispatch the evidence/narration implementer**

After D1 review, use a fresh subagent with D2. Require direct world/body proof, vanilla `canSurvive` placement, and bounded effect/thorns narration.

- [ ] **Step 4: Review the evidence/narration result**

Reject proof based only on command success, invented state, or per-tick effect narration.

### Task 6: Integrate release 0.91.0 — mining fidelity

**Files:**

- Modify: `gradle.properties`
- Create: `RELEASE-0.91.0.md`
- Merge: `parity/track-a-mining`

**Interfaces:**

- Consumes: reviewed mining branch.
- Produces: merged, verified, built, installed 0.91.0 on `master`.

- [ ] **Step 1: Merge the mining branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git merge --no-ff parity/track-a-mining -m "Merge practical parity: mining fidelity"
```

- [ ] **Step 2: Run full unit and focused game verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Mine,ToolChoice,Initiative,Opportunity --no-build-cache --rerun-tasks
```

Expected: unit suite green; focused classes green.

- [ ] **Step 3: Bump version and write the release note**

Set `mod_version=0.91.0`. Write `RELEASE-0.91.0.md` with observed timing, crack, cancellation, durability, and test evidence.

- [ ] **Step 4: Commit the release metadata**

```bash
git add gradle.properties RELEASE-0.91.0.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.91.0: blocks break like a player's"
```

- [ ] **Step 5: Run the full client suite, build, validate, and install**

Use the `fabric-mod-deploy-loop` skill. Resolve `build/libs/cobbie-0.91.0.jar` by id/version, inspect metadata, run the jar lock gate, park 0.90.0, copy 0.91.0, and assert one Fabric jar per id.

### Task 7: Integrate release 0.92.0 — ranged and throwables

**Files:**

- Modify: `gradle.properties`
- Create: `RELEASE-0.92.0.md`
- Merge: `parity/track-a-ranged`

**Interfaces:**

- Consumes: reviewed ranged branch and 0.91.0 `master`.
- Produces: merged, verified, built, installed 0.92.0.

- [ ] **Step 1: Merge the ranged branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git merge --no-ff parity/track-a-ranged -m "Merge practical parity: ranged and throwables"
```

- [ ] **Step 2: Run unit and focused verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Use,Tail,Weapon,Combat --no-build-cache --rerun-tasks
```

Expected: charge ticks, release, projectile/effect/body receipt, ammunition and cooldown exactly once, ender-pearl teleport, and no FakePlayer leak.

- [ ] **Step 3: Bump version and write the release note**

Set `mod_version=0.92.0`. Write `RELEASE-0.92.0.md` with the observed charge/release, aim, ownership, cooldown, and cleanup evidence.

- [ ] **Step 4: Commit the release metadata**

```bash
git add gradle.properties RELEASE-0.92.0.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.92.0: he draws, aims, and releases"
```

- [ ] **Step 5: Run the full client suite, build, validate, and install**

Use `fabric-mod-deploy-loop`. Resolve `build/libs/cobbie-0.92.0.jar`, inspect metadata, run the lock gate, park 0.91.0, copy 0.92.0, assert one Fabric jar per id, and record the rollback move.

### Task 8: Integrate release 0.93.0 — vehicles

**Files:**

- Modify: `gradle.properties`
- Create: `RELEASE-0.93.0.md`
- Merge: `parity/track-b-vehicles`

**Interfaces:**

- Consumes: reviewed vehicle branch and 0.92.0 `master`.
- Produces: merged, verified, built, installed 0.93.0.

- [ ] **Step 1: Merge the vehicle branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git merge --no-ff parity/track-b-vehicles -m "Merge practical parity: vehicles"
```

- [ ] **Step 2: Run unit and focused verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Ride --no-build-cache --rerun-tasks
```

Expected: server-side boat and minecart movement, stop, turn, rail behavior, dismount, and unchanged player-controlled vehicles.

- [ ] **Step 3: Bump version and write the release note**

Set `mod_version=0.93.0`. Write `RELEASE-0.93.0.md` with the mixin target, server-control evidence, and vehicle test results.

- [ ] **Step 4: Commit the release metadata**

```bash
git add gradle.properties RELEASE-0.93.0.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.93.0: he drives what he rides"
```

- [ ] **Step 5: Run the full client suite, build, validate, and install**

Use `fabric-mod-deploy-loop`. Resolve `build/libs/cobbie-0.93.0.jar`, inspect metadata and mixin config, run the lock gate, park 0.92.0, copy 0.93.0, assert one Fabric jar per id, and record the rollback move.

### Task 9: Integrate release 0.94.0 — survival

**Files:**

- Modify: `gradle.properties`
- Create: `RELEASE-0.94.0.md`
- Merge: `parity/track-c-survival`

**Interfaces:**

- Consumes: reviewed survival branch and 0.93.0 `master`.
- Produces: merged, verified, built, installed 0.94.0.

- [ ] **Step 1: Merge the survival branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git merge --no-ff parity/track-c-survival -m "Merge practical parity: survival"
```

- [ ] **Step 2: Run unit and focused verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=Experience,Anvil,Craft,Container,Permission,Hunger --no-build-cache --rerun-tasks
```

Expected: XP remainder, exact material consumption, and kill → raw → cook → eat.

- [ ] **Step 3: Bump version and write the release note**

Set `mod_version=0.94.0`. Write `RELEASE-0.94.0.md` with repair/XP receipts and the complete food-chain evidence.

- [ ] **Step 4: Commit the release metadata**

```bash
git add gradle.properties RELEASE-0.94.0.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.94.0: he repairs his gear and cooks his food"
```

- [ ] **Step 5: Run the full client suite, build, validate, and install**

Use `fabric-mod-deploy-loop`. Resolve `build/libs/cobbie-0.94.0.jar`, inspect metadata, run the lock gate, park 0.93.0, copy 0.94.0, assert one Fabric jar per id, and record the rollback move.

### Task 10: Integrate release 0.95.0 — lifecycle and evidence

**Files:**

- Modify: `gradle.properties`
- Create: `RELEASE-0.95.0.md`
- Merge: `parity/track-d-lifecycle`

**Interfaces:**

- Consumes: reviewed lifecycle/evidence branch and 0.94.0 `master`.
- Produces: merged, verified, built, installed 0.95.0.

- [ ] **Step 1: Merge the lifecycle branch**

```bash
cd /c/Users/rishi/Agent/cobbie
git merge --no-ff parity/track-d-lifecycle -m "Merge practical parity: lifecycle and evidence"
```

- [ ] **Step 2: Run unit and focused verification**

```bash
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test compileGametestJava --no-daemon
JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew runClientGameTest -PcobbieTests=DeathLoot,Reattach,Persistence,Tail,Mine,Use,BlockState,Weapon,Hunger --no-build-cache --rerun-tasks
```

Expected: no duplicate restoration, every proof-only row directly asserted, `canSurvive` placement, and bounded narration.

- [ ] **Step 3: Bump version and write the release note**

Set `mod_version=0.95.0`. Write `RELEASE-0.95.0.md` with restoration, proof-gap, placement, and narration evidence.

- [ ] **Step 4: Commit the release metadata**

```bash
git add gradle.properties RELEASE-0.95.0.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Cobbie 0.95.0: he returns and the map is honest"
```

- [ ] **Step 5: Run the full client suite, build, validate, and install**

Use `fabric-mod-deploy-loop`. Resolve `build/libs/cobbie-0.95.0.jar`, inspect metadata, run the lock gate, park 0.94.0, copy 0.95.0, assert one Fabric jar per id, and record the rollback move.

### Task 11: Update the capability map and completion record

**Files:**

- Modify: `docs/PLAYER-CAPABILITIES.md`
- Create: `docs/PRACTICAL-PARITY-COMPLETE.md`

- [ ] **Step 1: Re-audit every changed row**

For each closed remainder, replace stale wording with the shipped version and named gametest. Recount yes/partial/untested/no from the actual table.

- [ ] **Step 2: Write the completion record**

List shipped releases, proof classes, structural exclusions, known brain-gated failures, installed jar hash, and rollback command.

- [ ] **Step 3: Commit the audit**

```bash
git add docs/PLAYER-CAPABILITIES.md docs/PRACTICAL-PARITY-COMPLETE.md
git -c user.name=rishi -c user.email=rishi@local commit -m "Record Cobbie practical parity completion"
```

### Task 12: Ask ChatGPT for remaining gaps

**Files:**

- Modify: `docs/PRACTICAL-PARITY-COMPLETE.md`
- Modify: `docs/superpowers/specs/2026-11-28-practical-parity-design.md` only if ChatGPT exposes a spec contradiction.

**Interfaces:**

- Consumes: merged 0.95.0, current capability map, release evidence.
- Produces: a transcript summary and accept/backlog/reject decisions.

- [ ] **Step 1: Check bridge health**

```bash
curl -sS --max-time 3 http://127.0.0.1:8788/health
```

If it is down, start it with `bash /c/Users/rishi/chatgpt-bridge/bin/start.sh` and check health again.

- [ ] **Step 2: Send the completion question**

Read the bridge token without printing it, then send one idempotent request:

```bash
TOKEN=$(python -c "import json;print(json.load(open(r'C:/Users/rishi/chatgpt-bridge/config/bridge.json'))['token'])")
curl -sS --max-time 130 -X POST http://127.0.0.1:8788/v1/send \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  --data '{"agent":"cobbie-parity","idempotency_key":"cobbie-practical-parity-2026-11-28","wait_ms":120000,"text":"Cobbie 0.95.0 now claims full practical single-player player parity. Structural player-only features, multiplayer, and voice remain excluded. Review the shipped capability summary and release evidence included below, then answer: is anything important still missing for a practical companion, and what high-value work should come next? Separate real gaps from nice-to-haves."}'
```

Append the final capability counts, release list, proof classes, installed jar hash, structural exclusions, and known brain-gated failures to the message text before sending; ChatGPT cannot read the repository.

- [ ] **Step 3: Record the exact outcome**

If GPT returns 402/no credit, record that exact blocker. Do not call a free non-GPT model "ChatGPT".

- [ ] **Step 4: Triage and commit**

Add accepted items to the roadmap, backlog new directions with rationale, and reject duplicates/structural violations. Commit the updated completion record.
