# Developing NPC behaviors while the server runs

This is an opt-in development loop for a private game. The owner sets an inventory gain and a skill name. The configured planner can change the implementation. By default a separate headless development service runs two trials before making the new version available. Live learning uses the NPC’s actual jobs in the running world instead. Review the program with `show` before using it. Installation does not perform the job in the live world.

## Live learning in your existing world

Enable this separately for each NPC. Give Cora eight planks for two real jobs.

```text
/npc mode Cora llm
/npc skill Cora live on
/npc skill Cora develop table minecraft:crafting_table 1 require=craft Craft a table.
/npc skill Cora status
/npc skill Cora show table
/npc skill Cora run table
```

Wait for the candidate before running it. Repeat `/npc skill Cora run table` when you want another table. Both jobs consume real supplies and keep their output. There is no extra world, restart or background production. The first two successes establish a verified skill. For a skill that was already verified, turn on live learning and use `run` directly.

* After every two successful verified runs, a failure or a major slowdown, the NPC can ask the configured planner for one revision. Automatic requests share a ten-minute cooldown per NPC with isolated repair. Live mode takes priority over `auto`. Explicit `improve` is also available once a live baseline exists. The planner sees local observations and recent outcomes.
* A proposal waits for future `run` jobs. Two successful trials must beat the current live average when available. The score uses ticks, damage and fuel. A failed trial discards the proposal. A verified failure rolls back when possible. The last verified implementation stays available if there is no older one. Scores reflect actual job conditions, which can vary between runs.
* `show NAME` displays the pending version first. Use `discard NAME` to keep the incumbent, `stop` to interrupt, `rollback NAME` to restore a previous skill, or `live off` while idle to clear proposals and return to isolated development. Rollback cannot undo block changes or refund resources. Mode, candidates, scores and skills are saved with the NPC. Interrupted jobs do not count as completed trials.
* Live proposals can use conditions, sensors, timers and control flow. Direct production orders are limited to crafting or gathering the requested item within the job quantity. A replacement must use a production action already present in the skill. Crafting may involve normal prerequisite gathering and processing. Persistent writes and Java extensions are excluded from live proposals. Use isolated development for broader actions.
* These program rules apply to named skills. Ordinary actions can also teach the NPC tactics, described below. Automatic revisions use the configured model allowance. No planner call is needed to run a staged candidate.

## Autonomous learning in the running world

Use `/npc mode Cora llm` and `/npc skill Cora live on` once per NPC. No named skill is needed. The NPC observes its existing work, including tasks assigned by the team and the owner. It never creates a fight, extra trip or extra crafting job to collect samples.

```text
/npc skill Cora tactics
/npc skill Cora tactics navigation
/npc skill Cora tactics melee
/npc skill Cora tactics deposit
/npc skill Cora tactics reset
```

The first command lists observed activities. A detail query shows the current `best`, any `trial`, the number of `samples` and how many times a challenger won (`changes`). Reset clears all tactic history for this worker and preserves named skills. Use `live off` while idle to return to default behavior and pause learning. Turning it back on resumes saved tactic comparisons.

| Activity | What can change |
|---|---|
| Navigation | Replanning, step timeout, failed path retry delay and when a long detour warrants powered travel |
| Melee, ranged and creeper fights | Weapon reassessment, approach spacing, sidestep timing and width, shield lead time and additional creeper clearance |
| Following, guarding and other standing orders | Follow distance, retry delay, equipment checks, support scans and storage polling |
| Gathering, building, crafting, hauling, giving and fishing | Tool checks, search retry delay, placement pacing, station retries, transfer timing and recast delay |
| Food and air | Hunger threshold, missing food retries, surfacing reserve and air searches |
| Pokémon training | Search and battle decision intervals |

The server keeps a separate comparison for each activity. After two observations with the current style it tries another of `BALANCED`, `QUICK` and `CAUTIOUS`. A failed challenger is dropped immediately. Two successful outcomes with a lower combined cost promote the challenger. The next comparison starts with two fresh observations. Counts and pending comparisons persist with the NPC. Different terrain, recipes and enemy equipment can affect scores. Two observations cannot establish that a style is universally better.

