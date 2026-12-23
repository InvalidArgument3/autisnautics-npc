# Multiplayer NPCs and model access

Use matching builds on the client and server. New hires start in script mode. Existing hire commands, direct orders, inventories and combat work without a provider. A world can run one independent settlement alongside player crews.

## Personal AI

1. Join a trusted server. Press F8 (rebind **Personal NPC provider** in Controls). Select a preset using the top button and enter the exact model ID. Select one NPC by name or use `*` for your crew. A named profile wins over the default.
2. Enter a key, use OpenRouter sign-in, or select the local Codex bridge. Optionally add a personality and adjust the token allowance. **Test** makes a real request. **Enable** holds the profile in memory until disconnect or **Clear all**. The screen remembers the NPC name, provider, endpoint, model, personality and token allowance in your client's `config/autisnautics_npc-client.toml`, so they are filled in next time. **Settings** opens the [settings screens](#in-game-settings-screens). It never saves the key, and no server can read or change these settings.
3. Select the controller and ask for work.

```text
/npc mode Cora personal
/npc ask Cora Craft a crafting table
/npc mode Cora script
```

The NPC remembers the mode across sessions. Re-enable the profile on reconnect. An unavailable personal provider fails closed. Use `/npc mode Cora llm` to explicitly select server inference when permitted. For [team requests](team-acquisition.md) select the same mode for all members. The lead's profile handles planning. Personal development uses [live learning](runtime-development.md).

Credentials and endpoint settings stay on the player's machine and go directly to the chosen provider. The Minecraft server sees the request and proposed action. The provider can receive owner messages, personality, inventory counts, position, health, blocks and skill context. Never enter secrets in commands. Only enable profiles on trusted servers since a server can trigger billable requests. Each enabled profile allows six requests per minute. Usage accounting is in memory, resets on replacement or reconnect and can overshoot on concurrent calls. Use provider spending limits for hard caps.

## Providers

