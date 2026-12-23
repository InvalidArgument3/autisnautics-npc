# Developing NPC behaviors while the server runs

Live learning works in singleplayer and on multiplayer servers with the mod installed. Enable it per NPC. The owner sets a skill name and a measurable inventory or world change. The configured planner can change the implementation. By default a separate headless development service runs two trials before making the new version available. Live learning uses the NPC’s actual jobs in the running world instead. Review the program with `show` before using it. Installation does not perform the job in the live world.

## Learning through addressed chat

With an owned NPC in LLM mode and the updated bridge, try these messages one at a time. Wait for the candidate before running it. Give Mara eight planks for the first two jobs.

```text
@Mara Develop a reusable skill named table to craft one minecraft:crafting_table.
@Mara Show me the table skill.
@Mara Run the table skill once.
@Mara Run the table skill once more.
@Mara Improve the table skill to avoid unnecessary steps.
@Mara What is your learning status?
```

Development and navigation practice enable live learning for that NPC. The planner can suggest a revision when it has an existing live measurement. A revision must change the program while keeping the goal. Ask to discard a pending table revision or roll back to a previous verified version. Live jobs use real resources. Automatic coaching and revisions can use additional model calls. Use `/npc skill Mara live off` while idle to stop learning and clear pending skills.

Try `@Mara Your pathfinding keeps failing. Test a more cautious navigation style.` Then give travel orders. The bot measures two baseline journeys and compares the requested alternative on up to two further journeys. It keeps a faster, less damaging overall result after two successful trials. A failed trial restores the earlier style. The available styles adjust timing and travel decisions within the existing Java navigator. Asking to practice does not move the bot.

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
* Direct live trials can use sensors, timers, control flow and bounded production of the goal item. Field experiments can also move, equip, place, use items, fish, transfer goods, operate ME storage and craft or gather prerequisites. The game validates each action using the current worker and world. Experiments cannot target players, run arbitrary Java or write persistent program state.
* For a broader experiment, requesting a run displays its exact program. Check the relative positions, quantities and current surroundings, then use `@Mara approve skill NAME` within 60 seconds. Approval covers one run from that position with that program. After two successful trials, even a promoted field skill still requires review before execution. Trials consume supplies and can change the live world. Rolling back a skill restores its program, not the world.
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

## Persistent goals and continuous work

With LLM mode enabled, address the worker in chat. The same text works after `/npc ask Mara`.

```text
@Mara goal craft two more crafting tables and eight sticks
@Mara goal have 32 oak planks in your inventory
@Mara continuous gather oak logs in batches of eight and deposit them in the chest at 10 64 -8
@Mara goal steer use the oak trees to the north
@Mara goal status
@Mara goal pause
@Mara goal resume
@Mara goal cancel
```

A new goal replaces the previous one. Use `goal steer` to interrupt the current step and replace the working instructions while keeping the same targets. The model translates a finite goal into fixed inventory totals and/or a final block position. Check the announced targets. “More” adds to existing stock. “Have” requests a total. The server checks all targets together. It cannot verify arbitrary conditions like the quality of a building. Use continuous mode for ongoing work without a completion condition.

Each turn sees current inventory, position, nearby block types, recent actions and outcomes. The model can move, gather, craft and transfer items using existing checked orders. Give exact container coordinates. Positions must be loaded and within 128 blocks. World changes and material use are real. A pause or cancellation stops future work and discards late answers. It does not undo completed actions. A new ordinary chat request or manual order pauses the goal. Status leaves it running.

Goals save with the worker. Work requires a ticking world, an online owner and an available model. Repeated requests use the configured provider allowance. The worker waits five game seconds between successful turns and backs off on errors up to 160 seconds. There is no turn limit. If essential information is missing, the worker can pause to ask. Reply directly with the details to continue the current job.

## Ordinary chat, timers and events

With LLM mode enabled, address a worker directly. The model can choose multiple turns for a request without a goal prefix. Try these separately.

```text
@Mara Make one crafting table and four sticks from your oak planks.
@Mara When you have four oak planks, craft a table.
@Mara In five minutes, make four sticks and put them in the barrel at 10 64 -8.
@Mara Remind me in 10 minutes to check the furnace.
@Mara Remind me at sunrise to check the farm.
@Mara reminders
@Mara cancel reminders
```

During a finite multi-turn job you can add one follow-up and a completion message. A new follow-up replaces the previous one.

```text
@Mara When you're done, guard this area
@Mara Remind me when you're done to pick up the supplies
@Mara task status
@Mara stop
```

