# NPC skill experiments

Local run on 2026-12-21, branch `experiment/declarative-skills` based on `main` at `0c86383`. Both scenarios recovered in deterministic replay and in a new headless NeoForge process. Two of five gateway calls produced usable navigation cards. **The runtime is opt-in. Only the lab binds it to bots.** Ordinary orders and the production brain are unchanged.

## What ran

Each deterministic row covers one target and two held-out variations. Actions count primitive invocations, not Minecraft ticks. The combat fixture starts at 20 HP, uses 4 vs 5 damage and takes 5 damage per surviving enemy counterattack. Enemy HP is 20, 19 or 18. The path fixture starts after an ABAB failure at x=3, with a wall at x=4 and target x=7, 8 or 9.

| Scenario and treatment | Success | Deaths | Actions per attempt | Stone swords acquired per attempt | ABAB windows per trace |
|---|---:|---:|---:|---:|---:|
| A wood baseline | 0/3 | 3 | 1 | 0 | 0 |
| A retreat, acquire, equip, engage | 3/3 | 0 | 4 | 1 | 0 |
| A negative, engage immediately | 0/3 | 3 | 1 | 0 | 0 |
| B blocked baseline | 0/3 | 0 | 1 | 0 | 1 |
| B backoff, detour, advance | 3/3 | 0 | 3 | 0 | 2 |
| B negative, advance directly | 0/3 | 0 | 1 | 0 | 1 |

A ended with 5 HP in all winning replays. B's first backoff extends ABAB to ABABA, adding one overlapping window before turning north and escaping. The gate checks arrival, safety, cost, action budget (4/3 respectively) and refusal on the opposite scenario. Both negative cards were rejected. Tests also cover malformed data, abort, fallback, version 2 → 1 → no card, hot reload, retaining the last good snapshot and zero-call retrieval. Replaying baseline after rollback failed again in each scenario.

**GameTests** ran against Minecraft 1.21.1 and NeoForge 21.1.265. `skillretreat` observed an actual zombie kill against a one-HP wooden-sword bot. A fresh bot with the same health and 90-tick warm-up stepped out of scripted melee range, took one supplied sword, selected it through InventoryHelper and landed a hit using Order.attack. `skilldetour` observed collision, drove two forced cycles, classified the sampled positions, and used collision-checked movement around the wall to x=7. Both loaded the same disk registry in a fresh JVM without inference. These are controlled primitive checks. The zombie is stationary, supply is staged, the success criterion is a hit, and movement uses direct block steps. No general survival, crafting, pathfinder learning or autonomous production deployment was tested.

## Routing and measured inference

* Tier 0 `LifeTrace` stores goal, up to 16 relative positions, weapon tier, HP, death cause, outcomes, inventory delta and missing-capability flag. Oscillations count overlapping ABAB patterns with distinct A and B.
* Tier 1 follows the Jev/NanoJev/Kev pattern. `Choice` carries a closed label, `Score` and `Noul` execution guard. Exact undergeared melee death or oscillation scores 1, a lone blocked action 0.5 and unknown 0. The guard requires at least 0.8 and no missing primitive. These are fixture thresholds, without statistical calibration. Missing or incompatible verified templates reduce retrieval confidence to zero. A retrieves the tactical proposal by label and gates it. With a warm registry both scenarios route to verified cards without inference.
* B deliberately starts retrieval with an empty library. The same trace classified as `oscillating_path` but had zero retrieval confidence. The offline Python probe takes the fixed synthetic trace only. Java replays each response through the low-confidence fallback and strict parser. Missing capabilities abstain. Invalid, unavailable or rejected output cannot replace a winner. The first passing proposal in file order won (fast Qwen). If no proposal passes, a separately gated conventional path template is available.
* Reflexion/ExpeL and AWM inspired the paired memory files `combat.json` and `path.json`. Each stores the failure decision, a one-line lesson and the verified winner. The test reads back the winner and retrieves it with inference forbidden. These compact cards are available to future offline consumers. The cold model comparison used the raw trace alone with task instructions and schema.

Median / p95 local Tier 1 lookup in nanoseconds over 1,000 calls after 1,000 warm-ups, including classification and in-memory retrieval, excluding disk and gameplay. Each route used zero generative tokens.

| JVM | A | B |
|---|---:|---:|
| 21.0.2 | 400 / 600 | 200 / 400 |
| 25.0.3 | 100 / 300 | 200 / 300 |