- **OpenRouter** accepts a key or browser authorization. Click **OpenRouter sign in**, authorize in the browser, paste the one-time code in the masked key box and click **Redeem code**. The resulting key stays in the session. Clearing the profile does not revoke it at OpenRouter. See [OpenRouter PKCE](https://openrouter.ai/docs/use-cases/oauth-pkce).
- **Codex** uses [ChatGPT sign-in](https://developers.openai.com/codex/auth/) via `codex login` and the [local Astra bridge](astra.md). The bridge must run on the same computer with a supported account and model. The game reads only its loopback secret. The CLI manages its own login outside Minecraft. For PortableMC on Linux, make the bridge secret accessible at `$XDG_CONFIG_HOME/autisnautics_npc/astra-bridge.key` (default `~/.config/autisnautics_npc/astra-bridge.key`). A private symlink to the existing local bridge secret is sufficient. Never include it in the instance.
- **OpenAI, Gemini, Anthropic, Mistral, xAI, DeepSeek and Groq** use API credentials. Chat subscriptions are separate from these integrations. Enter a model supporting JSON object output through Chat Completions or forced tool use through Anthropic Messages.
- **Ollama and LM Studio** use local OpenAI-compatible endpoints. **Custom** accepts a complete HTTPS endpoint ending in `/chat/completions`, `/messages`, or `/models` (for inference, `/models` uses its sibling `/messages` endpoint). HTTP is limited to loopback. Query parameters and embedded credentials are rejected. Unusual auth schemes and providers requiring different schemas need a compatible gateway.

## Server setup

The server's model settings live in `config/autisnautics_npc-llm.toml`. It is created on first start with the endpoint and model empty and inference off. Every change applies to the running server, so nothing here needs a restart.

As an operator (permission level 2), in game or from the server console:

```text
/npc llm set url https://llm.example.com/v1/chat/completions
/npc llm set model your-model-id
/npc llm set enabled true
/npc llm test
```

Editing the file does the same. The server reads it again every second. Operators with Cloth Config can also use the [settings screen](#in-game-settings-screens).

| Setting | Default | Meaning |
|---|---|---|
| `enabled` | `false` | Server inference on or off. |
| `url` | empty | A complete endpoint ending in `/chat/completions`, `/messages`, or `/models` (using its sibling `/messages` endpoint for inference). HTTPS, or HTTP on loopback. No user name or query. |
| `model` | empty | Model ID. |
| `routineModel` | empty | Optional model for routine steps on the same endpoint. Empty uses `model`. |
| `maxTokensPerDay` | `200000` | Token budget for all players together. |
| `maxRequestsPerMinute` | `20` | Requests per minute for all players together. |
| `perPlayerPerMinute` | `4` | Requests per minute per player. |

`/npc llm set url ""` empties a value. The file takes these settings at the top level, without an `[llm]` header.

| Command | What it does |
|---|---|
| `/npc llm status` | Says whether inference is on and, if not, why. Shows the settings, today's tokens and the file in use. Never shows a key. |
| `/npc llm set <setting> <value>` | Checks the value, writes it to the file and applies it. |
| `/npc llm reload` | Reads the file and key again and forgets a rejected (401) key. |
| `/npc llm test` | Sends one made-up request and reports the time and action. It counts against the budget and may cost money. |
| `/npc llm trust` | Lets the current key go to the current endpoint's host. Needs permission level 4. |

`set` also accepts `allowServerModelForHires`, `maxRemoteSettlementWorkers` and `maxRemoteWorkersPerOwner`. Those three stay in `autisnautics_npc-server.toml`, which NeoForge also reloads when edited.

A change swaps the settings as one. Requests already sent finish on the old ones. A file that does not parse, or holds an unknown or out-of-range value, is left as you wrote it: the server keeps the last good settings and `status` says what is wrong. Reloading does not reset today's token count.

### The key

Put the key on one line in `config/autisnautics_npc-llm.key`, readable only by the server's account. The server reads it again every second. A key never goes in a TOML file or a command. The `NPC_LLM_KEY` environment variable wins over the file, and changing it means restarting the process, so use the file if you want to rotate keys live. For OpenRouter and the local Codex bridge see [adaptive NPCs](adaptive.md) and [Astra setup](astra.md). A chat completions server on `127.0.0.1` gets no key.

A key belongs to the host it is first used with, so changing `url` cannot quietly hand your key to somebody else. The server records a SHA-256 digest of the key beside its host in `config/autisnautics_npc-llm.key.hosts`. Point `url` at another host and nothing is sent until you put that host's key in place or run `/npc llm trust`. To switch providers, set `url` first and replace the key second. In the other order the new key is first used with the old host.

### Which file counts

If `<world>/serverconfig/autisnautics_npc-llm.toml` exists when the server starts, it is used in place of the one in `config/`. When neither exists, `defaultconfigs/autisnautics_npc-llm.toml` is copied if present.

Earlier versions kept `enabled`, `url`, `model`, `routineModel` and the three limits under `[llm]` in `autisnautics_npc-server.toml`. On the first start without the new file they move into it, and the old address and model are blanked, because NeoForge sends server configs to every client. An untouched old default (inference off, Anthropic address and model) moves over as empty. Later values under `[llm]` for these settings are ignored.

### In-game settings screens

Open **Mods, Autisnautics NPC, Config**, or press F8 and then **Settings**.

| Button | What it edits |
|---|---|
| **Server language model** | The server's `autisnautics_npc-llm.toml`, on a dedicated server or in your own world. Operators only (permission level 2). |
| **My NPC provider (this computer)** | What the F8 screen remembers in your client's `autisnautics_npc-client.toml`. It is never sent to the server. |
| **Other server options** | `autisnautics_npc-server.toml` through NeoForge's screen. NeoForge only allows this in your own single player world. |

The first two pages use [Cloth Config](https://modrinth.com/mod/cloth-config), which is optional and only needed on the client. Without it, use `/npc llm` and the F8 screen. The server needs no extra mod.

The server page shows whether inference is on and why not, and whether there is a key for the address. It cannot show, set or trust a key. **Save & Quit** sends the whole form as one change, checked like `/npc llm set`. A refused value comes back with the reason. If the file changed after you opened the page, nothing is written and the page shows the current settings.

### Limits and hires

`allowServerModelForHires` defaults true for existing worlds. Set it false to reserve the server provider for the director and visitor conversations. Personal profiles work with server inference disabled. The remote worker limits apply alongside the global chunk budget, including to traditional crews.

### Multiple profiles & encrypted key storage

Both the **client personal provider (F8)** and the **server provider** support multiple named profiles while staying backward compatible with legacy single-profile configs.

#### Client (F8 Personal NPC provider)
- Save multiple named profiles in `config/autisnautics_npc-client.toml` (`[[profiles]]` + `active`). Legacy single-profile files migrate automatically into a profile named `default`.
- Use the top profile cycle button plus **New**, **Copy**, **Del**, and **Save** to manage profiles.
- Multiple profiles can be enabled at once for different NPC targets (exact bot name wins over `*`). For billable safety, enabling a profile is still explicit per connection/reconnect.
- **API keys are NOT stored in TOML.** They are encrypted with AES-256-GCM in `config/autisnautics_npc-client.secrets.json` using a locally generated device key in `config/autisnautics_npc-client.key` (best-effort owner-only permissions). This is **at-rest obfuscation/encryption**, not a hardware vault or OS keychain. Keys are never logged and never sent to any server.

#### Server (`config/autisnautics_npc-llm.toml`)
Top-level `url`, `model`, and `routineModel` remain the `default` profile for backward compatibility. Define additional named profiles under `[profiles.<name>]` (optional per-profile limits inherit top-level defaults; the global daily token budget is shared across all profiles):

```toml
enabled = true
url = "https://nano-gpt.com/api/v1/chat/completions"
model = "deepseek-r1"
routineModel = "deepseek-chat"
maxTokensPerDay = 0
maxRequestsPerMinute = 20
perPlayerPerMinute = 4
activeProfile = "nanogpt"

[profiles.nanogpt]
url = "https://nano-gpt.com/api/v1/chat/completions"
model = "deepseek-r1"
routineModel = "deepseek-chat"

[profiles.deepseek]
url = "https://api.deepseek.com/chat/completions"
model = "deepseek-reasoner"
routineModel = "deepseek-chat"
```

- **Key files (never in TOML):**
  - Default profile: `config/autisnautics_npc-llm.key` (or `NPC_LLM_KEY` env var), mode `600`.
  - Named profiles: `config/autisnautics_npc-llm.<name>.key`, mode `600`.
  - Host-trust validation applies to every profile using `config/autisnautics_npc-llm.key.hosts`.
- **Commands:**
  - `/npc llm profiles` — list all profiles, active marker, model, and key state.
  - `/npc llm status [profile]` — show status for the active profile or a named profile.
  - `/npc llm use <profile>` — swap the active default profile (rejects unknown/invalid names).
  - `/npc llm test [profile]` — test the active or named profile.
  - `/npc llm bot <name> <profile|default>` — persist a per-bot server profile override on that worker (`default` clears the override).
- `allowServerModelForHires` continues to gate server inference across all profiles.

## Start a settlement

As an operator, stand at the base. Hire workers first, then add supply sources near you. The following example assumes a supply inventory at the given coordinates. Adjust the location and stock it in the world.

```text
/npc settlement start
/npc settlement hire Founder a carpenter who speaks plainly
/npc settlement hire Scout a curious explorer
/npc settlement mission Maintain a workshop and spare tools
/npc settlement supply minecraft:oak_log 100 64 200
/npc settlement stock minecraft:crafting_table 4
/npc settlement stock minecraft:iron_ingot 16
/npc settlement contract metal minecraft:iron_ingot 2 minecraft:emerald 1
```

The first start fixes the home dimension and position. The crew uses the configured hire limit (four by default) up to eight workers. Each settlement can track 16 projects and 16 contracts. Configure projects within 96 blocks. Supply rules apply to the current workers. Use `/npc settlement build NAME` at the desired origin for an existing template. One worker receives a build order and the assignment leaves the queue. Stock targets count loaded crew inventories, with up to 32 items requested per batch. Existing gathering, crafting, Create processing and team pooling handle the work. This does not design a factory or infer a town layout.

The director picks a project and worker from an approved list roughly once per minute while idle. Changing projects cancels pending choices. Improved combat and work styles seed inexperienced settlement members without copying trial history. Player hires keep their own experience.

## Visit and manage

```text
/npc settlement board
/npc settlement talk Founder What does the workshop need?
/npc settlement trade Founder metal
```

Stay within eight blocks for talk and trade. Dialogue can only whisper a reply. The settlement remembers the last exchange and reputation for up to 256 visitors. The server provider receives the message and prior context. Commands may also appear in server logs. Each successful exchange raises reputation by one. Contracts cover funded shortages. Approach an idle worker holding the reward. Each side needs a plain stack and a free slot with menus closed. The board counts crew stock, so an individual worker can lack the payment.

Operators can use `/npc settlement status`, `audit`, `clear`, `pause` and `start`. The audit retains 32 events. Clear removes projects and offers. Pause cancels active assignments and pending requests. The console can use `npc haltSettlement`. Projects, workers, offers and memories persist with the world. Use a protected test area and review the audit before wider rollout.

## Personal account bridges on Linux

Use a client that can run native Linux programs. Install the helper from the repo with `install -Dm755 tools/npc-login ~/.local/bin/npc-login`. Install [Gemini CLI](https://geminicli.com/docs/get-started/authentication/) or [Grok Build](https://docs.grok.com/build/overview) in `/usr/bin` or the matching profile's `.local/bin`. Profiles live at `~/.local/share/autisnautics-npc/accounts/gemini` and `~/.local/share/autisnautics-npc/accounts/grok`. Keep these directories private and free of custom extensions, hooks, API keys and MCP servers. A separate home isolates configuration from the user's normal CLI workspace. CLI processes still run as the local user.

1. In F8, choose **GEMINI_LOGIN** or **GROK_LOGIN**. Click **Copy login command** and paste into a terminal on the same computer. The commands are `~/.local/bin/npc-login gemini` and `~/.local/bin/npc-login grok`.
2. For Gemini select **Sign in with Google**, finish the browser flow and exit the CLI. For Grok complete the browser login. The provider CLI manages credentials. Plan access and usage limits depend on your account.
3. Leave the API key blank. Keep the model at `auto` for the CLI default or enter a model available to your account. Press **Test**, then **Enable**. Select `/npc mode Cora personal` for your hire.
4. **Clear all** and disconnect stop using the profiles in Minecraft. They do not revoke CLI sessions. For logout, launch `~/.local/bin/npc-login gemini` and use the CLI's account controls, or run `HOME="$HOME/.local/share/autisnautics-npc/accounts/grok" "$HOME/.local/share/autisnautics-npc/accounts/grok/.local/bin/grok" logout` for a profile-local Grok installation.

Personal inference sends observations to the selected CLI on stdin. The mod limits parallel calls to two and times out after 80 seconds. Token accounting is an estimate based on characters. CLIs can retain local sessions, including game observations. Only use trusted servers. To use keys instead, choose **GEMINI** or **XAI**.

**CLAUDE_ROUTER** uses [OpenRouter authorization](https://openrouter.ai/docs/guides/overview/auth/oauth). Enter an OpenRouter Claude model ID beginning with `anthropic/claude-`. This spends OpenRouter credits. **ANTHROPIC** still accepts a Claude API key. [Anthropic's authentication rules](https://code.claude.com/docs/en/legal-and-compliance) exclude routing a user's consumer Claude subscription through this mod.

## Direct chat and the model picker

Type `/npcchat How do I wash crushed ore in Create?` in Minecraft. Use `/npcchat What about a depot?` to follow up. The client keeps the last four exchanges for the current connection. `/npcchat clear` resets context and drops a pending reply. It does not erase local chat logs or provider records. Ordinary questions go to the conversation model without world observations. Explicit handoffs go directly to the named worker's controller. Model-generated text cannot initiate a handoff.

For a hire in `llm` or `personal` mode, these are equivalent ways to send a request.

```text
@Mara gather 16 andesite
/npcchat have Mara gather 16 andesite
/npcchat ask Mara's LLM to gather 16 andesite
/npc ask Mara gather 16 andesite
```

The client converts a leading mention of an online NPC to a command before public chat. Use the explicit command for an offline NPC or when unsure of the spelling. Ordinary mentions of unknown names can still reach public chat. The server checks ownership, availability and mode. “Asked Mara” means the request was submitted. Look for the following whisper with her reply, selected order, plan name or error. Conversational replies leave the existing job in place. A broad project request can start with a single supply run.

In singleplayer, direct chat defaults to the local Astra bridge when installed. An enabled F8 profile for `*` overrides it. On multiplayer servers, enable a profile for `*` first. Per-NPC profiles do not switch direct chat. The local chat budget is separate from server inference.

Select OPENAI in F8 and press **Sign in with OpenAI** to switch to CODEX. This checks the local Codex login and starts [browser sign-in](https://developers.openai.com/codex/auth/) if needed. The local bridge must be installed and running. For direct API billing, stay on OPENAI and enter an API key.

Press **Pick** next to Model ID, filter by name, choose a model and press **Test** or **Enable**. API profiles request the provider's models list, so enter credentials first for private catalogs. OpenRouter uses the public catalog. The Claude preset filters it to Claude IDs. CODEX uses the local GPT model cache with Astra as the fallback. Gemini and Grok CLI profiles show suggestions including auto. Availability, model features and account access can vary. Enter an ID manually if necessary. Changing the personal profile leaves the server director's model unchanged.