The worker checks total inventory, a destination or the quantity transferred to one specified container. The next turn receives the outcome of the last action. The worker can suspend model requests until a real-time delay expires, day or night arrives, or an item count is met in the worker's own inventory. A successful final check triggers the queued instruction. Stopping cancels pending actions. Independent reminders remain until delivered or cleared. Use `cancel reminders` to clear the reminders and queued follow-up.

Ordinary multi-turn jobs now save with the world. A different request interrupts the current job. Use `resume task` to continue a paused chat job or `goal resume` for a paused explicit goal. Four consecutive action failures pause a chat job. Provider outages and rate limits back off separately and retry automatically. A clarification question suspends model calls until the owner replies. Only the latest world save is recoverable after a crash.

## Working with a busy NPC

```text
@Mara Remember the grove north of the base is protected.
@Mara goal make four sticks
@Mara queue make a crafting table
@Mara queue urgent collect two oak logs
@Mara queue after #1 make a wooden pickaxe
@Mara queue
@Mara Actually, use supplies from the western store.
@Mara progress
@Mara history grove
```

Queue entries belong to the active finite job. Each starts after the previous job passes its completion check. Urgent entries take precedence among ready jobs. Dependencies refer to earlier queued numbers. Use `clear queue` to remove waiting jobs. A new goal replaces that goal's queue. An ordinary follow-up beginning “when you're done” runs after the queue drains.

The journal keeps six recent owner messages, short excerpts from 48 earlier messages, 48 outcomes and 64 explicit notes. It retrieves matching entries before recent unrelated ones. `forget history` clears this journal. Skill measurements, goals, reminders and queued work have separate lifecycles. Relevant excerpts go to the configured model. Keep secrets out of game chat.

## Inspecting and monitoring

```text
@Mara What recipes can you use for minecraft:stick?
@Mara Inspect the machine at 10 64 -8.
@Mara watch contents 10 64 -8 16 minecraft:iron_ingot
@Mara watch energy 11 64 -8 5000
@Mara watch rpm 12 64 -8 32
@Mara watch fluid 13 64 -8 1000
@Mara watch threats
@Mara watches
@Mara clear watches
```

Watches run alongside work, every five game seconds while the owner is online and LLM mode enabled. They report alerts and recovery, and estimate when a declining reading may cross a minimum within one minute. A forecast uses the last two readings and may be noisy. Readings depend on the top-side capabilities offered by the block. Fluid is the first tank in mB. Contents watches require at most 128 exposed slots. A worker must remain in the same dimension within 128 blocks. A watch reports lost access and does not load chunks to inspect a remote block.

The planner may delegate a delivery to another idle LLM worker of the same owner and provider mode within 128 blocks. The helper can gather or craft missing items and must get close enough to hand them over. The lead checks its inventory before declaring success.

## Model selection

The optional server setting `llm.routineModel` selects a second model on the same endpoint for routine work after a plan is established. Leave it blank to keep the selected model for all steps. Planning, recovery, instructions that change the plan and skill development use the main model. Both paths share one budget.

## Executable plans and named projects

The model can include ordered supply checkpoints in a finite job. Each checkpoint specifies a total stock level and the earlier steps it requires. The worker checks its inventory before dispatching a craft, gather or withdrawal. It orders only the shortage. If a later step uses the ingredients, the earlier checkpoint remains complete. The worker checks the final targets separately. A failed checkpoint returns control to the planner for a revised approach.

```text
@Mara Make a crafting table from an oak log. Plan the planks and table as separate milestones.
@Mara materials
@Mara progress
@Mara shelve workshop
@Mara projects
@Mara project workshop
@Mara restore workshop
```

Shelving stops the current job and stores its targets, completed checkpoints, pending queue, question and delivery progress. The worker can hold 16 named projects. Restore in the original dimension with the same owner. Restoration moves the job back to its original slot. Shelve any conflicting work first. An interrupted physical step may require replanning. Stored projects do not lock items in the worker's inventory.

To change an existing destination or target, use these owner commands during the job.

```text
@Mara redirect delivery 10 64 -8
@Mara redirect destination 14 64 -7
@Mara substitute minecraft:oak_planks minecraft:birch_planks 16
```

Redirecting a delivery preserves items already delivered. Only remaining units go to the new container. A substitution sets a new total inventory target. Both changes invalidate the old approach and allow replanning.

## Automatic restocking

```text
@Mara maintain contents 10 64 -8 16 minecraft:stick 64
@Mara maintain contents 12 64 -8 8 minecraft:oak_planks 32 craft
@Mara watches
@Mara pause maintenance
@Mara resume maintenance
@Mara clear watches
```

