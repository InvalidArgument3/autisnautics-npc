# Adaptive NPCs

For GPT-6.3 Astra through a local ChatGPT-authenticated Codex installation, see [Astra setup](astra.md).

The mod ships with inference off and no endpoint or model. Configure the server that runs the NPCs. In single player this is the integrated server in your instance. Changes apply while it runs; the files, commands and key handling are described under [server setup](multiplayer.md#server-setup). For [Muse Ember 1.1](https://openrouter.ai/meta/muse-ember-1.1), run these as an operator.

```text
/npc llm set url https://openrouter.ai/api/v1/chat/completions
/npc llm set model meta/muse-ember-1.1
/npc llm set enabled true
```

Keep the key outside the pack. Use `NPC_LLM_KEY` or store it as plain text in `$XDG_CONFIG_HOME/autisnautics_npc/openrouter.key` with mode 600. The default config directory is `~/.config`. Prism Flatpak uses `~/.var/app/org.prismlauncher.PrismLauncher/config`. The provider file is read only for the exact OpenRouter endpoint. The legacy instance key is a fallback. Never put a key in a config file, because NeoForge sends server configs to clients. Each bot starts in script mode. Enabling LLM mode and issuing requests can incur charges. The game budget tracks reported tokens including reasoning. The lab makes separate requests outside that budget.

For a local chat completions server, set these values in `config/autisnautics_npc-llm.toml` or with `/npc llm set`.

```toml
enabled = true
url = "http://127.0.0.1:19127/v1/chat/completions"
model = "local"
```

The loopback URL above sends no API key. A remote chat completions endpoint uses a bearer token. The existing Messages API endpoint uses the Anthropic header. Use a provider-specific model ID and put the key for a remote service in `config/autisnautics_npc-llm.key` or `NPC_LLM_KEY`. The configured provider receives the bot's name, position, order, inventory, nearby blocks, recent addressed messages, stored notes and trial feedback. Use a trusted endpoint and keep credentials out of chat and notes. Server and player rate limits apply. Tests and the offline lab do not require a paid key.

## Trying a behavior

Give Cora four oak planks. Use a clear stretch of ground and a nearby destination.

```text
/npc mode Cora llm
/npc ask Cora "Plan a skill named table. Move to 12 64 23 and craft one crafting table."
/npc skill Cora last
/npc skill Cora list
/npc skill Cora remember base My crafting supplies are in the barrel at 12 64 24
/npc skill Cora run table
/npc skill Cora share table Alice
/npc skill Cora rollback table
/npc skill Cora stop
/npc mode Cora script
```

A skill is a short program assembled from existing orders. The model can send a new version while the game is running. This example moves to a workstation and crafts a table. The optional condition avoids a withdrawal if the NPC already has enough planks.

```json
{
  "action":"plan","skill":"table",
  "goal":{"item":"minecraft:crafting_table","count":1},
  "steps":[
    {"action":"goto","x":12,"y":64,"z":23},
    {"action":"withdraw","item":"minecraft:oak_planks","count":4,"x":12,"y":64,"z":24,
     "unless_have":{"item":"minecraft:oak_planks","count":4}},
    {"action":"craft","item":"minecraft:crafting_table","count":1}
  ]
}
```

Use an inventory gain as the goal. The interpreter supports 1–12 steps using goto, gather, craft, withdraw and deposit. Normal orders still handle other requests. The server checks the entire sequence before starting and rechecks each order at use. Movement and container positions must be loaded and within the order reader's 128-block limit. Existing Java logic controls pathfinding, harvesting, harness use, crafting, transfers, claims and combat. A new Java interaction needs the separate development workflow below.

A failed trial can request two revisions with the same goal and skill. They run against the actual inventory after prior attempts. Trials can consume resources and alter the world. Rollback changes the saved strategy only. The bot records step, location, outcome, elapsed ticks, health lost and the decrease in carried coal and charcoal. The latter is a proxy for fuel use. Cost is ticks plus 100 per health point lost and 20 per coal item lost. Two successful runs of the same plan qualify it for reuse. A replacement needs a lower mean cost for the same goal. A failed incumbent reverts to the prior strategy if available. Ask for another trial with fresh supplies to establish repeatability. Only verified strategies can be run by name or copied to another bot owned by the same player. A copy has its own history. Replay checks the dimension and uses the saved absolute coordinates.

Memory is saved with the bot. Active interpreter state is temporary. Leaving the server or issuing a new manual order interrupts a trial. Live behavior editing does not run arbitrary code or retrain model weights.

## Integration lab

Use this separate command-line agent when the requested capability is missing from the mod. It requires Linux with Bubblewrap, Java 21, Python 3, a warmed Gradle 8.10.2 cache and a staged headless pack. Run `tools/fullpack_test.sh` with your Minecraft and pack directories first. Use a model with enough context for the selected files. Only select source you want sent to the lab model. Repair attempts also send candidate source and bounded diagnostic excerpts.

```sh
python3 -B tools/integration_lab.py --ember "Teach bots to identify a stopped shaft" \
  --source ai/MachineFields.java \
  --api create-1.21.1-6.0.10.jar:com.simibubi.create.content.kinetics.base.KineticBlockEntity \
  --regression orderarrives --patch /tmp/shaft.patch
```

The `--ember` option uses OpenRouter with `NPC_LAB_KEY` or the private OpenRouter file. For other providers omit the option and set `NPC_LAB_URL`, `NPC_LAB_MODEL` and optionally `NPC_LAB_KEY`. For an end-to-end Ember gameplay test, set `NPC_EMBER_TEST=true` and select `NPC_RETEST=localmodelplan`. This sends the test NPC context to OpenRouter. The test uses the game key lookup.

The agent inspects selected Java source and public signatures from the specified staged mod jars. The model proposes full Java files plus new GameTests. Each attempt runs an offline Gradle build, unit tests and named GameTests in a fresh workspace with isolated network, PID and mount namespaces. The sandbox can use local resources. Run on a disposable worker with resource limits for untrusted candidates. Inspect the resulting patch and test quality before installing anything. No generated jar is copied to a live instance. From a clean checkout, the explicit `--draft-pr` option also pushes a passing candidate to a new branch and opens a draft PR. This requires GitHub CLI authentication. It never merges or deploys.

Run `python3 -B tools/test_integration_lab.py` for a deterministic endpoint fixture that supplies a Create sensor and a GameTest. To include a real local model in Minecraft testing, run a loopback chat completions server on port 19127 and set `NPC_LOCAL_MODEL_TEST=true` with `NPC_RETEST=localmodelplan,learnandshare,rejectstaleplan`. Check the log for the actual model response. The local model test skips inference when both flags are absent.
