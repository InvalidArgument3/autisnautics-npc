# Autisnautics NPC

Player-based NPC bots for Minecraft 1.21.1 NeoForge. Design and status: docs/architecture.md

## Mod compatibility

All integrations are optional; bots still work with only NeoForge installed. Supported when the mod is present:
Sable and Create / Create Aeronautics (ship and contraption frames), Open Parties and Claims (owner's claim rights),
FTB Teams (parties), Iron's Arms & Artifice (guns), Iron's Spellbooks (attack spells), Better Combat and Simply Swords
(combat), Curios / Accessories (accessory slots), Sophisticated Backpacks (storage), Adventure's Harness and Yo Hooks
(grapple travel), Patchouli (field manual). Cobblemon supports nearby capture attempts and party inspection. Full matrix and details: docs/architecture.md §6.

## Dedicated server quickstart

Install Java 21 and NeoForge 21.1.265 for Minecraft 1.21.1. Put the same
`autisnautics-npc-0.1.0.jar` in the server's and each player's `mods` folder.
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

### Private bot messages

Task updates, replies and respawn notices appear as incoming whispers for the bot's online owner. Bot deaths also go privately to the owner when death messages are enabled. Messages are dropped if the owner is offline. A player's own `@BotName` messages typed in public chat remain public.

### Inventory and processing

The bot menu separates equipment, accessories, bot storage and your own inventory. Hover over a slot to see its role, even when it is empty. Install matching builds on the client and server so both sides agree on accessory slots.

If a craft order needs a machine the bot cannot operate, the bot can still gather and make materials for that step. This works partway through a recipe too. For a Create rotation speed controller, the bot can prepare the brass casing and the parts for the precision mechanism. Each assembly attempt needs one golden sheet, five cogwheels, five large cogwheels and five iron nuggets.

The bot whispers what still needs work and keeps the prepared items. Complete the machine step, give the result to the bot and repeat the order. Counts cover recipe item inputs the bot can identify. Check the machine recipe for fluids, special tools and additional attempts if the output is random.

## Farm orders

Start a bot at the farm. Substitute its name for Cora.

- `/npc bake Cora cake` requests a cake through the same recipe planner as `/npc craft Cora minecraft:cake`.
- `/npc harvest Cora wheat 3` requests three additional wheat. Other farm products include carrot, potato, beetroot, sugar_cane, milk_bucket and egg.
- `/npc breed Cora cow` feeds one nearby adult pair. Use a registered animal ID such as `/npc breed Cora alexsmobs:gazelle` or `/npc breed Cora rabbit`. Cora checks both animals for compatible food, uses plain inventory and packed stock, and requests missing feed from supply rules before trying the crafting planner. For example, `/npc supply Cora set 100 64 200 minecraft:dandelion` designates a source for rabbits. The pair can use two different foods if both animals accept both items. For example, Cora can use a carried carrot and request one potato from a linked AE2 terminal for pigs. Named items are reserved. Species with custom breeding requirements may need additional care.
- `/npc info Cora` shows the current task.

For a reliable first cake, place a crafting table, an adult cow, a chicken, a wheat field and growing sugar cane near the bot. Give it three buckets or nine iron ingots, seeds and optional bone meal. For the fastest results, keep fields within 16 blocks horizontally and four vertically, and animals within 24 blocks (16 for breeding). Animals and crops must be accessible. Natural growth and egg laying can take several minutes.

When a crafting, baking or harvest order needs a resource the bot cannot find locally, it can walk out to search, gather what it needs and return to the order location. Use `/npc info Cora` to follow its progress. The server setting `[crafting] exploreRadius` controls how far search points can be from the job (96 blocks by default, 0 disables scouting). Collection can extend another 32 blocks around a search point. Direct gathering and breeding orders keep their local limits.

Remote work requires an online owner. When local supplies run out, resource scouts can generate new terrain as they walk. Set `generateWhileScouting = false` under `[crafting]` to restrict trips to existing terrain. Other orders keep their existing terrain checks. Generated chunks stay in the world save, including the surrounding terrain Minecraft needs to generate them. The default shared budget is 81 block-ticking chunks. Generation and exhausted budgets can delay work. A paused single-player world stops all simulation.

## Equipment and deliveries

Use `/npc autoequip Cora true` to let Cora fill empty wearable slots while following, guarding or staying. This setting is off by default. The bot checks accessory slots before armor so a backpack can leave room for a chestplate. It does not replace equipped gear. Disable automatic equipment before deliberately leaving a slot empty.

- `/npc equip Cora` checks the main inventory first, then accessible backpacks and tool belts. Automatic equipment follows the same order. Packed gear can go directly into empty equipment slots even with a full inventory. Both automatic and bulk equipment skip binding enchantments and items in the `autisnautics_npc:manual_equip` tag, including the three locking Enigmatic Legacy Plus accessories. Add an item ID to select one, including an item inside a backpack.
- `/npc unequip Cora` returns removable gear to the main inventory. When full, it tries to put single items into an accessible pack that accepts them. Backpacks and belts themselves require a free inventory slot. Add an item ID to remove just that type.
- `/npc stow Cora` and `/npc unstow Cora` move items into and out of worn or carried backpacks. Add an item ID to limit the transfer.
- Use `/npc recover Cora` beside Cora’s own Corpse or Quark Totem of Holding. She needs a clear view and interaction range. For a totem she also needs a free inventory slot or an empty hand. This command does not locate distant remains.
- Give the bot an Adventurer's Harness. Every 20 game ticks while awake, the bot checks its fuel reserve. Below 800 power, it tries to load one plain coal or charcoal from inventory or a compatible pack. It skips customized fuel. Keep crafting fuel in separate storage if you need to reserve it. With grapple travel enabled, a powered harness looks for a vertical route before the ordinary ground search. The bot can approach a cliff, climb up or down using its legs, then plan again from the landing. It can also use rope swings, quick pulls and charged single-hook launches. It needs a suitable hold and landing. For a swing, provide a solid overhead anchor near the midpoint of a clear gap. The bot considers landing targets 6 to 12 blocks away at roughly the same height. The harness swing setting must also be enabled. Passive artifacts use the equipped item's normal behavior. Some active items require client controls the bot does not implement.
- Before starting a tower or bridge on ordinary terrain, a bot wearing the harness tries to climb, swing or grapple to the next solid landing. Keep grapple travel enabled and supply fuel. When the harness cannot make the crossing, the bot can still use scaffolding if block placement is allowed. High gathering targets also get a navigation attempt before the bot goes looking for dirt.

### Cobblemon

Use `/npc catch Cora` to throw one ordinary Poké Ball at the nearest visible, eligible wild Pokémon within six blocks. Cora checks her main inventory first, then retrieves one matching ball from a compatible pack. If her inventory is full, she can stow a stack of cargo to make room. She checks the target, line of fire and ball cooldown before unpacking. For a different ball, specify the item, for example `/npc catch Cora cobblemon:great_ball`. The default command will never spend a Master Ball. A throw can miss or fail. Cobblemon decides the result and stores catches under the bot’s identity. Use `/npc pokemon Cora` to see its party, levels and HP. The bot skips Pokémon already in battle or owned by a trainer. Use `/npc train Cora` to start one nearby wild battle. Give the bot at least one healthy Pokémon. Cobblemon chooses moves and switches through its battle AI, awards experience and handles the result. The bot pauses ordinary work during the battle and can still defend itself. This command does not start trainer or player battles.

Use `/npc healparty Cora` beside a visible Cobblemon healing machine. The bot needs a free inventory slot and permission to use the block. Cobblemon checks charge, party health and battle status. Use `/npc pokemon Cora` after the healing cycle to check HP.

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

For category routes to configured drawers and partitioned AE2 cells, the bot skips rejected items and checks its backpack for accepted ones. When the main inventory is full, the bot can stow one plain cargo stack in an accessible backpack to make room for a transfer. This leaves gear, arrows, food and the reserved scaffold stack alone. If no eligible stack fits, free a slot or add pack capacity. For a nearly full barrel, the bot unpacks only what fits. The bot makes deliveries between jobs or when gathering fills its inventory. It checks carried stacks and backpack contents, keeps backpacks themselves and resumes its previous order. It waits 30 seconds before attempting the same rule again. A standing delivery rule can also return items you manually withdraw. Use `/npc deposit Cora 100 64 200 minecraft:iron_ingot 16` or `/npc withdraw Cora 100 64 200 minecraft:iron_ingot 16` for a single transfer.

Use reachable storage in the same dimension. Containers use ordinary menu transfers. AE2 ME and crafting terminals require a connected powered grid and an accessible terminal face. Normal withdrawals use stored items only. An ME interface exposes its automation buffer. This includes a cable-mounted ME interface on the face nearest the bot. With `set`, the bot uses the face it approaches. Use `face` to specify an ME terminal, crafting terminal, pattern encoding terminal or cable interface on a shared cable.

```mcfunction
/npc route Cora face 100 64 200 west #c:ores
/npc supply Cora face 100 64 200 south minecraft:diamond
```

The bot needs room to approach the selected side. The rule saves the direction and part type. If the part disappears or changes type, the bot stops the transfer. The rule cannot detect a replacement of the same type or a change of network. A terminal supply rule also accepts the optional trailing `autocraft` flag. Interfaces only expose their buffer.

For a connected Sophisticated Storage network, target the controller or Storage I/O for both directions. Use Storage Input for deposits and routes, and Storage Output for withdrawals and crafting supplies. For example, with input at 100 64 200 and output at 102 64 200, use `/npc route Cora set 100 64 200 #c:ores` and `/npc supply Cora set 102 64 200 minecraft:iron_ingot`.

 Functional Storage drawers and Create vaults use their sided item handlers. Only add intentionally automatable storage to the `autisnautics_npc:storage_ports` block tag. This grants bots access through its automation face instead of a player menu.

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

Use the usual crafting order for a pot recipe, for example `/npc craft Cora farmersdelight:cooked_rice 2`. Provide a heated pot in the work area. The bot skips cold or occupied pots and plans for serving items such as bowls and bottles. It loads one batch at a time and collects the result through the menu. If a job is interrupted, check the pot for ingredients or finished meals before starting over.

Crafting checks carried ingredients first and retrieves missing plain ingredients from backpacks. Each recipe slot needs its own unit, even when several slots accept the same item. Smithing and cooking pot orders leave named or enchanted variants alone. Put plain serving bowls in the backpack for meals.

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

With `/npc autoequip Cora true`, Cora checks carried and packed gear near deep water and submerged targets during work. She can put on an Artifacts snorkel before a dive or equip a Create copper or netherite diving helmet with a charged backtank. Leave the relevant slots empty. For a tank and helmet, leave chest and head free. The snorkel needs time above water to charge and has a limited duration. Cora retains her normal low-air escape behavior.

### Active gear

- Use `/npc equip Cora artifacts:helium_flamingo` for emergency support during steep falls. Cora activates air swimming if wings have not opened and no charged Create Jetpack is ready. Artifacts controls the charge, cooldown and landing. Long drops can exhaust the charge before landing.

- Use `/npc equip Cora minecraft:elytra` with an available back or chest slot. Working wings, including Modern Foundry Slimelytra, prefer an empty chest slot to leave room for a backpack. With armor already on, compatible wings can use Elytra Slot. During a steep fall, Cora checks flight permission through Caelus and opens her wings automatically. She aims toward the launch column and looks for a safer landing nearby if the floor is hazardous. Leave room for steering. A charged jetpack takes priority. This is an emergency glide and uses no rockets.

- Use `/npc toggle Cora artifacts:night_vision_goggles` to switch equipped goggles on or off. Other equipped Artifacts items with a toggle key work through the same command, including the Universal Attractor and Scarf of Invisibility.
- Equip `artifacts:cloud_in_a_bottle` for a two-block ledge or `enigmaticlegacyplus:angel_blessing` for a five- or six-block ledge. Send the bot to the top from the foot of the wall, about one block horizontally from the destination. Leave open space above both positions. The bot tries a midair boost when walking fails or takes a long detour. Angel's Blessing requires normal gravity, the default acceleration setting, no Jump Boost and a ready spellstone.
- Cloud in a Bottle gives the bot a single midair jump on a steep fall near the ground. The mod applies its own fall damage rules. Leave overhead clearance.
- Tool Belt works with `/npc equip Cora toolbelt:belt`, `/npc stow Cora minecraft:iron_pickaxe` and `/npc unstow Cora minecraft:iron_pickaxe`. A gathering bot that cannot harvest a block can retrieve a suitable tool from its belt or backpack if it has inventory space.
- Equip a charged Create Jetpack with `/npc equip Cora create_jetpack:jetpack`. Flight Lib handles hover and compressed air. If hover is off, the bot pulses thrust to brake a steep fall. When walking fails or requires a long detour, the navigator can lift over an obstacle, cross a gap and descend to a safe platform. It checks the route in loaded terrain, with a maximum horizontal distance of 28 blocks, rise of 16 blocks and drop of 7 blocks. It needs at least 35 units of air in an available tank for takeoff. Moving ship targets and routes under low ceilings use other navigation options.
- Equip a VC Gliders paraglider with `/npc equip Cora vc_gliders:paraglider_diamond`. Leave the chest slot free for reliable deployment. The bot opens it automatically during a steep fall and folds it on landing. VC Gliders controls durability and flight physics.


### Headless integration testing

See [the test setup and equipment audit](docs/fullpack-testing.md) for the isolated creative server, mod inventory and limits of the checks. Storage tests cover deposits and partial withdrawals in Functional Storage drawers, Sophisticated Storage, Create toolboxes and depots, Immersive Engineering crates, Farmer’s Delight cabinets, Storage Delight drawers and Quark chests. Face-operated compacting drawers need an accessible front.

## Releases

Releases are built by GitHub Actions. Every push to `main` and every pull request runs [Build](.github/workflows/build.yml): Java 21, `./gradlew build` (including tests), and uploads `autisnautics-npc-<version>.jar` as a workflow artifact.

To publish a release:

1. Set `mod_version` in `gradle.properties` to the new version.
2. Commit the change and tag it `v<version>` (the tag must match `mod_version`).
3. Push the tag: `git push origin v<version>`. The [Release](.github/workflows/release.yml) workflow builds and tests the mod, then publishes a GitHub Release named `v<version>` with `autisnautics-npc-<version>.jar` attached and generated release notes.

A release can also be re-run from the Actions tab (Release → Run workflow) with its existing tag.