Single local requests to `http://192.168.1.37:8089/v1/chat/completions` in gateway discovery order. Temperature 0, requested 2,048 completion tokens, strict JSON schema response format, 180-second socket timeout. Wall time includes queuing. Counts are gateway-reported. A successful HTTP response does not establish grammar enforcement.

| Model | ms | Prompt / completion / total tokens | Schema | Gate |
|---|---:|---:|---|---|
| qwen4-35b-a3b-iq2 | 180011 | unavailable | no response | timeout |
| qwen4-35b-a3b-iq2-fast | 4351 | 356 / 41 / 397 | valid | pass |
| smolswarm-9b | 72715 | 345 / 59 / 404 | valid | reject fourth redundant advance |
| smolswarm-9b-swarm | 80964 | 41662 / 4348 / 46010 | invalid | Markdown fences rejected |
| muse-glimmer-1.5-30b | 113452 | 483 / 287 / 770 | valid | pass |

The swarm endpoint reported usage above the requested per-call limit. No token estimate was assigned to the timeout. The prompt explains clearance and primitive semantics. This evaluates bounded composition with strong hints on one map. Timings are observations from one run, not throughput benchmarks.

## Executable JSON schema

`Skill.read` and the record constructor enforce seven required unique keys, no extras, a positive integer version and candidate/verified status. Cards have a 1,024-character input limit. Each list has one to four nodes, with up to two nested lists below the root. The root sequences its children. BETR-XP-LLM inspired the bounded tree nodes. A sequence stops on failure, a fallback stops on success and a guard checks the arena. Abort is checked before each node and after execution. Each invocation runs synchronously to completion or failure. There is no looping, scripting or asynchronous RUNNING state.

```json
{
  "id": "combat",
  "version": 1,
  "status": "candidate",
  "preconditions": "undergeared",
  "steps": [
    {"guard": "safe"},
    {"sequence": ["retreat", "acquire", "equip", "engage"]}
  ],
  "abort_if": "unsafe",
  "postconditions": "engaged"
}
```

The other closed tuple is `path / stuck / unsafe / arrived`, allowing only `backoff`, `detour`, `advance`. For example `{"fallback":["advance","backoff"]}` checks a direct attempt before backing off. The probe's machine-readable JSON Schema limits generation further to flat path candidates at version 1. Only trusted offline gates promote candidates. The runtime reads trusted, locally managed verified JSON Lines via `-Dautisnautics_npc.skills=<file>`. No property means no active registry. A single writer atomically replaces a history up to 64 KiB. Selection reloads between attempts, retains the prior snapshot on malformed input and treats deletion as baseline. `rollback(id)` pops the latest version for that ID. There is no signature verification or automatic production rollback monitor.

## Reproduce from the worktree in PowerShell

Use JDK 21 for Gradle, also install JDK 25 for the second launcher. Start with a fresh sibling evidence directory for a new sweep. The probe derives its directory from the worktree name. The commands below use `marron`. For offline replay keep the saved model files and omit the Python call. For a live run supply the gateway credential through `NPC_LAB_KEY` only to the probe.

```powershell
./gradlew.bat test --tests '*SkillExperimentTest' '-PskillEvidence=../marron-evidence'
python tools/skill_probe.py
Remove-Item Env:NPC_LAB_KEY -ErrorAction SilentlyContinue
./gradlew.bat test '-PtestJava=21' '-PskillEvidence=../marron-evidence'
./gradlew.bat test '-PtestJava=25' '-PskillEvidence=../marron-evidence'
$env:NPC_RETEST='skillretreat,skilldetour'
./gradlew.bat runGameTestServer '-PskillLab=../marron-evidence/active.jsonl'
Remove-Item Env:NPC_RETEST
```

JUnit passed 139/139 on each JVM with zero skips. See `../marron-evidence/j21.log`, `j25.log`, `results21/` and `results25/` (SkillExperimentTest XML includes all 18 traces and timings). Raw inference is in `trace.json`, `probe.log` and `model-0.json` through `model-4.json`. Check `offline.log` for the two selected names, both NPC_TEST_PASSED lines and the 2/2 summary.

The initial server reported Gradle success despite missing Sable during discovery of an existing test holder. The lab profile adds the same Sable dependency at runtime and enables the existing headless filter. Before enabling the filter, an interrupted broader run showed unrelated failures in `glazefromhives` (drain rule) and `sabledeckfollow` (failed disembark), recorded in `sable.log`. Their status on untouched main was not independently verified. Sable also logs missing optional Create flywheel tags. Earlier fixture failures in `target.log` and `retry.log` were resolved by measuring relative to the arena origin and preventing full-health idle tick skipping during spawn protection. No full-pack pass is claimed.
