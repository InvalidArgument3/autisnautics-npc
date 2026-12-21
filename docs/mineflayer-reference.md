# Mineflayer reference: lessons, limits and gaps

Research snapshot: December 20, 2026. This is a design reference, not a dependency. No Mineflayer code is copied into this repository.

Upstream projects reviewed, pinned to the commits below:

| Project | Role | Pinned commit | Licence |
|---|---|---|---|
| [PrismarineJS/mineflayer](https://github.com/PrismarineJS/mineflayer) 4.39.1 | Core Node.js client API | `34bcfd254585f6cda0da17cb4b0f88537fdc7659` | MIT |
| [PrismarineJS/mineflayer-pathfinder](https://github.com/PrismarineJS/mineflayer-pathfinder) | Third-party pathfinding plugin | `0eb15c14c441df8a93501430ff42c2130cc11ec9` | MIT |
| [PrismarineJS/mineflayer-collectblock](https://github.com/PrismarineJS/mineflayer-collectblock) | Third-party collection plugin | `2e3a79cc1ba6d233272287cb8eb54cd74b599099` | MIT |
| [PrismarineJS/mineflayer-pvp](https://github.com/PrismarineJS/mineflayer-pvp) | Third-party combat plugin | `82e19b6ac66555f81d1e8e2f749233b4ae0bac4f` | MIT |
| [PrismarineJS/mineflayer-statemachine](https://github.com/PrismarineJS/mineflayer-statemachine) | Third-party FSM plugin | `30193e6d7fec2754a3de72876abeeaf6931cd23d` | MIT |

Mineflayer is a **client** library: it opens a Minecraft protocol connection as a player, runs its own local physics and world view, and sends player packets to a server. It is not a server mod and has no authority over the world. Our bots are the opposite design: real server-side `ServerPlayer`s (`architecture.md` section 1) running a server tick, with no client connection and no protocol authentication.

## Core vs plugins

The distinction matters when reading Mineflayer's feature list: much of what looks like "Mineflayer" is an external npm package maintained separately.

- **Core** is the `mineflayer` package. `lib/plugins/` contains built-in internal plugins such as `physics`, `blocks`, `digging`, `inventory`, `craft`, `chest`, `place_block`, `entities`, `chat`, `game`, `health`, `ray_trace`, `scoreboard`, `team`, `tablist` and `boss_bar` ([loader.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/loader.js#L4-L52)). Its protocol, chunk, block, item, recipe and physics libraries come from the `prismarine-*` / `minecraft-protocol` / `minecraft-data` packages ([package.json](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/package.json)). Plugins are injected with `bot.loadPlugin(plugin)` and should namespace their API ([api.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/api.md#L1816-L1846)).
- **Third-party plugins** are listed separately in [docs/README.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/README.md#L201-L224): pathfinder, collectblock, pvp, tool, statemachine, auto-eat, prismarine-viewer and others. They are separate repositories and npm packages with their own release cadence and dependencies. For example, collectblock requires pathfinder and tool ([index.ts](https://github.com/PrismarineJS/mineflayer-collectblock/blob/2e3a79cc1ba6d233272287cb8eb54cd74b599099/src/index.ts#L1-L27)), and pvp requires pathfinder ([README.md](https://github.com/PrismarineJS/mineflayer-pvp/blob/82e19b6ac66555f81d1e8e2f749233b4ae0bac4f/README.md)).
- **Consumers** such as Mindcraft and Voyager are listed as projects using Mineflayer, not as part of it ([docs/README.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/README.md#L235-L247)). Mineflayer core does not contain an LLM planner or task loop.
- **Our optional integrations** are the server-side equivalent of optional modules: `Compat.init` checks `ModList`, enables each integration in isolation, and logs once and disables it if the installed mod version is unsupported ([Compat.java](../src/main/java/dev/autisnautics/npc/compat/Compat.java)). They do not need a Node.js or JavaScript runtime.

## Client/server limitations

| Topic | Mineflayer client | Our bots |
|---|---|---|
| Where it runs | Node.js process (Node >= 22 per `package.json`) connecting as a player; MIT core, version support list in [version.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/version.js) | Inside the Minecraft server, `BotPlayer extends ServerPlayer` ([BotPlayer.java](../src/main/java/dev/autisnautics/npc/bot/BotPlayer.java)) |
| Authentication | Offline or Microsoft/Yggdrasil account, client tokens, server-side login/anti-cheat applies ([docs/README.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/README.md#L77-L99)) | Normal `ServerPlayer` login path, no network account; bots are in the player list and player tracking ([architecture.md](architecture.md) section 1) |
| World view | Client-side copy built from chunk packets in `prismarine-world`; only chunks the server sends to that client are known ([blocks.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/blocks.js#L23-L27), [blocks.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/blocks.js#L70-L93)) | Server-side immutable snapshots and remembered sections, planned off-thread ([architecture.md](architecture.md) section 3b) |
| Physics and movement | Local `prismarine-physics` simulation on a 50 ms tick, capped catch-up, position/look packets sent to server ([physics.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/physics.js#L56-L108)) | Server runs vanilla player physics in `BotPlayer.tick()`; brain sets the same inputs (`zza/xxa`, jump, look, selected slot) and `Player.doTick()` runs locally ([BotPlayer.java](../src/main/java/dev/autisnautics/npc/bot/BotPlayer.java)) |
| Modded content | Sees vanilla registry data from `minecraft-data`; modded blocks, items, recipes, menus, attachments and custom packets are not modelled | Bots are real players using normal server code paths, so pack mods see them and their items work ([architecture.md](architecture.md) section 1) |
| Client-only kicks/channels | Server mods can kick a client missing a negotiated channel; protocol/client version mismatch can disconnect ([docs/FAQ.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/FAQ.md)) | No client, so `BotPacketListener` claims every channel and ignores kicks while the server runs ([BotPacketListener.java](../src/main/java/dev/autisnautics/npc/bot/BotPacketListener.java)) |
| Authority | Every dig, place, click, attack and use is a request; server plugins/claims/anti-cheat can refuse it. Mineflayer waits for transaction/block-update acks and reports refusal ([inventory.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/inventory.js#L513-L560), [place_block.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/place_block.js#L11-L42)) | Server is authoritative; `Miner` uses `ServerPlayerGameMode` and refuses protected terrain, `Protection` checks claims/permissions before acting ([Miner.java](../src/main/java/dev/autisnautics/npc/ai/Miner.java), [architecture.md](architecture.md) section 3) |
| Chat | Parses client chat packets; custom server/plugin chat needs user regex patterns or `messagestr` ([chat.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/chat.js#L19-L98), [FAQ.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/FAQ.md#L26-L33)) | Server-side `ServerPlayer` chat and whisper `Component`s; no regex parsing needed; LLM chat is owner-filtered (`BotManager.chat`) |
| Rendering/input | Client view; optional prismarine-viewer shows blocks; active items need client controls | No client render; debug overlay is first-party; some active items that require client controls are not implemented (`README.md`) |
| Runtime/dependencies | Node.js, npm packages, protocol version drift; plugins trail or depend on other plugins | Java 21, NeoForge 21.1.265, Minecraft 1.21.1; optional compat classes fail closed |

## Prioritized concrete lessons mapped to our code

### P0 - Keep the validated server-side task boundary

**Upstream evidence.** Mineflayer core is an action API, not an AI: pathfinding, collection, PVP and state machines are external plugins ([docs/README.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/README.md#L201-L224)); Mindcraft/Voyager are consumers ([docs/README.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/README.md#L235-L238)). Core exposes primitives such as `dig`, `placeBlock`, `clickWindow`, `attack`; these are client requests whose outcome depends on the server.

**Mapped to us.** We already have the stronger version of this boundary:

- `Request.SYSTEM` and `Request.TOOL_SCHEMA` force one `give_order` tool with a fixed action enum ([Request.java](../src/main/java/dev/autisnautics/npc/llm/Request.java)).
- `OrderReader.read` type-checks, range-checks, checks ownership, rejects player targets, checks loaded chunks and returns one short English error instead of a partial order ([OrderReader.java](../src/main/java/dev/autisnautics/npc/llm/OrderReader.java)).
- `BotBrain.accept(Order)` is the only entry into movement/action state; model output never touches inputs or commands ([Order.java](../src/main/java/dev/autisnautics/npc/ai/Order.java), [architecture.md](architecture.md) section 2).
- Answers return through `LlmService`'s queue and are applied on the server thread in `BotManager.tick`, after the world may have changed ([LlmService.java](../src/main/java/dev/autisnautics/npc/llm/LlmService.java), [BotManager.java](../src/main/java/dev/autisnautics/npc/bot/BotManager.java)).

**Gap / follow-up.** `OrderReader` exposes 12 actions (`follow`, `stay`, `come`, `none`, `goto`, `guard`, `attack`, `gather`, `craft`, `deposit`, `withdraw`, `say`) while `Order.Type` has many more (build, give, sit, breed, encode, install pattern, ME fluid, fish, buy, sell, bank, and others) ([Order.java](../src/main/java/dev/autisnautics/npc/ai/Order.java), [OrderReader.java](../src/main/java/dev/autisnautics/npc/llm/OrderReader.java)). Keep that allow-list deliberate: add an action only with a schema entry, validation, bounds, ownership/claim checks and a GameTest case. Do not expose raw commands or arbitrary item/entity ids that bypass `OrderReader`.

### P0 - Treat every action as a request with an explicit outcome

**Upstream evidence.** Mineflayer waits for server transaction confirmation on window clicks and throws on refusal or timeout ([inventory.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/inventory.js#L513-L560), [inventory.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/inventory.js#L576-L674)). `placeBlock` waits for the reference block update and throws if the server still shows the old block ([place_block.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/place_block.js#L11-L42)). Digging computes expected time and finishes on a server block update, with abort/finish events ([digging.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/digging.js#L18-L127)).

**Mapped to us.** We do not need client transaction packets, but we do need post-condition checks:

- `Miner` checks protection, counts progress and marks failure when progress stalls or times out (server refusal/claim) ([Miner.java](../src/main/java/dev/autisnautics/npc/ai/Miner.java)).
- `Navigator` validates the next step in the live world, re-searches on a hazard, limits failed placements and rejects unloaded/ungenerated terrain ([Navigator.java](../src/main/java/dev/autisnautics/npc/ai/Navigator.java)).
- `Clicks` uses the same server menu calls a client click leads to (`menu.clicked`, `gameMode.useItemOn`) and returns how many items moved/consumed ([Clicks.java](../src/main/java/dev/autisnautics/npc/ai/Clicks.java)).

**Gap / follow-up.** Mineflayer's click path has a named timeout and refusal error at one boundary. Our `Clicks.shift`/`move` return a count and rely on callers to re-read the menu/world; keep that contract and add timeout/unchanged-state guards if a future container or modded menu can accept a click without changing the expected slot. In particular, do not assume a menu click succeeded just because no exception was thrown.

### P1 - Keep path planning off the tick, with explicit invalidation and bounded search

**Upstream evidence.** Pathfinder's A* yields after `tickTimeout` (40 ms per tick) and stops at `thinkTimeout` (default 5000 ms) or search radius, returning partial/noPath results ([astar.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/lib/astar.js#L33-L121)). Its controller resets the path on nearby block updates and adjacent chunk loads, monitors goals for dynamic movement, and stops cleanly at a node rather than mid-air ([index.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/index.js#L38-L41), [index.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/index.js#L122-L168), [index.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/index.js#L400-L427)).

**Mapped to us.** Our `think` package is already better isolation: pure `PathWorld`/`AStar`, reused arrays, worker threads (`LocalPool`), remote brains, section stamps and a `Check` job before use ([architecture.md](architecture.md) section 3b). `Navigator` re-searches on live hazards and has bounded retries; `PathService` rejects failed starts with a cooldown ([architecture.md](architecture.md) section 3).

**Gap / follow-up.** Pathfinder supports composite goals (`GoalCompositeAny`, `GoalCompositeAll`, `GoalInvert`) and dynamic entity goals (`GoalFollow`, `hasChanged`) as first-class objects ([goals.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/lib/goals.js#L227-L360)). Our `Order` is a flat record with a `resume` chain; `follow` always means the owner, `attack` stores a resolved UUID. If LLM mode later needs multi-step or dynamic target orders, represent them as validated data resolved on the server thread (target UUID/type, timeout, resumable parent), not as recursive callbacks or client-side goals.

### P1 - Keep explicit movement safety and cost rules

**Upstream evidence.** Pathfinder's `Movements` exposes individual costs and safety switches (`digCost`, `placeCost`, `liquidCost`, `entityCost`, `dontCreateFlow`, `dontMineUnderFallingBlock`, `allow1by1towers`, `allowParkour`, `allowSprinting`, `maxDropDown`, `blocksCantBreak`, exclusion areas for step/break/place) ([movements.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/lib/movements.js#L19-L114)). It also gives entity intersections a soft cost ([movements.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/lib/movements.js#L168-L196)). Note its comment that `canOpenDoors` defaults to false because it causes issues on some servers ([movements.js](https://github.com/PrismarineJS/mineflayer-pathfinder/blob/0eb15c14c441df8a93501430ff42c2130cc11ec9/lib/movements.js#L105-L106)); our server-side door handling does not have that client/server click race.

**Mapped to us.** `Costs` is in ticks and keeps the heuristic admissible ([Costs.java](../src/main/java/dev/autisnautics/npc/path/Costs.java)). `McPathWorld` treats block entities and `never_break` as unbreakable, charges a break cost for sand/gravel above, refuses breaks next to fluid to avoid flooding, and asks `Protection` for foreign chunks ([McPathWorld.java](../src/main/java/dev/autisnautics/npc/ai/McPathWorld.java)). Config `allowBreaking`/`allowPlacing`, protection zones, claims and ships are explicit layers ([architecture.md](architecture.md) section 3).

**Gap / follow-up.** Two differences to keep in mind rather than blindly port:

1. Our path world is intentionally block-only: `Snapshots`/`Job` carry no entity list, so there is no soft mob-avoidance cost like pathfinder's entity intersections. Dynamic threats stay in `BotBrain`/`Combat` and live `Navigator` hazard checks. If reports show bots walking into creepers or mobs during ordinary travel, add a live entity cost outside the pure `think` package rather than putting entities into snapshots.
2. Pathfinder hard-avoids mining under falling blocks (`dontMineUnderFallingBlock`); our break cost only triples for a falling block above ([McPathWorld.java](../src/main/java/dev/autisnautics/npc/ai/McPathWorld.java)). Review this if sand/gravel cave-ins cause failed steps; it is a safety tradeoff, not a missing feature to copy blindly.

### P1 - Keep action composition clean, but make cancellation explicit

**Upstream evidence.** Collectblock is a thin composition layer over pathfinder + tool + inventory: it revalidates the target block and `safeToBreak` before mining, equips a suitable tool (optionally fetching from a chest), deposits when full, and cancels the old task by stopping the path and waiting for its finish event ([CollectBlock.ts](https://github.com/PrismarineJS/mineflayer-collectblock/blob/2e3a79cc1ba6d233272287cb8eb54cd74b599099/src/CollectBlock.ts#L61-L97), [CollectBlock.ts](https://github.com/PrismarineJS/mineflayer-collectblock/blob/2e3a79cc1ba6d233272287cb8eb54cd74b599099/src/CollectBlock.ts#L216-L294)). PVP separates graceful `stop()` (waits for `path_stop` with timeout) from `forceStop()`, follows a dynamic target, and paces attacks per weapon cooldown ([PVP.ts](https://github.com/PrismarineJS/mineflayer-pvp/blob/82e19b6ac66555f81d1e8e2f749233b4ae0bac4f/src/PVP.ts#L36-L51), [PVP.ts](https://github.com/PrismarineJS/mineflayer-pvp/blob/82e19b6ac66555f81d1e8e2f749233b4ae0bac4f/src/PVP.ts#L94-L107), [PVP.ts](https://github.com/PrismarineJS/mineflayer-pvp/blob/82e19b6ac66555f81d1e8e2f749233b4ae0bac4f/src/PVP.ts#L159-L295)).

**Mapped to us.** Our skill composition is already deeper and server-side: `Gatherer`, `Crafter`, `Hauler`, `Builder`, `HarnessDrill`, `Combat`/`Weapon`/`Melee`/`Shield`/`Bow`, and `compat` modules. One behaviour drives inputs per tick; attack charge, shield timing, weapon score and modded combat APIs are implemented natively ([architecture.md](architecture.md) section 2). PVP's hardcoded `AttackSpeeds.json` is a good example of a plugin limitation we avoid: modded weapons fall back to a default ([Cooldown.ts](https://github.com/PrismarineJS/mineflayer-pvp/blob/82e19b6ac66555f81d1e8e2f749233b4ae0bac4f/src/Cooldown.ts#L1-L25)); our `Weapon`/`InventoryHelper` work from live item data.

**Gap / follow-up.** Collectblock's explicit cancel-and-wait contract is worth mirroring in tests whenever an order that owns a server-side job is replaced (HarnessDrill, active crafting/breeding, storage routes, AE2 jobs). Existing code releases these in per-skill paths; add cancellation tests for new multi-step LLM orders so a replaced order cannot leave a drill, open menu or queued craft behind.

### P1 - Keep modularity optional and version-tolerant

**Upstream evidence.** Mineflayer's plugin loader is idempotent and warns that plugin load order is dynamic ([api.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/api.md#L1816-L1846), [FAQ.md](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/docs/FAQ.md#L125-L129)). External plugins depend on each other and have separate release histories (collectblock and pvp require pathfinder; pvp/collectblock/statemachine were last updated at different times from core).

**Mapped to us.** `Compat.init` enables each mod integration only when its mod is loaded and catches `Exception | LinkageError`, logging once and disabling that integration rather than crashing the server ([Compat.java](../src/main/java/dev/autisnautics/npc/compat/Compat.java)). The architecture matrix documents optional integrations and graceful absence ([architecture.md](architecture.md) section 6). This is the right pattern; do not add a hard dependency on an unattended runtime or an external bot plugin.

**Gap / follow-up.** Keep the compatibility matrix current when adding a `Compat` entry; several checks are grouped by mod and multiple features per mod (for example harness sub-features and Create pieces) should remain individually logged so a failure isolates the feature, not the whole mod.

### P2 - Expand LLM context only from bounded server data

**Upstream evidence.** Mineflayer core exposes rich client-side state useful to an agent: entities and velocity/interpolation ([entities.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/entities.js#L236-L292)), block lookup and raycasting ([blocks.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/blocks.js#L209-L238), [ray_trace.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/ray_trace.js#L5-L70)), health, inventory, game mode/dimension, scoreboard, team, tab list, boss bar, time and weather via internal plugins ([loader.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/loader.js#L4-L52)). Its chat pattern API handles multi-line/custom chat ([chat.js](https://github.com/PrismarineJS/mineflayer/blob/34bcfd254585f6cda0da17cb4b0f88537fdc7659/lib/plugins/chat.js#L19-L98)).

**Mapped to us.** `Request` sends bot name, current order, rounded position, health, inventory counts, block names in a 5x3x5 box around the bot, and the last 6 owner messages; it deliberately omits other players' names, UUIDs, addresses and claims ([Request.java](../src/main/java/dev/autisnautics/npc/llm/Request.java), [BotManager.java](../src/main/java/dev/autisnautics/npc/bot/BotManager.java)). `BotBrain` adds failure text for L4 "ask when stuck" and enforces one pending ask, at most two without success and a one-minute interval ([BotBrain.java](../src/main/java/dev/autisnautics/npc/ai/BotBrain.java)).

**Gap / follow-up.** The model does not currently receive dimension, time/weather, nearby entities (hostile/friendly counts, owner distance), or a structured failure reason separate from the injected "I got stuck" message. These are bounded, privacy-safe additions with clear value for planning; add them one at a time with a GameTest and keep the "no other player identifiers" rule. Do not copy Mineflayer's client chat regex parsing; on our side chat is already structured `Component` data.

### P2 - Keep server tick and client-side state machines separate

**Upstream evidence.** Mineflayer-statemachine is an optional JS plugin for nested finite state machines and transitions, mainly to organise client bot behavior ([README.md](https://github.com/PrismarineJS/mineflayer-statemachine/blob/30193e6d7fec2754a3de72876abeeaf6931cd23d/README.md)). It adds a dependency and a second state layer on top of the bot process.

**Mapped to us.** `BotBrain` already has a deterministic priority pipeline: air, creeper escape, blocking shots, danger scan, fight, then the standing `Order`; only one behaviour drives inputs per tick and the `Order` is saved in `BotRecord` ([architecture.md](architecture.md) section 2, [Order.java](../src/main/java/dev/autisnautics/npc/ai/Order.java)). A JS FSM would duplicate the server tick and could race the server world.

**Gap / follow-up.** None to port. If LLM multi-step plans are added, keep the plan as persisted data and let the existing priority pipeline arbitrate; do not introduce a second scheduler.

## Gaps summary

| Priority | Gap | Evidence in our code | Suggested follow-up |
|---|---|---|---|
| P0 | LLM allow-list covers 12 orders while `Order.Type` has more actions | `OrderReader.java` switch; `Order.java` enum | Add actions one by one with schema, validation and GameTests; never expose raw commands |
| P0 | Menu click post-conditions/timeouts are per-skill rather than one shared contract | `Clicks.java` `shift`/`move`/`use`; `Miner.java` refusal handling | Centralize timeout/unchanged-state guards if future containers can ignore clicks |
| P1 | Flat `Order` has no composite or dynamic entity goal like pathfinder goals | `Order.java` `resume` chain; `OrderReader.java` `attack`/`follow` | If adding multi-step or entity-follow plans, use validated data resolved server-side and resumable |
| P1 | Path world has no entity-avoidance cost (block-only snapshots) | `architecture.md` section 3b; `Navigator.java` live hazard checks | Keep threats in `BotBrain`/`Combat`; add live entity cost only if travel reports justify it |
| P1 | Falling-block break cost is soft (x3), not hard avoid | `McPathWorld.java` `computeBreak` | Review against sand/gravel failure reports before changing safety policy |
| P1 | Cancellation cleanup needs explicit tests for new multi-step orders | per-skill cleanup in `HarnessDrill`, crafting/breeding, AE2, storage routes | Add cancel/replace GameTests whenever an order owns a server-side job |
| P2 | LLM Request lacks dimension, time/weather, nearby entities and structured failure field | `Request.java` fields; `BotManager.ask`; `BotBrain.tryAskStuck` | Add bounded context and structured failure with fake-client tests, preserving privacy rules |
| P2 | No client-side rendering; some active items needing client controls are unsupported | `README.md`; `architecture.md` section 1 | Keep server-side; use debug overlay/tests, do not add a client bot runtime |

## Verification

- Upstream commits and file links above were checked on December 20, 2026; every URL is pinned to a commit and returned HTTP 200.
- Relative documentation links were checked against this repository's files.
- No upstream code was copied and no build dependency was added; this is a docs-only reference.
