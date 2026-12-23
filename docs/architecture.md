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
| Chunk loading | Bots do **not** load view-distance chunks like a player and do not drive mob spawning. Naturally ticking chunks are reused first. Outside them, active remote orders share moving 3x3 block-ticking areas (`WorkAreas`, radius-2 region tickets with `forceTicks=true`: 1 entity-ticking center, 9 block-ticking chunks, 25 FULL border chunks) keyed by dimension, with bounded 1-chunk lookahead, release behind, a configurable global cap (`remoteChunks`, default 81), fair FIFO queue admission, and async terrain checks for ordinary orders. Active resource scouts may generate terrain as described below. | `ChunkMapMixin`, `WorkAreas`, `BotManager` |
| Ticking when far away | A bot is either **awake** (a `BotPlayer` in the world) or **asleep** (only its `BotRecord` + playerdata file; costs nothing). Offline owners' bots always sleep and hold zero remote areas. Idle bots linger at most `idleDormancyTicks` (default 600 = 30s) before going dormant and releasing remote tickets; they wake when an online owner's active order is admitted or a real player comes near. | `BotManager`, `WorkAreas` |
| Death | Player-like: the bot drops its inventory (gamerule `keepInventory` applies as for players), says how it died, respawns in a free spot near its owner after `respawnDelayTicks`. `dropItemsOnDeath=false` makes it keep its items. | `BotManager.respawn` |
| Ownership | Each bot has one owner UUID; only the owner commands it, opens its inventory or dismisses it. Ops (permission 2, including the console) can list and command any bot by name. | `BotRecord.isOwner`, `NpcCommands.resolve` |
| Client-mod checks and kicks | A bot has no client, so it claims every network channel (`hasChannel` is always true; whatever mods then send it is dropped) and ignores kicks while the server runs. Found on the full pack: Aeronautics Player Tilt kicks any player that doesn't negotiate its channel, which kicked bots every second. Vanilla `/kick` therefore doesn't remove a bot; use `/npc dismiss <bot> confirm`, which packs it into a Hiring Contract the owner gets (the first `/npc dismiss <bot>` only asks for that confirmation). Kicks during shutdown still save the bot and put it to sleep. | `BotPacketListener` |
| Limit | `maxBotsPerPlayer` (default 4). | `NpcConfig` |
| First-join pack scripts | Every bot carries the scoreboard tag `autisnautics_npc:bot` (persisted in player NBT) in addition to the `autisnautics_npc:bot` GameProfile property. The pack's KubeJS `loggedIn` grants (starter kit `startingitems.js`, Akashic Tome `universal_tome.js`, MOTD `_autisnautics2_motd.js`) test for the tag or property and skip bots, so a fresh UUID per hire cannot farm the starter kit. | `BotPlayer` (constructor), `BotRecord.BOT_PROPERTY` |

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
them. Getting air, escaping a primed creeper and blocking incoming shots take priority. Every four active ticks the danger scan checks visible mobs targeting the bot within 18 blocks. A direct threat or recent attacker within 32 blocks can interrupt eating and defer support. Explicit attack orders retain their target. Otherwise the worker fights before resuming the standing order.

During pursuit of a visible skeleton or for 40 ticks after arrow damage, the bot attempts alternating diagonal steps, changing sides every nine ticks. It checks collision, floor and fluid for the next two blocks, tries the opposite side if blocked and falls back to normal navigation. Shield movement is slower. Ranged weapons keep their minimum distance.

