# Local NPC control with GPT-6.3 Astra

This Linux setup is for a trusted private game. It uses [non-interactive Codex](https://developers.openai.com/codex/noninteractive/) with [ChatGPT sign-in](https://developers.openai.com/codex/auth/). Check `codex login status` and confirm the account has access to `gpt-6.3-astra`. Requests use the signed-in account's Codex allowance. There is no API-key or OpenRouter fallback. Keep the bridge private and use a separate service account or API-based provider for a public server.

## Installation for Prism Flatpak

Install the matching mod jar. The supplied user service expects Codex at `~/.local/bin/codex`, Python 3 and a Linux user systemd session. Run from the repo root.

```sh
set -eu
umask 077
keys="$HOME/.var/app/org.prismlauncher.PrismLauncher/config/autisnautics_npc"
mkdir -p "$keys" ~/.local/share/npc-astra/empty ~/.config/systemd/user
test -e "$keys/astra-bridge.key" || openssl rand -hex 32 > "$keys/astra-bridge.key"
install -m600 tools/npc_astra.py ~/.local/share/npc-astra/
install -m600 tools/npc-astra.service ~/.config/systemd/user/
systemctl --user daemon-reload
systemctl --user enable --now npc-astra.service
```

Set these entries in the instance's `config/autisnautics_npc-server.toml` before starting the world.

```toml
[llm]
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

Check `systemctl --user status npc-astra`. Restart with `systemctl --user restart npc-astra` after updates. Stop and disable it with `systemctl --user disable --now npc-astra`. Set `enabled = false` to disable inference in the game. To test actual Codex calls in the staged GameTest server, point `XDG_CONFIG_HOME` at the Prism Flatpak config directory and set `NPC_ASTRA_TEST=true` and `NPC_RETEST=localmodelplan,emberteam,pooldelivery`.
