#!/usr/bin/env bash
# Run from a trusted, staged source checkout after building the matching jar.
set -euo pipefail
umask 077
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
base="$HOME/.local/share/npc-astra"
conf="$HOME/.config/systemd/user"
keys="$HOME/.var/app/org.prismlauncher.PrismLauncher/config/autisnautics_npc"
jdk="${JAVA_HOME:-$HOME/.local/opt/jdk-21.0.13+9}"
cache="${GRADLE_USER_HOME:-$root/.gradle-fullpack/real}"
test -x "$jdk/bin/javac"
test -x "$HOME/.local/bin/codex"
test -d "$cache/caches/neoformruntime"
test -d run-fullpack/mods
command -v bwrap >/dev/null
mkdir -p "$base/empty" "$base/extensions" "$keys" "$conf"
if [[ ! -e "$keys/astra-bridge.key" ]]; then openssl rand -hex 32 > "$keys/astra-bridge.key"; fi
# Pin the source used by the development worker. Do not execute a later checkout's build scripts.
snapshot="$(mktemp -d "$base/build-XXXXXXXX")"
cp -R src build.gradle settings.gradle gradle.properties "$snapshot/"
mkdir "$snapshot/.gradle-fullpack"
ln -s "$root/run-fullpack" "$snapshot/run-fullpack"
cp tools/prepare_trial.gradle "$snapshot/"
JAVA_HOME="$jdk" GRADLE_USER_HOME="$cache" NPC_LAB_ROOT="$snapshot" python3 -B -c 'from tools.integration_lab import prepare; prepare()'
install -m600 tools/{npc_astra,integration_lab,extension_runner}.py "$base/"
if [[ ! -e "$base/extensions/Table.java" ]]; then install -m600 tools/extensions/Table.java "$base/extensions/"; fi
python3 - "$jdk" "$cache" "$snapshot" "$conf/npc-astra.service" <<'PY'
from pathlib import Path
import sys
text=Path("tools/npc-astra.service").read_text()
for name,path in zip(("JAVA_HOME","GRADLE_USER_HOME","NPC_LAB_ROOT"),sys.argv[1:4]):
    path=str(Path(path).resolve())
    if any(c in path for c in '\n"\\%'): raise ValueError("Unsupported install path")
    text="".join(f'Environment="{name}={path}"\n' if line.startswith("Environment="+name+"=") else line
                 for line in text.splitlines(True))
Path(sys.argv[4]).write_text(text)
PY
systemctl --user daemon-reload
systemctl --user enable npc-astra.service
systemctl --user restart npc-astra.service
systemctl --user is-active npc-astra.service