`Order` is plain data and *is* the task-call API: `follow`, `stay(pos)`, `goTo(pos)`, `guard(pos, r)`,
`attack(uuid, resumeOrder)`, `gather(blockOrTag, pos, radius, count)`, `craft(item, count)`, `deposit(pos, item)`,
`withdraw(pos, item, count)`. Commands, the staff and (later) LLM mode
only produce `Order`s through `BotBrain.accept(Order)`; nothing else touches inputs. Orders are saved, so a
restart resumes them. When an order finishes or is impossible the bot says why in chat ("smart dog": "No more
#minecraft:logs I can reach within 24 blocks (mined 11). Coming back.") and returns to following.

**Follow leash (Touhou Little Maid style).** A bot ordered to follow teleports to its owner once it is farther than
`followLeash + followTeleportSlack` (default 8 + 2 blocks). It lands at a safe spot found by up to 10 tries around the
owner (x/z +-3, y +-1, not within 2 blocks horizontally of the owner, solid floor not in the
`#autisnautics_npc:teleport_avoid` tag, no collision); the spot can be 3-4 blocks out and the bot then walks the last
bit. It never teleports while sitting, riding, sleeping, in another dimension, or while the owner is dead/spectator.
Walking between radius-2 and radius+2 is ordinary pathing.

**Force recall.** `/npc recall [bot|all|g1..g9]` asks for a confirmation; `/npc recall <same> confirm` teleports
every selected own bot in the caller's dimension to the caller (awake or dormant - a dormant one is woken), stopping
riding/sleeping, setting the order to follow, at the same safe spot search (reported as recalled/skipped counts).
The bot screen's Recall button does the same for one bot; Pack dismisses it into a Hiring Contract with a confirm.

Skills under the brain:

- `Navigator`: follows a path; walk, sprint, jump, swim, climb, break blocks in the way, place blocks to tower/bridge.
- `Miner`: player-paced block breaking through `ServerPlayerGameMode` (correct tool chosen from inventory, break speed, drops).
- `Combat` chooses a per-bot `ai.weapon.Weapon` every 10 ticks or when its slot becomes unavailable. The current weapon gets a 3-point bonus. A busy weapon keeps the hand until it finishes or is interrupted (including for eating at 8 health or less). `Melee` scores 10, holds the best weapon in inventory or keeps the selected slot for unarmed attacks, waits for full attack charge and jumps for critical hits.
- Ranged weapons still score higher against creepers. With only melee available, a bot approaches a calm creeper at full charge, strikes without a critical jump, and sprints to eight blocks before trying again. Better Combat swings use the same retreat. A lit fuse interrupts other combat and work. Bots avoid melee against charged creepers and aim for fourteen blocks of clearance. Escape checks the floor, obstacles and fluids, tries diagonal and sideways routes, then faces the threat with a shield if trapped. It avoids blind movement on ships.
- With Iron's Spellbooks, `Caster` scores 22 for a visible target in range. `compat.Spells` checks the worn book and imbued inventory items against reloadable `attack_near` and `attack_far` tags. It resolves the quick-cast index after any hand switch. The bot stands still and tracks its target during casting. Blocked shots and nearby bystanders restrict casting as described in C8.
- With Better Combat installed, `Combo` scores 11 and shares the cached melee slot. The two choices are mutually exclusive so the current weapon bonus cannot keep a new combo weapon on vanilla attacks. Empty hands and items without a first attack fall back to `Melee`. Both respect disabled attacks. Two-handed swings skip guarding. A bot at low health can complete a wind-up if it finds no food, while a drawn bow still releases before the food check.
- With Simply Swords, `Melee` and `Combo` share one `SwordAbilities` instance per bot. Between swings, the bot checks for an unlocked main-hand ability at most once every 20 ticks against a visible target within five blocks. A press that starts neither item use nor cooldown leaves normal attacks available and delays that item's next attempt by 200 ticks. Held abilities lock weapon selection and track the target until release at the item's use duration or 60 ticks, whichever comes first. Interrupting combat also releases the input.
- `compat.Swings` asks Better Combat for the current attack and broadcasts its animation. A bot starts at 95% charge with a visible target in reach, holds its aim through the wind-up and cancels on a hand change or interruption. At release it checks live hit boxes, line of sight, threats, orders and protection, then submits the nearest hits first through Better Combat's server handler. Zero-angle attacks take only the nearest box along the look ray. The combo resets on weapon change or after 30 ticks without a strike.
- `ai.weapon.Ballistics.aim` uses blocks and ticks and returns a unit direction or null. Pass zero vertical movement for grounded mobs. Archers call `Combat.clearShot` just before release to check blocks and non-threats. A blocked path can request a ten-tick `sidestep`. Within visible range, `keepDistance` prioritizes that step over backing up and checks dry footing for both moves off ships. Melee uses none of these helpers.
- `Combat` owns a `Shield` for melee. It fills an empty offhand with a usable shield, respecting item cooldowns and reserving the last six durability points. During recovery with a weapon taking at least ten ticks to charge, the bot raises below half charge within four blocks and normally lowers at 90% charge. Against a visible melee mob targeting the bot within four blocks, it can guard through full charge until the mob swings or a 20-tick wait expires. It can then counter without waiting for a critical jump. This covers the five-tick shield startup before contact. A blocked axe hit still disables the shield for 100 ticks. For bow attacks, the bot checks nearby mobs every six ticks, including those outside its normal engagement range. When a visible mob draws on the bot, it faces the shooter, interrupts its own attack and raises an available shield before release. It holds through the estimated flight time, then resumes its order. Other ranged attackers retain the distance guard. While guarding it faces the threat, moves at one fifth forward speed and skips critical jumps. Switching weapons or leaving combat releases the shield.
- `Bow` uses vanilla bows and crossbows, including a loaded crossbow without spare arrows. Visible targets at 6–40 blocks score 20, those at 4–6 score 12. Closer targets, endermen and empty quivers favor melee. The bot aims while drawing, holds fire for allies or blocks, and switches to melee for 100 ticks after five shots without a health drop.
- `Combat` retargets whoever hit it, its owner or anyone in the owner's party. Threats: anything `Enemy`, mobs targeting one of those, players who just hurt one of them (if PvP is on and claims allow it); neutral mobs and tamed animals are left alone.
- `Gatherer`: finds the nearest matching block (a worker looks through snapshots and names the best eight, the server thread takes the first that is still there and allowed), paths to it, mines it, collects drops; repeats until count/radius exhausted or inventory full.
- `Builder` can step onto adjacent stair roofs, resets the cell timeout on each retry stage and reports correct, total and skipped counts from the final world state. The template reader bounds row and cell repeats before expanding them.
- `Seating` checks claim permissions for explicit and nearby seats. It uses a single player interaction on seat blocks and excludes workbenches from bench matching.
- `Crafter`: carries out a craft plan (below). `Hauler`: deposits to and withdraws from any container a player can open and shift-click, with the backpack's contents included.
- `Breath`: floats when there is nothing else to do, turns back for air while there is still enough of it for the way, and looks for the nearest air pocket under a roof, or else goes back to where it last breathed.
- `InventoryHelper`: best tool/weapon/food/scaffold block, slot selection.

### Renewable ingredients and remote work

The planner emits a `Plan.Farm` step for renewable supplies after accounting for existing stock. These supplies are estimates. `FarmWork` checks local availability on the server thread and reports unavailable resources. The crop scan visits at most 512 positions per tick in a 33 by 9 by 33 box centered on the order. Mature plants are harvested through the miner. Seed planting, tilling, bone meal, milking and feeding use player interactions. Sugar cane roots remain in place. A missing hoe or bucket starts a bounded crafting suborder that resumes the original request.

`/npc bake` and `/npc harvest` use the acquisition planner. `/npc breed` orders one pair of cows, sheep, pigs or chickens. The task waits for breeding cooldowns on both parents. Existing work tickets cover active crafting and breeding orders. NeoForge forces random ticks at each remote ticket center so plants grow without a nearby human. The game rule for random tick speed still applies. Owner logout releases tickets.

### Finding missing resources

BlockFinder checks the first 48 blocks before expanding wide searches near the order origin. For searches beyond 64 blocks it enumerates loaded columns without loading chunks, copies sections under the existing per-tick snapshot budget and uses a local worker to sort the selected sections by distance. The ore visibility flood stays bounded around the bot.

Crafter enters SCOUT for missing gatherable inputs and absent farm sources. ResourceSearch prefers loaded animals, drops or matching surface blocks, then tries waypoints on expanding rings. Navigation uses short walking hops without digging or placing blocks. With an online owner and `generateWhileScouting` enabled (default), the active trip can use normal region tickets to generate terrain. Eligibility is checked separately for the current and adjacent ticket centers within the world border and the waypoint radius plus 32 blocks. Minecraft may generate surrounding chunks beyond these centers. Budget limits and queue admission still apply. A bounded live surface check supplements snapshots near a scout when newly loaded sections are missing from the worker result. Scouting is disabled aboard ships and while mounted.

SITE runs Gatherer or FarmWork around the temporary work center. RETURN walks back to the original order position before replanning with the actual inventory. The order saves the waypoint cursor, stop count and away flag so an interrupted trip can return before replanning. Scouts check the opening corridor, then sample concentric rings up to the configured edge. The waypoint cursor and site visits are bounded at 730 per order. An exhausted search or failed return reports the missing item. The server setting `[crafting] exploreRadius` limits search centers to 512 blocks by default (0 disables, maximum 512). Material collection can reach another 32 blocks from each center.

### Crafting on request

`/npc craft <bot> <item> [count]` makes the bot gather, smelt and craft whatever the item needs, with real crafting
tables, furnaces, cutting boards, heated cooking pots, stonecutters and smithing tables. Deciding is separate from acting:

1. **Snapshot** (main thread, spread over ticks): `Survey` counts what can be dug up within loaded sections of `searchRadius` (512 by default), and the bot's stock, tools and nearby stations are copied.
2. **Plan** (`Planner`, one low-priority worker thread): pure computation on that snapshot and an immutable `RecipeBook`. It never touches a level or an entity. The result is a plain list of steps.
3. **Act** (`Crafter`, main thread): does one step at a time through the normal skills and menus, and asks for a new plan when the world turns out different (at most 12 times).

- The recipe book is built off-thread once per recipe reload. It covers vanilla crafting, smelting, blasting and smoking types, so datapack and modded recipes of those types work, and it takes block drops from the loot tables.
- Direct requests combine partial sources before reporting a shortage. Items already held do not count toward the requested new quantity.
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

- **Curios / Accessories**: `/npc equip|unequip <bot> [item]`; the slots also show in the give/take screen. Accessories also
  adds armor-shaped slots (`accessories:head|chest|legs|feet`) that its own screen never shows, because it draws the
  real armor slot there. Bots never put anything in them; one is listed only while it still holds an item, so armor
  stranded by an earlier version can be taken back.
- **Sophisticated Backpacks**: a worn backpack is part of the bot's storage: `/npc stow|unstow`, and deposit, withdraw and crafting use it.

### Automatic delivery and modded storage

BotRecord stores dimension, position and filter in an ordered list called routes. StorageRoutes schedules a deposit with the previous order as its continuation. Matching is repeated at transfer time so an exact rule can override a category. Hauler checks use permissions before transfers. MeTerminals reuses the open AE2 menu storage, energy source and action source, and only moves item keys. StoragePort uses sided NeoForge handlers on designated automation blocks. Other containers retain their normal click logic.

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
- Descents: falls up to 3 blocks (16 into water) are ordinary moves; further ones cost their damage, so stairs, digging down or a ladder win when there are any. With a usable harness (`HarnessClimb.canCatch`: worn, climbing enabled, fuel for the whole drop) and a goal below the bot, `maxFall` is `Costs.CAUGHT_FALL` (16), such a drop costs its length only, and the navigator takes any drop over 3 blocks in climb mode. The bot digs or drops down to a target below it instead of bridging in the air.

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
- **Adventurer's Harness** supports quick pulls, charged launches, vertical routing and single-anchor swings. HarnessRoute checks three lanes toward an elevated or lower goal up to 32 blocks ahead for a clear wall face and supported landing. Each traverse is limited to 24 vertical blocks. The approach search disables digging and scaffolding. HarnessClimb drives the legs across the lip and checks fuel before descending. A failed approach returns to normal navigation. GrappleTravel looks for a midpoint hold above an open gap. HarnessSwing reads the server's live anchor and uses GrappleRope for reeling, steering and constraining the wearer. The bot estimates its landing from velocity and releases in flight. Changing orders releases its hook.

Both go through reflection, so neither mod is a dependency.

### Land claims (Open Parties and Claims)

A bot has at most its owner's rights. OPAC identifies players by UUID, so `OpacCompat` (OPAC's addon access overrider) and `OpacGroupMixin` (party/ally exceptions) answer for the bot with the owner's answer; there is no bypass. `Protection` asks the same question before acting, so the pathfinder treats blocks in a foreign claim as unbreakable and unplaceable, the gatherer skips them, and attack orders on protected entities are refused with a message.

