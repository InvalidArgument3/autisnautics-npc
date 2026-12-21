# Multiplayer NPCs and model access

Use matching builds on the client and server. New hires start in script mode. Existing hire commands, direct orders, inventories and combat work without a provider. A world can run one independent settlement alongside player crews.

## Personal AI

1. Join a trusted server. Press F8 (rebind **Personal NPC provider** in Controls). Select a preset using the top button and enter the exact model ID. Select one NPC by name or use `*` for your crew. A named profile wins over the default.
2. Enter a key, use OpenRouter sign-in, or select the local Codex bridge. Optionally add a personality and adjust the token allowance. **Test** makes a real request. **Enable** holds the profile in memory until disconnect or **Clear all**.
3. Select the controller and ask for work.

```text
/npc mode Cora personal
/npc ask Cora Craft a crafting table
/npc mode Cora script
```

The NPC remembers the mode across sessions. Re-enable the profile on reconnect. An unavailable personal provider fails closed. Use `/npc mode Cora llm` to explicitly select server inference when permitted. For [team requests](team-acquisition.md) select the same mode for all members. The lead's profile handles planning. Personal development uses [live learning](runtime-development.md).

Credentials and endpoint settings stay on the player's machine and go directly to the chosen provider. The Minecraft server sees the request and proposed action. The provider can receive owner messages, personality, inventory counts, position, health, blocks and skill context. Never enter secrets in commands. Only enable profiles on trusted servers since a server can trigger billable requests. Each enabled profile allows six requests per minute. Usage accounting is in memory, resets on replacement or reconnect and can overshoot on concurrent calls. Use provider spending limits for hard caps.

## Providers

- **OpenRouter** accepts a key or browser authorization. Click **Sign in**, authorize in the browser, paste the one-time code in the masked key box and click **Redeem code**. The resulting key stays in the session. Clearing the profile does not revoke it at OpenRouter. See [OpenRouter PKCE](https://openrouter.ai/docs/use-cases/oauth-pkce).
- **Codex** uses [ChatGPT sign-in](https://developers.openai.com/codex/auth/) via `codex login` and the [local Astra bridge](astra.md). The bridge must run on the same computer with a supported account and model. The game reads only its loopback secret. The CLI manages its own login outside Minecraft. For PortableMC on Linux, make the bridge secret accessible at `$XDG_CONFIG_HOME/autisnautics_npc/astra-bridge.key` (default `~/.config/autisnautics_npc/astra-bridge.key`). A private symlink to the existing local bridge secret is sufficient. Never include it in the instance.
- **OpenAI, Gemini, Anthropic, Mistral, xAI, DeepSeek and Groq** use API credentials. Chat subscriptions are separate from these integrations. Enter a model supporting JSON object output through Chat Completions or forced tool use through Anthropic Messages.
- **Ollama and LM Studio** use local OpenAI-compatible endpoints. **Custom** accepts a complete HTTPS endpoint ending in `/chat/completions` or `/messages`. HTTP is limited to loopback. Query parameters and embedded credentials are rejected. Unusual auth schemes and providers requiring different schemas need a compatible gateway.

## Server setup

Set the following in the server's `autisnautics_npc-server.toml` and restart. Replace the example model ID. Keep the operator key outside synced configuration in `NPC_LLM_KEY`. For local Codex use the [bridge settings](astra.md) instead.

```toml
[llm]
enabled = true
allowServerModelForHires = false
url = "https://openrouter.ai/api/v1/chat/completions"
model = "provider/model"
maxTokensPerDay = 200000
maxRequestsPerMinute = 20
perPlayerPerMinute = 4
maxRemoteSettlementWorkers = 4
maxRemoteWorkersPerOwner = 4
```

Server inference defaults off. When enabled, `allowServerModelForHires` defaults true for existing worlds. The example reserves the server provider for the director and visitor conversations. Personal profiles work with server inference disabled. The remote worker limits apply alongside the global chunk budget, including to traditional crews.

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
