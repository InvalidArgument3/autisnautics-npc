# Local NPC control with GPT-6.3 Astra

This Linux setup is for a trusted private game. It uses [non-interactive Codex](https://developers.openai.com/codex/noninteractive/) with [ChatGPT sign-in](https://developers.openai.com/codex/auth/). Check `codex login status` and confirm the account has access to `gpt-6.3-astra`. Requests use the signed-in account's Codex allowance. There is no API-key or OpenRouter fallback. Keep the bridge private and use a separate service account or API-based provider for a public server.

## Installation for Prism Flatpak

Install the matching mod jar and stage a trusted full-pack checkout with a warm offline Gradle cache. The user service expects Codex at `~/.local/bin/codex`, Java 21, Python 3, Bubblewrap, OpenSSL, prlimit and a Linux user systemd session. Point `JAVA_HOME` and `GRADLE_USER_HOME` at the JDK and warmed cache. Run from the repository root.

```sh
bash tools/install_behavior_service.sh
```

This installs the bridge, a source snapshot for the isolated worker and an example extension. The staged modpack and cache must remain available. Repeat after changing code, once current experiments finish. See [runtime development](runtime-development.md).

Set these values on the server, in `config/autisnautics_npc-llm.toml` or with `/npc llm set <setting> <value>` as an operator. They apply while the world is running. See [server setup](multiplayer.md#server-setup).

```toml
enabled = true
url = "http://127.0.0.1:19128/v1/chat/completions"
model = "gpt-6.3-astra"
```

The bridge secret is local to this installation. Keep it outside the modpack. The JVM has no need for any ChatGPT credentials. The adapter launches a fresh read-only Codex session for each order, with shell, browser, apps, hooks and subagents disabled. It sends game observations, instructions and addressed player text to OpenAI. Other people allowed to issue NPC requests can consume the same subscription allowance. The game token budget counts CLI input including cached context and output. It does not predict remaining subscription usage. Requests can take seconds and the bridge accepts two concurrent calls.

## Usage

```text
/npc mode Cora llm
/npc ask Cora "Follow me"
/npc mode g1 llm
/npc teamask g1 "Make 16 sticks altogether" deliver 12 64 23
```

Replace the coordinates with accessible storage. See [adaptive skills](adaptive.md) and [team controls](team-acquisition.md). The NPC order interpreter validates actions. This service is separate from the Java integration lab.

Check `systemctl --user status npc-astra`. Restart with `systemctl --user restart npc-astra` after updates. Stop and disable it with `systemctl --user disable --now npc-astra`. Run `/npc llm set enabled false` to disable inference in the game. To test actual Codex calls in the staged GameTest server, point `XDG_CONFIG_HOME` at the Prism Flatpak config directory and set `NPC_ASTRA_TEST=true` and `NPC_RETEST=localmodelplan,emberteam,pooldelivery`.