A claim can bar other players' bots (`/npc claim npcs block`). OPAC 0.33 has no way for an addon to store its own claim option, so the registry keeps the (claim owner, sub-config) pairs and `compat.LandClaims` asks OPAC which claim a chunk is in and who may manage it. `Protection` and the access overrider refuse barred actions, the pathfinder treats barred chunks as walls, and `LandGuards.keepOut` returns a bot that got in some other way.

### Storage and terrain guards

`StorageIndex.autoPull` is the one rule for taking from containers nobody named: `autoPullNearby` on the server and the owner not in marked-only mode. Marks are per-bot supply rules in `StorageRoutes`. `TerrainZones` bounds the owner's bots; `LandGuards` covers the changes that do not go through `Protection` (explosions, farmland, tool modification). `StaffView` sends the outlines of marks and zones to players holding a staff, once a second.

### Parties (FTB Teams)

Bots can make their own party, invite players, accept invites and leave (`/npc party create|invite|join|leave|info`). Changes run as FTB Teams' own commands with the bot as the sender, so its limits and permissions apply. A bot accepts an invite by itself only if its owner or a fellow bot is in that party; otherwise it tells its owner. It never attacks members or allies of its own or its owner's party, nor of its owner's OPAC party.
It defends everyone online in its owner's party (FTB Teams or OPAC, members but not allies) as it defends its owner: whoever hurt one of them in the last 5 seconds and is within 24 blocks of the bot is a target, unless they are friends themselves, PvP is off, or a claim protects them. A dismissed bot leaves its party, handing over ownership first. FTB Teams has no way to set the enemy rank, so enemies are not recognised through it.

