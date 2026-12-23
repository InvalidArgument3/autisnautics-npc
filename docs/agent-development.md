# NPC agent development plan

The goal is for an owner to give a project in chat, adjust it during execution, and trust the worker to verify real outcomes. Live experiments must work on ordinary servers with players present. The isolated lab remains an option. The executable examples and controls are in [the runtime guide](runtime-development.md).

## 1. Memory and recovery

- The journal retains recent owner messages, a searchable archive, explicit notes and outcomes. Persist the active job, order, delivery progress, plan, watches and pending clarification with the world.
- Tests `WorkJournalTest`, `restartwork` and `chatwake` cover retrieval, compaction, record round trips and provider recovery.
- Named paused projects retain completed steps, pending work and delivery progress in `projectrestore`. The two-process `deliveryrestart` check saved a real barrel with two sticks and a worker carrying six. In a new JVM the worker read the saved job and delivered three more, leaving five in the barrel and three in inventory. Use `NPC_RETEST=deliveryrestart tools/fullpack_test.sh MINECRAFT_DIRECTORY PACK_REPOSITORY` to run both phases on a staged world. The journal separately retains 64 keyed observations from skill trials, machine collection, construction and deliveries. The memory tests cover replacement, saving, forgetting and retrieval after 500 unrelated events.

## 2. Planning and coordination

- A worker can explain its plan, use feedback, ask a blocking question, respond to steering and schedule jobs with prerequisite IDs. Check all targets before advancing.
- Tests `JobQueueTest`, `queuedwork`, `chatturns`, `workcontrols` and `chatstop` cover priority, prerequisites, multi-turn execution and interruption.
- Executable milestones check dependencies and actual inventory. Owners can review requirements, redirect a destination and substitute final targets. See `plannedcraft`, `steprepair` and `redirecttargets`.

## 3. Tools and environment

- Inspect recipes by output, nearby blocks, threats, machine state, inventories, rotation, energy and fluid. Use the same protection checks as the worker. Optional routine model routing shares provider limits with the main model.
- The catalog and tools observations expose installed items and supported actions. Named locations compare saved and current block IDs. Direct attack orders always require owner review; supply-order and short-plan quantity review is off by default and opt-in per worker (`review above N` / `review off`). See `savedplace` and `orderapproval`. Owners can require additional review by action, including helper assignments and saved skills. The settings persist per worker.

## 4. Monitoring and background work

- Evaluate reminders and watches locally. Alert on shortages, impending depletion, threats and recovery. Test `watchsupplies` uses real barrel contents.
- Automatic restocking uses a delivery allowance and coordinates simultaneous workers in `refilllimit` and `sharedrefill`. Each storage watch tracks net movement. The production rule tracks source withdrawal, direct collection from supported Create handlers and delivery separately. Counters follow actual order progress. A passive stock change affects the net rate only. `noisywatch` verifies recovery only after two healthy readings and rejects rate calculations across a missing sensor. `unloadwatch` let a remote barrel unload, verified it stayed unloaded for another 210 ticks, reloaded it with a shortage and verified the alert and rate reset.

## 5. Multi-worker projects

- Helpers can fetch, craft and physically hand off resources to a lead. Verify the owner boundary and actual transfers in `delegatestock`.
- Unfinished withdrawals reserve supplies at a storage position. Worker loss prompts a new assignment decision. See `reservestock` and `replacehelper`. Construction jobs divide verified missing placements between available workers and require review of the actual crew and positions. `buildtogether` checks material use across two workers. `repairbuild` checks an obstruction appearing between preview and approval. The worker uses existing stock and saved surplus first. An output-only quota does not constrain ingredients consumed by the crafting planner.

## 6. Live experimentation

- Retain the live measurement, promotion and rollback path. Broader programs use one-run owner approval, with the original plan, position and dimension rechecked. `fieldapproval` exercises a two-stage real-inventory experiment and a second simulated player's attempted approval.
- `fieldstock` exercised Codex generating a skill measured by net barrel contents and verified its promotion. `fieldblock` verifies placement without crediting a pre-existing block. Scripted candidate programs in `energytrial`, `fluidtrial` and `speedtrial` connect a shaft to an alternator, deposit a bucket of water and connect a shaft to a motor. The server measures 5,000 energy units, 1,000 mB and 128 RPM respectively. Each test checks the measured lesson after saving and loading and 100 unrelated events. See the two-client check below. In `ironproject` live Codex used four decisions to plan the washer, inspect a missing depot, request a repair and run the washer. The worker physically withdrew materials, placed the fan and both depots in sequence, processed one crushed raw iron and collected nine nuggets. The fixture supplied power, water, the channel, input and approvals. In `sustainiron`, Codex proposed a continuous rule with one source item per batch of nine. The worker waited for supplies and handled two batches and a pause. It recorded 18 machine outputs and 16 actual deliveries with two nuggets of unrelated stock and two left over. In `surveywasher` the worker fits a ten-block washer to an existing powered motor, builds it, climbs to the service position, pours from a bucket after a second review and checks the live stream and nine nuggets. The fixture supplies power, materials and approvals. The layout search is specific to this machine.

## Reproduce the checks

Use the full pack with Create installed and a configured Codex bridge. This run uses the provider allowance. The dedicated GameTest server uses its own staged world.

```bash
python3 -B tools/test_bridge_actions.py
NPC_RETEST="$(paste -sd, tools/agent-tests.txt)" NPC_ASTRA_TEST=true tools/fullpack_test.sh MINECRAFT_DIRECTORY PACK_REPOSITORY
```

Check the recorded model replies and physical outcomes as well as the final count. Without `NPC_ASTRA_TEST=true` several scenarios use scripted replies and some skip the live part entirely. Run the two-process delivery test separately.

### Multiplayer acceptance check

The server tests use players connected through embedded channels. To check a real network session, use two connected players and a worker hired by the first. Give the worker two oak logs, enable LLM mode, use `/npc skill Mara live on` and `@Mara review always skill`, and ask for a reusable skill that turns a log into planks and then a crafting table. Request a preview with `/npc skill Mara run fieldtable` using the actual skill name. Have the second player attempt approval. Check that the inventory stays unchanged. The owner can then approve with `@Mara approve skill fieldtable`. Verify one table and one log remain. Repeat the preview and approval for the second measurement. Check `/npc skill Mara status`, then reconnect and check the saved skill. This consumes real materials.

On 2026-12-21 two automated offline PortableMC clients ran this check on NeoForge 21.1.265 in a disposable creative world. The connecting client owned the worker. Both players sent approval messages through the client mention shortcut. Both host attempts were denied and the denial identified the correct owner. Each owner approval converted one oak log into one crafting table. The second result promoted the skill. After both clients closed and reconnected, the owner, verified skill and two tables were intact. This check used a scripted plan, the NPC mod and a temporary test driver on loopback. The full-pack GameTests separately exercised the Codex bridge.
