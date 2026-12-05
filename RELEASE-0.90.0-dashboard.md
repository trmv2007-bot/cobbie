> Provenance: this is the 0.90.0 of Rishi's local line (2026-11-29), which never reached
> `master`. It is kept verbatim because the code it documents is the code being shipped; the
> published 0.90.0 on `master` is the follow-sight fix in `RELEASE-0.90.0.md`. Both are carried
> forward by `RELEASE-0.95.1.md`, which is the release that reconciles the two lines.
>
> One correction, because `master`'s 0.92.0 published a `/cobbie metrics` of its own: the command this
> note calls `/cobbie metrics` is now **`/cobbie metrics autonomy`**, and plain `/cobbie metrics` prints
> the 0.92.0 session recorder instead. The counters and their behaviour are unchanged.

# Cobbie 0.90.0: autonomy has a dashboard

## Outcome

Cobbie now measures his own autonomous session instead of leaving the evidence in scattered log lines.
The harness is observational only: it does not choose work, change cadence, alter permissions, or make an
autonomous action more likely.

`/cobbie metrics` prints a read-only summary for the nearby companion:

- session time and plan wall-time;
- shortlist offers, empty assessments, choices, WAIT/rejected answers, and start refusals;
- started, completed, failed, cancelled, and expired plans;
- owner interruptions and completion / wait / interruption rates;
- an activity breakdown in `offered/chosen/completed` form, with hunting separate from collecting and
  tidying separate from gathering.

The counters live on the companion and reset when that companion is spawned or reloaded. They are not
persisted and nothing is written to disk by the command.

## Implementation

- `AutonomyMetrics` is a pure Java, per-entity session counter with immutable snapshots and exactly-once
  terminal settlement by plan id.
- `OpportunityCycle` records the shortlist, the model's choice or rejection, and a start refusal.
- `CobbieEntity` records the accepted plan id, its terminal status, and owner cancellation. A report from
  a different plan cannot close the autonomous plan's metrics.
- `CobbieCommands` exposes `/cobbie metrics`; reading it changes no counter and makes no model call.

## Verified

| what | result |
|---|---|
| `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew cleanTest test --no-daemon` | **385 tests, 0 failed, 6 skipped** |
| `JAVA_HOME=C:/Users/rishi/jdk25 ./gradlew compileGametestJava --no-daemon` | passed |
| `runClientGameTest -PcobbieTests=Initiative --no-build-cache --rerun-tasks` | **1 passed of 1**; completed gather/build counted once and `/cobbie metrics` read back without mutating counters |
| `runClientGameTest -PcobbieTests=Initiative,Opportunity,Commands --no-build-cache --rerun-tasks` | **3 passed of 3** |
| `runClientGameTest --no-build-cache --rerun-tasks` | **83 passed, 2 failed of 85** — only `CobbieSmokeTest` and `CobbieChatTest`, both because no connected brain was available |
| `JAVA_HOME=C:/Program Files/Eclipse Adoptium/jdk-25.0.4.101-hotspot ./gradlew build --no-daemon` | passed; jar metadata reads `cobbie` 0.90.0 with entrypoints and 177 classes |

## Installed

- Built artifact: `build/libs/cobbie-0.90.0.jar`.
- Installed artifact: `%APPDATA%/.minecraft/mods/cobbie-0.90.0.jar`; SHA-256 matches the built jar.
- Previous `cobbie-0.89.0.jar` is parked in `mods/_parked/`.
- Global Fabric audit: exactly one Cobbie jar and zero duplicate Fabric mod ids.
- Source is committed as the baseline for the practical-parity roadmap.

## Live acceptance gate — blocked, not passed

The approved 20-minute unscripted session could not start on this machine:

- nothing is listening on the KeyPool gateway at `127.0.0.1:8787`;
- the current Cobbie config points at Groq but has no API key, and all `COBBIE_*` / `COBBIE_LIVE_*`
  brain variables are unset;
- KeyPool has a local gateway token and the `pooled-model` alias, but **zero provider routes or provider
  keys** configured.

No model call, paid request, or live autonomy claim was made. Restoring a provider route and key in
KeyPool, starting the gateway, and supplying those values to Cobbie is the prerequisite for the live
session.

A second acceptance gap is visible in the current code: owner corrections are stored as `PREFERENCE`
memories for normal chat, but `OpportunitySelector` does not include `WorldMemory.promptBlock` in its
shortlist prompt. Preference adaptation therefore remains unproven for autonomous choice even after the
brain is restored.

## Limits

- This is a session harness, not a historical exporter.
- Plan wall-time runs from autonomous start to terminal settlement; if an urgent owner job suspends the
  autonomous plan, that suspended time is still included.
- The harness measures outcomes and interventions. It does not claim to infer whether an action felt
  useful to the owner.

## Next

Restore a KeyPool provider credential, then run the 20-minute gate with `/cobbie metrics` captured at the
end. Keep the preference-prompt gap explicit until autonomous choice can demonstrate a corrected
preference.