The first example maintains 16 sticks in a container and allows up to 64 sticks to be delivered over the life of the watch. The second allows crafting missing planks, with a lifetime delivery allowance of 32. The allowance measures delivered items. Crafting can consume other resources and produce a batch larger than the immediate shortage. Omitting `craft` uses only carried supplies. Set the worker to stay so that restocking can run when idle. Manual jobs take precedence. A second worker of the same owner checks for an active refill or delivery to that container before starting another. Readings require loaded, accessible storage. A failed refill waits a minute before retrying. Stopping the worker also pauses maintenance. Clearing watches removes the rules.

## Places and tool discovery

```text
@Mara mark workshop
@Mara mark output 10 64 -8
@Mara places
@Mara locate output
@Mara unmark output
@Mara Which registered item IDs contain iron_nugget?
@Mara Inspect the tools available at the output barrel.
```

A mark without coordinates records the block under the worker. Up to 64 marks survive world saves. The model sees up to six, with names mentioned in the request first. A check compares the current block ID with the saved ID. It cannot identify a replacement of the same type. Unloaded, distant, protected and other-dimension marks are unverified. The worker does not load chunks for this check. The catalog searches registered item IDs. Tool discovery lists actions and parameters, installed Create and AE2 support, and storage capabilities visible from above at a specified block.

## Owner review

```text
@Mara review off
@Mara review above 32
@Mara review always withdraw
@Mara review always skill
@Mara review
@Mara approve order
@Mara deny order
```

Automatic quantity review for supply orders (craft, gather, withdraw, deposit, including unbounded count 0 / "all", short chat plans and helper assignments) is **off by default**. To turn threshold-based review back on, set `review above` to a value from 0 to 2304 per worker. Zero requests review even for one unit; positive values review supply orders above that count and unbounded supply orders. Use `review off` to disable automatic quantity review again. Direct model attack orders always require review. Approval covers one proposal for up to 1,200 server ticks. Denial or expiry pauses an active job. Replacing the order or reloading invalidates the approval. The threshold is per proposal. It does not cap total project costs, recipe ingredients or manual commands. Maintenance has its own explicit delivery allowance. Experimental skills use the live skill rules above.

Use `review always` followed by `craft`, `gather`, `deposit`, `withdraw`, `delegate`, `goto`, `guard`, `follow` or `skill` to add a review regardless of quantity. Use `review default withdraw` to restore the normal rule for withdrawals. These settings persist per worker. A matching step in a short chat plan triggers review of the entire plan. For saved skills, use `review always skill` to preview each program and `approve skill NAME` for one run. These settings apply to proposals. Internal movements, recipe substeps and the actions of an approved helper or maintenance rule continue under the original approval.

## Shared supplies and monitoring

`materials` shows unfinished withdrawals by the same owner's other workers in the current dimension. Before a competing withdrawal, the worker checks the storage for enough items to satisfy both requests. A saved withdrawal keeps its claim until it finishes or is replaced. This coordinates the mod's chat jobs and skill withdrawals at a given block position. It cannot lock inventory against people, pipes or other access points. A helper's death or dismissal reports partial delivery and wakes the lead to replan with current inventory and available helpers.

Every contents watch reports net change per game minute over up to 60 seconds of recent samples. Compare input and output watches in `watches`. The reading includes additions and removals from players and other machines. A gap beyond ten seconds, a world reload, or a failed read starts a fresh sample window.

## Learning from a change in the world

```text
@Mara Develop a new reusable skill called stockpile. Deposit four sticks into the barrel one block east of you. Measure success as four more sticks in that barrel.
@Mara Show me the stockpile skill.
@Mara Run stockpile.
@Mara approve skill stockpile
```

Inspect the preview each time. The skill records the reading at the start and end of each approved run. In this example an existing stack of five needs to reach nine. A second run starting at nine needs to reach thirteen. Two successful real jobs can promote the candidate. Learning is available during normal play. The owner can use `/npc skill Mara last` to review the result.

The target is a block offset from the worker at the beginning of the run. Moving during the run does not move the target. A block goal checks for a specific block ID appearing there. An already matching block does not earn a trial. Other goals check for an increase in item count, stored energy, first-tank fluid amount or absolute Create RPM. Increases can range from 1 to 2304 units. Storage readings use the top face and require a complete view of at most 128 slots. A trial must execute a physical action. Concurrent activity can affect the reading, so a net change alone cannot attribute production to a specific player or machine.

## Coordinated building

```text
@Mara Build cobblestone at 10 64 -8 and have Mason build cobblestone at 12 64 -8.
@Mara materials
@Mara review
@Mara approve order
```

