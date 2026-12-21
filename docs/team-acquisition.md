# Team acquisition experiment

Use `/npc teamacquire g1 minecraft:stick 16` with one to eight awake bots on standing orders. Two bots can each reserve eight sticks. If one produces three and unloads, the other can finish its own eight and claim the remaining five over subsequent batches. Output stays in each worker's inventory. Normal craft acceptance cancels training and clears formation.

## Planning and feedback

A server-thread TeamGoal grants one batch per worker in constant time. The existing craft planner and skills execute it. Success increases that worker's preferred batch by one up to 32. Failure credits partial inventory gains, releases the reservation, halves the preference and delays the worker 200 game ticks. Six failures close bidding while current batches drain. A replacement order withdraws that worker on its next brain tick.

The command uses zero strategic calls. An optional Java strategy supplies one initial batch size per goal (1-32, otherwise 8). Team orders and nested steps bypass stuck inference. No model service is wired to this experiment.

## Restart and unload

BotRegistry saves each team once alongside bot records. The checkpoint stores member UUIDs by slot, item, outstanding count, failure budget used, batch preferences and absolute retry ticks. It deducts each active batch's inventory gain capped at its claim. The saved order is the standing order, so loading never replays a stale batch or its suborders. Saving leaves live reservations intact.

Sleep, removal and respawn retire the claim and return unfinished work immediately. On wake, workers rejoin the shared goal and take fresh claims. Removing all workers abandons the goal.

## Limits

Vanilla playerdata and the overworld registry save separately. A crash between writes can lose or duplicate credit. Inventory deltas can include unrelated pickups, and recipe surplus or pending external work can exceed the requested count. Interrupted suborders may leave placed stations behind. Scheduling depends on tick order. There is no shared delivery or model-backed strategy.

## Verification

Run `gradlew test` for simulated coordination, cooldowns, strategy calls, restart and repeated unload. The dedicated TeamGoalTests.teamCheckpoint test exercises two server players, an inventory change, registry NBT round-trip and sleep. It simulates loading in memory without restarting a process.
