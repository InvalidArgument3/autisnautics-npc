# Shared acquisition goals

Select one to eight awake NPCs on standing orders. Assign bots to a numbered group, then choose one of the two command paths below. Each target counts additional items across the whole group. Items stay in the workers' inventories.

```text
/npc group Cora 1
/npc group Alice 1
/npc teamacquire g1 minecraft:stick 16
```

The exact command runs locally, including in script mode. For natural language, configure [a provider](adaptive.md), wait for any current work to finish and enable LLM mode for all selected bots.

```text
/npc mode g1 llm
/npc teamask g1 "Make 16 sticks altogether in batches of 8 sticks."
```

Both commands accept a name, a group such as `g1`, or `all`. A normal replacement order such as `/npc stay Cora` withdraws that worker. Use `/npc stay g1` to stop the whole group. A team request can replace training and clear formation when crafting starts.

## Model boundary

The owner chooses the workers. One logical model request sends the text, team size and lead worker's name, order, position and health. The response can specify only an acquisition target and an optional initial batch preference. The server checks the item, count (1–2304), batch preference (1–32), live membership, ownership, LLM mode and pending request on every worker before starting. A new order to a selected worker invalidates a pending team response. A failed or invalid response starts no work. The transport can retry transient provider errors.

The server assigns batches, tracks inventory and handles interruptions locally. Team work uses the existing crafting and prerequisite logic. Individual adaptive skills remain available through `/npc ask` and `/npc skill`. Team requests do not execute arbitrary plans or pool inventories.

## Accounting and recovery

One reservation per worker is allowed. The scheduler uses the output size of a matching same-ID crafting recipe to round the preferred batch when possible. It credits measured inventory gains including recipe surplus, bounded by the whole outstanding target. A short batch releases the rest of the reservation and halves the worker's preference. That worker waits 200 game ticks before retrying. Success increases its preference by one up to 32. Six failures end new bidding while active batches drain.

BotRegistry saves each team once, with slot membership, item, outstanding count, failure count, preferences and retry ticks. It deducts current inventory gains from the saved target and saves standing orders in place of active batches. Saving leaves live reservations intact. Sleep, removal and respawn release unfinished work. On wake a retained member can claim new work. Removing all workers abandons the goal.

Vanilla playerdata and the registry save separately. A crash between writes can affect credit. Unrelated pickups can count toward progress. Indivisible recipes and already-running operations can still produce extra items. Interrupted suborders may leave stations behind.

## Headless verification

Select `NPC_RETEST=teamcheckpoint,teaminterrupt,teamreject,emberteam` in the staged GameTest server. Set `NPC_EMBER_TEST=true` with an OpenRouter key for a live team request. Without that flag the team test uses a controlled response. The checkpoint test performs an in-memory registry save and reload and a real worker sleep.