Use actual coordinates and the names of workers you own. Each blueprint holds up to 64 absolute block positions. Optional orientation fields are axis, facing, horizontal_facing and rotation. The lead checks missing cells and assigns each to one builder. A helper must be idle, nearby, in LLM mode and in the same dimension. The lead takes over unassigned cells. The preview shows who would build each part. Review includes permission to fetch or craft missing building supplies. A change in available builders or missing cells requires a fresh check.

The builder skips occupied sites and uses normal placement and protection checks. Clear obstructions before resuming. Completion requires the requested block IDs and orientations to match together. Inventory contents, wiring behavior and machine output need separate checks.

## Waking on machine readings

```text
@Mara When there are at least four sticks in the barrel at 10 64 -8, withdraw four.
@Mara Remind me when the motor at 12 64 -8 reaches 64 RPM.
```

A job or reminder can wait for an item count in storage, stored energy, first-tank fluid quantity or absolute rotational speed. These are minimum readings at an absolute location in the original dimension. Unavailable readings keep the job waiting. The worker checks locally while the owner is online. No model call is needed to poll the condition. Get back within 128 blocks of the site and make sure the chunk is loaded if a reading remains unavailable.

## Example project with Create

The `ironproject` integration test starts with a connected motor, a water supply that opens after repair, a guarded wash channel and a barrel containing the parts. The worker starts empty. The following example uses different coordinates. Substitute actual positions for your site. The depot should sit one block below the fan's stream, two blocks east of the fan.

```text
@Mara Build a Create washer with a depot at 10 64 8 and an east-facing encased fan at 8 65 8. First withdraw one crushed raw iron, two depots and one fan from the barrel at 11 64 5. Keep a spare depot for repairs. Use the washer to make nine iron nuggets.
@Mara materials
@Mara approve order
```

Review the proposed build before approving it. The server verifies the requested blocks and orientations together. If a depot disappears before the job finishes, the model can inspect the site and request a repair pass. Approve the missing placements after checking the revised preview. The test deliberately removes the first depot, checks that the spare is used, observes crushed raw iron inside the replacement and checks the worker has nine iron nuggets at completion. This example uses one existing input and utility connections. It does not supply an infinite source of iron.

## Sustained production and measured history

```text
@Mara Keep nine iron nuggets in the barrel at 12 64 8 continuously. Use one crushed raw iron from the barrel at 11 64 5 per batch of nine nuggets.
@Mara review
@Mara approve order
@Mara watches
@Mara pause maintenance
@Mara resume maintenance
```

A proposed maintenance rule requires owner approval once. It runs locally while the owner is online and the worker is idle on a stay order. A typed rule from the owner can also set this up directly.

```text
@Mara maintain contents 12 64 8 9 minecraft:iron_nugget continuous craft from 11 64 5 create:crushed_raw_iron 1 9
```

Use a number in place of `continuous` for a lifetime delivery limit. Check that the worker can reach both containers and has access to the needed equipment. A supplied rule waits for a complete batch of inputs, after subtracting what the worker carries. It deposits carried output first. The usual crafting planner chooses a recipe and can use other available resources. A batch declaration is a replenishment setting, not a recipe restriction. A failed step delays the next attempt. `stop` pauses maintenance and `clear watches` removes the rules.

Each rule records units withdrawn from its input barrel, matching outputs collected directly from supported Create machine handlers and units actually delivered. These totals can differ because the worker may carry surplus or deliver existing inventory. They exclude passive changes to the output barrel. The net rate still includes everyone. Recovery alerts require two consecutive healthy readings.

```text
@Mara lessons
@Mara lessons iron
@Mara forget lesson machine/minecraft:iron_nugget
```

The worker retains up to 64 measured outcomes separately from its recent messages and notes. Results from a newer run replace older observations for the same key. A saved destination or machine result is historical and may no longer be usable. `forget history` clears these records along with the rest of the journal.

## Build a washing station from nearby power

```text
@Mara Design and build a working Create washing station using the nearby power and the parts you carry. Choose the layout yourself. Then wash your crushed raw iron into nine iron nuggets.
@Mara review
@Mara approve order
```

Provide a horizontal powered shaft, cogwheel or motor within 12 blocks, turning at 32 RPM or faster, with clear space and a solid floor on the discharge side. Supply seven glass blocks, one iron bars item, an encased fan, a depot, a water bucket and the crushed ore. The planner fits a supported layout to the direction of rotation and checks both sides for access. It uses loaded terrain and checks building permissions. It cannot design an arbitrary factory or generate its own power.

Check the proposed positions before approving construction. Wait for a second review when the worker reaches the service step. Use `@Mara approve order` again to pour water or `@Mara deny order` to pause. The worker checks the channel and its line of sight again, pours from the bucket and checks for a working washing stream at the depot. Completion also requires the requested inventory.
