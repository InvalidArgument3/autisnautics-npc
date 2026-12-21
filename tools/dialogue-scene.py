"""Emit commands for a disposable 1.21.1 flat dedicated server. See docs/npc-speech.md."""
import argparse
import re
import time
from pathlib import Path


STAGE = """gamerule doDaylightCycle false
time set 1000
weather clear
gamerule doMobSpawning false
forceload add 0 0
fill 0 -61 0 15 -61 15 minecraft:spruce_planks
fill 0 -60 0 15 -55 15 air
fill 0 -60 11 15 -57 11 minecraft:stone_bricks
fill 4 -59 11 12 -58 11 minecraft:glass_pane
fill 3 -60 10 3 -56 10 minecraft:stripped_spruce_log
fill 13 -60 10 13 -56 10 minecraft:stripped_spruce_log
fill 3 -56 10 13 -56 10 minecraft:spruce_log[axis=x]
setblock 5 -57 10 lantern[hanging=true]
setblock 11 -57 10 lantern[hanging=true]
setblock 4 -60 9 barrel
setblock 5 -60 9 crafting_table
setblock 11 -60 9 cartography_table
setblock 12 -60 9 barrel
setblock 12 -59 9 potted_fern
setblock 4 -59 9 potted_poppy
fill 6 -60 7 10 -60 9 blue_carpet"""
ADA = "The airship is ready. Did you pack the spare sails?"
IRIS = "Yes, and I put a map in the chest. We can leave at sunrise."


def setup(camera, spawn):
    print(STAGE)
    print(f"clear {camera}")
    print(f"tp {camera} 9.0 -60.0 4.5 0 8")
    if spawn:
        print(f"npc spawn {camera} Ada 10 -60 8")
        print(f"npc spawn {camera} Iris 6 -60 8")
    print("npc stay Ada")
    print("npc stay Iris")
    print("tp Ada 10.5 -59.9375 8.5 159 0")
    print("tp Iris 7.5 -59.9375 8.5 -159 0")


def smoke(camera, log):
    # Check the live scene, including both BotPlayers, without changing it.
    marker = f"NPC_SCENE_OK_{time.time_ns()}"
    with log.open(errors="replace") as stream:
        stream.seek(0, 2)
        print("execute if block 9 -61 4 spruce_planks if block 8 -60 8 blue_carpet "
              "if block 4 -59 9 potted_poppy if block 12 -59 9 potted_fern "
              "if block 8 -59 11 glass_pane if block 5 -57 10 lantern "
              "if entity @a[name=Ada,x=10.5,y=-59.9375,z=8.5,distance=..0.3] "
              "if entity @a[name=Iris,x=7.5,y=-59.9375,z=8.5,distance=..0.3] "
              f"if entity @a[name={camera},x=9,y=-60,z=4.5,distance=..0.3] "
              f"run say {marker}", flush=True)
        time.sleep(2)
        if not any("[Server] " + marker in line for line in stream):
            raise SystemExit("Scene smoke failed. Check the player, actors and blocks in the server log.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["setup", "reset", "smoke", "dialogue", "compare"])
    parser.add_argument("--camera", default="CamTts")
    parser.add_argument("--log", type=Path, default=Path("logs/latest.log"))
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9]{1,16}", args.camera):
        parser.error("Use a Minecraft player name")
    if args.action in ("setup", "reset"):
        setup(args.camera, args.action == "setup")
    elif args.action == "smoke":
        smoke(args.camera, args.log)
    else:
        time.sleep(1.4)
        print("npc speak Ada " + ADA, flush=True)
        time.sleep(5.1)
        print("npc speak Iris " + (ADA if args.action == "compare" else IRIS), flush=True)
        time.sleep(5.7)
