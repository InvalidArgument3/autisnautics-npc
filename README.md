# Autisnautics NPC

[Optional spoken NPC dialogue](docs/npc-speech.md) uses a local sanoTTS service and Simple Voice Chat. Text whispers work without either one.

AUtonomous Testing of Intelligent Systems

With "nautics" derived from the Latin nauticus, meaning “relating to navigation.”

Hire a crew in Minecraft, give them tools and put them to work. Your allies can gather ore, tend crops, deliver supplies and guard a base. They act as players on the server, so they can use equipment and interact with machines from other mods.

![Armored NPCs crowd a cobblestone structure on a sandy shore, with 550 bots reported in the HUD.](docs/images/gameplay.png)

*550 bots on one BC-250 blade during a scripted [load test](#what-the-load-test-measured).*

[Download v0.1.0](https://github.com/InvalidArgument3/autisnautics-npc/releases/tag/v0.1.0) · [Command guide](docs/guide.md) · [Architecture](docs/architecture.md) · [Test reports](docs/fullpack-results.md)

## Hire your first ally

**Minecraft 1.21.1 · NeoForge 21.1.265 · Java 21**

The core mod runs with NeoForge alone. Back up your world before installing.

1. Download `autisnautics-npc-0.1.0.jar` from the release above. Put it in the dedicated server’s `mods` folder and in each player’s `mods` folder. Start the server and join with the NeoForge client.
2. Craft a **Hiring Contract** with one paper, one gold ingot and three emeralds. Rename it in an anvil to choose a name, then use it to hire your ally.
3. Run `/npc list` to check your crew. Try `/npc follow all`, walk a few blocks, then use `/npc stay all`.

For point-and-click orders, craft a **Command Staff** with a gold ingot above two sticks. Right-click an ally to select them, sneak and right-click to cycle orders, then right-click a target. The default limit is four allies per player.

## What works today

| Try this | Where to start |
| --- | --- |
| Gather ore, replant crops or move supplies between inventories | [Mining](docs/guide.md#gathering-ores) · [Farming](docs/guide.md#farm-orders) · [Deliveries](docs/guide.md#equipment-and-deliveries) |
| Put a crew to work in a modded world | [Create assembly](docs/guide.md#create-assembly) · [AE2 autocrafting](docs/guide.md#ae2-autocrafting) · [Cobblemon battles](docs/guide.md#battles) |

**Status** — v0.1.0 is available. The guide tracks development on `main` and may include changes since release. Optional integrations depend on installed mods and versions. Some tests skip missing mods, so check the [test setup and coverage](docs/fullpack-testing.md) for your use case.

## Undersea diamond retrieval

[![Watch three survival bots start work at separate oak trees on an island above the ocean.](docs/media/undersea-real-demo-v3.jpg)][undersea-video]

**[Watch the demo][undersea-video]** · MP4 · 2:44.5 · 720p30 · 9.28 MB · [Experiment notes](docs/experiment-e-undersea-real.md)

Three bots started empty-handed in survival mode. `BlockClaims` gave each bot a different log to chop. Iris and Finn gathered gravel for a `#gravity_fill` shaft through 54 blocks of water. Ada mined the ore at Y=-37 and climbed back to Y=23 with **one diamond**. All three survived.

The opt-in experiment uses known ore coordinates. **147/147 JUnit tests passed** on both Java 21 and 25.

[undersea-video]: docs/media/undersea-real-demo-v3-web.mp4?raw=true

## What the load test measured

In a historical run on **one BC-250 blade**, scripts issued orders through the server console. The gameplay shot shows **550 bots** and the session peaked at **600**. Dropped items needed cleanup, and pathfinding became a bottleneck. The peak counts bots present, without measuring how many could reliably finish a job. This run measured neither autonomous decision-making nor LLM performance.

[![Session dashboard with a map of bot routes, server tick times, pathfinding and memory charts.](docs/images/dashboard.png)](docs/images/dashboard.png)

*Routes and server load during the scripted session. Open the dashboard image for full-size charts.*

## Build and experiment

With JDK 21 installed, run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` in Windows PowerShell. This runs the tests and writes the mod jar to `build/libs/`. See the [architecture](docs/architecture.md) and [headless testing guide](docs/guide.md#headless-integration-testing) before testing in a world.

The [remote planning experiment](docs/remote-brains.md) sends terrain snapshots to Java workers for route searches and block scans. The server validates the results and controls the bots.

## License and credits

Autisnautics NPC is released under the [GNU GPL v3 or later](LICENSE) (`GPL-3.0-or-later`). The Command Staff and order system draw on Warhost (LlaGuiT0) and Ancient Warfare 2 (Shadowmage, P3pp3rF1y and Stalking Dragons). See the [design notes](docs/architecture.md#5-warhost--ancient-warfare-2-reuse-decision).

Screenshots supplied by the project owner. Minecraft and third-party mods and assets remain subject to their respective terms.