## 3b. Thinking off the server thread

The `think` package holds everything that is needed to think about a piece of world without Minecraft: no game classes, no locks.

1. **Snapshots** (`ai/Snapshots`, server thread). A `Section` is an immutable copy of 16x16x16 blocks, reduced to small numbers (`Kinds`: what a block is to a body, whether it can be broken, and so on). Taken when a job first needs it, at most `snapshotMicrosPerTick` per tick, and retained as remembered (`live = false`) sections when chunks unload (evicted before live sections under `snapshotSections`) so workers can compute strategic routes over previously known terrain. Reloading a chunk refreshes its sections from live data with a new stamp, triggering live re-validation. A mixin on block changes marks a section as out of date; it is copied again when next needed, with a new stamp.
2. **Jobs** (`Job`): a path search, a block scan, a count for the craft planner, or a check of a path. Everything else the worker needs is in the job: start, goal, tools, land rights by chunk, steps that failed.
3. **Workers** (`LocalPool`, `workerThreads`) run a `Thinker` each, with its own reused search memory. A job that runs into a section that was not copied yet answers `Need`, and is asked again once it is there.
4. **Answers** (`Dispatcher`) land in a lock-free inbox that the server thread empties once per tick. It never waits for a worker.
5. **Check before use**. An answer carries the stamps of the sections that the path runs through. If one has changed, a `Check` job walks the path through the new snapshot and cuts it where it no longer holds. Blocks from scans are looked at in the live world, with the exact claim question. Every step is still checked in the live world when the bot takes it, as before.

What stays on the server thread: taking snapshots, everything the bot's body does, claims questions with exceptions, ships, contraptions, grapples, and choosing whom to fight (a few microseconds per bot).

`/npc stats` (ops) shows where the time goes: server thread time per tick by part, searches per second, queue, waiting and search times, worker use. `/npc stats json` gives running totals for scripts.

### On other computers

