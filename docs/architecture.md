# Architecture

Mod id `autisnautics_npc`, Minecraft 1.21.1, NeoForge 21.1.265, Java 21, ModDevGradle. Licence GPL-3.0-or-later.

The goal is NPC bots that *are* players on the server, so every mod's items, guns, spells, curios, backpacks and
harnesses work through normal player code paths. On top of that sits Warhost / Ancient Warfare 2-style hiring,
command staff, army control and formations.

## 1. The bot is a real server-side player

`BotPlayer extends ServerPlayer` (Carpet-style, not NeoForge `FakePlayer`):

| Piece | What it does |
|---|---|
| `BotConnection` | A `Connection` on an `EmbeddedChannel` that never sends or receives. |
| `BotPacketListener` | `ServerGamePacketListenerImpl` subclass swapped in by `PlayerListMixin` that drops outgoing packets without encoding them (no per-tick allocation for packets nobody reads). |
| `PlayerList.placeNewPlayer` | Bots join through the normal login path, so they are in the player list and entity tracking, and clients render them as players with equipment and a skin (copied from a named Mojang profile when `/npc hire` is given one, otherwise the default skin for the bot's UUID). |
| `BotPlayer.tick()` | Runs `ServerPlayer.tick()` (game mode, block breaking, menus), then the brain (sets the same inputs a client would: `zza/xxa`, jumping, sprinting, look, selected slot), then `Player.doTick()` (physics, item pickup, food, attack cooldown, item use). A real player gets the last part from its connection tick; we call it directly. |
| Actions | Only player calls: `attack`, `swing`, `gameMode.handleBlockBreakAction`, `gameMode.useItemOn`, `gameMode.useItem`, inventory slot changes, `openMenu`. That is why other mods' items should work unchanged: they see a `ServerPlayer` doing what a client asked for. |

Why not `FakePlayer`: NeoForge's FakePlayer is not in the player list, is not ticked, is not tracked by clients and
is explicitly treated as "not a real player" by many mods (they skip it). We want the opposite.

### Decisions about "being a player"

| Topic | Decision | Where |
|---|---|---|
| Player count / max players | Bots do **not** count towards `max-players`; a full server still admits real players. They are hidden from the tab list, `/list` and the server-list ping (owner's ruling). Clients still get a player-info entry, with `listed=false`, because they need it to draw the bot and its skin. | `PlayerListMixin` |
| Join/leave chat | No "joined the game" broadcast for bots (they wake/sleep often); the owner gets a private message instead. | `PlayerListMixin.noJoinMessage` |
| Sleeping | Bots never block skipping the night. | `SleepStatusMixin` |
| Advancements | Bots earn none (no announcements, no recipe-unlock spam, no files), and no criteria are watched for them. | `PlayerAdvancementsMixin` |
| Stats | Not recorded (`awardStat` is a no-op). | `BotPlayer` |
| Chunk loading | Bots do **not** load view-distance chunks like a player and do not drive mob spawning. An awake, working bot holds a small chunk ticket (`ticketRadius`, default 3 → 3x3 chunks). | `ChunkMapMixin`, `BotManager` |
| Ticking when far away | A bot is either **awake** (a `BotPlayer` in the world) or **asleep** (only its `BotRecord` + playerdata file; costs nothing). Idle bots (stay, or follow with the owner far away) sleep when no real player is within `idleSleepDistance` (128), and all of a player's bots sleep while the owner is offline (`sleepWhenOwnerOffline`). They wake when a player comes near / the owner logs in. | `BotManager` |
| Death | Player-like: the bot drops its inventory (gamerule `keepInventory` applies as for players), says how it died, respawns in a free spot near its owner after `respawnDelayTicks`. `dropItemsOnDeath=false` makes it keep its items. | `BotManager.respawn` |
| Ownership | Each bot has one owner UUID; only the owner commands it, opens its inventory or dismisses it. Ops (permission 2, including the console) can list and command any bot by name. | `BotRecord.isOwner`, `NpcCommands.resolve` |
| Client-mod checks and kicks | A bot has no client, so it claims every network channel (`hasChannel` is always true; whatever mods then send it is dropped) and ignores kicks while the server runs. Found on the full pack: Aeronautics Player Tilt kicks any player that doesn't negotiate its channel, which kicked bots every second. Vanilla `/kick` therefore doesn't remove a bot; use `/npc dismiss`. Kicks during shutdown still save the bot and put it to sleep. | `BotPacketListener` |
| Limit | `maxBotsPerPlayer` (default 4). | `NpcConfig` |

### Less work for bots nobody sees

A bot with a real player within `fullDetailDistance` blocks (64; spectators count) ticks exactly as a player does, every tick. So does one that fights or sees an enemy, was hurt in the last 10 seconds, rides, swims, burns, uses an item or has a container open, wherever it is. The others are **far bots**. They still are `ServerPlayer`s in the player list that other mods see ticking, with these differences (config section `bodies`):

| What | Far bot | Setting |
|---|---|---|
| Looking for items to pick up, pushing entities, comparing the inventory for changes | every 4th tick | `farScanInterval`, 1 = every tick |
| The whole tick, player tick events of other mods included, if it stands where it was told to, at full health, without effects or motion | every 4th tick, so hunger and the like run at a quarter of the speed | `farIdleTickInterval`, 1 = every tick |

`fullDetailDistance = -1` switches both off. Walking, digging and fighting are never thinned out: they run through vanilla code every tick, or the results would differ.

For **all** bots the server keeps no list of the chunks and entities their client would know about, as there is no client (`ChunkMapMixin`, `TrackedEntityMixin`). Players see bots as before, through the bot's own tracking. A mod that asks for the players tracking a chunk or entity does not get bots; `trackForBots = true` brings the vanilla lists back.

### Persistence

`BotRegistry` (a `SavedData` in the overworld) holds a `BotRecord` per bot: id, name, skin, owner, current `Order`,
asleep/awake, last position/dimension. The player itself (inventory, armour, curios attachments, health, food,
effects, position) is saved by vanilla's playerdata (`world/playerdata/<uuid>.dat`) exactly like a real player's,
so any mod that stores data on players (attachments, capabilities) gets it saved for free.

## 2. Controller: task layer ("script mode")

`BotBrain` runs once per tick per awake bot. Each tick it clears the inputs, then exactly one behaviour drives
them, in priority order: **breathe** (low on air) → **eat** (when hungry or hurt and safe, from its own food) → **fight** (an attack order, or a threat found
for the current order) → **the standing order**.

`Order` is plain data and *is* the task-call API: `follow`, `stay(pos)`, `goTo(pos)`, `guard(pos, r)`,
`attack(uuid, resumeOrder)`, `gather(blockOrTag, pos, radius, count)`, `craft(item, count)`, `deposit(pos, item)`,
`withdraw(pos, item, count)`. Commands, the staff and (later) LLM mode
only produce `Order`s through `BotBrain.accept(Order)`; nothing else touches inputs. Orders are saved, so a
restart resumes them. When an order finishes or is impossible the bot says why in chat ("smart dog": "No more
#minecraft:logs I can reach within 24 blocks (mined 11). Coming back.") and returns to following.

Skills under the brain:

- `Navigator`: follows a path; walk, sprint, jump, swim, climb, break blocks in the way, place blocks to tower/bridge.
- `Miner`: player-paced block breaking through `ServerPlayerGameMode` (correct tool chosen from inventory, break speed, drops).
- `Combat`: melee with the best weapon in inventory; looks at the target, waits for full attack charge, jump-crits, retargets whoever hit it, its owner or anyone in the owner's party. Threats: anything `Enemy`, mobs targeting one of those, players who just hurt one of them (if PvP is on and claims allow it); neutral mobs and tamed animals are left alone.
- `Gatherer`: finds the nearest matching block (a worker looks through snapshots and names the best eight, the server thread takes the first that is still there and allowed), paths to it, mines it, collects drops; repeats until count/radius exhausted or inventory full.
- `Crafter`: carries out a craft plan (below). `Hauler`: deposits to and withdraws from any container a player can open and shift-click, with the backpack's contents included.
- `Breath`: floats when there is nothing else to do, turns back for air while there is still enough of it for the way, and looks for the nearest air pocket under a roof, or else goes back to where it last breathed.
- `InventoryHelper`: best tool/weapon/food/scaffold block, slot selection.

### Crafting on request

`/npc craft <bot> <item> [count]` makes the bot gather, smelt and craft whatever the item needs, with real crafting
tables and furnaces. Deciding is separate from acting:

1. **Snapshot** (main thread, spread over ticks): `Survey` counts what can be dug up within `searchRadius` (48), and the bot's stock, tools and nearby stations are copied.
2. **Plan** (`Planner`, one low-priority worker thread): pure computation on that snapshot and an immutable `RecipeBook`. It never touches a level or an entity. The result is a plain list of steps.
3. **Act** (`Crafter`, main thread): does one step at a time through the normal skills and menus, and asks for a new plan when the world turns out different (at most 12 times).

- The recipe book is built off-thread once per recipe reload. It covers vanilla crafting, smelting, blasting and smoking types, so datapack and modded recipes of those types work, and it takes block drops from the loot tables.
- The planner settles each item once at its cheapest way to get it (Knuth's generalisation of Dijkstra). Recipe cycles can't be followed, a tag is settled by its cheapest option, and the work is bounded by the size of the book and by `maxPlanMillis`.
- If something can't be had, the bot names what is missing and stops. Not supported: stonecutting, smithing, campfires and other mods' machines.
- The bot makes the tool tier a block needs, and places and takes back its own table and furnace.
- A craft order is saved like any other. After a restart it plans again from what it now has.

### Ore: only what a bot can see

Blocks tagged `#c:ores` are special. By default (`mineUnseenOre = false`) a bot only goes for ore that it could plausibly see:
the ore has an open side, and that side belongs to the open space the bot stands in, up to 96 steps away round corners.
So cliffs, open pits and caves with a way in count; a sealed cave does not. A worker finds that space with one flood fill
per scan, and only if there is exposed ore to judge, so there are no ray casts. Stone, dirt, logs and so on are not affected.

When a craft order needs ore and none is in sight, `Mine` looks for it: down to the level where most of that ore is around
here (but not into the lava levels), then tunnels back and forth, 4 blocks apart, within the search radius. Where exactly the
ore lies has no influence on where the tunnel goes. Every two blocks it looks around, and takes what has come to light. After `mineLength`
(400) blocks of tunnel it gives up and says so. A gather order never starts a mine; it ends with "I can't see any more ...".

With `mineUnseenOre = true` bots know where all ore is and dig straight to it.

### Worn items and backpacks

- **Curios / Accessories**: `/npc equip|unequip <bot> [item]`; the slots also show in the give/take screen.
- **Sophisticated Backpacks**: a worn backpack is part of the bot's storage: `/npc stow|unstow`, and deposit, withdraw and crafting use it.

## 3. Pathfinder (our own; Baritone read for ideas only, no code)

Baritone is LGPL-3.0 and client-side; we wrote our own.

- `path/AStar`: block-grid A* with a binary heap and a primitive `long → int` open-addressing map (`LongIntMap`); node arrays are preallocated and reused, so a search allocates nothing per node.
- Moves (`Move`): `WALK`, `DIAGONAL`, `ASCEND` (jump up 1), `FALL` (safe drop), `SWIM`, `CLIMB_UP`/`CLIMB_DOWN` (ladders, vines, scaffolding), `DIG_DOWN`, `PILLAR` (jump-place below), `BRIDGE` (place against a side). Any move may first break the blocks in its way, costed by the bot's best tool's break time. Costs in `Costs` are in ticks, so the heuristic is admissible.
- `PathWorld` is the interface the search sees; `McPathWorld` implements it over the live level (reads chunk sections directly, never loads chunks, treats unloaded as solid) and `AStarTest` uses an in-memory one, which is how the core has plain JUnit tests.
- `PathService` turns every request into a job for a worker thread (next section). Only searches near ships and contraptions, and those that a land claim with exceptions has stopped, run on the server thread (`ServerThreadSearch`), under a shared budget: `nodesPerTick` and `maxMicrosPerTick`. A search that hits `maxNodes` returns the best partial path and the bot continues from its end.
- Sharing: a search that meets a path found within the last minute to the same goal, by a bot with the same abilities and rights, joins it. A search that came to nothing is not repeated from the same spot for 2 s, then 4 s, up to 60 s. Goals that keep failing queue behind the others.
- Safety: never breaks a block with a block entity (chests, machines, anything holding data) or one in `#autisnautics_npc:never_break` (beds, doors, trapdoors, gates, rails, glass, torches, lanterns, spawners, farmland, infested blocks), never places anything but `#autisnautics_npc:scaffold_blocks` (dirt, cobble and friends, `#c:cobblestones`), both switchable off in config (`allowBreaking`, `allowPlacing`).

- Doors and gates: opened by hand on the way and closed behind the bot; iron doors count as walls.
- Parkour: sprint jumps over gaps, only where the landing and the flight path are clear.
- Descents: falls up to 3 blocks (16 into water) are ordinary moves; further ones cost their damage, so stairs, digging down or a ladder win when there are any. The bot digs or drops down to a target below it instead of bridging in the air.

- Water: the bot climbs out onto banks up to 2 above the surface, by jumping, digging a step or placing a block. It dives for what lies at the bottom, one breath at a time, and gives a block up after two dives without success.
- Failed steps: a step that keeps failing (a jump once, most others twice) is left out of that bot's searches for 30 seconds, so it finds another way instead of repeating it.

### Moving frames (Sable)

A ship's blocks live in a far-away *plot* of the same level, and its pose maps plot to world. `Ships` wraps that.

- Positions on a ship are kept in plot coordinates ("native"), so orders, paths and landings stay right while the ship moves. Each search runs in one frame (the world, or one ship's plot) and samples the other frames through their poses. Boarding is a path to the edge of the old frame, a step or jump, then a new search in the new one.
- A block of a *moving* ship counts as floor only if it is there now and still will be 15 ticks from now. Jumps aim at where the landing will be. If there is no way aboard yet, the bot waits and tries again (20 ticks apart, up to 60 tries) before it gives up.
- Bots never break or place blocks across frames.
- Sable leaves player-to-ship collision to the client. A bot has no client, so `SableCollisionMixin` makes it collide on the server like a mob; `SableCompat` carries it with the deck.

### Create contraptions

`Contraptions` lets bots stand on, ride and board moving contraptions (lifts, gantries). They don't call a lift or wait for one.

### Grapples

Used when there is no walkable path, or when it is much quicker (`useGrapples`). `GrappleTravel` picks an anchor by ray casts, at most once a second, and steers in the air.

- **Yo Hooks**: the cable hauls the bot in. It needs something to hook at least one block above the landing. Range depends on the hook's tier (iron 12, diamond 21 blocks). Too close under a cliff, the bot backs off first.
- **Adventurer's Harness**: one fling. The bot simulates the flight and fires only if it lands within about a block of the target without fall damage. Costs harness fuel as for anyone. Limit: from a standing start a fling does not clear a flat gap of about 10 blocks; the bot then says it can't get there.

Both go through reflection, so neither mod is a dependency.

### Land claims (Open Parties and Claims)

A bot has exactly its owner's rights. OPAC identifies players by UUID, so `OpacCompat` (OPAC's addon access overrider) and `OpacGroupMixin` (party/ally exceptions) answer for the bot with the owner's answer; there is no bypass. `Protection` asks the same question before acting, so the pathfinder treats blocks in a foreign claim as unbreakable and unplaceable, the gatherer skips them, and attack orders on protected entities are refused with a message.

### Parties (FTB Teams)

Bots can make their own party, invite players, accept invites and leave (`/npc party create|invite|join|leave|info`). Changes run as FTB Teams' own commands with the bot as the sender, so its limits and permissions apply. A bot accepts an invite by itself only if its owner or a fellow bot is in that party; otherwise it tells its owner. It never attacks members or allies of its own or its owner's party, nor of its owner's OPAC party.
It defends everyone online in its owner's party (FTB Teams or OPAC, members but not allies) as it defends its owner: whoever hurt one of them in the last 5 seconds and is within 24 blocks of the bot is a target, unless they are friends themselves, PvP is off, or a claim protects them. A dismissed bot leaves its party, handing over ownership first. FTB Teams has no way to set the enemy rank, so enemies are not recognised through it.

## 3b. Thinking off the server thread

The `think` package holds everything that is needed to think about a piece of world without Minecraft: no game classes, no locks.

1. **Snapshots** (`ai/Snapshots`, server thread). A `Section` is an immutable copy of 16x16x16 blocks, reduced to small numbers (`Kinds`: what a block is to a body, whether it can be broken, and so on). Taken when a job first needs it, at most `snapshotMicrosPerTick` per tick, dropped when the chunk unloads or after long disuse. A mixin on block changes marks a section as out of date; it is copied again when next needed, with a new stamp.
2. **Jobs** (`Job`): a path search, a block scan, a count for the craft planner, or a check of a path. Everything else the worker needs is in the job: start, goal, tools, land rights by chunk, steps that failed.
3. **Workers** (`LocalPool`, `workerThreads`) run a `Thinker` each, with its own reused search memory. A job that runs into a section that was not copied yet answers `Need`, and is asked again once it is there.
4. **Answers** (`Dispatcher`) land in a lock-free inbox that the server thread empties once per tick. It never waits for a worker.
5. **Check before use**. An answer carries the stamps of the sections that the path runs through. If one has changed, a `Check` job walks the path through the new snapshot and cuts it where it no longer holds. Blocks from scans are looked at in the live world, with the exact claim question. Every step is still checked in the live world when the bot takes it, as before.

What stays on the server thread: taking snapshots, everything the bot's body does, claims questions with exceptions, ships, contraptions, grapples, and choosing whom to fight (a few microseconds per bot).

`/npc stats` (ops) shows where the time goes: server thread time per tick by part, searches per second, queue, waiting and search times, worker use. `/npc stats json` gives running totals for scripts.

### On other computers

Setup and security: [remote-brains.md](remote-brains.md). The `remote` package speaks to brain processes over TCP. A connected brain is a `RemoteRunner`, the same interface as the local pool; the `Dispatcher` gives jobs to brains first, least loaded first, and to the local threads when they have no room. The process (`BrainMain`, main class of the mod's jar) runs the same `Thinker` over its own copy of the snapshots.

Its answers are not trusted. A path becomes a `Check` job on a local worker, which has to find every step possible, for no more than the cost the path says, before the bot sees it. Wrong, late or lost jobs run locally (`localOnly`), as do those that would take a third trip for missing sections.

## 4. Command item, commands, hiring

- **Hiring Contract** (`hire_contract`, craftable shapeless: paper + gold ingot + 3 emeralds). Right-click to hire a bot owned by you; rename the contract in an anvil to name the bot. Op commands: `/npc hire <name> [skin] [alwaysActive]` (you become the owner), and `/npc spawn <owner> <name> <pos>` (console/admin: hires for a named, possibly offline owner; the bot stays awake).
- **Command Staff** (`command_staff`, Warhost/AW2 command-baton UX): right-click your bots to (de)select them; sneak + right-click cycles mode (Follow, Stay, Move, Guard, Attack, Gather, Craft, Deposit, Withdraw, Clear selection; Craft and Withdraw use the item in your other hand); right-click a block or creature (up to 64 blocks away, like AW2's baton ray-trace) gives the order to the selection, or to all your awake bots within 64 blocks if none are selected. Move/Guard spread several bots on a square spiral around the clicked block (the start of formations). Feedback on the action bar.
- **Commands** (owner-only per bot; `all` targets every bot you own): `/npc list | info | follow | stay | come | goto <pos> | guard [pos] [radius] | attack <entity> | gather [tag] <block> [radius] [count] | craft <item> [count] | deposit <pos> [item] [count] | withdraw <pos> [item] [count] | equip | unequip | stow | unstow | party … | inventory | dismiss`. `/npc recipes` (ops) shows the size of the recipe book.
- **Inventory**: right-click the bot with an empty hand (or `/npc inventory`) opens a chest-style view of its full 36 slots + 4 armour + offhand; take and give items like a chest. Bots also pick up items like players.

## 5. Warhost / Ancient Warfare 2 reuse decision

**Warhost's source is not published.** The CurseForge page (project 1763188, author LlaGuiT0, GPL-3.0-or-later,
latest NeoForge file `warhost-1.21.1-neoforge-21.1.259-0.0.0-beta.27.jar`) links only to the author group's GitHub
organisation (`codex-skd`), and no Warhost repository exists there or under any name we could find. We did not
decompile the jar to reuse code: GPL obliges them to provide source, and the clean route is to ask for it.

Warhost is a port of **Ancient Warfare 2** (`P3pp3rF1y/AncientWarfare2`, GPL-3.0, 1.12.2), which *is* public, so
that is our reference:

| AW2/Warhost part | Decision |
|---|---|
| Command baton (`ItemCommandBaton`, `NpcCommand`: MOVE / ATTACK / ATTACK_AREA / GUARD / SET_HOME, ray-traced targets, selection of commanded NPCs) | **UX copied, code written ourselves** (`CommandStaffItem`). AW2's code is tied to its NPC entity class, 1.12 networking and key-bind packets; ours is a plain item with server-side ray-trace and `Order`s. |
| Formations / army control | Ours for now (spiral spacing). AW2 has no real formation system beyond per-NPC targets; so lines/columns/wedges are our own design (later phase). |
| Hiring (AW2: player-owned NPCs made from an item, upkeep at a town hall) | Ours: contract item + config limit. Owner's ruling: paper + gold ingot + 3 emeralds, 4 bots per player, no upkeep. |
| Structure templates (`.aws` format, scanner, ticked builder, Warhost's 1.12→1.21 block converter and the MohawkyPack templates) | **Plan to port** in the building phase (hut/house presets): read AW2's `TemplateParser`/`StructureTemplate` (GPL-3.0, compatible with our licence) (owner's ruling: port from AW2 only, not from Warhost). The bot builds a template by placing blocks itself, as a player would. |
| NPC AI, worksites, vehicles, factions | Not reused: our bots are players with their own controller; worksites map onto our gather/craft orders later. |

Licence consequence: whatever we port from AW2 is GPL-3.0; the mod is GPL-3.0-or-later from the first commit
(`LICENSE`), so there is no conflict. No Baritone code is used.

## 6. Pack compatibility notes (from the full Autisnautics boot)

- The jar loads with the full pack on a dedicated server with no errors or warnings from this mod (409 mods; the 41 client-only mods in the client instance must be left out of a dedicated server, e.g. Sodium, Iris, IAS, Better Clouds, TeamsOffline, Certain Questing Additions).
- Bots are treated as players by other mods, which is the goal. Seen in the full-pack log: EnigmaticLegacy grants starter gear, Sable starts its player authentication, OPAC refreshes forceload tickets, Artifacts sends configs, iPortal logs a player login.
- Before bots claimed every channel, EMI warned "can't send EMI packet ... missing the channel" on each bot login; with the claim it is silent.

- All mod integrations are optional: `compat.mixins.json` is not required, and each integration switches itself off with one log line if its mod is missing or has changed. Tested with only NeoForge, with each mod alone, and with the full pack.
- The pack's recipe book: about 17,000 recipes and 21,000 items, built in under a second off-thread. Plans take 5 to 310 ms off-thread.
- Without Sable or OPAC the log has two harmless `Error loading class` mixin warnings for the missing classes.

## 7. Server cost rules (hot paths)

- Sleeping bots cost nothing; awake idle bots run a few comparisons per tick.
- Threat scans every 10 ticks. Block scans and path searches run on worker threads; only copying the world for them costs server time, within a budget.
- Craft planning runs off the main thread; at most one craft click per tick across all bots.
- No per-tick allocation in the brain, navigator or A*.
- Far bots look for items and idle less often, and no bot has chunk and entity lists (section 1, "Less work for bots nobody sees").
- Bots receive no packets (dropped before encoding) and don't load view-distance chunks or spawn mobs.

## 8. Roadmap

What is left is planned task by task in [handoff.md](handoff.md).

- **Phase 0** (done): design, this document, scaffold, pathfinder core with tests.
- **Phase 1 MVP** (done): hire (item + op command), ownership, staff + commands (follow, stay, come, goto, guard, attack, gather), pathfinder with walk/jump/swim/ladder/break/tower/bridge, melee, gather (mine/chop), full inventory + give/take, persistence, sleep/wake cost model, gametests.
- **Phase 2 — movement core** (done): Sable ship pathing, Yo Hooks grapple, Adventurer's Harness, doors/gates, parkour, smarter descents, OPAC claims, bots hidden from player lists.
- **Phase 3 — player tasks** (done): craft from the recipe graph with auto-gather, FTB Teams parties, Create contraptions, getting out of water, Curios/accessory slots, backpacks (pack mule), eat/heal management, chests (deposit/withdraw).
- **Phase 4 — combat breadth:** Iron's Arms & Artifice guns (aim, reload), Iron's Spellbooks casting, Better Combat / Simply Swords combos, shields, bows; Warhost-style formations and army orders, selection groups.
- **Phase 5 — building:** AW2 `.aws` template port, hut/house presets, "build shelter" order.
- **Phase 6 — LLM mode:** natural-language → `Order` calls through an allow-listed task API, consult-on-failure, token budget and caching, per-bot mode switch.
- **Phase 7 — stretch:** Cobblemon capture/train/battle, radial command wheel UI, bot-to-bot trading.