Completed orders contribute elapsed time, food spent and damage. A failed baseline adds 10,000 cost. Travel uses time per block of starting distance. Combat tracks fights separately and credits kills attributed to the NPC. Standing orders use 200-tick windows when there is activity or a distance gap. Idling quietly, saying a message or breaking off an incomplete route does not establish a successful run.

The local comparison works without inference. When an owner is online and a model is available, the NPC can ask it to select the next challenger using the recent outcome and comparison data. Food and air decisions stay local. Requests share the ten-minute automatic cooldown with named skills. Only a style choice can be applied, and stale advice is ignored. World protections, targeting rules, minimum breathing reserve and emergency responses remain in the game code. A style changes existing decisions and timings. It cannot teach unsupported machinery, change team objectives, invent new attack types or replace a mod’s own AI.

## Isolated development

Give Cora four plain oak planks and put her on a standing order.

```text
/npc mode Cora llm
/npc skill Cora inspect minecraft:crafting_table
/npc skill Cora develop table minecraft:crafting_table 1 require=sense,if Sense oak plank stock and craft if there are at least four.
/npc skill Cora status
/npc skill Cora show table
/npc skill Cora run table
/npc skill Cora last
```

### Choosing a test scene

Put the scene and optional required actions before the free-form instructions. Both trials start with a copy of the NPC’s plain inventory. Give the worker the inputs and tools first.

```text
/npc skill Cora develop sheets create:iron_sheet 1 scene=workshop require=craft Press one iron ingot into a sheet.
/npc skill Cora develop logs minecraft:oak_log 1 scene=quarry require=gather Gather an oak log within eight blocks.
```

| Scene | Available equipment and terrain |
| --- | --- |
| `bench` (default) | Flat floor, crafting table, barrel and furnace |
| `workshop` | Bench equipment plus a Create press and depot, a heated basin and mixer, and motors set to 64 and 96 RPM in successive fixtures |
| `quarry` | Bench equipment plus stone ledges, exposed iron ore and two oak logs. The stair approach changes sides between trials. |

These are synthetic environments. The player must provide corresponding resources in the live world. Use `show` to see the saved scene and requirements. Improvements inherit those settings unless you explicitly supply new options. The same options work before a Java extension name.

The optional `require=` list checks that both trial bots execute each requested instruction type. An untaken branch or a skipped order does not count. The check records dispatched orders and does not prove that a particular action caused the gain. The live item gain still determines success. For a subsequent experiment, restock the worker and use `/npc skill Cora improve table Try a faster approach`. A replacement must preserve the goal and beat the verified version's average cost. Cost is elapsed game ticks plus 100 per health point lost and 20 per net coal or charcoal consumed. Trials run on the same server build with two different test bots. The goal measures the increase in the requested item, excluding initial stock. Failure reports include the step, net gain and reason. Up to three candidate attempts are allowed. A rejected or timed-out service request does not install a version.

* `/npc skill Cora stop` cancels the request or active execution. An isolated job already launched may finish, but its result will be ignored.
* `/npc skill Cora rollback table` restores the prior verified implementation if one exists. It cannot undo world changes.
* `/npc skill Cora share table Alice` copies the verified program to another NPC you own. Its runtime state remains local.
* `/npc skill Cora auto on` opts into isolated repair when verified replay fails or its cost exceeds twice the incumbent average and 40 points. Use `auto off` to disable. Failed replay restores a previous version when available. Each bot can start one automatic repair every ten minutes. This limit survives reloads. Manual experiments remain available. A repair can consume up to three model requests and start multiple test servers in succession.

Ordinary `/npc ask` plans retain their short live order set. Use `develop` to generate advanced programs. The game rejects responses after an intervening order, mode change, dimension change or lost owner. Development requires an idle, awake worker. Avoid other requests to that worker during an experiment.

## Language

Each program has action `plan`, a skill, a goal with item and count, and a steps array. Optional functions contain named arrays. Syntax example:

```json
{
  "action":"plan", "skill":"table",
  "goal":{"item":"minecraft:crafting_table","count":1},
  "functions":{"make":[{"action":"craft","item":"minecraft:crafting_table","count":1}]},
  "steps":[
    {"action":"sense","source":"stock","item":"minecraft:oak_planks","var":"wood"},
    {"action":"if","var":"wood","op":"ge","value":4,"then":[{"action":"call","name":"make"}]}
  ]
}
```

Use `set`, `add`, `load` and `store` with named integers. Unset values start at zero. A store writes per-bot state only on success. `if` and `check` compare a variable with a constant using eq, ne, lt, le, gt or ge. Optional `else` takes an array. `repeat` takes times (1–8) and steps. `parallel` joins 2–4 lanes of steps. Timers overlap, while one body performs one physical order at a time. `wait` takes 1–200 ticks. A triggered `on_failure` or `on_damage` replaces remaining work with a one-shot recovery sequence. All branches are validated before execution. Program size is limited to 6,000 characters, 96 expanded instructions and six nesting levels.

Sensors include stock, health, nearby hostile count, harness, fuel, same-ID recipe existence, block identity, exposed slots, first tank fluid amount and Create RPM. Inventory and fluid observations use the top face. Missing capabilities or unsupported RPM return zero. `inspect` reports registry and same-ID recipe details with nearby machine observations. It is not a complete recipe search.

Movement, harvesting, crafting and transfers use existing NPC orders. Navigation selects climbing or flight according to availability. Extra primitives include attack, equip (select a plain held item), top-face use and placement, fishing, ME crafting and ME bucket transfer. Positions use dx, dy, dz relative to the starting block. Model code never receives a shell or direct JVM access.

## Limits and isolation

The fixture uses a flat arena, a crafting table, a barrel, a furnace, the worker's plain main inventory and saved integer state. It does not copy the player's world, other players, backpacks, claims, machines, mobs or networks. A strategy that requires a specialized installation may fail validation. Two passes are evidence for the fixture only. Real execution can consume materials and change blocks. Programs persist, while in-flight experiment jobs and program counters are transient.

The [Astra adapter](astra.md) runs the trials through the existing Bubblewrap integration lab. Installation runs an offline Gradle build and tests once per pinned snapshot. Each behavior candidate launches a fresh GameTest JVM with read-only compiled files and dependencies, a disposable writable directory and no player saves, credentials or network. Java integration patches still receive their own build. Allow about 2 GiB per installed snapshot plus space for the temporary world. Only one candidate runs at once. The test run can consume several minutes, multiple gigabytes of RAM and scratch disk space. Keep the checkout and build files trusted. Never expose the adapter publicly.

## Reviewed Java extensions

Use `/npc skill Cora extend table minecraft:crafting_table 1 Table` on a worker with no existing table skill. The owner names an approved extension. The service compiles the matching source under `~/.local/share/npc-astra/extensions` with Java 21 in a fresh Bubblewrap namespace. Each invocation picks up source changes. The class reads JSON containing skill, goal, stock and inspection information from stdin and prints a plan. It is a strategy generator. It has no Minecraft classpath, live world access, host home directory or network. New block mechanics still require reviewed mod code through the [integration lab](adaptive.md#integration-lab).

The output is subject to the same goal validation and double trial as a model candidate. No extension installs itself or gets loaded into the running game's JVM. Install only reviewed source. The included example is deliberately specific to one crafting-table task. The runner limits CPU, process output file size, heap and execution time. These are not full host resource quotas.

## Verification

Run `python3 -B tools/test_behavior_service.py` with JAVA_HOME set to Java 21. For the quarry rejection test also set `NPC_QUARRY_TEST=true`, `NPC_LAB_ROOT` to the installed snapshot and `GRADLE_USER_HOME` to the warmed cache from the service file. This test starts a separate offline server without calling the planner.

To test live development from the staged GameTest server set `NPC_DEVELOP_TEST=true`, `NPC_RETEST=runtimedevelopment,programrecovery,monitorrollback,workshoptrial,quarrytrial` and XDG_CONFIG_HOME to the Prism Flatpak configuration directory. The worker selects candidateone and candidatetwo separately and reads the fixture only from the disposable directory. The live test uses your Codex allowance. Check individual results and the final required-test count because the launcher can exit successfully after a mod loading error.
