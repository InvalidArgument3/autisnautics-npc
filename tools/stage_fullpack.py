"""Stage the installed pack in an isolated GameTest directory. Never launch Prism or update the source pack."""
import argparse, json, shutil, csv
from copy import copy
from pathlib import Path
root = Path(__file__).resolve().parents[1]
p = argparse.ArgumentParser()
p.add_argument("minecraft", type=Path)
p.add_argument("repository", type=Path)
args = p.parse_args()
run = root / "run-fullpack"
mods = run / "mods"
mods.mkdir(parents=True, exist_ok=True)
projects = json.loads((args.repository/"pakku-lock.json").read_text())["projects"]
sides = {f["file_name"]: project.get("side","BOTH") for project in projects for f in project["files"]}
client = ("context_item_models-", "clientresizeguard-", "autis_updater_setup-", "autisnauticsclientperf-", "chatplus-", "endflashguard-", "iasodiumfix-", "iavistacompat-", "narratorkill-", "navtablexaerowaypoints-", "portalrenderguard-", "renderflushguard-", "sablemassview-", "sablexaeromaps-", "sodium-", "voxy-", "typewriterfix-")
excluded = ("CreateNumismatics-", "certain_questing_additions-")
rows = []
for jar in sorted((args.minecraft/"mods").glob("*.jar")):
    side = sides.get(jar.name, "CLIENT" if jar.name.startswith(client) else "UNCLASSIFIED")
    include = side != "CLIENT" and not jar.name.startswith("autisnautics-npc-") and not jar.name.startswith(excluded)
    if include:
        shutil.copy2(jar, mods/jar.name)
    rows.append((jar.name,side,include))
with (run/"inventory.csv").open("w") as f:
    writer = csv.writer(f)
    writer.writerow(("jar","side","staged"))
    writer.writerows(rows)
assert set(x.name for x in mods.glob("*.jar")) == {name for name,_,include in rows if include}, "Stale files in staging mods"
for path in ["config/paxi/datapacks","defaultconfigs","kubejs/data","kubejs/server_scripts","kubejs/startup_scripts","kubejs/config"]:
    src = args.minecraft/path
    if src.is_dir():
        shutil.copytree(src,run/path,dirs_exist_ok=True)
cobblemon = Path("config/cobblemon/main.json")
if (args.minecraft/cobblemon).is_file():
    (run/cobblemon).parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(args.minecraft/cobblemon, run/cobblemon)
(run/"server.properties").write_text("gamemode=creative\nserver-ip=127.0.0.1\nserver-port=0\nenable-rcon=false\n")
print(sum(x[2] for x in rows), "of",len(rows),"jars staged")
# Only the staged copy. The pack's fork declares immersive_portals_core.
from zipfile import ZipFile
def repair_mount_dependency():
    mount = mods/"portalmountfix-1.0.0.jar"
    metadata = "META-INF/neoforge.mods.toml"
    if mount.exists() and (mods/"ip_aeronautics-2.8.17.jar").exists():
        with ZipFile(mount) as src, ZipFile(mount.with_suffix(".tmp"), "w") as dst:
            for entry in src.infolist():
                blob = src.read(entry)
                if entry.filename == metadata:
                    blob = blob.replace(b'modId="imm_ptl_core"', b'modId="immersive_portals_core"')
                dst.writestr(entry,blob)
        mount.with_suffix(".tmp").replace(mount)
repair_mount_dependency()
# The load order places Skylands above Terralith. Without it the density registry cannot freeze.
for path in ["logprot.json", "spawnanimations.json", "originpacks", "neoorigins", "paxi/datapack_load_order.json", "paxi-neoforge-1_21.toml", "almostunified", "artifacts", "functionalstorage", "ae2", "bettercombat", "cobblegen-meta.json5", "cobblegen.json5", "accessories.json5", "accessories_compat.json5", "immersive_portals.json", "ftbchunks-world.snbt", "ftbteams-server.snbt"]:
    src = args.minecraft/"config"/path
    dest = run/"config"/path
    if src.is_dir():
        shutil.copytree(src,dest,dirs_exist_ok=True)
    elif src.is_file():
        shutil.copy2(src,dest)
for pattern in ("*-common.toml","*-server.toml","*-startup.toml"):
    for src in (args.repository/"config").glob(pattern):
        installed = args.minecraft/"config"/src.name
        if installed.is_file():
            shutil.copy2(installed,run/"config"/src.name)

# ModDevGradle enables Neruina's deliberate @DevOnly crash fixtures. Reproduce the
# production list without disabling any normal tick handlers or crash protection.
def omit_neruina_dev_crashes():
    jar = mods / "neruina-3.3.5+1.21.1-neoforge.jar"
    if not jar.exists():
        return
    fixtures = {"test." + n + "Mixin" for n in ("Zombie", "CampfireBlockEntity", "CompassItem", "FarmBlock")}
    with ZipFile(jar) as src, ZipFile(jar.with_suffix(".tmp"), "w") as dst:
        for entry in src.infolist():
            blob = src.read(entry)
            if entry.filename == "neruina.mixins.json":
                config = json.loads(blob)
                assert fixtures.issubset(config["mixins"])
                for fixture in fixtures:
                    path = (config["package"] + "." + fixture).replace(".", "/") + ".class"
                    assert b"com/bawnorton/neruina/util/annotation/DevOnly;" in src.read(path)
                config["mixins"] = [m for m in config["mixins"] if m not in fixtures]
                blob = json.dumps(config, indent=2).encode()
            dst.writestr(copy(entry), blob)
    jar.with_suffix(".tmp").replace(jar)
    print("Omitted Neruina's four deliberate @DevOnly crash fixtures in the staged copy")
omit_neruina_dev_crashes()
