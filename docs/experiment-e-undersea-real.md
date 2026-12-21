# Experiment E · Under-Sea Diamonds in survival

## V3 survival result

**Ada returned to the deck with one diamond.** All three bots finished at 20 health. The first oak targets were Iris at (3, 24, 0), Finn at (-5, 24, 0) and Ada at (-1, 24, 5). The shared BlockClaims registry checks packed block positions by dimension and skips nearby heights on occupied trunks. Expiry uses server game ticks.

The crew crafted wooden picks and mined raised cobblestone. Iris and Finn dug gravel with stone shovels. Ada mined coal and three iron ore, smelted the iron and made an iron pick. She dropped five 58-block columns through the ocean, dug out the dry center, mined the diamond at (0, -37, -5) and climbed 60 blocks by placing gravel underfoot. The server recorded one diamond in slot 11 at Y=23 in survival mode.

### Running V3

Use the arena described below and the [spectator rig](../tools/camera/README.md) with a disposable Java 21 NeoForge 21.1.265 server. Set `idleSleepDistance = 0` and start the server with `-Dnpc.expedition=true`. Keep Experiment D's OceanLab disabled. Join as spectator CameraE and switch the default game mode to survival. Spawn Ada, Iris and Finn at (-4, 23, -3), (4, 23, -3) and (0, 23, -3) respectively, issuing stay immediately after each spawn. The planner takes over after 80 bot ticks. No model calls or subsequent operator orders are required.

This opt-in planner assumes a leader named Ada, helpers with the same owner, a south approach and a flat seabed. The default system properties are `npc.deck=22`, `npc.oreX=0`, `npc.oreY=-37` and `npc.oreZ=-5`. The planner knows the goal coordinates. The scanner uses the gravity_fill tag, but stock checks and construction still expect gravel and the initial wood check expects oak.

### Verification

All 147 JUnit tests passed on both Java 21 and 25. The client averaged 115.68 FPS across 562 recording samples. The local edit `../dungeness-evidence/undersea-real-demo-v3.mp4` runs 164.5 seconds at 1280x720 and 60 FPS. Every one of its 9,870 frames decoded with uniform timestamps and no identical adjacent frames. The shaft camera clips through the wall briefly. The diamond is visible at 142.98 seconds. Local logs and stills are under `../dungeness-evidence/v3/`.

## Original survival trial

**Failed at the stone-tool stage.** Three bots made wooden picks, all three ended up in the ocean, and none recovered the diamond. Zero deaths. The last server check found the ore intact. No stone tool, coal, raw iron, furnace, ingot, iron pick, shaft, dry center, diamond mining or return trip was observed. The gravel haul was a partial, out-of-order gathering test.

## What ran

On 2026-12-21, bc1 ran an isolated loopback NeoForge 21.1.265 dedicated server and one stationary camera client under Java 21. The same full NPC jar ran on both sides, from the existing dirty experiment/undersea-diamonds workspace at 473b90a. SHA-256 was 5c50059effbbe14aa51ee1f1b589ee200201eb6f9eec6e739811841c62c31228. This was a minimal mod environment with bundled Sable Companion. The client launched directly with Java using cached libraries. No client ran on Chimera.

**External Baritone was absent.** No dependency or integration surfaced in the source or build, and neither runtime loaded it. NpcCommands dispatches Order objects to BotBrain. PathService uses the mod's AStar and Navigator drives movement. Gatherer and Miner handle block selection, mining and pickup. Crafter runs recipe plans through crafting menus and has furnace support. Builder works from supplied templates and has a state-correction path for its own placements. No template or Builder operation ran here. Experiment D's privileged OceanLab remained disabled. No end-to-end shaft behavior tree was demonstrated.

I issued ordinary scripted NPC orders in stages, including retries after observing failures. There was no language-model command parser, per-tick model call, external steering, inventory editing, flight, teleport, manual placement or world repair during the trial. This tests the native order executor under supervision. It does not establish autonomous mission planning. The spectator owner remained at world spawn on a separate camera ledge. Only the camera's saved viewing angle was adjusted before bot creation. Spectator ownership excludes BotBrain's follow teleport. The server used peaceful difficulty and idleSleepDistance = 0.

## Arena and dispatch

