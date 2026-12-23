# Autisnautics NPC command and integration guide

Player-based NPC bots for Minecraft 1.21.1 NeoForge. [Overview](../README.md) ? [Design and status](architecture.md)

## Learning in your world

Use `/npc mode Cora llm` and `/npc skill Cora live on` to enable learning on your own NPC. Check `/npc skill Cora tactics` for observed activities and `/npc skill Cora tactics navigation` for one comparison. Use `/npc skill Cora live off` to pause. Automatic model calls use the configured allowance. See [live tactics and named skills](runtime-development.md) for trial rules and reset commands. Operators set the server's model endpoint, model and limits with `/npc llm` while the server runs. See [server setup](multiplayer.md#server-setup).

## Mod compatibility

All integrations are optional; bots still work with only NeoForge installed. Supported when the mod is present:
Sable and Create / Create Aeronautics (ship and contraption frames), Open Parties and Claims (owner's claim rights),
FTB Teams (parties), Iron's Arms & Artifice (guns), Iron's Spellbooks (attack spells), Better Combat and Simply Swords
(combat), Curios / Accessories (accessory slots), Sophisticated Backpacks (storage), Adventure's Harness and Yo Hooks
(grapple travel), Patchouli (field manual). Cobblemon supports team building, training, storage and battles. Full matrix and details: docs/architecture.md §6.

## Dedicated server quickstart

Install Java 21 and NeoForge 21.1.265 for Minecraft 1.21.1. Put the same
`autisnautics-npc-0.2.0.jar` in the server's and each player's `mods` folder.
The jar bundles Sable Companion; no optional integration mods are needed. Start
the server normally and join with the NeoForge client. Back up the world before
adding or removing mods. Keep the server's normal authentication enabled.

Craft a Hiring Contract from one paper, one gold ingot and three emeralds,
then use it to hire an ally. Rename the contract in an anvil first to choose
the ally's name. The default limit is four allies per player. Craft a Command
Staff from a gold ingot above two sticks, or use `/npc stay all`,
`/npc follow all`, and `/npc come all` to regroup. Use `/npc list` to see
your allies and `/npc dismiss <name>` to dismiss one. Owners can command
their own allies; server operators can also command named allies.

### Changing an ally's skin

The owner of an ally, or a server operator, can change what it wears. `all` and `g1` to `g9` work as they do for orders.

| Command | Result |
| --- | --- |
| `/npc skin Cora player Notch` | The skin that Java account wears now. For someone who is online, this is what they are wearing on this server, including a skin set with SkinRestorer. |
| `/npc skin Cora default steve` | One of the nine base skins: `steve`, `alex`, `ari`, `efe`, `kai`, `makena`, `noor`, `sunny` or `zuri`. Add `classic` or `slim` to choose the arm width; without it `alex` is slim and the others are classic. |
| `/npc skin Cora url https://example.org/skin.png` | The skin image behind an `https` link. Add `classic` or `slim`, or leave it out to let MineSkin decide. |
| `/npc skin Cora reset` | The skin from hiring, or the one the game picks for that ally. |

Everyone nearby sees the change at once. The ally keeps its items and orders, and the skin stays through death, hiring contracts, logouts, dimension changes and restarts. If a look-up fails, the old skin stays. Each player can run one look-up at a time, with a short pause between them.

`player` asks Mojang, so a server without internet access cannot use it for someone who is offline. Base skins and `reset` need no outside service.

**About links.** The server does not open the link. It sends it to [MineSkin](https://mineskin.org), which downloads the image, puts it on a Mojang account to get it signed, and keeps a copy. **The image and the resulting skin are public**, so do not link anything private. MineSkin is only needed while the skin is being set. To turn links off, set `links = false` under `[skins]` in `config/autisnautics_npc-server.toml`. MineSkin needs no key at the small numbers this mod allows; if you have an API key, put it alone in `config/autisnautics_npc-mineskin.key` on the server.

### Teleporting and following

Use `/npc tp Cora` to call one of your own bots immediately. This wakes a dormant bot, replaces its current order with Follow and requires a clear destination in the same dimension. For a group, use `/npc recall all confirm`. Command suggestions show your own bot names even if you are an operator.

When you board a Sable craft, a following bot checks for a clear, supported deck position near you even inside the usual follow distance. If there is no safe landing it keeps trying. The bot replans walking routes when crossing between the deck and surrounding terrain.

### Staff selection, supplies and terrain

Release R over **Select**, choose your bots and click **Done** before giving an order. **All** and **None** change the whole list, and a **G1** to **G9** button selects the members of that group (assign groups with **Group** or `/npc group`). With many bots, use the arrows or the mouse wheel to page through the list.

Use **Supply** on a loaded inventory within reach to mark it for the selected bots. Use it again to remove the mark. Marks are saved, and they are dropped when the container is removed. While you hold the staff, your marked containers within 64 blocks have a green outline. Bots can combine supplies from several marked inventories. A mark never overrides a land claim.

Which containers a bot takes from on its own:

1. It never takes from a container that your claim rights do not let you use.
2. It takes from the containers marked for it.
3. It also takes from other nearby containers, as before. This stops if you run `/npc storage marked-only on` (your bots only; `off` restores it) or the server sets `autoPullNearby = false`. [Sorting](#sorting-containers) is an order of its own: it takes only from containers you set as Inbox, whether or not they are marked.

An explicit order such as `/npc withdraw` still works on any container you may use. A mark belongs to the bots that were selected, so mark again for a new hire.

Use **Protect** on two corners to keep your bots from breaking or placing blocks inside a box. This covers orders, pathfinding (tunnels, bridges and pillars), harness mining, tools that change blocks, farmland trampling and explosions that your bots cause. They can still walk through and use storage there. While you hold the staff, your zones have an orange outline. Alternatively, `/npc protect 16` protects a cube around you. Use `/npc protect list` to review zones and `/npc protect remove` while inside one to remove it. A zone applies to your own bots; to keep other players' bots out, use a claim.

### Keeping other players' bots out of a claim

This needs Open Parties and Claims. Stand in your claim and run `/npc claim npcs block`; `/npc claim npcs allow` reverts it, and `/npc claim npcs` shows the setting. The default is allow. The setting covers every chunk you claimed under the same claim or sub-claim as the one you stand in. It can be changed by the claim owner, by an admin or moderator of the owner's party, or by a server operator (only operators for server claims).

While a claim is blocked:

- Bots of anyone except the claim owner cannot walk or follow into it, path through it, break, place, use blocks or entities, pick up items or attack there. This includes bots of party members and allies.
- A bot already inside cannot act there. It may walk out and cannot come back in.
- A bot riding a ship or another entity is not pulled off, but cannot act in the claim.
- The claim owner's own bots work as before.

### Gathering ores

Use `/npc gather Cora wildcard *_log 32 8` for eight matching blocks within 32 blocks across namespaces. Patterns are written as in sorting rules, except for a missing namespace (below): `minecraft:*_wool` keeps to one namespace, `create:*` takes anything from one mod, and `#c:ores/*` matches block tags (quote nothing, type it as is). A pattern without a `:` is matched against the name after the namespace, in every namespace: `oak_*` also takes a mod's oak blocks, where a sorting rule would mean `minecraft:` only. Suggestions offer a few to start from. A pattern may name at most 1024 kinds of block, so `minecraft:*` is refused, and it never takes block entities (chests, machines) or blocks NPCs may never break, such as glass and doors; name such a block exactly if you want it. In natural-language orders the model may use the same tags and patterns. For recipes with interchangeable inputs, bots prefer nearby compatible resources, including modded ones, and use up a small nearby supply before going further for another kind. An order for one exact block means that block, apart from the ore families below.

`/npc gather Cora minecraft:diamond 24 8` asks Cora to mine eight ore blocks within 24 blocks. Selecting a specific diamond ore with the command or staff also searches the whole `c:ores/diamond` family. This applies to other ores with a common family tag. Use `/npc craft Cora minecraft:diamond 8` to request eight diamonds by drop count. Requests for an exact block as a building material still require that block.

### Felling trees with HT TreeChop

With [HT's TreeChop](https://github.com/hammertater/treechop) installed, an NPC told to gather logs keeps chopping the same log until the tree falls, then picks up what it dropped. Every log of the tree counts towards the order, so it can bring in more than you asked for. NPCs do not fell a tree that reaches into protected ground, and they chop by hand (or axe) rather than with the harness drill. Logs that are not part of a tree, such as the walls of a cabin, break one at a time as usual.

### Private bot messages

Task updates, replies and respawn notices appear as incoming whispers for the bot's online owner. Bot deaths also go privately to the owner when death messages are enabled. Messages are dropped if the owner is offline. A player's own `@BotName` messages typed in public chat remain public.

### Inventory and processing

Right-click your bot with an empty main hand or use `/npc inventory Cora`. The first four accessories stay visible. Use the arrows under the action buttons to page through the remaining slots, nine at a time. Reopen the menu if equipment changes the number of available slots. Hover over a slot to see its role, even when it is empty. Install matching builds on the client and server so both sides agree on accessory slots.

If a craft order needs a machine the bot cannot operate, the bot can still gather and make materials for that step. This works partway through a recipe too. Without a usable deployer for a Create rotation speed controller, the bot can prepare the brass casing and the parts for the precision mechanism. Each assembly attempt needs one golden sheet, five cogwheels, five large cogwheels and five iron nuggets.

The bot whispers what still needs work and keeps the prepared items. Complete the machine step, give the result to the bot and repeat the order. Counts cover recipe item inputs the bot can identify. Check the machine recipe for fluids, special tools and additional attempts if the output is random.

### Sorting containers

A bot can empty an inbox into the containers you choose. Release R over **Select** and pick your bots, then choose **Sorting** on the wheel and right-click a container within reach. Set its role and save.

| Role | What the bot does with it |
| --- | --- |
| Inbox | Takes items from it. |
| Filtered | Puts items there that match its rules. |
| Overflow | Puts anything there that no other container takes. |
| None | Has no rules. With **Smart** on, it still receives items it already holds. |

Add one rule at a time: an item (`diamond`, `create:andesite_alloy`), a tag (`#c:ingots`), a wildcard (`*_ore`), or any of these with `!` in front to exclude it. A name without a namespace means `minecraft:`. An exact item rule wins over a tag or wildcard, then a container that already holds the item (**Smart**), then overflow.

To start, right-click anything that is not a container, or empty air, with the staff still on **Sorting**. `/npc sort` starts your nearest bot and `/npc sort Cora` a particular one. The bot carries the items on foot, so the job takes as long as the walking does. It stops when the inbox holds nothing more it can place and whispers what it left behind and why. It runs once; start it again after you add more to the inbox.

The bot only uses containers you set up, that are in loaded chunks and that you are allowed to use. A double chest counts as one container. If the job is interrupted, items already picked up stay in the bot's inventory.

## Farm orders

Start a bot at the farm. Substitute its name for Cora.

- `/npc bake Cora cake` requests a cake through the same recipe planner as `/npc craft Cora minecraft:cake`.
- `/npc harvest Cora wheat 3` requests three additional wheat. Other farm products include carrot, potato, beetroot, sugar_cane, milk_bucket and egg.
- `/npc breed Cora cow` feeds one nearby adult pair. Use a registered animal ID such as `/npc breed Cora alexsmobs:gazelle` or `/npc breed Cora rabbit`. Cora checks both animals for compatible food, uses plain inventory and packed stock, and requests missing feed from supply rules before trying the crafting planner. For example, `/npc supply Cora set 100 64 200 minecraft:dandelion` designates a source for rabbits. The pair can use two different foods if both animals accept both items. For example, Cora can use a carried carrot and request one potato from a linked AE2 terminal for pigs. Named items are reserved. Species with custom breeding requirements may need additional care.
- `/npc info Cora` shows the current task.

For a reliable first cake, place a crafting table, an adult cow, a chicken, a wheat field and growing sugar cane near the bot. Give it three buckets or nine iron ingots, seeds and optional bone meal. For the fastest results, keep fields within 16 blocks horizontally and four vertically, and animals within 24 blocks (16 for breeding). Animals and crops must be accessible. Natural growth and egg laying can take several minutes.

When a crafting, baking or harvest order needs a resource the bot cannot find locally, it can walk out to search, gather what it needs and return to the order location. Use `/npc info Cora` to follow its progress. Under `[crafting]`, `searchRadius` and `exploreRadius` both default to 512 blocks. Existing servers with saved values can set both to 512 in `autisnautics_npc-server.toml`. Set `exploreRadius` to 0 to disable scouting.

Crafting surveys, command staff gathering and `/npc gather` use `searchRadius` for loaded terrain. To limit a job, use an explicit radius and count such as `/npc gather Cora minecraft:sand 64 16`. Without a count, gathering continues while matching blocks remain available. Crafting scouts can travel up to `exploreRadius` from the order location and collect within another 32 blocks of each search point. Breeding, combat, machine interaction and ore visibility keep their own limits.

Remote work requires an online owner. When local supplies run out, resource scouts can generate new terrain as they walk. Set `generateWhileScouting = false` under `[crafting]` to restrict trips to existing terrain. Other orders keep their existing terrain checks. Generated chunks stay in the world save, including the surrounding terrain Minecraft needs to generate them. The default shared budget is 81 block-ticking chunks. Generation and exhausted budgets can delay work. A paused single-player world stops all simulation.

### Nature’s Compass

Give the bot a Nature’s Compass with a completed search in its inventory or a compatible backpack. When a crafting order needs a scouting trip in the Overworld, a known resource location takes priority. Otherwise the bot tries the nearest relevant compass result inside the exploration radius, then resumes its usual search if needed. The bot leaves saved results unchanged and does not start new compass searches.

Supported leads include sand, red sand, cactus, terracotta, clay, mud, bamboo, cocoa beans, pink petals, sweet berries and jungle, mangrove, cherry, spruce, dark oak and acacia logs. A biome is a lead, so the bot still has to find and gather the material.
Regions Unexplored tree features provide leads for 27 log types. Sand and cactus also use the biome tags `c:is_sandy` and `c:is_desert`. These are possible locations, so the bot still checks for a natural tree or deposit.

## Equipment and deliveries

Use `/npc autoequip Cora true` to let Cora fill empty wearable slots while following, guarding or staying. This setting is off by default. The bot checks accessory slots before armor so a backpack can leave room for a chestplate. It does not replace equipped gear. Disable automatic equipment before deliberately leaving a slot empty.

Bots pick the tool type that suits each block: a pickaxe for stone, an axe for logs, a shovel for dirt and sand, shears for leaves and wool. Among adequate tools they use a plain one before an enchanted one and a cheaper one before a more durable one. By default they use tools until they break. `/npc breaktools Cora false` makes Cora put a tool aside when it is nearly worn out, and `/npc breaktools Cora true` restores the default. The setting is saved with the bot. Weapons are always spared when nearly worn out.

- `/npc equip Cora` checks the main inventory first, then accessible backpacks and tool belts. Automatic equipment follows the same order. Packed gear can go directly into empty equipment slots even with a full inventory. Both automatic and bulk equipment skip binding enchantments and items in the `autisnautics_npc:manual_equip` tag, including the three locking Enigmatic Legacy Plus accessories. Add an item ID to select one, including an item inside a backpack.
- `/npc unequip Cora` returns removable gear to the main inventory. When full, it tries to put single items into an accessible pack that accepts them. Backpacks and belts themselves require a free inventory slot. Add an item ID to remove just that type.
- `/npc stow Cora` and `/npc unstow Cora` move items into and out of worn or carried backpacks. Add an item ID to limit the transfer.
- Use `/npc recover Cora` beside Cora’s own Corpse or Quark Totem of Holding. She needs a clear view and interaction range. For a totem she also needs a free inventory slot or an empty hand. This command does not locate distant remains.
- Give the bot an Adventurer's Harness. Every 20 game ticks while awake, the bot checks its fuel reserve. Below 800 power, it tries to load one plain coal or charcoal from inventory or a compatible pack. It skips customized fuel. Keep crafting fuel in separate storage if you need to reserve it. With grapple travel enabled, a powered harness looks for a vertical route before the ordinary ground search. The bot can approach a cliff, climb up or down using its legs, then plan again from the landing. It can also use rope swings, quick pulls and charged single-hook launches. It needs a suitable hold and landing. For a swing, provide a solid overhead anchor near the midpoint of a clear gap. The bot considers landing targets 6 to 12 blocks away at roughly the same height. The harness swing setting must also be enabled. With climbing enabled and enough fuel, the bot also takes drops of up to 16 blocks to reach something below it: it steps off the ledge in climb mode and the legs catch the ground before it lands. Without the harness or the fuel it looks for a safe way down. Passive artifacts use the equipped item's normal behavior. Some active items require client controls the bot does not implement.
- Before starting a tower or bridge on ordinary terrain, a bot wearing the harness tries to climb, swing or grapple to the next solid landing. Keep grapple travel enabled and supply fuel. When the harness cannot make the crossing, the bot can still use scaffolding if block placement is allowed. High gathering targets also get a navigation attempt before the bot goes looking for dirt.

### Underwater navigation

When air runs low under a roof, the bot searches nearby connected passages for a breathable opening. It avoids digging or placing blocks on the escape route and waits to recover its air before returning to work. A long flooded tunnel can still exceed the bot’s air supply.

### Floating island travel

For a departure fuel supply, use `/npc supply Cora set 100 64 200 minecraft:coal` or `/npc supply Cora set 101 64 200 minecraft:charcoal` with the coordinates of your fuel containers. Before a go-to or gathering order, a bot wearing a harness below 800 power checks carried fuel and backpacks first. It can request one plain coal, then try charcoal if the coal supply was empty. If the inventory is full, it first tries to stow one complete plain cargo stack in the harness or a backpack. It leaves named items, arrows, gear and the reserved scaffold stack in place during this fuel check. Keep the supply within interaction range and stand on the selected side of a face-specific terminal. Wireless and Ender supply rules are eligible too. The bot skips rules marked `autocraft` and does not travel to distant fuel stores.

For remote mining, use `/npc supply Cora wireless 100 64 200 minecraft:coal` with your AE2 wireless access point coordinates. Give Cora a charged linked terminal or stow it in a compatible backpack. Keep her within network range. During a gathering order she checks fuel again on the ground between mining batches. A successful supply can be reused, while an empty source is skipped for the rest of that order. During go-to and gathering orders, Cora also checks for an accessible fuel supply when a grapple ends on solid ground with more than three blocks left to travel. To supply a chain of islands, place a designated barrel within reach of the landing. An empty barrel is tried once per order. Cora can continue with her remaining charge if it covers the next swing. These checks cannot rescue a bot that runs out mid-climb or in the air.

When gathering on another island, Cora checks for reachable fuel again after dismounting. If a dry harness is her only suitable mining tool, she can first fly to a designated coal or charcoal container at the dig site. Use a plain `supply set` rule, keep the container loaded and place it within the gathering radius and less than eight blocks from the order center. Leave a clear landing nearby. The drill still needs the right harvest tier, such as diamond for obsidian.

Give the bot a fueled Adventurer’s Harness. It checks nearby footholds before launching across a deep gap. Swinging needs an overhead anchor near the middle of the gap. The bot checks adjacent anchor columns if the center is empty. For successive swings it looks for intermediate landing spots up to two blocks to either side, with room to slow down after release. Each swing needs a suitable overhead anchor and a landing 6–12 blocks away. If the landing disappears or becomes dangerous in midair, the bot tries to steer toward solid ground up to three blocks farther ahead and one block to either side at the same height. Recovery depends on remaining momentum and a clear path. A gathering order can combine a short harness swing with a flight to a higher island. The bot checks room to slow down on intermediate platforms even when trying a fallback grapple. Climbing, pulls and ordinary pathfinding remain available.

A healthy party Pokémon with an AIR riding behavior, a seat and at least one third of its maximum health can carry the bot across an open gap when the short harness crossing is unavailable. Keep the mount recalled. When riding stamina is limited, the bot waits for at least 25% stamina before riding. Flyer training seeks a nearby healing machine for critically injured mounts, including level 100 Pokémon. The bot looks for standing room with a clear view of the machine and tries up to four approaches. When no machine is reachable or the machine cannot start, training can use Cobblemon potions for injured Pokémon and Revives for fainted ones. Stock the bot inventory or a compatible backpack. Treatment happens outside battle. Give the bot a normal movement order to a solid landing with clear space around and overhead. A planned short flight covers loaded terrain, horizontal distances of 6–64 blocks and height differences of up to 24 blocks. For destinations up to 1,024 blocks away, the bot can make several flights by landing on intermediate islands and checking the next leg from the ground. It samples loaded landing sites up to eight blocks to either side of the route. If no intermediate landing is available, the bot can fly directly to a feet target up to 1,024 blocks away and 64 blocks higher or lower. It requests the next chunk as it moves, checks collisions and turns back if the route or landing becomes unsafe. Normal server terrain-generation limits still apply. This does not give ordinary movement orders permission to generate unexplored terrain. It checks the climb, crossing and descent. It can fly above a ridge or make a sideways detour around a spire. If a low roof blocks descent, the bot checks for a nearby landing with a straight, level walk of up to three blocks to the destination. Flying mounts avoid hazardous landing blocks such as magma. If the destination becomes unsafe in flight, the bot returns to its launch point. If that landing also disappears or becomes unsafe, the bot checks for a clear descent to another spot at the same height within three blocks of the launch point. If the return is also obstructed, clear a path when the bot asks for help.

For gathering orders across a gap, the bot searches within three blocks of the target for a landing with clear sight and enough room to descend. It avoids standing on the block it plans to mine. After a successful landing the bot can immediately plan the return trip once grounded. For example, it can gather sand on a lower island and fly back to a furnace to make glass. The same loaded terrain and flight distance limits apply. During remote flights the bot requests the next chunk along its route, including turns and returns, within the existing work area budget. If terrain unloads ahead, it waits up to three seconds before attempting to return.

Use `/npc train Cora flyer` to look for a rideable flyer or train a party member with a suitable passive evolution. With a party slot open, this command checks the PC once for a healthy, recalled flying mount ready to ride. If the party has no candidate, it can also withdraw a Pokémon that can evolve into a flyer. It leaves pastured Pokémon and existing party members in place. Stock ordinary Poké Balls or append a ball ID for repeated attempts. The search uses the same time and distance limits as team building. Leave a party slot free when recruiting from the wild.

With a full party, use `/npc train Cora flyer swap 4` to let Cora store the teammate in slot 4 if she finds a suitable replacement in her PC. Choose a slot from 1 through 6. The teammate must be recalled and the PC needs one free space. Cora keeps the team intact if she already has a ready flyer or finds no suitable replacement. With an open party slot she uses it without depositing anyone. The plain `flyer` command never deposits a teammate.

Flight training checks passive evolution paths up to two stages ahead. At level 100, Cora can still evolve a teammate or a PC candidate if Cobblemon allows the next step immediately. She skips branches that do not lead to a rideable flyer.

Standard balanced team building and level training also favor flying mounts and their precursors until the party has one. A type specialization still applies to normal team building.

A straight, level movement order across 12–64 blocks of clear ground or water can use a LAND or LIQUID Pokémon with a seat. Start and finish on dry ground. The bot checks support along the route, recalls its mount at the destination and falls back to navigation if a ride cannot start.

### Cobblemon

New hires with an empty party choose one random level 5 regional starter after 1,200 active ticks (about one minute). Choose earlier with `/npc starter Cora squirtle` or `/npc starter Cora random`. The same commands work on older bots with an empty party and no prior starter. The 27 choices are the grass, fire and water starters from generations 1–9. Starters are untradeable.

| Command | Behavior |
|---|---|
| `/npc pokemon Cora` | Show party levels and HP. |
| `/npc catch Cora` | Throw an ordinary Poké Ball at the nearest visible eligible wild Pokémon within six blocks. Append a ball ID for one specific ball. |
| `/npc catch Cora cobblemon:dratini` | Search for a species missing from the party and try to catch it. |
| `/npc buildteam Cora balanced` | Fill up to six party slots, preferring new types and skipping species already on the team. Replace balanced with a type to recruit only that type. |
| `/npc specialize Cora dragon` | Change the saved type filter. Use balanced to remove it. |
| `/npc team Cora favorite dratini` | Prioritize a species during recruitment. Use none to clear. |
| `/npc team Cora style cautious` | Prefer lower-level opponents. Balanced is the default. Bold targets stronger opponents. |
| `/npc train Cora` | Start a single nearby wild battle. |
| `/npc train Cora 50` | Train the lowest-level fit party member, rotate leads, check for passive evolution, learn available moves and seek healing until the team reaches the target. |
| `/npc healparty Cora` | Use a nearby visible charged healing machine. Leave a free inventory slot. |
| `/npc train Cora stop` | Stop the ongoing trainer goal. A current battle can finish. |

For a species search or team building, append an explicit ball ID to authorize that ball for repeated attempts, e.g. `/npc catch Cora cobblemon:dratini cobblemon:great_ball`. Ordinary Poké Balls are the default. Stock balls in the bot inventory or a compatible pack. A throw can miss or fail. The bot avoids owned Pokémon and those already battling.

Training and recruiting search visible wild Pokémon within 40 blocks and patrol near the starting point. Place a charged healer within 16 blocks horizontally and five vertically of the start. Combat defense takes priority. Training, recruitment and species searches resume after unloading. Training has no 20-minute cutoff. Single recruitment and species searches still time out after 20 active minutes per session. New movement or work orders and `/npc train Cora stop` cancel the saved goal. Server limits on remote bots and owner availability still apply.

#### Autonomous training and evolution

- `/npc train Cora auto` alternates recruitment and training, prioritizes a flyer, checks eligible passive evolutions, optimizes the team and retries when supplies are missing. Supply ordinary Poké Balls, healing supplies and a nearby healer. The bot can spend balls and equip items in this mode.
- `/npc team Cora optimize` reviews legal relearnable attacks for power, accuracy, ability, type coverage and physical or special fit. It preserves utility moves and occupied held-item slots. Supply Muscle Band, Wise Glasses, Life Orb for Magic Guard, Leftovers or Sitrus Berry. Training favors opponents yielding useful offensive, Speed and HP EVs. The optimizer never edits stats or abilities.
- `/npc train Cora ev 1 speed` trains the selected member only against opponents with a matching EV yield. Choose `hp`, `attack`, `special_attack`, `defence`, `special_defence` or `speed`. Cobblemon awards EVs normally, including any other stats a defeated opponent yields. The bot stops at the chosen stat cap or the overall cap.
- `/npc team Cora ability 1` shows the ability. Append `patch` or `capsule` to spend an Ability Patch or Ability Capsule on a compatible, recalled Pokémon.
- `/npc train Cora evolve 1 umbreon` focuses on the selected passive evolution, moving the trainee to the lead. It reports unmet conditions, battles to build level or friendship and waits for environmental requirements. Guide the bot to a required biome before issuing the order.
- `/npc team Cora evolve 1 cobblemon:thunder_stone` uses one compatible item from the bot inventory.
- `/npc team Cora trade 1 Alice 2` permanently exchanges Cora's first Pokémon for Alice's second. Both bots must be yours, within eight blocks of one another, with recalled, tradeable Pokémon. Check each party first. Native trade evolutions apply and the bots do not automatically trade back.

#### Battles

- `/npc battle Cora Alice` starts a duel against another active bot you own. Both bots use Cobblemon's StrongBattleAI.
- `/npc battle Cora Steve` invites a nearby player. Steve must use `/npc acceptbattle Cora` within 60 seconds. Stay in the same dimension within 32 blocks.
- `/npc team Cora challenges on` lets nearby players initiate a duel with `/npc challenge Cora`. Challenges default to off and reset when the bot unloads. Use `/npc team Cora challenges off` to close them.
- `/npc tournament Cora Alice Bob Dana` runs a knockout event for your nearby active bots. Winners rejoin the queue. Start with healthy teams. No automatic healing between rounds.

#### Party management

Use one-based slot numbers. The PC list numbers occupied entries in iteration order. Check it again after moving a Pokémon. Storage transfers access the bot's own Cobblemon storage directly.

```text
/npc team Cora lead 2
/npc team Cora moves 1
/npc team Cora learn 1 2 growl
/npc team Cora hold 1 cobblemon:leftovers
/npc team Cora hold 1 none
/npc team Cora evolve 1
/npc team Cora hatch
/npc team Cora collect
/npc team Cora deposit 2
/npc team Cora pc
/npc team Cora withdraw 1
```

Use `/npc team Cora collect` beside a Cobbreeding pasture to collect one egg for incubation. The bot must be able to see and reach the bottom block. The pasture must belong to the bot or its owner. Leave an inventory slot and a party slot free.

Use `/npc team Cora hatch` to unpack one Cobbreeding egg from a compatible backpack. Leave a free inventory slot and a free party slot. If an egg is already incubating in inventory, the bot leaves further eggs packed. Cobbreeding handles the timer during normal player ticks. An ordinary bulk deposit or stow leaves eggs alone. Explicit item filters still apply.

Learning exchanges an occupied move slot for an eligible relearnable move. Held items come from the bot inventory. Evolution selects the first eligible passive evolution. Trade and special interaction evolutions need separate handling. Deposits leave at least one party member.

### Bundles and Supplementaries sacks

Give Cora a plain or dyed bundle or a single unlocked Supplementaries sack. Use `/npc stow Cora minecraft:iron_pickaxe` to pack a tool. Cora can retrieve it for mining. A rule like `/npc route Cora set 100 64 200 #c:ores` delivers matching ores from both inventory and packs.

Bundles share a weight limit across all contents. Eight ender pearls take half the space. Sacks use the configured slot count and the mod's item restrictions. Split stacked sacks before giving them to the bot.

### Focus pouches, cassette bags and medieval bags

Thaumaturge focus pouches and Analog Audio cassette bags each have 18 slots. Use `/npc stow Cora thaumaturge:focus_1` or `/npc stow Cora analogaudio:cassette_tape` with an appropriate bag. Only tapes with recording data qualify. Other compatible backpacks can take items first. Use `/npc unstow Cora` to retrieve stored items, or set a route to send them to storage.

Use `/npc unpack Cora magistuarmory:medieval_bag` to open one filled Epic Knights bag from the main inventory. This consumes the bag. Cora checks that all contents will fit before opening it. Omitting the item ID also selects a filled medieval bag.

### Quark, Roots and Supplementaries storage

Give Cora two empty Quark seed pouches and loose supplies. Run `/npc stow Cora minecraft:wheat_seeds` and `/npc stow Cora minecraft:bone_meal`. Each pouch stores one item type. Other compatible bags may take supplies first. Cora can fetch planting stock and fertilizer from carried pouches during farming.

Equip a Quark backpack with `/npc equip Cora quark:backpack`. It needs an empty chest slot. Cora accesses this backpack only while wearing it. Empty it with `/npc unstow Cora` before unequipping it under this pack's settings.

Cora can stow and fetch items in the Roots herb, component, apothecary and sylvan pouches. Roots controls which slots accept herbs and general items. The creative pouch is excluded.

For bows, use `/npc equip Cora roots:wildwood_quiver` or `/npc equip Cora supplementaries:quiver`, then `/npc stow Cora minecraft:arrow`. If Cora carries several containers, stow uses the first available compatible slots. Both quivers can supply arrows during combat.

### Machine hazards

For `/npc recall Cora confirm`, leave a clear landing two or three blocks from you. Recall and automatic following check the floor and standing space for hazards, including non-water fluids and electrical fields. If no safe spot exists, move away from the hazard and try again. The recall button also leaves the bot's current order intact on a failed search.

Bots check the planned path of a harness climb, swing or launch for dangerous blocks and nearby electrical fields. They may decline a crossing even with the power off. Their hazard list includes Cataclysm trap blocks, bleeding and blinding thorns from The Beyond and acid blocks from Alex's Caves, Spore, Power Grid and NuclearCraft Neohaul. Leave space around the landing and the path through the air.

Bots leave room around Immersive Engineering Tesla coils even when idle and around Tesla bulbs from Alex's Caves to avoid lightning. The buffer does not cover the full blast radius of an exploding bulb. Bots also treat Immersive Engineering razor wire, crushers and sawmills, Neo Vitae spikes and spike traps, and Supplementaries bamboo spikes as dangerous blocks. These rules apply automatically through the dangerous_machines block tag and nearby electrical field checks.

### Adventurer's Harness storage

Equip the harness before using its tool slot and twelve block slots. The bot tries other compatible packs first. Use `/npc stow Cora minecraft:iron_pickaxe` to store a pickaxe. A gathering order can retrieve it when needed. Use `/npc unstow Cora minecraft:iron_pickaxe` to retrieve it manually. Category routes such as `#c:ores` can deliver stored blocks. Fuel, tank and weapon slots stay separate.

### Adventurer's Harness mining

Equip the harness and supply coal or charcoal. For example, `/npc gather Cora minecraft:iron_ore 24 12` requests twelve iron ore blocks within 24 blocks of the order location. The bot automatically selects rectangular groups of matching blocks within arm reach. It can split a deposit into several selections to respect the remaining count, visibility rules, claim permissions and harness tier. Adjacent blocks of another type stay out of the selection.

The harness chooses between built-in tools and the Mining Item slot. Stow a suitable pickaxe if the built-in tools are disabled or too weak. Movement, construction, farming and recipe jobs can use the drill for individual blocks. The bot keeps interactions like picking fruit separate and falls back to conventional tools when the harness is unavailable. A new order cancels pending drilling.

For ore on a cliff, the bot looks for a clear approach beside a solid wall and checks that it can afford the trip back. It can plant its legs, mine a group while attached and lower itself to the approach. Keep grapple travel enabled. A new order stops the drill and lets the bot descend before continuing. Supply fuel in advance for remote trips. The reserve check uses carried fuel and does not launch a separate coal-gathering job.

### Warrior harness combat

Equip a Warrior harness with hostile targeting selected. Run `/npc toggle Cora adventurers_harness:netherite_warrior_harness` to turn combat mode on or off. For a Diamond, Thaumaturge or Psi Warrior harness use its exact item ID. The arms defend the wearer against nearby attackers under the harness mod's targeting rules. The mod handles weapon wear and energy costs. Use `/npc harnessweapon Cora minecraft:iron_sword` to load one compatible melee weapon from inventory or a pack. Use `/npc harnessweapon Cora` with a free inventory slot to unload it before changing weapons. With `/npc autoequip Cora true`, enabling combat mode also tries to fill an empty weapon slot with the second strongest usable sword by attack damage. Cora reserves the strongest sword for hand combat and skips nearly broken swords. The toggle refuses to enable unrestricted targeting and leaves the existing targeting setting alone.

### Warrior harness ranged mode

Use a powered Warrior harness set to hostile targeting. Load equipment while ranged mode is off. Cora checks her own inventory before checking packs. Each load takes one weapon or up to one stack of compatible ammunition, subject to the harness slot limits.

1. Run `/npc harnessranged Cora minecraft:bow` or `/npc harnessranged Cora minecraft:crossbow`.
2. Run `/npc harnessranged Cora minecraft:arrow`.
3. Run `/npc harnessranged Cora` to enable defensive fire. Repeat to switch it off.
4. Run `/npc harnessunload Cora minecraft:arrow` to retrieve one matching stack, or `/npc harnessunload Cora` to retrieve the first weapon or ammo stack. Leave a free inventory slot.

### Choosing a spellbook

With `/npc autoequip Cora true`, Cora can fill an empty spellbook slot from inventory or a compatible pack. When multiple eligible books are available, she waits for a reason to choose one. Supported spells include personal healing during work, nearby party healing, protection against a threat and attacks at a suitable distance. Selection checks spell tags, mana and cooldowns. Cora leaves an equipped book in place. Unequip it first to allow another choice.

### Building a deployed Create schematic

Create Pattern Schematics also works with this command. The bot counts materials across the repeated positions after rotation. The size limits apply to the expanded pattern.

1. Upload the schematic through Create and deploy it at the desired position, rotation and mirror. Keep the target area loaded and leave space for the bot to walk.
2. Hold the deployed schematic and run `/npc schematic Cora`. Cora checks your main hand, your offhand and then her own main inventory. For a schematic stored in a nearby barrel or other compatible inventory, stand within reach and use `/npc schematic Cora 100 64 200`. The coordinates identify the **source inventory**. The build goes at the anchor saved on the item.
3. Cora snapshots the transformed targets and leaves the schematic in place. Moving the preview afterwards does not move the job. To continue after supplying missing parts, issue the order again. Matching blocks cost nothing.

Choose one active bot in the same dimension. An operator command source can use the same commands with an inventory position or a deployed item in the bot's inventory. Server integrations can call `CreateSchematic.order(level, stack)` and pass the returned order through the bot manager after checking ownership. A client-only preview without a deployed item on the server cannot be read.

Cora places carried blocks first, uses designated supplies, and requests gathering or crafting in batches. If a recipe or intermediate process is unavailable, she prepares the ingredients the planner can obtain, keeps them and continues with other blocks. For special placements she can also gather plain materials listed by Create. The final private report counts matching blocks, unsupported targets and unavailable items.

Existing structures and protected positions are left alone. A matching single slab can be completed using a second slab. Ordinary block placement and orientation are supported. Entities, stored contents, custom block entity settings, fluids and complex machine configuration are not copied. Split large builds into loaded sections below 16,384 targets and 262,144 scanned cells, with no dimension longer than 512 blocks.

### Brewin’ and Chewin’ fermentation

Use `/npc craft Cora brewinandchewin:jerky 3` or `/npc craft Cora brewinandchewin:kippers 2` near an empty heated keg. The bot checks the recipe temperature, loads one batch and waits for the real output. Water-based drinks also work when the recipe takes one bucket of water and produces 1,000 mB with a compatible serving recipe. For example, use `/npc craft Cora brewinandchewin:beer 4` or `/npc craft Cora brewinandchewin:vodka 4`. Each batch uses four empty tankards. The bot recovers the water bucket and waits for fermentation before serving. Start with an empty keg. The planner also matches milk, honey and intermediate drinks to installed filling and serving recipes. Try `/npc craft Cora brewinandchewin:egg_grog 4`, `/npc craft Cora brewinandchewin:mead 4` or `/npc craft Cora brewinandchewin:strongroot_ale 4`. A strongroot ale order can brew the beer first and reuse its four tankards. The liquid base must be available in containers that measure the required volume exactly. Unfiltered withdrawals leave ingredients and serving containers in the keg.

### CC: Tweaked disk drives

Use deposit and withdrawal orders at a disk drive. Bots consult the installed media providers and load one accepted item into an empty drive. An unfiltered deposit skips ordinary cargo. To select a specific medium use an item filter such as `computercraft:disk` or `minecraft:music_disc_cat`. Withdraw the existing disk before requesting a replacement.

### CC: Tweaked printers

Deposit dye and paper using normal item filters. An unfiltered withdrawal collects finished pages while leaving the ink and source trays stocked. Request paper or dye explicitly to retrieve supplies. Printing itself is controlled by the attached computer.

### CC: Tweaked turtle cargo

Normal and advanced turtles work as inventory destinations for deposits, withdrawals and storage routes. Park the turtle at the configured coordinates. Once the bot sees it during a haul, replacing it interrupts that transfer. Future orders still use the configured coordinates. Cargo access uses the sided item handler without opening a computer session.

### Create Numismatics

At a bank terminal, use `/npc bankdeposit Cora 100 64 200 numismatics:spur 6` or `/npc bankwithdraw Cora 100 64 200 numismatics:spur 2`. The count refers to coins of the named denomination. Cora uses her own account, leaves bank cards alone and needs a free inventory slot. Deposits require a single plain stack with enough coins. The bot verifies the account and inventory changes after each transfer.

Use `/npc sell Cora 100 64 200 minecraft:brick 2 3` to sell exactly two bricks for at least three spurs total. The vendor must buy that exact lot. Give Cora the goods in one plain inventory stack and space for the payout. She checks the coins and goods after one transaction. Check both inventories before repeating an unconfirmed trade.

Use `/npc buy Cora 100 64 200 minecraft:brick 2 3` to buy one lot of exactly two bricks at that vendor for at most three spurs total. The bot checks the fixed sale offer on arrival and clicks once with loose coins. Give it the required denominations and a free inventory slot. Bank cards, special filters, coin purchases and creative vendors are excluded. Check the result before repeating an unconfirmed purchase.

Use `#numismatics:coins` as a destination filter for all six coin denominations. Unfiltered deposits leave bank, authorized and ID cards with the bot. Explicit item and tag filters can still move cards.

### Building from packs

Build orders and dry runs count ordinary materials in main inventory, accessible backpacks and worn harness storage. Named or customized stacks are reserved. Bots retrieve up to one stack at a time for outstanding placements and can move cargo into a pack to free a slot. Temporary scaffold blocks can also come from packs.

For finished building materials, set a supply rule such as `/npc supply Cora set 100 64 200 #minecraft:planks` or `/npc supply Cora wireless 102 64 200 minecraft:oak_planks` for a linked AE2 terminal. The builder subtracts carried stock and requests the missing amount once per item per build. After a storage trip Cora returns to the site and can craft or gather any remaining shortage. Dry runs report carried materials only.

### Packed combat gear

Bots can draw handheld Iron's Arms & Artifice guns from packs for visible ranged targets where they have claim access. They can unpack plain bullets up to one magazine at a time or retrieve a loaded bullet box. An empty packed revolver without ammunition stays packed, leaving a bow available. The installed Adventurer's Harness has no native adapter for Artifice guns.

Bots check accessible backpacks and tool belts during combat. They can retrieve a stronger melee weapon by attack damage, a shield for an empty offhand, or a bow or crossbow for a visible target at range. They fetch ordinary arrows in batches of up to eight. Keep special ammunition in the main inventory to make it available. With a full inventory a bot can stow one stack of ordinary cargo per retrieval if the pack has room.

### Packed meals

Bots check carried food before taking a single ration from a backpack. At four hearts or less they also check for emergency food such as golden apples, even at full hunger. With a full inventory they can stow one stack of ordinary goods to make room. Leave space in the backpack for that exchange. Prepared Cuisine Delight meals count as food for eating and automatic cargo selection.

Bots skip food with declared harmful effects. Add foods with hidden side effects to the item tag `autisnautics_npc:manual_food` to keep them out of automatic selection.

### Crafting supplies

Supply rules authorize a bot to withdraw plain crafting materials. Deposit routes stay separate. Use accessible containers or a wired terminal with set. For wireless, specify the linked block coordinates in the current dimension. The bot needs a charged, in-range terminal linked there.

```mcfunction
/npc supply Cora set 100 64 200 #c:gems/diamond
/npc supply Cora wireless 102 64 200 minecraft:iron_ingot
/npc supply Cora list
/npc craft Cora minecraft:diamond_block 1
/npc supply Cora remove #c:gems/diamond
```

Carried stock counts first. Exact supply rules take precedence over tags. The planner can request missing ingredients, including intermediate materials, but excludes the requested final item. Each craft order (each cake in a multi-cake order) can try up to 32 different supply items once each. After each attempt the bot replans using actual stock, so it can mine or craft the balance when available. Supply rules only withdraw stored ingredients by default.

Add `autocraft` to let AE2 spend network materials on missing ingredients. Choose one of these rules for paper, using the wired terminal coordinates or the wireless link coordinates. The network needs a crafting CPU, patterns and ingredients.

```mcfunction
/npc supply Cora set 100 64 200 minecraft:paper autocraft
/npc supply Cora wireless 102 64 200 minecraft:paper autocraft
/npc craft Cora minecraft:book 1
```

The bot takes stored paper first and requests the shortfall. Extra output stays on the network. Remove the rule with `/npc supply Cora remove minecraft:paper` or set it again without `autocraft` to prevent new requests. AE2 can finish jobs already submitted.

### Tackle boxes and Tinkers' chests

Use `/npc route Cora set 100 64 200 #aquaculture:hook` with the coordinates of a placed Aquaculture tackle box. Cora uses all 16 storage slots and leaves the rod's attachment slots alone. Use `minecraft:string` for string.

For Tinkers' Construct, use `#modernfoundry:casts` for a cast chest or `#modernfoundry:chest_parts` for a part chest. A standard Tinkers' chest accepts general cargo such as `#c:ores`.

### Modded chests, barrels and shelves

Use `/npc route Cora set 100 64 200 #minecraft:saplings` with the coordinates of a Vanilla Backport wooden shelf, copper chest, Archwood, Wildwood or Hungry chest, an Alex's Caves barrel, a Spore cabinet or a Cooking for Blockheads cabinet. Shelves use the exposed item handler. Check for room before sending multiple species. Supplementaries item shelves are displays and bots leave them alone during storage orders.

### Create Portable Fluid Interfaces

Use the stationary fluid interface as the destination. For example, `/npc route Cora set 100 64 200 minecraft:water_bucket` empties plain water buckets from inventory or packs into a docked tank. Remove that route before withdrawing water. For a milk source use `/npc supply Cora set 100 64 200 minecraft:milk_bucket`. Cora can make missing buckets from iron and reuse the buckets returned by cake recipes.

Transfers use whole buckets. Cora waits about five seconds for a connection, and stops a partial transfer when the connection changes. A later standing order can use the next vehicle, so dedicate the dock to compatible cargo.

### Create Portable Storage Interfaces

Point a route at the stationary item interface, for example `/npc route Cora set 100 64 200 #c:ores`. Cora waits about five seconds for storage to dock. The first available connection can receive cargo, so use a dedicated dock if the destination matters. If the connection changes after a partial delivery, Cora stops that transfer. Standing rules can start a new delivery later. Remove the rule before requesting the same cargo back with `/npc withdraw Cora 100 64 200 minecraft:iron_ore 71`.

### Antique Book Bags and Create toolboxes

Give Cora an Enigmatic Legacy Plus Antique Book Bag and use `/npc stow Cora minecraft:book`. The mod determines which books qualify. Multiple bags on one bot open one personal inventory. Passing a bag to another bot leaves the books with Cora. Give her another bag to restore access. Use `/npc unstow Cora minecraft:book` or a book route to retrieve them.

For a placed Create toolbox at 100 64 200, use `/npc route Cora set 100 64 200 #c:ores`. Remove the standing route before requesting those ores back. Withdrawals use individual pickups so a compartment refill cannot exceed the requested quantity.

### Immersive Engineering toolboxes

Give Cora a toolbox and use `/npc stow Cora` to pack carried items. The bot follows the toolbox categories for food, tools, wiring and general goods. Items that do not fit stay in inventory unless another pack accepts them. Cora can retrieve a mining tool and deliver packed goods using her standing routes. A placed toolbox also accepts deposit and withdrawal orders.

### Lootr

Use `/npc withdraw Cora 100 64 200` at a reachable Lootr chest, trapped chest, barrel or shulker box. Cora takes what fits from her personal loot. For a specific item, use a filter such as `/npc withdraw Cora 100 64 200 minecraft:iron_ingot 3`. Each bot has a separate roll. Reopening an emptied container does not refill it immediately. Use shared storage for deliveries to other players.

### Storage rules

Storage Delight drawers, cabinets and bookshelves with doors support category routes. For example, use `/npc route Cora set 100 64 200 #minecraft:saplings` to deliver saplings to a drawer at those coordinates. Remove the rule before withdrawing saplings if you want Cora to keep them.

Substitute the actual block coordinates and bot name. Use `all` for your current bots or a group such as `g1`.

```mcfunction
/npc route Cora set 100 64 200 #c:ores
/npc route Cora set 102 64 200 #minecraft:saplings
/npc route Cora set 104 64 200 minecraft:oak_sapling
/npc route Cora list
/npc route Cora remove minecraft:oak_sapling
```

For a linked Functional Storage network, use the controller coordinates as a route destination and a controller extension as a supply point. Both standard and framed networks support these orders. Link and configure the drawers first. An Ender Chest accesses the bot's personal inventory, separate from the owner's.

Each bot saves up to 64 rules. A filter has one destination in each dimension. Setting it again replaces that destination. Exact items win over tags, then the earliest matching tag wins. In the example, oak saplings go to the third container until the exact rule is removed. Tags follow the installed datapacks. Raw iron and other raw ore drops usually need `#c:raw_materials` in addition to `#c:ores`.

For wireless delivery, use the coordinates of the block the terminal is linked to in the current dimension. The block must be loaded when you set the rule.

```mcfunction
/npc route Cora wireless 100 64 200 #c:ores
/npc route Cora set 102 64 200 minecraft:copper_ore
```

Cora sends matching ore to AE2 through a charged wireless terminal linked to 100 64 200. Copper ore goes to the physical container instead. The bot checks carried, removable worn and packed terminals. The route needs network coverage. If no matching terminal connects, the bot keeps the items. It never substitutes a portable cell or a terminal linked elsewhere. The rule follows the linked block position, so update the rule if the grid at that position changes. Use the usual route list and remove commands.

One-time transfers also accept item tags. The count is a total across all matching items. For example, the first command can move five iron ore and three copper ore. Use an exact ID when the material matters. These commands leave standing rules unchanged.

```mcfunction
/npc deposit Cora 100 64 200 #c:ores 8
/npc withdraw Cora 100 64 200 #minecraft:saplings 12
/npc stow Cora #c:ores
/npc unstow Cora #c:ores
/npc meput Cora #c:ores 9
/npc metake Cora #c:ores 9
```

For category routes to configured drawers and partitioned AE2 cells, the bot skips rejected items and checks its backpack for accepted ones. When the main inventory is full, the bot can stow one plain cargo stack in an accessible backpack to make room for a transfer. This leaves gear, arrows, food and the reserved scaffold stack alone. If no eligible stack fits, free a slot or add pack capacity. For a nearly full barrel, the bot unpacks only what fits. The bot makes deliveries between jobs or when gathering fills its inventory. It checks carried stacks and backpack contents, keeps backpacks themselves and resumes its previous order. A bot returning to its post after delivery keeps its remote area active while navigating, including on a flying Pokémon. After a complete delivery, the same route is available on the next storage check, normally within two seconds. Failed and partial deliveries keep the 30-second retry delay measured from dispatch. When gathering fills the inventory, the bot checks immediately for eligible routes. On a remote island, Cora uses available harness or backpack space before flying cargo home. When both are full, she can unload matching items at a designated barrel and fly back to finish the remaining blocks in the same order. A standing delivery rule can also return items you manually withdraw. Use `/npc deposit Cora 100 64 200 minecraft:iron_ingot 16` or `/npc withdraw Cora 100 64 200 minecraft:iron_ingot 16` for a single transfer.

Use reachable storage in the same dimension. Containers use ordinary menu transfers. AE2 ME and crafting terminals require a connected powered grid and an accessible terminal face. Normal withdrawals use stored items only. An ME interface exposes its automation buffer. This includes a cable-mounted ME interface on the face nearest the bot. With `set`, the bot uses the face it approaches. Use `face` to specify an ME terminal, crafting terminal, pattern encoding terminal or cable interface on a shared cable.

```mcfunction
/npc route Cora face 100 64 200 west #c:ores
/npc supply Cora face 100 64 200 south minecraft:diamond
```

The bot needs room to approach the selected side. The rule saves the direction and part type. If the part disappears or changes type, the bot stops the transfer. The rule cannot detect a replacement of the same type or a change of network. A terminal supply rule also accepts the optional trailing `autocraft` flag. Interfaces only expose their buffer.

For a connected Sophisticated Storage network, target the controller or Storage I/O for both directions. Use Storage Input for deposits and routes, and Storage Output for withdrawals and crafting supplies. For example, with input at 100 64 200 and output at 102 64 200, use `/npc route Cora set 100 64 200 #c:ores` and `/npc supply Cora set 102 64 200 minecraft:iron_ingot`.

 Functional Storage drawers and Create vaults use their sided item handlers. Only add intentionally automatable storage to the `autisnautics_npc:storage_ports` block tag. This grants bots access through its automation face instead of a player menu.

Bots check the floor again before stepping onto a planned route or landing from a flight. The block tag `autisnautics_npc:contact_hazards` covers hazards such as Alex’s Caves primal magma, exposed volcanic cores and Regions Unexplored barrel cactus. The tag `autisnautics_npc:hot_when_lit` covers stoves and fire pits. Bots avoid them while lit and treat a missing lit property as unsafe. Other obstacles can still prevent a landing on a cold stove.

Pathfinding avoids blocks tagged `autisnautics_npc:dangerous_machines`, including Create crushing wheels, the space between active wheels, drills, saws, millstones and blaze burners. Stopped machines still count as hazards. Ground routes and combat steps also avoid the discharge area of nearby Create Crafts & Additions Tesla coils, using the configured range and facing. The bot checks loaded chunks every ten ticks. This does not guarantee escape if the bot starts inside the field. The hazard tag also covers barbed wire, mechanical grindstones, additional burners, submarine mines and Abyss magma. When swimming or walking in the world, bots also detour around the three-block trigger area of nearby Sable-mounted Create Deep Seas mines. They project mine movement six ticks ahead and leave an extra block of clearance. Jetpack flight checks both mine and coil areas. These checks cannot guarantee protection against sudden turns, explosions triggered by another entity or a bot starting inside the danger area. Grounded bots also check nearby Create contraptions for tagged parts moving into their path over the next six ticks. They try to step aside or stop, then resume the order. This short projection can miss fast turns, long reach effects and hazards on ships.

### Stonecutting and smithing

Use `/npc craft Cora create:cut_calcite_brick_stairs 2` near a stonecutter with calcite available. Cora selects the matching recipe in the stonecutter menu.

Use `/npc craft Cora adventurers_harness:netherite_harness 1` with a diamond harness, netherite upgrade template, netherite ingot and smithing table. A successful upgrade consumes all three inputs. Bots use ordinary unmodified items. Named and enchanted equipment stays in the inventory. This supports smithing transformations, excluding armor trims.

### Fishing

Give Cora a Tide fish satchel before fishing. Cora automatically stores new eligible catches, up to 64 individual fish per satchel. Existing food stays in inventory. To include earlier catches, use `/npc stow Cora #tide:fish`. To deliver fish to a barrel after fishing, set a standing rule with `/npc route Cora set 100 64 200 #tide:fish`. The rule includes matching fish in inventory and accessible packs.

Give Cora armor and a sword for hostile banks. She can interrupt fishing to fight a Spore Infected Drowned and resume afterward. She tracks sinking catches for up to 440 fishing ticks and can approach the bank edge while nearby loot rises.

For Tide, enable `/npc autoequip Cora true` and put a reachable angling table within three blocks of the fishing spot. Cora fills empty line, bobber and hook slots from inventory or a supported backpack. She keeps fitted parts. For an empty Tide rod, she can also load dedicated bait from `#tide:bait_items` without a table. She leaves other food and crops alone. Use a chest or other storage block for tackle deliveries.

For Aquaculture, enable `/npc autoequip Cora true` and place a reachable tackle box within three blocks of the fishing spot. Leave its rod slot empty. Before casting, Cora can fit a hook, bait, line and bobber from inventory or a supported backpack. She keeps existing attachments and leaves the box's storage grid alone. Give her only the tackle you want used. She picks the first compatible item for each empty slot.

Stand Cora on a clear bank with open water four to eight blocks away. Give her a usable rod in inventory or a supported backpack and room for loot. Use `/npc fish Cora 3` for three catches. The count can be 1 to 64. Fishing loot can include treasure or junk. The order targets a number of catches, not a species.

Cora waits for a bite, reels in, collects the item and returns to the bank for the next cast. She can interrupt fishing to fight. After five unsuccessful casts she reports the problem. Tide uses its normal server retrieval without the client minigame or perfect catch bonus. Headless tests covered vanilla rods under Tide, Tide iron and diamond rods, and Aquaculture iron rods.

### Fruits Delight

Start near an established orchard. Use `/npc harvest Cora fruitsdelight:mango 1` or `/npc harvest Cora minecraft:apple 1`. Bots pick natural fruiting leaves and skip decorative ones. They use bone meal on flowers that accept it. Peach trees need natural ripening. Other supported tree fruits include bayberry, fig, hawberry, kiwi, lychee, mangosteen, orange, pear and persimmon.

For `/npc craft Cora fruitsdelight:blueberry_crate 1`, provide enough bushes for nine berries and a crafting table. Bots also pick cranberries. For `/npc harvest Cora fruitsdelight:pineapple 1`, supply a pineapple sapling and sand, red sand or coarse dirt. Give a second sapling to replant after harvest.

### NuclearCraft Neohaul radiation

Use `/npc autoequip Cora true` and supply NuclearCraft hazmat gear in inventory or an accessible backpack. During exposure above NuclearCraft's negligible level, Cora checks for gear every 20 behavior ticks and fills empty armor slots. Worn items stay in place. Idle auto-equipping can also put on available armor before exposure. The suit stays on after the bot leaves the area.

With auto-equipping enabled, Cora can also use plain NuclearCraft medicine from inventory or an accessible backpack. Named or customized doses stay in reserve. These thresholds are bot defaults.

- At 30% accumulated radiation, Cora tries RadAway first and slow RadAway second. An active fast dose prevents another dose. At 40% she can supplement an active slow dose with fast RadAway.
- At an exposure rate of 0.05 or higher, Cora can use Rad-X if she has no active Rad-X or positive internal resistance.
- Cora checks NuclearCraft cooldowns, pauses work during use, and can interrupt treatment to fight.

### Artifacts gloves

For a crafting order such as `/npc craft Cora minecraft:iron_ingot 1`, the recipe planner can count Digging Claws in inventory or accessible packs when auto-equipping is enabled and a slot is free. Cora equips the claws for gathering. If a transfer fails and mining needs another tool, the next plan checks only the worn tier.

When a recipe needs an ingredient from outside the work area, the planner favors smeltable ores that drop themselves and carry the local stone or deepslate tags in the Overworld, or the netherrack tag in the Nether. These tags guide exploration and do not guarantee that a block generates nearby.

Worn Digging Claws count toward the harvesting tier when searching for ore and planning paths. At the pack's stone tier a bot can gather iron ore without a pickaxe. Diamond ore still requires a better tool. The server checks harvest permission at the block before mining.

With `/npc autoequip Cora true`, give Cora Digging Claws and a combat glove in inventory or accessible packs. When both types are available she waits for a task before choosing. Gathering selects Digging Claws. Fighting selects the first available Power Glove, Feral Claws, Vampiric Glove or Fire Gauntlet in inventory order, checking packs second. She needs a free compatible slot and leaves worn equipment in place. If only one type is available, normal idle auto-equipping still applies.

### Fibre crops

Request `immersiveengineering:hemp_fiber` or `supplementaries:flax` with farmland and two blocks of headroom. Supply `immersiveengineering:seed` or `supplementaries:flax_seeds` for empty plots. Bots cut the hemp top for regrowth and harvest flax at the base, replanting with available seeds. Bone meal speeds up growth.

### Roots farming

Use `/npc harvest Cora roots:aubergine 3` or `/npc harvest Cora roots:cloud_berry 2`. Give Cora planting stock in inventory or a compatible pack. Bone meal speeds growth. Bots replant after harvesting when stock is available.

On ordinary farmland use seeds for aubergine, moonglow, spiritleaf and wildewheet, a pereskia bulb for pereskia, or wildroot itself. For elemental crops, provide the matching prepared soil and one of the crop itself.

| Crop | Soil |
|---|---|
| Cloud Berry | Caelic |
| Dewgonia | Aqueous |
| Inferno Bulb | Magmatic |
| Stalicripe | Terran |

### Farmer’s Delight

Use `/npc harvest Cora farmersdelight:cabbage 1`, `/npc harvest Cora farmersdelight:onion 1` or `/npc harvest Cora farmersdelight:tomato 1` near farmland. Supply cabbage seeds, an onion or tomato seeds respectively. Bots replant harvested cabbage and onions when stock is available and pick tomatoes from the vine. Bone meal speeds up growth.

For rice, provide a water source one block deep over dirt with air above it and one grain of rice. Use `/npc harvest Cora farmersdelight:rice_panicle 2` to grow and harvest the upper stems while leaving the root in water. With a planted paddy, two bowls and a cooking pot over a lit stove, `/npc craft Cora farmersdelight:cooked_rice 2` lets the worker harvest, process and cook the rice.

Cooking for Blockheads fridges can supply ingredients and receive finished food. For example, put beef in the first fridge and set these rules using your own fridge coordinates. Keep an empty inventory slot or an empty offhand available so Cora can open the fridge without using a held dye or inserting the wrong stack.

```mcfunction
/npc supply Cora set 100 64 200 minecraft:beef
/npc route Cora set 108 64 200 minecraft:cooked_beef
/npc craft Cora minecraft:cooked_beef 3
```

For direct cooking, place a lit Farmer’s Delight, End’s Delight or Dungeon’s Delight stove with air above it and room to stand beside it. Give Cora raw beef and use `/npc craft Cora minecraft:cooked_beef 7`. She checks the stove’s campfire recipe, loads up to six pieces at a time, collects the cooked food and reloads for the remaining piece. Ordinary and soul campfires also work, with four slots per batch. Leave clear ground around a campfire so she can retrieve scattered food. She skips cold, occupied or covered stations. If cooking stops after loading, check the stove and nearby drops for the ingredients or output.

For Dungeon’s Delight, set an empty Monster Pot on a lit Dungeon Stove. Run `/npc craft Cora dungeonsdelight:ghoulash 2` with two each of slime noodles, rotten flesh, rotten tomatoes and bowls. The bot checks the pot’s own heat rules and skips cold or occupied pots.

For `/npc craft Cora dungeonsdelight:echo_rock_candy 2`, supply two echo shards, two sugar, two glow berries and two Slicorice. The candy uses Slicorice as a serving item. To make those sticks as part of the order, substitute two wormroot tendrils, two extra sugar and two slime balls for the Slicorice.

Use the usual crafting order for a pot recipe, for example `/npc craft Cora farmersdelight:cooked_rice 2`. Provide a heated pot in the work area. The bot skips cold or occupied pots and plans for serving items such as bowls and bottles. It loads one batch at a time and collects the result through the menu. If a job is interrupted, check the pot for ingredients or finished meals before starting over.

Crafting checks carried ingredients first and retrieves missing plain ingredients from backpacks. Each recipe slot needs its own unit, even when several slots accept the same item. Smithing and cooking pot orders leave named or enchanted variants alone. Put plain serving bowls in the backpack for meals.

### Create assembly

Give the bot a dedicated powered deployer facing straight down in Use mode, two blocks above an empty depot. Leave air in the gap. Leave the hand empty and the deployer unlocked. Remove filters or allow every ingredient. Keep automatic loaders and extractors off both machines and give the bot room to walk up to them.

- `/npc craft Cora create:precision_mechanism 1` uses one golden sheet and five each of cogwheels, large cogwheels and iron nuggets. Cora feeds the same deployer in order for all five loops. Create rolls the actual output. A byproduct ends the order so you can decide whether to spend another set of materials.
- `/npc craft Cora create:rotation_speed_controller 1` can make the mechanism as an intermediate step and use it with a brass casing.
- `/npc craft Cora create:track 2` needs a separate powered mechanical press over its own empty depot. Try two stone slabs and four iron nuggets. Cora checks the press first, applies two nuggets per slab, carries each incomplete track to the press and collects the finished track.

The bot can use consumable deployer inputs, repeated deployer sequences, and a single final pressing step on a deterministic, single-loop sequence. It cannot build or power a production line. Mixed sequences involving spouts, reusable tools or multiple presses still use material preparation where possible. If work stops mid-cycle, check both the machine and depot for items before issuing another order.

### Create basin mixing

With automatic equipment enabled and an empty offhand, a bot can borrow a Create Extendo Grip from inventory or a backpack. It tries the grip for visible blocks beyond ordinary mining reach when no harness is available, and for outlying mechanical crafter slots. Create supplies the reach bonus. The bot returns the grip to inventory when changing orders or entering combat if space is available. A shield already in the offhand stays there.

For Create emptying, put one dedicated empty depot directly beside an item drain at the same height. Keep both within reach, leave the space above the depot clear, and disconnect competing automation. A crafting order for empty containers can consume filled ones. The bot checks tank capacity and fluid compatibility before each item. The fluid stays in the drain until withdrawn.

With four honey bottles, try `/npc craft Cora minecraft:glass_bottle 4`. The drain receives 1,000 mB of honey. Give the bot an empty bucket and use `/npc withdraw Cora 100 64 200 create:honey_bucket 1`, substituting the drain coordinates. A full 1,500 mB drain holds six bottles of honey. Empty it before asking for more.

To supply a spout from bottles, use `/npc supply Cora set 100 64 200 create:honey_bucket` with the coordinates of a dedicated item drain. Give Cora an Immersive Engineering jerrycan, two apples and two honey bottles. Place a spout two blocks above a separate empty depot. Run `/npc craft Cora create:honeyed_apple 2`. Cora can fetch bottles from her backpack, collect the glass, and carry 250 mB per apple. She uses fluid already in the drain first. Keep pumps disconnected. If the tank does not gain fluid after a bottle, Cora stops. Ordinary withdrawals do not empty carried bottles.

To restock bottles during a recipe, keep the drain rule and add `/npc supply Cora set 108 64 200 minecraft:honey_bottle` at the bottle barrel or AE2 terminal. For a linked wireless terminal use `/npc supply Cora wireless 108 64 200 minecraft:honey_bottle` with the access point coordinates instead. The bot checks carried bottles and backpacks first, fetches the shortfall for the current batch, and returns to the drain. It tries each missing bottle type once per drain visit.

To collect honey directly, give Cora two plain glass bottles and run `/npc craft Cora minecraft:honey_bottle 2`. She uses full beehives or bee nests with campfire smoke and needs a clear view of each hive. She skips unsmoked hives.

For honeyed apples, keep the honey drain rule, jerrycan and spout setup above. If bottled honey runs out, Cora can harvest full smoked hives within eight blocks horizontally of the empty drain, up to four blocks below or six above. One plain glass bottle can serve multiple apples because Cora collects it after each drain cycle. Each refill needs a full hive.

For Create polishing, give the bot rose quartz and regular or red sandpaper. It can reuse worn sandpaper or make a sheet from paper and sand. It uses the tool in its main hand and restores the original offhand item after starting each polish. When the hand or table grid offers a competing output, the bot asks Polymorph to select the planned recipe if the ingredients match. It checks the result before taking it.

Try `/npc craft Cora create:electron_tube 2` with two rose quartz, two iron ingots, paper, sand, and a powered press above an empty depot. The bot makes sandpaper, polishes the quartz, presses the ingots into sheets, and crafts the tubes.

Bots inspect powered Create encased fans within the search radius (up to 32 blocks). They read the actual current and the processing type at the item. Pulling fans and vertical fans can work too. Use water for washing, soul fire for haunting, ordinary fire for smoking, or lava for blasting. The bot checks the heat recipe before committing an ingredient. Keep the approach dry and give each line a dedicated input and output.

- **Depot** — Place an empty depot in the current or directly under a horizontal stream. For washing, contain the water with side walls and iron bars.
- **Belt** — Use an empty straight horizontal belt. A stack must spend at least the configured processing time plus four ticks in the current. The test rig runs at 2 RPM across one processing block. Leave the ends accessible and block the far end to prevent ejection.
- **Enclosed belt** — Put a downward hopper over the first segment and a hopper under the last segment pointing into an empty barrel or chest. Leave both ports accessible. The bot follows this connection, without inferring arbitrary logistics networks.
- **Loose items** — For washing or haunting, provide a solid, safe surface with a backstop in the flow direction so the item stays put. Leave room for the bot to approach and pick up the drops. Use a depot or belt for hot streams.

Keep other automation and loose items out of the work area. If the machine stops or changes during a job, inspect it for the ingredient or products before retrying.

Try `/npc craft Cora minecraft:iron_nugget 18` with two crushed raw iron for washing, or `/npc craft Cora minecraft:soul_sand 2` with two sand for haunting. Bots use single-input recipes and collect rolled extras. Washing can target a plain primary or secondary item with at least a 1 in 64 chance per unit. Try `/npc craft Cora minecraft:clay_ball 1` with sand or `/npc craft Cora minecraft:quartz 4` with soul sand. Each batch budgets the expected input per item rounded up. The bot checks actual drops after every wash, keeps surplus, and stops as soon as it has enough. A short batch triggers replanning for the missing items, with up to three retries. Random drops are never guaranteed. For secondary outputs, try `/npc craft Cora minecraft:redstone 1` with crushed raw iron or `/npc craft Cora minecraft:gunpowder 1` with crushed raw zinc. Autisnautics changes the gravel recipe to roll two iron nuggets and one flint independently. Only the requested item counts toward completion.

For Create crushing, use a powered pair of wheels turning inward and downward. Place a straight downward chute directly under the gap and an empty barrel directly under the chute. Keep this line dedicated to the bot, with a clear approach and no other feeds or extraction. With gravel in inventory, try `/npc craft Cora minecraft:sand 2`. The bot waits for each batch and collects the main output and any bonus drops. It skips occupied crushers and recipes without a guaranteed primary output.

For Create mechanical crafting, provide a powered grid matching the recipe silhouette, with up to 25 crafters facing the same way. Install Crafter Slot Covers on unused cells. The bot reads the open slots and leaves the covers in place. Leave the front clear and give the bot room to stand two blocks in front of the center. Every cell and the output barrel must be within reach from one spot. All arrows must converge on one empty, dedicated barrel. Keep other inputs and extraction disconnected.

Try `/npc craft Cora create:crushing_wheel 2` with 16 andesite alloy, four oak planks and one stone. The tested grid is five blocks square with the four corners omitted or covered. Point each row inward and the middle column down into a barrel directly beneath it. Cora loads the ingredients and collects both wheels after Create finishes. The bot leaves a busy barrel alone.

For `/npc craft Cora create:extendo_grip 1` on a full 5×5 grid, leave the center column open. On rows three and four from the top, also leave the two cells immediately beside the center open. Cover the other 16 cells. Supply one brass ingot, one precision mechanism, six sticks and one brass hand.

For filling, place a Create spout two blocks above an empty depot with air between them. Keep automatic extraction off. The bot can use compatible fluid already in the spout, meter fluid from a jerrycan, or empty a matching bucket if it fits. A bucket can leave unused fluid in the spout.

For a partially filled spout or mixer basin, give the bot an Immersive Engineering jerrycan and an empty bucket. Set a tank supply route for the matching filled bucket, for example `/npc supply Cora set 100 64 200 create:chocolate_bucket`. The bot can refill the can one bucket at a time, add only the missing amount for each batch and carry the rest forward. For batches needing less than a bucket, if a whole bucket transfer fails, the bot can draw directly from a designated fluid tank into a compatible jerrycan. It subtracts the fluid already in the can and only draws if the tank can cover the rest of the next batch. The supply route still uses the filled bucket item ID. Ordinary withdrawal commands continue to use whole buckets.

For AE2 fluid storage, use `/npc supply Cora set 100 64 200 create:chocolate_bucket` at the terminal coordinates or `/npc supply Cora wireless 100 64 200 create:chocolate_bucket` at the linked access point coordinates. Supply a linked wireless terminal for the second route. When a filled bucket is unavailable and a whole bucket exchange fails, Cora can use a jerrycan to withdraw the missing amount for a sub-bucket batch through the powered terminal. A test with 625 mB in an ME fluid cell made two glazed berries and left 125 mB in the network. The bot leaves incompatible machine fluid alone. Supported filling recipes take one item and one fluid and have a single guaranteed plain item output.

Try `/npc craft Cora create:blaze_cake 2` with two eggs, two sugar, two cinder flour and a lava bucket. With both stations nearby, Cora compacts two bases and fills them at the spout, leaving 500 mB of lava. For `/npc craft Cora create:chocolate_glazed_berries 2`, use two sweet berries and 500 mB of chocolate in a jerrycan with a clear spout.

For compacting, put a powered mechanical press two blocks above an empty downward-facing basin with air between them. Leave automatic extraction off. Try `/npc craft Cora minecraft:ice 2` with 18 snow blocks or `/npc craft Cora create:blaze_cake_base 2` with two each of eggs, sugar and cinder flour. The bot processes one batch at a time. Supported compacting recipes use up to nine item inputs, at most one fluid input, one guaranteed plain item result and no fluid output.

For fluid-only pressing, start with an empty basin. A press can start immediately when fluid arrives, so the bot meters one batch from an Immersive Engineering jerrycan. It only empties a bucket directly into the basin when the recipe calls for exactly one bucket. For smaller amounts, give the bot a jerrycan in its inventory or backpack. It can refill the can from a compatible full bucket and keep the excess for later batches. Use `/npc supply Cora set 100 64 200 create:chocolate_bucket` with your tank coordinates and give Cora an empty bucket for repeated trips. Try `/npc craft Cora create:bar_of_chocolate 2` with 500 mB of chocolate in a jerrycan. For `/npc craft Cora minecraft:diorite 2`, supply four flint, two calcite and 200 mB of lava in a jerrycan.

Try `/npc craft Cora create:brass_ingot 4` with two copper and two zinc ingots. Place a mechanical mixer two blocks above an empty basin with air between them. Supply at least 32 RPM and keep a blaze burner heated below the basin. Leave the basin facing down, with no automatic extraction or competing inputs. Any filter must accept the result. The bot checks heat and collects each batch before loading the next. For ordinary heated recipes the bot can feed a reachable, visible smouldering blaze burner using plain coal or charcoal from inventory or a compatible backpack. For superheated recipes such as `create:shadow_steel`, supply plain blaze cakes. The bot checks the burner before each batch and saves the next cake while the burner is still hot enough. Direct mixing supports one to nine item ingredients, up to one fluid ingredient, one guaranteed item output, no fluid outputs and no crafting remainders.

Try `/npc craft Cora ae2:fluix_crystal 4` with two each of charged Certus Quartz crystals, nether quartz and redstone dust. The two batches use 500 mB of water. Supply the fluid in the basin, a filled Immersive Engineering jerrycan or a bucket. The bot can retrieve containers from a compatible backpack. It uses existing basin fluid first and draws just the missing amount from a jerrycan. Buckets transfer only when the entire bucket fits. Remove leftover fluid before switching to a dry recipe. A heated recipe may leave supplied fluid in the basin if the burner cannot start.

For automatic refills, use `/npc supply Cora set 100 64 200 minecraft:water_bucket` with the coordinates of a barrel containing water buckets or a compatible water tank. The bot checks whether a whole bucket fits before requesting one. With a tank, it can craft a missing bucket using three iron ingots and a crafting table, then reuse it for later batches. An empty source stops the request without spending the mixer ingredients.

To supply a mixer burner, use `/npc supply Cora set 100 64 200 minecraft:charcoal` or replace the item ID with `minecraft:coal` or `create:blaze_cake`. After checking inventory and backpacks, Cora requests one fuel item when the burner needs it. Ordinary heat uses coal or charcoal. Superheat uses a blaze cake. The bot checks the basin and burner again after returning from storage.

### Create mechanical saw

Try `/npc craft Cora regions_unexplored:stripped_maple_log 2` with two maple logs. Power an upward-facing mechanical saw through its horizontal shaft. Set its filter to the exact finished item and put an empty depot directly beside the saw in the direction items move. Leave the tops of both blocks clear and provide a safe place within reach of both. The bot handles one input at a time and collects each batch before starting another. Use a dedicated setup without funnels or competing automation. Recipes must have one ingredient and one guaranteed output.

### Create milling and pressing

For Create milling, provide an empty powered millstone without automatic input or extraction. Try `/npc craft Cora create:wheat_flour 3` with three wheat, or `/npc craft Cora minecraft:gravel 3` with three cobblestone. The planner counts the guaranteed first result of single-input recipes. The bot collects bonus items and stops when it has produced the planned amount. It skips stopped or occupied mills and still avoids walking on them. Check the machine for items if the job is interrupted.

For Create pressing, provide a powered mechanical press two blocks above an empty depot with air between them. Use a dedicated depot without automatic input or extraction. The bot uses one plain ingredient at a time for recipes with a single guaranteed output. It skips occupied depots and does not build or power machinery. If interrupted, check the depot for the item.

Try `/npc craft Cora create:chute 4` with three iron ingots, the press and a crafting table nearby. A supply rule for iron ingots also works.

For cutting recipes, give the bot a suitable tool and access to a cutting board. It uses the tool repeatedly until it is nearly broken. The planner counts the guaranteed first output and the bot collects the dropped items. Optional byproducts do not count toward the plan.

Try `/npc craft Cora farmersdelight:pasta_with_meatballs 1` with a knife, raw beef, wheat dough, two tomatoes, bowls, a board and a heated pot. The bot can cut both ingredients, cook the sauce and prepare the final serving in one order.

### AE2 autocrafting

Use `/npc mecraft Cora minecraft:diamond_block 2 100 64 -30` at a wired terminal, or omit the last three coordinates to use a linked wireless terminal. Cora collects up to two ordinary diamond blocks from storage, then asks AE2 to make the balance. This may consume network ingredients. The order needs a powered network, a usable crafting CPU and an encoded pattern for missing items. Give Cora room in her inventory. A portable cell has no crafting network.

AE2 owns the submitted job. Stopping the bot leaves it running. If the bot times out after five minutes of server time, check the crafting monitor and collect the result with a normal withdrawal. Repeating the crafting command can start another job.

### AE2 crafting patterns

Use a powered Pattern Encoding Terminal in crafting mode with an empty layout and empty encoded pattern slot. Give the bot a blank pattern or stock the terminal. AE2 may refill its blank slot from network storage. Leave inventory space for the result.

Issue each order after the previous one finishes. These examples use the top face of a cable at 100 64 200 and a Pattern Provider block at 102 64 200.

```mcfunction
/npc encode Cora minecraft:diamond_block 100 64 200 up
/npc installpattern Cora minecraft:diamond_block 102 64 200
/npc mecraft Cora minecraft:diamond_block 1 100 64 200
```

The first two orders take a recipe ID. The third takes an output item ID. Encoding uses the first plain matching ingredient per slot and consumes one blank. Installation checks for an existing pattern with the same recipe ID and uses an empty provider slot. The network needs a crafting CPU, an assembler and materials to run the job. For a machine recipe, switch the terminal to processing mode and clear both input and output layouts. Connect the provider to the appropriate machine and arrange to return outputs to the grid, for example through a hopper feeding an ME interface. Supply fuel or rotational power separately. Use an accessible terminal face and the coordinates of the provider for that machine.

To install through a Pattern Access Terminal on the south face of the cable, replace the second order with the following command.

```mcfunction
/npc installpattern Cora minecraft:diamond_block 102 64 200 via 100 64 200 south
```

The first position identifies the provider. The bot visits the terminal at the second position. Keep the provider loaded and visible in the terminal. A duplicate order leaves the spare pattern with the bot.

```mcfunction
/npc encode Cora create:milling/sugar_cane 100 64 200 down
/npc installpattern Cora create:milling/sugar_cane 102 64 200
/npc mecraft Cora minecraft:sugar 4 100 64 200
```

Item processing supports smelting, blasting, smoking and Create milling, pressing, crushing, mixing and compacting with a guaranteed first result. The bot selects the first plain match for each ingredient and combines repeated inputs. Create filling and emptying are also supported. Patterns include guaranteed item and fluid outputs, with the first fluid as the primary output when present. Return every encoded output to storage so AE2 can finish the job. Random drops do not count. Ingredients with crafting remainders require an emptying recipe that returns the container.

For a Create basin, point the provider at the basin and filter an ME Import Bus to the finished product. An unfiltered hopper can remove raw materials before processing. The headless tests used `create:mixing/andesite_alloy` with andesite and an iron nugget per alloy, and `create:compacting/ice` with nine snow blocks per ice. Supply any heat and rotational power the recipe needs.

 Route any bonus products separately or back to storage. Processing patterns match by exact input and output stacks, so two machines with identical conversions are indistinguishable. Choose the provider carefully. For furnace smelting use `minecraft:iron_ingot_from_smelting_raw_iron` as the recipe and `minecraft:iron_ingot` as the output. Pattern Access Terminals manage providers and cannot serve as cargo destinations.

### Buckets and fluid storage

The same commands work with AE2 Sky Stone Tanks, Create Connected fluid vessels, both Dragons Plus fragile tanks, the copper tank from Youkais' Feasts, and Stellaris tiers 1 through 4. Tank restrictions still apply. Cooking for Blockheads milk jars and cow jars can supply milk for recipes.

For a Steam 'n' Rails fuel tank use a compatible fuel, for example `/npc deposit Cora 100 64 200 createdieselgenerators:diesel_bucket 1`. Use `withdraw` with the same filled bucket ID to retrieve diesel.

For two cakes, stock a Create tank with 6,000 mB of milk. Give Cora six wheat, four sugar, two eggs and access to a crafting table. Three empty buckets or nine iron ingots cover both cakes.

```mcfunction
/npc supply Cora set 100 64 200 minecraft:milk_bucket
/npc craft Cora minecraft:cake 2
```

During a recipe supply trip, Cora can make missing buckets after checking the tank holds enough fluid for the remaining request. Cora reuses returned buckets for each cake. If the tank is empty, a nearby adult cow can provide milk. Direct withdrawal commands require existing buckets.

Use the filled bucket ID in both directions. At a Create fluid tank or Functional Storage fluid drawer, including framed variants, try

```
/npc deposit Cora 100 64 200 minecraft:water_bucket 1
/npc withdraw Cora 100 64 200 minecraft:water_bucket 1
```

Each unit transfers one whole bucket (1,000 mB). Deposit returns the empty bucket. Withdrawal requires an empty bucket and room for the filled one. Cora checks carried supplies and then accessible packs. A stack of empty buckets needs a free slot for the filled bucket. Use plain buckets that preserve the stored fluid, such as `create:chocolate_bucket`. Partial amounts and custom container data are excluded.

### Moving fluid through AE2 terminals

Use the filled bucket ID and a count of whole buckets. These commands transfer fluid and leave the resulting buckets with Cora. Use ordinary deposit or withdrawal to move buckets as items.

```mcfunction
/npc meempty Cora minecraft:water_bucket 1 100 64 200
/npc mefill Cora minecraft:water_bucket 1 100 64 200
```

Supply the coordinates of a powered ME terminal. Omit coordinates to use a charged wireless terminal or portable fluid cell. Cora can borrow a device from a wearable slot or backpack. Direct fills need empty buckets. Emptying requires fluid storage with spare capacity.

For a cake, set `/npc supply Cora set 100 64 200 minecraft:milk_bucket` at the ME terminal. Cora checks for filled buckets first. If the network has milk as fluid, Cora can fill buckets from it and make missing buckets when there is enough milk for the remaining request.

### Fluid processing with AE2

Stock the network with fluid cells. Use a Pattern Encoding Terminal in processing mode. For a fluid input, the pattern records the matching source fluid (preferring Create, then sorting by registry ID) and its exact amount in mB. For example, `create:compacting/andesite_from_flint` takes two flint, one gravel and 100 mB of lava per andesite. Use `mecraft` for the resulting item.

For a fluid output, point the provider toward a suitable machine and return the fluid through a filtered import bus. The following example uses a heated mixer and a basin. Run each command after the previous order finishes.

```mcfunction
/npc encode Cora create:mixing/chocolate_melting 100 64 200 down
/npc installpattern Cora create:mixing/chocolate_melting 102 64 200
/npc mefluid Cora create:chocolate 500 100 64 200
```

The last command requests new production of 500 mB through a wired ME terminal. It can consume network materials even if the fluid is already stocked. The bot reports submission and returns to its standing order. Follow progress in AE2's crafting monitor. The fluid stays in network storage.

### Filling and emptying bottles

For `create:emptying/honey_bottle`, direct the provider into a Create Item Drain from the side. Block the far end to prevent ejection. Use two filtered import buses, one below for `create:honey` and one on a horizontal face for `minecraft:glass_bottle`. After encoding and installing the pattern, `/npc mefluid Cora create:honey 500 100 64 200` uses two honey bottles and returns both empty bottles to the grid.

For `create:filling/honey_bottle`, feed glass bottles to the depot and Create honey to the spout two blocks above. The tested setup points the provider at an interface on a separate powered ME network with a filtered storage bus on each device. A filtered import bus on the main network collects filled bottles from the depot. Request two bottles with `/npc mecraft Cora minecraft:honey_bottle 2 100 64 200`. It takes 250 mB per bottle. Other mods' honey may share the tag but AE2 requires the exact fluid in the pattern.

### Handheld AE2 terminals

Use `/npc meput Cora minecraft:diamond 12` or `/npc metake Cora minecraft:diamond 4`. These commands check the main inventory first, preferring a wireless terminal over a portable cell. If neither is carried, the bot checks removable worn and packed terminals before worn and packed cells. Wireless autocrafting skips cells. The bot stops if the chosen device fails to connect. To select a specific network, keep only its terminal in the main inventory.

The bot needs room to hold a borrowed device. It tries to return it to the original worn slot or an accessible pack when the order ends or is cancelled. If that fails the device stays in inventory. Charge the device first. Wireless terminals also require a linked grid and network coverage. A portable item cell accesses its own contents.


### Waystones

Bring Cora within reach of a regular waystone. Leave one free inventory slot so she can click with an empty hand. Use the lower block coordinates. Visit each stone once to activate it for Cora.

```text
/npc waystone Cora 100 64 200
/npc waystone Cora 300 68 210
/npc waystone Cora 300 68 210 100 64 200
```

The last command travels from the second stone back to the first. Both stones must be in Cora's current dimension. Waystones applies its travel requirements, including any XP cost. Successful activation and travel replace the current order with stay. Automatic travel is off by default.

Use `/npc autowaystones Cora true` to let Cora spend XP on shortcuts during gathering, exploration, return trips, storage runs and go-to orders. This setting persists. Use `/npc autowaystones Cora false` to disable it.

Cora looks for a known source within 12 blocks on trips of at least 16 blocks. She uses a known destination in the same dimension if the estimated saving is at least 12 blocks. She keeps the current task and falls back to normal navigation if the approach or travel fails.

### Enigmatic Legacy Plus scrolls

Equip the Scroll of Ageless Wisdom with `/npc equip Cora enigmaticlegacyplus:xp_scroll`. Use `/npc scroll Cora store` to absorb experience or `/npc scroll Cora release` to return it to Cora. The mode stays active until changed. Use `/npc scroll Cora off` to stop and `/npc scroll Cora status` to read the mode and stored XP. Stored XP is unavailable for travel until released.

With `enigmaticlegacyplus:explorer_scroll` equipped, use `/npc scroll Cora explore`. Cora activates the scroll and reports the nearest marked loot container. This requires loaded chunks and access throughout the scan area. The scan respects the native cooldown and leaves the container unopened.

For a bot already wearing the Ring of the Seven Curses, the Scroll of Ignorance Curse requires manual equip. Its tooltip warns that XP gains are reduced and experience can be lost on death. The ring itself binds to the wearer. The bot never equips either item automatically.

Use `/npc scroll Cora store cursed` or `/npc scroll Cora release cursed` to select that variant explicitly. Use `normal` for Ageless Wisdom. The default loadout fits one scroll at a time. Run `/npc scroll Cora off` before swapping scrolls. Each scroll keeps its own XP balance.

### Ender Ring storage

The Ring of the Seven Curses also grants personal Ender Chest access. The ordinary Ender Ring is sufficient for these commands.

Cora can open her own Ender Chest remotely when Enigmatic Legacy Plus grants access. Give her an Ender Ring and equip it. Each bot has a separate personal chest.

```mcfunction
/npc equip Cora enigmaticlegacyplus:ender_ring
/npc enderput Cora minecraft:diamond 9
/npc endertake Cora #c:gems/diamond 5
/npc route Cora ender #c:ores
/npc supply Cora ender minecraft:diamond
```

The first two transfers run once. The route deposits ores, including packed ores, after work. The supply rule permits withdrawal of plain diamonds for recipes. Rules apply in the dimension where you set them. Use the regular route and supply list or remove commands. Losing access stops the next transfer.

### Enigmatic Legacy Plus combat spellstones

Equip one spellstone with `/npc equip Cora enigmaticlegacyplus:forgotten_ice` or `/npc equip Cora enigmaticlegacyplus:etherium_core`. Cora uses the equipped ability during combat and observes the mod's cooldown.

Forgotten Ice affects the area extending five blocks from Cora's bounding box. Cora holds the attack if another player, animal, protected target or unseen enemy is in that area. The upgraded Etherium Core can grant Starlight Blessing against a visible threat within twelve blocks. The ordinary core has no active blessing.

Use `/npc equip Cora enigmaticlegacyplus:revival_leaf` to allow Cora to spend her own XP on emergency regeneration. Automatic equipment skips Revival Leaves. At half health or below, Cora needs at least 40 XP and no active regeneration. The mod spends 31 to 40 points per cast. Its effect reaches nearby creatures within a 16-block box expansion, even through walls. Cora holds the cast if it could help an enemy or if a wither rose lies within five blocks on each axis, since the spell would replace it with a poppy.

### NeoVitae sigils

Use `/npc sigils Cora` to list toggleable sigils, their location and state, the paying account, remaining EV and base payment interval. A packed active sigil is paused until retrieved. The command hides balances for other players' bindings.

| Command | Nearby effect | Base EV per 100 ticks |
|---|---|---:|
| `/npc toggle Cora neovitae:sigil_green_grove` | Promotes plant growth | 150 |
| `/npc toggle Cora neovitae:sigil_frost` | Freezes water at foot level | 100 |
| `/npc toggle Cora neovitae:sigil_suppression` | Temporarily suppresses fluids | 400 |

These effects follow the bot. Keep Frost and Suppression away from water-fed machinery and farms. Leave a safe exit before suppressed fluids return.

Use `/npc toggle Cora neovitae:sigil_fast_miner` for Haste or `/npc toggle Cora neovitae:sigil_magnetism` to attract items. Repeat the command to stop. Cora checks worn gear, inventory and then backpacks. A packed sigil moves into inventory.

**The bound account pays EV while the sigil is active, including between orders.** Give Cora a sigil bound to you if you want to use your balance. Unbound sigils require the bot's own EV and bind to the bot on activation. Cora refuses other players' bindings. The bot checks the base cost before activation and during use, stopping when the balance cannot cover another payment. The tested costs were 100 EV for Fast Miner and 50 EV for Magnetism per payment.

### Mining from generators

With `/npc autoequip Cora true`, Cora can retrieve one Artifacts Universal Attractor or Enigmatic Legacy Plus Magnetic Ring from inventory or a backpack. She activates a newly auto-equipped ring. Use `/npc toggle Cora enigmaticlegacyplus:magnet_ring` to switch a worn ring or `/npc toggle Cora artifacts:universal_attractor` for the belt. A disabled worn magnet stays off during gathering. Magnets affect nearby loose items and cannot guarantee every drop survives lava.

Stand Cora beside the output on a protected, level platform with a suitable pickaxe. Try `/npc gather Cora minecraft:andesite 3 4` for four breaks within three blocks. The pack produces andesite over bedrock with horizontal flow and deepslate over magma with falling lava. Keep the lava enclosed. Cora waits for replacement blocks and avoids chasing drops into the channel. The count measures blocks broken. Use a collection system where drops may burn or wash away. A random output that no longer matches the requested block can end the order.

### Diving equipment

Cora can also retrieve an Alex's Caves diving helmet for water breathing, diving leggings for swim speed, or Artifacts flippers. A vanilla turtle shell provides temporary breathing when put on before submerging. Occupied armor slots stay equipped.

With `/npc autoequip Cora true`, Cora checks carried and packed gear near deep water and submerged targets during work. She can put on an Artifacts snorkel before a dive or equip a Create copper or netherite diving helmet with a charged backtank. Leave the relevant slots empty. For a tank and helmet, leave chest and head free. For long dives, carry a charged copper or netherite backtank in inventory or a backpack. With auto-equip enabled and a compatible helmet, Cora can swap a depleted Create backtank for the spare and keep the empty tank in inventory. She leaves binding-cursed tanks and other chest armor in place. The snorkel needs time above water to charge and has a limited duration. Cora retains her normal low-air escape behavior.

### Active gear

- Use `/npc equip Cora artifacts:helium_flamingo` for emergency support during steep falls. Cora activates air swimming if wings have not opened and no charged Create Jetpack is ready. Artifacts controls the charge, cooldown and landing. Long drops can exhaust the charge before landing.

- Equip the Create Ornithopter Glider with `/npc equip Cora createornithopterglider:ornithopterglider` and an empty chest slot. The bot prefers an ordinary glide. When falling over a deep gap with a nearby shelf too high to reach, it can charge a vertical boost for 30 ticks and wait another eight ticks before lifting. It checks for 22 blocks of overhead clearance and respects the configured cooldown. This requires enough time in the air to charge. The bot reproduces the full-charge impulse on the server without calling the packet handler, which sleeps for 400 milliseconds.
- Use `/npc equip Cora minecraft:elytra` with an available back or chest slot. Working wings, including Modern Foundry Slimelytra, prefer an empty chest slot to leave room for a backpack. With armor already on, compatible wings can use Elytra Slot. During a steep fall, Cora checks flight permission through Caelus and opens her wings automatically. She aims toward the launch column and looks for a safer landing nearby if the floor is hazardous. Over a gap, she checks eight directions for a nearby exposed ledge and aims inland where possible. The search samples up to eight blocks along each axis and twelve blocks down. Leave room for steering. A charged jetpack takes priority. This is an emergency glide and uses no rockets.

- Use `/npc toggle Cora artifacts:night_vision_goggles` to switch equipped goggles on or off. Other equipped Artifacts items with a toggle key work through the same command, including the Universal Attractor and Scarf of Invisibility.
- Equip `artifacts:cloud_in_a_bottle` for a two-block ledge or `enigmaticlegacyplus:angel_blessing` for a five- or six-block ledge. Send the bot to the top from the foot of the wall, about one block horizontally from the destination. Leave open space above both positions. The bot tries a midair boost when walking fails or takes a long detour. Angel's Blessing requires normal gravity, the default acceleration setting, no Jump Boost and a ready spellstone.
- Cloud in a Bottle gives the bot a single midair jump on a steep fall near the ground. The mod applies its own fall damage rules. Leave overhead clearance.
- Tool Belt works with `/npc equip Cora toolbelt:belt`, `/npc stow Cora minecraft:iron_pickaxe` and `/npc unstow Cora minecraft:iron_pickaxe`. A gathering bot that cannot harvest a block can retrieve a suitable tool from its belt or backpack if it has inventory space.
- Equip a charged Create Jetpack with `/npc equip Cora create_jetpack:jetpack`. Flight Lib handles hover and compressed air. If hover is off, the bot pulses thrust to brake a steep fall. When walking fails or requires a long detour, the navigator can lift over an obstacle, cross a gap and descend to a safe platform. It checks the route in loaded terrain, with a maximum horizontal distance of 28 blocks, rise of 16 blocks and drop of 7 blocks. If the direct route is obstructed at every available altitude, the bot checks both sides for a one-turn detour up to nine blocks off the centerline. Both legs together must fit within the 28-block horizontal limit. The bot brakes earlier during planned descents. If a landing becomes unsafe or an obstacle blocks the planned crossing, the bot checks whether it can fly back to the launch point. It retraces a completed turn when needed. Recovery requires a clear return path, safe takeoff area and enough air. After a successful return, a go-to order ends at the launch area. It needs at least 35 units of air in an available tank for takeoff. With auto-equip enabled, a grounded bot can retrieve a charged Create Jetpack or Netherite Jetpack from inventory or a backpack after checking the route. It can fill an empty chest slot or exchange a low-air jetpack for the spare, retaining the original. It leaves unrelated chest equipment and binding-cursed jetpacks in place. With Create Jetpack Curios installed, a bot wearing a chestplate or an Adventurer’s Harness can use a free compatible back slot for the jetpack. It checks that Flight Lib recognizes the equipped jetpack and that Create reports enough air. On the ground, it can also swap a removable back-slot jetpack below the takeoff reserve for a charged spare, keeping the old jetpack in inventory. It leaves locked jetpacks and other back equipment in place. The reserve check happens before launch and does not guarantee enough air for an entire trip. Moving ship targets and routes under low ceilings use other navigation options. For gathering and workstation orders, the bot can land beside a block with clear sight and room to descend. It avoids standing on the target block. In the headless island test, a single glass order took the bot down to a sand deposit and back to an upper-island furnace with a shovel, coal and a charged jetpack.
- Equip a VC Gliders paraglider with `/npc equip Cora vc_gliders:paraglider_diamond`. Leave the chest slot free for reliable deployment. The bot opens it automatically during a steep fall and folds it on landing. VC Gliders controls durability and flight physics.


### Headless integration testing

See [the test setup and equipment audit](fullpack-testing.md) for the isolated creative server, mod inventory and limits of the checks. Storage tests cover deposits and partial withdrawals in Functional Storage drawers, Sophisticated Storage, Create toolboxes and depots, Immersive Engineering crates, Farmer’s Delight cabinets, Storage Delight drawers and Quark chests. Face-operated compacting drawers need an accessible front.

## Releases

Releases are built by GitHub Actions. Every push to `main` and every pull request runs [Build](../.github/workflows/build.yml): Java 21, `./gradlew build` (including tests), and uploads `autisnautics-npc-<version>.jar` as a workflow artifact.

To publish a release:

1. Set `mod_version` in `gradle.properties` to the new version.
2. Commit the change and tag it `v<version>` (the tag must match `mod_version`).
3. Push the tag: `git push origin v<version>`. The [Release](../.github/workflows/release.yml) workflow builds and tests the mod, then publishes a GitHub Release named `v<version>` with `autisnautics-npc-<version>.jar` attached and generated release notes.

A release can also be re-run from the Actions tab (Release → Run workflow) with its existing tag.

## Todo lists

Each NPC bot has an owner-editable, persistent TODO checklist that runs deterministically without requiring an LLM. Run `/npc todo <bot>` to open the editable GUI screen, or manage steps from chat:

- `/npc todo <bot> list` — show the numbered checklist and status (`[ ]` pending, `[>]` active, `[x]` done, `[!]` blocked, `[-]` skipped)
- `/npc todo <bot> add gather <block> <count> [radius]` — gather blocks, `#tag`, or pattern
- `/npc todo <bot> add craft <item> <count>` — craft until the bot holds `count` total
- `/npc todo <bot> add goto <x> <y> <z>` — walk to coordinates
- `/npc todo <bot> add withdraw <x> <y> <z> <item> <count>` — withdraw from a container
- `/npc todo <bot> add deposit <x> <y> <z> <item> <count>` — deposit to a container (`0` = all)
- `/npc todo <bot> remove <index>` / `up <index>` / `down <index>` — remove or reorder steps
- `/npc todo <bot> done <index>` / `undo <index>` / `skip <index>` — manually check, uncheck, or skip a step
- `/npc todo <bot> run` / `start` / `stop` / `pause` — start or pause execution
- `/npc todo <bot> reset` / `clear` — reset all steps to pending or clear the list

When a step finishes, the bot whispers its owner and advances to the next pending step. If a step stops before reaching its target, it is marked blocked and the list pauses so the owner can edit, reorder, or re-run it.
