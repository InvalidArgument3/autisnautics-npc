"""Run with bc-gui python3 tools/debug-smoke.py JAR LIBRARIES after claiming a blade."""
import os, signal, socket, subprocess, sys, tempfile, time
from pathlib import Path

root = Path(__file__).resolve().parents[1]
work = Path(tempfile.mkdtemp(prefix="overlay-", dir=root / "build"))
print(work, flush=True)
client = work / "client"
client.mkdir()
(work / "mods").mkdir()
(work / "mods/npc.jar").symlink_to(Path(sys.argv[1]).resolve())
(work / "libraries").symlink_to(Path(sys.argv[2]).resolve())
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
(work / "eula.txt").write_text("eula=true\n")
(work / "server.properties").write_text(f"""server-ip=127.0.0.1
server-port={port}
online-mode=false
level-type=minecraft:flat
generate-structures=false
difficulty=peaceful
view-distance=5
simulation-distance=4
""")
(client / "options.txt").write_text("tutorialStep:none\nonboardAccessibility:false\nrenderDistance:5\nguiScale:2\nmaxFps:45\n")
init = work / "client.gradle"
init.write_text(f"""allprojects {{
    afterEvaluate {{
        neoForge.runs.client {{
            gameDirectory = file('{client}')
            programArguments.addAll('--username', 'Scout', '--quickPlayMultiplayer', '127.0.0.1:{port}')
        }}
    }}
}}
""")
server_log = work / "server.log"
server = subprocess.Popen(["java", "-Xmx2G", "@libraries/net/neoforged/neoforge/21.1.265/unix_args.txt",
                           "nogui"], cwd=work, stdin=subprocess.PIPE, stdout=server_log.open("w"),
                          stderr=subprocess.STDOUT, text=True)
game = None

def command(cmd):
    print(cmd, flush=True)
    server.stdin.write(cmd + "\n")
    server.stdin.flush()

def await_log(marker, seconds=180):
    deadline = time.monotonic() + seconds
    with server_log.open() as log:
        while time.monotonic() < deadline and server.poll() is None and (not game or game.poll() is None):
            line = log.readline()
            if marker in line:
                return
            if not line:
                time.sleep(.25)
    raise RuntimeError(f"Missing {marker}, inspect {work}")

def shot(name):
    time.sleep(1)
    subprocess.run(["grim", work / (name + ".png")], check=True)

try:
    await_log("Done (")
    game = subprocess.Popen(["./gradlew", "--max-workers=3", "-I", init, "runClient"],
                            cwd=root, start_new_session=True, stdout=(work / "client.log").open("w"),
                            stderr=subprocess.STDOUT)
    await_log("Scout joined the game", 420)
    time.sleep(5)
    for cmd in ["time set noon", "weather clear", "gamerule doDaylightCycle false",
                "tp Scout 0.5 -60 0.5 0 -6", "npc spawn Scout Jory 0 -60 9",
                "npc spawn Other Finn 4 -60 9", "npc stay Jory", "npc stay Finn", "execute as Scout run npc info all"]:
        command(cmd)
    time.sleep(3)
    command("execute as Scout run npc debug all")
    shot("on")
    command("execute as Scout run npc debug off")
    shot("off")
    command("execute as Scout run npc debug all")
    command("npc goto Jory -9 -60 22")
    shot("path")
    command("npc follow Jory")
    shot("follow")
    await_log("NPC debug all", 5)
    await_log("NPC debug off", 5)
    await_log("Jory (Scout)", 5)
finally:
    if game and game.poll() is None:
        os.killpg(game.pid, signal.SIGTERM)
        game.wait(timeout=30)
    if server.poll() is None:
        command("stop")
        server.wait(timeout=60)