The platform was one layer of cobblestone at Y=22, X=-10..10 and Z=-4..11. Above it were four five-log oaks with persistent leaves, a raised 24-block cobblestone stock, 16 iron ore, 8 coal ore and an 8×8×8 gravel cube. The ocean was 63×63 with water from Y=-35 through 18. One diamond ore at (0,-37,-5) lay below a stone cap. All fixtures predated the bots. No starting tools, containers or workstations. The gravel order names the actual fixture block. No gravity-fill tag or automatic material selection ran.

| Game tick | Server evidence or order |
|---:|---|
| 3412 | Ada, Iris and Finn each had Inventory = [], playerGameType = 0 and 20 HP. |
| 3506 | Craft one iron pick for Ada, stone shovel for Iris and stone pick for Finn. All three replanned after failing to find usable oak. |
| 3987 | Explicit oak-log gather orders for 5, 4 and 4 respectively. All reported completion. Mining credit and pickup differed. |
| 4669 | Wooden pick orders for Ada and Finn. Both picks appear by 4711. |
| 4875 | Gather 11 cobblestone for Ada and 4 for Finn. Both stalled at one mined block apiece. |
| 5090 | Iris received a wooden pick order. Her pick appears by 5130. |
| 5360 | Iris received a 12-block gravel order. She used the wooden pick, collected gravel and flint, and was reassigned before reporting completion. |
| 5756, 5955 | Iris received cobblestone orders for one and then three. She reported the first complete before the inventory showed cobblestone. The second reached one of three. |
| 6144 | Iris retried the stone shovel in the water. At 11:49:45 she reported “I see no place to put down the Crafting Table.” |
| 6405 | End sample. All three were below the deck, alive at 20 HP, still in survival. |

Elapsed from dispatch was **2,899 ticks (144.95 seconds at 20 TPS)**, or 2,993 ticks from the empty inventory check. The server clock went from 11:47:28 to 11:49:53 CST during the orders. Sampling was approximately every two seconds with additional spot checks. Depth and health extrema below are sampled values.

| Bot | First sampled below deck | Lowest block Y | Minimum HP | End air | Final inventory |
|---|---:|---:|---:|---:|---|
| Ada | 4912 | -13 | 18 | 234 | 4 oak logs, 2 tables, 1 cobblestone, 2 sticks, 3 oak planks, wooden pick (2 damage) |
| Iris | 6014 | 2 | 19 | 300 | 1 table, 9 gravel, 2 flint, 2 cobblestone, 2 sticks, 3 oak planks, wooden pick (14 damage) |
| Finn | 4952 | -14 | 20 | 59 | 2 sticks, 3 oak planks, wooden pick (2 damage) |

## Diagnosis and next tests

1. Persistent leaves were a fixture mistake. Snapshots only marks nonpersistent leaves as GROWN for oaks. BlockScan.onTree requires that evidence in MATERIAL mode. Explicit gather uses ORDER mode. Use naturally grown crowns next time and retain the house-protection filter.
2. The initial plans listed stone as the source of cobblestone. Test direct cobblestone as an acquisition source. Explicit gathering mined the deck despite raised stock. The footage shows holes and the logs show repeated dives and resurfacing. The precise movement that put each bot in the water was not instrumented. Score the remaining footing, return route and drop recovery before selecting a block above open water. Verify actual pickup before declaring supply complete.
3. Test recovery to a dry workstation after a fall. Iris had the ingredients and table but could not deploy it. A thicker platform would help isolate the crafting chain in a separate trial. Keep this thin-deck case as a failure regression.
4. A survival shaft needs a reachable placement face, recovery route and settled-fill checks. Select gravity-fill candidates by tag and falling-block behavior. Budget for flint losses, the gap above water and the return climb. The old 486-block water-only calculation leaves just 26 spare in this cube. No assisted substitute was attempted.

## Evidence

The sibling dungeness-evidence directory contains real-server.log (plans, ticks, positions, HP, game modes and inventory snapshots), real-chat.log, real-raw.mkv, real.ass and undersea-real-demo.mp4. The fixed view shows the island, chopping, crafting tables, gravel extraction and holes. Underwater positions and inventory counts come from telemetry. The captions are editorial summaries. The capture timeline is shorter than server time, so use server ticks for timing. The 138.50-second H.264 export is 1920×1080 at 30 fps, 4,155 frames. The remote server, recorder and client stopped, the isolated directory was removed and bc1 reported free after release.
FFmpeg decoded the export with fatal-on-error enabled. FFprobe counted all 4,155 frames. I inspected eight frames across the final export (verify-e.jpg). Caption timing is approximate, particularly for the last fall and chat report. The recorder did not capture every server second.
