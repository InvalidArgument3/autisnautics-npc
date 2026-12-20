"""Build optional scouting biome tags from Regions Unexplored tree features."""
import json
import re
import sys
from collections import defaultdict
from pathlib import Path
from zipfile import ZipFile

output = Path(__file__).resolve().parents[1] / "src/main/resources/data/autisnautics_npc/tags/worldgen/biome/scout"
output.mkdir(parents=True, exist_ok=True)
locations = defaultdict(set)
with ZipFile(sys.argv[1]) as mod:
    prefix = "data/regions_unexplored/worldgen/"
    for file in sorted(mod.namelist()):
        if not file.startswith(prefix + "biome/") or not file.endswith(".json"):
            continue
        biome = json.loads(mod.read(file))
        if biome.get("precipitation") == "nether" or "minecraft:nether" in str(biome.get("carvers")):
            continue
        pending = [key for group in biome["features"] for key in group
                   if isinstance(key, str) and key.startswith("regions_unexplored:tree/")]
        seen = set()
        while pending:
            key = pending.pop()
            if key in seen:
                continue
            seen.add(key)
            for kind in ("placed_feature", "configured_feature"):
                path = prefix + kind + "/" + key.split(":")[1] + ".json"
                if path not in mod.NameToInfo:
                    continue
                raw = mod.read(path).decode()
                pending.extend(re.findall(r'"(regions_unexplored:tree/[^"]+)"', raw))
                for namespace, log in re.findall(r'"(regions_unexplored|minecraft):([a-z_]+_log)"', raw):
                    if not log.startswith("stripped_"):
                        locations[namespace + "/" + log].add("regions_unexplored:" + Path(file).stem)
for key, biomes in sorted(locations.items()):
    target = output / (key + ".json")
    target.parent.mkdir(parents=True, exist_ok=True)
    data = {"values": [{"id": biome, "required": False} for biome in sorted(biomes)]}
    target.write_text(json.dumps(data, indent=2) + "\n")
    print(key, len(biomes))
