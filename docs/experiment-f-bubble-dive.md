# Experiment F · Bubble-column dive

## Result

**Ada returned to the deck with one diamond.** All three bots finished at 20.0 HP with zero deaths. Initial oak targets via `BlockClaims` were distinct: Ada `(-5, 24, 0)`, Iris `(3, 24, 0)`, and Finn `(-1, 24, 5)`. Ada progressed from an empty survival inventory through oak logs, wooden pickaxe, cobblestone, stone pickaxe, coal, three iron ore, smelting, and iron pickaxe, then descended via the magma bubble column at `(-2, -36, -8)`, broke the stone cap underwater, mined the diamond ore at `(0, -37, -5)` underwater, picked up the diamond (`tick 3055`, `air=119`), hit the safety reserve (`tick 3074`, `air=100`, min air **83**), recharged to **300** in the soul-sand column at `(2, -36, -7)`, exited the surface (`tick 3172`), and climbed the landing/staircase back to `(6, 23, -4)`.

## Comparison: Gravity-Fill Shaft (v3) vs Bubble-Column Dive

| Metric | Gravity-Fill Shaft (v3) | Bubble-Column Dive |
|---|---:|---:|
| Result | 1 diamond on deck | 1 diamond on deck |
| Deaths / Final HP | 0 / 20 HP (all 3) | 0 / 20 HP (all 3) |
| Min air | 300 (dry shaft) | **83** (recharge triggered at 100, restored to 300) |
| Dive/return ticks | — (5×58 gravel shaft + 60-block climb) | 580 ticks (2640 → 3220, ~29 s) |
| Materials used | 5×58 gravel columns + wooden/stone/iron picks + furnace | 0 gravity-fill blocks + wooden/stone/iron picks + furnace (reuses arena magma/soul-sand columns) |
| JUnit tests (Java 21 & 25) | 147 / 147 | **152 / 152** (+5 `DivePlanTest`) |
| Client FPS (mean) | 115.68 FPS (562 samples) | **115.23 FPS** (165 samples, min 104.99, max 117.52) |
| Raw capture | — | 9,991 frames, 166.50 s, 60.00 fps |
| Final edit MP4 | `undersea-real-demo-v3.mp4` (164.5 s, 9,870 frames, 720p60) | `undersea-bubble-demo.mp4` (**87.5 s, 5,250 frames, 1280×720 60 fps**) |
| Decode / duplicate check | All decoded, uniform PTS, 0 identical neighbors | All 5,250 decoded (`-xerror`), PTS step `{256}`, **0 identical neighbors** |

## Verification

- Local JUnit reports: `../anglerfish-evidence/dive21.xml` (5/5 `DivePlanTest`, 152/152 total on Java 21) and `../anglerfish-evidence/dive25.xml` (5/5 `DivePlanTest`, 152/152 total on Java 25).
- Visual inspection of `../anglerfish-evidence/sheet_final.jpg` and individual chapter stills confirmed empty spawn, distinct tree claims, workbench/cobble/coal/iron/smelting progression, magma descent, underwater stone-cap break, underwater diamond ore mining (`check_11.jpg`), soul-sand lift recharge from 83 to 300 (`check_12.jpg`), and deck return (`check_13.jpg`).
- Remote scratch directory `/home/tester/angler` was removed from `bc1`, all remote Java/client/server processes stopped, and `bc1` reported clean.

## Reproduction

Start at 4ecbca5. Use a disposable Java 21 NeoForge 21.1.265 dedicated server, the ordinary NPC jar, peaceful difficulty, spectator default, zero spawn protection and a flat world with one bedrock layer. Set the generated server config’s idleSleepDistance to zero. Start with `-Dnpc.expedition=true -Dnpc.expedition.mode=dive`. Omitting the mode selects [the original shaft](experiment-e-undersea-real.md). Leave OceanLab disabled.

Run the commands printed by [bubble-arena.sh](../tools/camera/bubble-arena.sh) in the server console before joining. Wait for forced chunks before filling, then verify both columns after water updates settle. This is the v3 resource island at Y=22 above 54 source-water layers (−35 through 18), a stone cap and one diamond ore at (0, −37, −5). The new fixtures are magma at (−2, −36, −8), soul sand at (2, −36, −7) and a 13-block cobblestone landing and staircase east of the lift. The deck is four blocks above the surface. Both columns propagate from their bases. No blocks are placed by the operator after spawn.

Join using [Dolly](../tools/camera/README.md) as CameraE via portablemc on loopback. Give only the spectator night vision, set the default mode to survival and keep CameraE in spectator. Run the following once.

```
npc spawn CameraE Ada -4 23 -3
npc stay Ada
npc spawn CameraE Iris 4 23 -3
npc stay Iris
npc spawn CameraE Finn 0 23 -3
npc stay Finn
```

The built-in Order, AStar, BlockClaims and crafting path handles island progression. Helpers stop after gathering cobble. Ada uses navigation to reach the edge, then faces swim targets and uses forward, jump and sneak inputs. Miner sends normal break actions and reads the held tool’s destroy progress each tick. Pickup requires an actual diamond in inventory. Air at or below 100 interrupts mining and selects the nearer valid column, preferring lift on a tie. Recharge waits for full air before retry. If neither is available the player attempts to surface. The reserve assumes working columns within the arena. It cannot guarantee survival from arbitrary depth in open water.

This scenario knows the ore coordinates, column offsets, landing, deck and leader. It does not search an unknown ocean, build the lift, or recover a mission after a restart.