Setup and security: [remote-brains.md](remote-brains.md). The `remote` package speaks to brain processes over loopback-only TCP (for private SSH tunnels; non-loopback binds are refused). A connected brain is a `RemoteRunner`, the same interface as the local pool; the `Dispatcher` gives jobs to brains first, least loaded first, and to the local threads when they have no room. The process (`BrainMain`, main class of the mod's jar) runs the same `Thinker` over its own copy of the snapshots.

Its answers are not trusted. A path becomes a `Check` job on a local worker, which has to find every step possible, for no more than the cost the path says, before the bot sees it. Wrong, late or lost jobs run locally (`localOnly`), as do those that would take a third trip for missing sections.

## 4. Command item, commands, hiring

- **Hiring Contract** (`hire_contract`, craftable shapeless: paper + gold ingot + 3 emeralds). Right-click to hire a bot owned by you; rename the contract in an anvil to name the bot. Like Touhou Little Maid's Smart Slab it is also a soul item: right-click your bot holding an empty contract to pack it (full BotRecord + player state into the `autisnautics_npc:bot_data` component, the bot leaves the world); right-click a block with a filled contract to place it back at that spot (owner only), which consumes the contract in both survival and creative instead of returning an empty one. A right-click on a bot sends the server both an entity interaction and "use item", so clicking a bot with an empty contract rests all contracts for a second. A filled contract places its bot once: it is refused, and kept, while that bot is registered, and each contract carries a ticket that the registry remembers after placing, so copies stay dead after the bot is packed again or dismissed. Contracts made before tickets have only the first check. In creative a fresh hire does not use up the contract and the bot cap is skipped. Op commands: `/npc hire <name> [skin] [alwaysActive]` (you become the owner), and `/npc spawn <owner> <name> <pos>` (console/admin: hires for a named, possibly offline owner; the bot stays awake).
- **Command Staff** (`command_staff`, Warhost/AW2 command-baton UX): right-click your bots to (de)select them; sneak + right-click cycles mode (Follow, Stay, Move, Guard, Attack, Gather, Craft, Deposit, Withdraw, Clear selection, Formation, Group; Craft and Withdraw use the item in your other hand); right-click a block or creature (up to 64 blocks away, like AW2's baton ray-trace) gives the order to the selection, or to all your awake bots within 64 blocks if none are selected. In Formation mode, right-click a block or air to cycle the shape shown in the tooltip. Move and Guard use that shape. Feedback on the action bar.
- **Formations** ? `/npc formation <bot|all|g1...g9> <block|line|column|wedge|circle> [x y z]` sends awake bots in the player's dimension to the specified position or around the player. The staff saves `shape` independently of mode and selection. Old stacks default to BLOCK (the original square spiral). LINE wraps every nine bots, COLUMN is two wide, WEDGE expands in pairs and CIRCLE surrounds the center.
  Use `/npc formation <bot|all|g1...g9> <shape> follow` to follow the owner. A new order, including `/npc follow <bots>`, clears the slot. Each bot saves the shape, zero-based place and offsets computed for the original group size, so sleeping members leave gaps. The front row trails by three blocks. Each follower starts with the owner's facing in the local frame and updates its heading after more than two blocks of horizontal travel. Turning in place leaves the heading unchanged.
  Each tick the bot checks the ground at its rotated slot in the owner's frame. It starts beyond three blocks and stops within one. Missing ground, a different ship at the slot or a failed path triggers 100 ticks of ordinary follow before retrying. Small moves inside the start threshold can leave a stationary bot up to three blocks off its slot.
  `ai/Formation` computes relative cells without Minecraft. `ai/Formations` turns them by the player's nearest horizontal look direction in the target frame, then searches loaded terrain up to four blocks above and below for a sturdy floor and two clear, dry blocks. Blocked slots use later cells or outer rings. If the bounded search runs out, everyone keeps their previous order. Each slot takes the nearest remaining bot in that frame. Move and command use ordinary go-to orders, Guard keeps its eight-block radius.
- **Groups**. Use `/npc group <bot|all> <0-9>` to assign one group per bot. Zero clears membership. Only nonzero groups are saved in the bot record. Check `/npc list` or `/npc info` for membership. Wherever `all` works, use `g1` through `g9` instead, for example `/npc stay g1`. Suggestions include groups you use. Even operators target only their own groups. Console has none. Empty groups report an error and orders skip dead or unspawned members.
  In Group mode, right-click your bot to assign the number shown in the tooltip (initially 1). Right-click elsewhere to advance through 1 to 9 and wrap. Either action copies the group's current member IDs into the staff selection without issuing an order. The stack keeps the number and formation shape across mode changes. An empty group stays empty until you change the selection. Clear selection restores nearby targeting.
- **Commands** (owner-only per bot; `all` targets every bot you own): `/npc list | info | follow | stay | come | goto <pos> | guard [pos] [radius] | attack <entity> | gather [tag] <block> [radius] [count] | craft <item> [count] | deposit <pos> [item] [count] | withdraw <pos> [item] [count] | equip | unequip | stow | unstow | party … | inventory | recall [bot|all|g1..g9] [confirm] | dismiss [bot] [confirm]`. `/npc recipes` (ops) shows the size of the recipe book.
- **Inventory**: right-click the bot with an empty hand (or `/npc inventory`) opens a custom `AbstractContainerScreen` (`BotInventoryScreen`) in Touhou Little Maid style: 256x256 painted GUI sheets (`textures/gui/container/npc_inventory.png` and `npc_inventory_buttons.png`), a 3D bot preview in a frame, textured HP/ARM/FOOD bars, the bot's order readout and the player's full 36 slots + 4 armour + offhand, plus textured Follow/Stay/Guard/Sit/Pack/Recall buttons (each with a tooltip; Pack opens a ConfirmScreen and packs the bot into a Hiring Contract; Recall teleports it to you as a follower). Take and give items like a chest. Bots also pick up items like players.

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
| Formations / army control | Fixed destinations from Formation and Formations. Numbered groups use the same orders. Moving formations follow the owner by travel heading. |
| Hiring (AW2: player-owned NPCs made from an item, upkeep at a town hall) | Ours: contract item + config limit. Owner's ruling: paper + gold ingot + 3 emeralds, 4 bots per player, no upkeep. |
| Structure templates (`.aws` format, scanner, ticked builder, Warhost's 1.12→1.21 block converter and the MohawkyPack templates) | **Plan to port** in the building phase (hut/house presets): read AW2's `TemplateParser`/`StructureTemplate` (GPL-3.0, verify terms before porting) (owner's ruling: port from AW2 only, not from Warhost). The bot builds a template by placing blocks itself, as a player would. |
| NPC AI, worksites, vehicles, factions | Not reused: our bots are players with their own controller; worksites map onto our gather/craft orders later. |

This project declares GPL-3.0-or-later. Before copying any upstream material, check its exact licence, attribution requirements and compatibility with that declaration. No Baritone code is used.

## 6. Pack compatibility notes (from the full Autisnautics boot)

- An earlier dedicated smoke test recorded a successful boot (409 mods; the 41 client-only mods in the client instance must be left out of a dedicated server, e.g. Sodium, Iris, IAS, Better Clouds, TeamsOffline, Certain Questing Additions).
- Bots are treated as players by other mods, which is the goal. Seen in the full-pack log: EnigmaticLegacy grants starter gear, Sable starts its player authentication, OPAC refreshes forceload tickets, Artifacts sends configs, iPortal logs a player login.
- Before bots claimed every channel, EMI warned "can't send EMI packet ... missing the channel" on each bot login; with the claim it is silent.

- All mod integrations are optional: `compat.mixins.json` is not required, and each integration switches itself off with one log line if its mod is missing or has changed. Tested with only NeoForge, with each mod alone, and with the full pack.
- The pack's recipe book: about 17,000 recipes and 21,000 items, built in under a second off-thread. Plans take 5 to 310 ms off-thread.
- Without Sable or OPAC the log has two harmless `Error loading class` mixin warnings for the missing classes.

The isolated GameTest server has separate staging requirements. See [full-pack setup](fullpack-testing.md) for the dependency correction, excluded development crash fixtures and the scope of the equipment sweep.

### Mod compatibility matrix

Every integration is optional and is switched on in `Compat.init` only when the mod is loaded; each one logs one line
when it is absent or unsupported.

| Mod | Mod id | Status | What it does for bots |
|---|---|---|---|
| Sable | `sable` | done | Ship frames: pathing in plot coordinates, boarding moving ships, server-side ship collision (`Ships`, `SableCompat`, `SableCollisionMixin`) |
| Create | `create` | done | Stand on, ride and board contraptions (lifts, gantries); no lift calls (`Contraptions`) |
| Create Aeronautics | `aeronautics` | done via Sable | Bots treat airships and sublevels as moving frames; no tilt kick (`BotPacketListener` claims every channel) |
| Open Parties and Claims | `openpartiesandclaims` | done | Bot has exactly its owner's claim rights; no bypass (`OpacCompat`, `OpacGroupMixin`) |
| FTB Teams | `ftbteams` | done | Parties: create/invite/join/leave, defend party members, never attack party or allies (`FtbTeams`) |
| Iron's Arms & Artifice | `irons_artifice` | done | Guns: aim, fire, reload, keep distance; profile filters and reload hold (`Guns`, `GunTests`) |
| Iron's Spellbooks | `irons_spellbooks` | done | Attack spells: cast from worn spellbook or imbued items, cooldown/mana checks, stand still while casting (`Spells`, `Caster`, `SpellTests`) |
| Better Combat | `bettercombat` | done | Combo swings, wind-up, sweep hits through its server handler, animation broadcast (`Swings`, `Combo`) |
| Simply Swords | `simplyswords` | done | Weapon abilities between swings, held abilities (`SwordAbilities`) |
| Curios API | `curios` | done | `/npc equip|unequip`, accessory slots in the give/take screen (`CuriosSlots`) |
| Accessories | `accessories` | done | Accessory slots, including when the Curios compatibility layer is present (`AccessoriesSlots`) |
| Sophisticated Backpacks | `sophisticatedbackpacks` | done | Worn backpack is bot storage for stow/unstow, deposit, withdraw, crafting (`Packs`) |
| Adventure's Harness | `adventurers_harness` | done | Rope swings, quick pulls, charged single-hook launches and climbing using the harness leg solver (`HarnessGrapple`, `HarnessClimb`) |
| Yo Hooks | `yo_hooks` | done | Grapple travel through reflection (`YoHooksGrapple`) |
| Patchouli | `patchouli` | done | Field manual book (`PatchouliGuide`) |
| Cloth Config | `cloth_config` | client only | Server and personal settings pages (`ClothScreens`, the only class that names it). The server page reads and saves through `network/LlmAdmin`, which checks permission level 2 on every packet and never carries a key |
| Cobblemon | `cobblemon` | partial | Capture, storage, party management, training goals, healing, evolution, bot tournaments and player battles (`Cobble`, `Trainer`, `Training`) |
| Applied Energistics 2 | `ae2` | item transfers | Wired and wireless ME and crafting terminals, portable cells and interface deposits. Explicit `mecraft` orders submit standalone AE2 jobs for missing items and collect the results |
| Artifacts | `artifacts` | selected actions | Toggle equipped items and use Cloud in a Bottle on a fall |
| Tool Belt | `toolbelt` | storage | Store or retrieve tools, including during gathering |
| Create Jetpack | `create_jetpack` | descent | Powered crossings and fall braking through Flight Lib, with clearance, landing and air reserve checks |
| VC Gliders | `vc_gliders` | descent | Deploy a worn glider during a fall |
| Corpse / Quark | `corpse` / `quark` | recovery | Reclaim the bot’s own nearby remains |
| Farmer’s Delight | `farmersdelight` | cooking and storage | Heated pots, cutting boards, reusable tools, serving items and cabinets |
| Functional Storage | `functionalstorage` | storage | Drawer transfers, including first use of compacting drawers |
| Warhost / Ancient Warfare 2 | — | design reference only | Command staff UX and formation ideas; AW2 template port planned (Phase 5) |

Iron's Lib and GeckoLib are pulled in by Artifice/Spellbooks and need no bot-side code. Other full-pack mods are treated
as ordinary player mods because bots are real `ServerPlayer`s (see section 1).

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
- **Phase 4 — combat breadth** (done): Iron's Arms & Artifice guns (aim, reload), Iron's Spellbooks casting, Better Combat / Simply Swords combos; Warhost-style formations and army orders, selection groups.
- **Phase 5 — building:** AW2 `.aws` template port, hut/house presets, "build shelter" order.
- **Phase 6 — LLM mode:** natural-language → `Order` calls through an allow-listed task API, consult-on-failure, token budget and caching, per-bot mode switch. See [Mineflayer reference](mineflayer-reference.md) for mapped lessons and limits.
- **Phase 7 — stretch:** Radial command wheel UI, bot-to-bot trading.

### Mod integration test profile

The local headless GameTest profile uses the following jars copied from the installed pack into `run/mods`. The mod itself keeps these integrations optional. The corresponding GameTests return early when their target mod is absent, so a plain run alone does not verify integration coverage.

- accessories-neoforge-1.1.0-beta.54+1.21.1.jar
- accessories_compat_layer-neoforge-0.1.13+1.21.1.jar
- adventurers_harness-1.4-NeoForge-1.21.1.jar
- appliedenergistics2-19.2.20.jar
- artifacts-neoforge-13.2.5.jar
- create-1.21.1-6.0.10.jar
- curios-neoforge-9.5.1+1.21.1.jar
- functionalstorage-1.21.1-1.5.8.jar
- guideme-21.1.22.jar
- owo-lib-neoforge-0.12.15.6-beta.1+1.21.jar
- sophisticatedbackpacks-1.21.1-3.26.21.2249.jar
- sophisticatedcore-1.21.1-1.5.33.2470.jar
- sophisticatedstorage-1.21.1-1.6.17.2224.jar
- titanium-1.21-4.0.52.jar
- TreeChop-1.21.1-neoforge-0.19.3.jar
- ToolBelt-1.21.1-2.2.10.jar
- gliders-1.21.1-neoforge-1.1.8.jar

Run `./gradlew test jar runGameTestServer` with Java 21. The integration tests build a powered ME drive with a cell and two terminals, feed that grid through an interface, exercise the handheld commands against a portable cell, deliver from a worn backpack, transfer goods through a drawer, vault and modded barrel, check Create damage tags and operate a charged harness. The wireless test links both terminal types to an access point above the grid and checks a round trip. A separate Create test supplies a moving saw and checks the steering decision and order resumption.

## AE2 Pattern Access Terminal

The installpattern order persists the provider position separately from the optional terminal position and face. PatternEncoder resolves the provider in the open AE2 menu and targets an empty slot by its tracker ID. This avoids routing by provider icon when multiple providers share an icon. The patternAccessTerminal test reloads the order, installs the pattern, crafts a diamond block on the grid and checks duplicate handling.

## Harness mining

The shared Miner starts native single-block drill jobs before ordinary digging. Gatherer expands matching faces into dense cuboids for explicit gather orders, bounded by the equipped tier, reach, remaining order count and a 256-block batch limit. Separate batches handle irregular deposits. BlockFinder checks visibility and radius. HarnessDrill tracks the original states and the native job identity. Each break event checks the live job, permissions and tool. Progress counts confirmed removals. Changing orders releases the job.

## Felling with TreeChop

TreeChop cancels the break event and turns the log into a chopped log that keeps its original state in a block entity. Miner strikes that block again until it is gone, at most 1100 times. compat/TreeChop looks up the tree once per log, so a tree reaching protected ground is refused before the first chop and every log that came down is counted. Gatherer reads chopped logs as their original block and keeps collecting while there are drops it can reach, for two minutes at most.

## Cliff work and fuel

CliffWork chooses a supported approach beside an exposed face. The leg solver runs during ascent, drilling and descent. The attachment is independent of the gather order so cancellation can release the drill without switching the legs off in midair. The planner checks fuel before departure and monitors the return allowance while working. The fuel check uses plain coal and charcoal from the bot's inventory and compatible packs. Ordinary cliff routing and suspended mining are limited to loaded, stationary terrain.

## Partial craft orders

CraftPlanning captures item ingredients for unsupported recipes on the server thread, including the base and repeated stages of Create sequenced assembly. For a missing single craft goal, Planner.withPreparation can run a second search over that snapshot. It chooses one recipe per blocked step and shares stock across branches. A missing dependency prevents execution of its parent while independent branches can still run. PREPARING carries the executable steps and required materials separately. Crafter can explore for missing resources, then reports the outstanding work privately without counting a machine output as delivered.

## Deployer jobs

CraftPlanning classifies the ordered operations separately from the planner's aggregate item counts. DEPLOY_PRESS requires evidence of both machines. Crafter verifies a reachable idle press before starting a combined job. RecipeSupplies allocates the full set of inputs for one attempt, including repeated stages. CreateDeployment runs on the server thread and uses item handlers for the hand and depot. Each new feed requires the previous input to have been consumed and the recipe ID and step on the workpiece to match. The bot leaves changed or foreign stock alone. The actual final roll determines success. For tracks the bot transfers the original component-bearing stack to CreateProcessing for pressing. Interrupted jobs do not automatically reclaim items from shared machines.

## Cobblemon trainers

BotRecord saves the starter countdown and claim, favorite species, type preference and training style. Cobblemon stores the team under the server player UUID. Trainer runs its search on the server thread once per second, with normal navigation between scans. Combat defense takes precedence. BotRecord saves the training command and patrol origin. The trainer restarts the goal after loading and cancels it on new orders. Invitations and tournament brackets remain temporary. Training owns turns only for battles initiated through these commands. Two NPCs share one native PvP match with a separate AI per actor. Human choices remain with the player.

## Island travel

Navigator checks for a deep gap before walking to a feet target. IslandTravel tries a harness route first. AirMount reads Cobblemon riding properties and follows up to two passive evolution links for trainer priorities. Mounts use native send-out, boarding and recall. The headless rider has no client to drive it, so IslandTravel supplies collision-checked server movement using the applicable AIR, LAND or LIQUID speed stat. Surface rides require a clear corridor. Direct long flights use the existing adjacent work-area ticket and check each segment as terrain loads. It does not simulate client flight controls, individual flight tricks or a custom stamina drain. Movement orders received in flight take effect after landing. Before launch the bot considers four altitudes and lateral waypoints up to ten blocks off the direct line. A blocked flight retraces the route, including a completed turn. It waits for help if the return route is obstructed too.

## Multi-turn jobs and learning

`BotRecord` saves a persistent goal and a separate ordinary chat job, each with fixed completion conditions, a priority queue, outstanding clarification, plan and retry state. `BotManager` dispatches one checked response at a time. Model tickets are transient and compared by identity. Loading an outstanding question to the provider issues a fresh request with current observations. Loading a physical order restores the server's order and waits for its outcome. `Behavior.finished` hands an assignment result to the helper before forwarding ordinary completion to the active job.

`WorkJournal` stores bounded excerpts independently of program measurements in `SkillBook`. Earlier observations are data for the planner. They are never queued for execution. Recipe inspection reads the asynchronous crafting index. `MachineWatches` and `Reminders` poll on server ticks without calling inference. `Assignment` uses the existing craft, gather and give orders and verifies owner, dimension and availability. It does not transfer items remotely.

Live programs are validated again before execution. The narrow direct-production path remains available. A field program with additional world interactions needs one explicit owner approval per launch. The preview is transient, pinned to the program, owner, dimension and starting position. Runtime action checks still apply. See [the runtime guide](runtime-development.md).

## Todo lists

`BotRecord` persists a `TodoList` (ordered list of structured `Step` entries with id, action, target, count, radius, coordinates, note, and status) under the `todo` NBT key. `TodoRunner` runs from `BotBrain.tick` whenever `todo.running` is true, dispatching standard `Order` instances via `bot.brain.accept(...)` without requiring an LLM. After a restart, a running list keeps its active step and adopts the saved order that belongs to it. Completion checks inventory counts for craft/withdraw/exact-id gather milestones, arrival distance for goto, and order completion for deposit and tag/pattern gather. Client editing uses `TodoOpenPayload` (S->C) and `TodoActionPayload` (C->S) with `TodoScreen`; the server validates ownership/op permission and input bounds on every mutation and replies with the updated checklist.
