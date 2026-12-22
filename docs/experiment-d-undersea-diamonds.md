# Under-Sea Diamonds

Can a flock retrieve one diamond from beneath 54 blocks of water and bring it back to a floating island? This is a coordinate-bound, opt-in NeoForge experiment on the NPC mod. It uses a disposable flat world, a dedicated server and one portablemc spectator on bc4.

## Recorded results

| Route | Outcome | Ticks | Seconds at 20 TPS | Minimum air | Materials placed | Diamonds | Survivors |
|---|---|---:|---:|---:|---|---:|---:|
| Direct | Safety abort | 365 | 18.25 | 40 | None | 0 | 3/3 |
| Gravel Shaft | Returned | 1413 | 70.65 | 300 | 486 gravel | 1 | 3/3 |
| Bubble-Column Dive | Returned | 625 | 31.25 | 251 | None, two existing columns | 1 | 3/3 |

The dive saved 39.40 seconds with the two columns already in place. The dry shaft preserved full air. Zero deaths and zero model calls occurred during all three trials. The direct route began turning back before the 80-tick reserve triggered assisted ascent. The reported time includes getting back to the deck. A post-recording cleanup change clears the direct navigation order at the endpoint so it cannot restart after the measurement.

The sibling directory `dungeness-evidence` contains `metrics.log`, `gateway.txt`, `order.json`, `final.jpg` and `undersea-diamonds-demo.mp4`. The edited film runs 62.30 seconds at 1920 x 1080, H.264, 30 fps. All 1,869 frames decoded successfully. Samples from each segment were visually inspected.

## Order boundary

The player asks "go get me diamonds from under the sea". The saved Qwen response below drove all three runs.

```json
{"item":"minecraft:diamond","count":1,"zone":"below_ocean","airReserve":80,"hint":"auto"}
```

The Python adapter makes one gateway request per command. The gateway only sees the command and schema. The controller consumes a local file with no network access or model calls during execution. Both parsers reject extra fields and invalid types. Missing or invalid data leaves the team idle. Scope is one diamond per trial. Use the parser only for this task, since its constrained schema cannot express unrelated intents.

| Local gateway model | Plain | With ", use a gravel shaft" |
|---|---|---|
| qwen4-35b-a3b-iq2-fast | auto, 5.21 s | shaft, 1.12 s |
| muse-glimmer-1.5-30b | auto, 20.34 s | shaft, 19.35 s |

All four responses validated on the first request. These are single wall-clock samples including queue time. The missing-key probe produced no order file.

## Experiment

The island deck is at Y=22. The sea surface is at Y=18. Sandstone at Y=-36 covers a single diamond ore block at Y=-37. All treatments start with a diamond pickaxe. Each setup resets inventories, the target, the water and the team positions. A trial ends on return above the deck, a deadline or failure. A success requires the mined diamond in Finn's inventory. The air reserve is a trigger for emergency ascent. Air can fall further while surfacing.

- **Direct** uses the mod's actual `npc goto Finn 8 -35 8` navigation. If within mining range it can run the same mining and return sequence. This tests direct pathing, without loading external Baritone. An 18-block pilot reached the target vicinity, which motivated the deeper test.
- **Gravel Shaft** assigns Ada to supply the staged stock, Iris to drop nine blocks per layer and Finn to excavate. The controller verifies all 486 settled blocks before opening the center. The surrounding eight columns exclude water.
- **Bubble-Column Dive** assigns Finn to dive alongside two observers. One preinstalled magma block and one soul sand block form adjacent down and up columns. The controller checks the base blocks, bubble tops and initial air before deployment. The diver crosses to the ore at the bottom and returns through the up column.

The typed choice uses a binary feasibility score and a Noul safety guard. A full gravel stock wins unless the order requests a feasible dive. With insufficient gravel the team needs both columns and more than 140 air ticks. Otherwise it stays idle. The direct treatment is an explicit control override. Strict JSON sequence cards live under `src/main/resources/undersea`. Reordered actions, extra keys and unknown actions fail closed.

**Limits.** This measures one staged run per treatment. Supply transfer, block placement, mining cadence and steering are privileged lab primitives. Movement uses server velocity control including assisted ascent and fall protection. The lab uses actual falling gravel, fluids, air, block destruction, drops and inventory pickup. It does not measure survival construction costs, path discovery, autonomous material gathering or general pack compatibility.

## Reproduction

1. Run `gradlew.bat --offline jar test -PtestJava=21` and `gradlew.bat --offline test -PtestJava=25`. Both passed 143 tests with zero skips.
2. With `NPC_LAB_CHAT_URL` set to the trusted chat completions endpoint and `NPC_LAB_KEY` provided in memory, run `python tools/undersea_order.py order.json qwen4-35b-a3b-iq2-fast "go get me diamonds from under the sea"` using a fresh output path. Omit the last two arguments for the four-request comparison. Copy only the accepted order to the server working directory.
3. Use a leased machine with NeoForge 21.1.265, Java 21, the built NPC jar on both sides and an isolated loopback flat server. Use peaceful difficulty, no spawn protection, `idleSleepDistance = 0` in the scratch NPC server config, and server JVM argument `-Dnpc.oceanLab=true`. Feed stdin via an open `console.in` FIFO. Join as Cam618 using portablemc at 1920x1080.
4. From the server directory run `python3 ocean_stage.py setup` once on a fresh world, then run it with `direct`, `shaft` and `dive` separately. Wait for the OCEAN result and the camera script to finish between runs. The staging script sets fixtures and camera cuts. It never awards diamonds. Record at 30 fps with wf-recorder.
