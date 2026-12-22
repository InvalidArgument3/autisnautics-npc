"""Build a private blade fixture from the canonical lightweight Prism instance."""
import argparse
import json
import os
from pathlib import Path
import subprocess
from zipfile import ZipFile


def compile_helper(name, classpath):
    subprocess.run([
        "javac", "--release", "21", "-proc:none", "-nowarn", "-cp", classpath,
        "-d", "build/blade", f"tools/{name}.java",
    ], check=True)


def test_jar():
    compile_helper("BladeGameTests", Path("build/devcp.txt").read_text())
    jar, = Path("build/libs").glob("autisnautics-npc-*.jar")
    with ZipFile("build/npc-test.jar", "w") as out, ZipFile(jar) as src:
        for name in src.namelist():
            data = src.read(name)
            if name == "autisnautics_npc.mixins.json":
                cfg = json.loads(data)
                cfg["mixins"].append("BladeGameTests")
                data = json.dumps(cfg)
            out.writestr(name, data)
        helper = "dev/autisnautics/npc/mixin/BladeGameTests.class"
        out.write("build/blade/" + helper, helper)
    return jar.name


def add_units(out):
    tests = Path("build/testcp.txt").read_text()
    compile_helper("BladeUnit", tests)
    out.write("build/blade/BladeUnit.class", "unit/BladeUnit.class")
    for entry in tests.split(os.pathsep):
        if not entry:
            continue
        path = Path(entry)
        if path.is_file():
            out.write(path, "unit/" + path.name)
        elif path.is_dir():
            for f in path.rglob("*"):
                if f.is_file():
                    out.write(f, Path("unit") / f.relative_to(path))


def stage(instances):
    mc = instances / "Autisnautics NPC 1.21.1" / "minecraft"
    shared = instances / "Autisnautics 1.21/minecraft/mods"
    extras = [
        "massiveturbinesfix-1.0.0.jar",
        "sophisticatedbackpacks-1.21.1-3.26.21.2249.jar",
        "sophisticatedcore-1.21.1-1.5.33.2470.jar",
        "ImmersiveEngineering-1.21.1-12.4.2-194.jar",
        "appliedenergistics2-19.2.20.jar",
        "guideme-21.1.22.jar",
    ]
    client = ("sodium-", "immediatelyfast", "entityculling", "mousetweaks",
              "disablesablebutton", "simplytooltips", "emi-", "jade-")
    mods = list((mc / "mods").glob("*.jar"))
    if len(mods) > 100 or not any(m.name.startswith("sable-neoforge-") for m in mods):
        raise ValueError("Expected the lightweight NPC instance with Sable")
    name = test_jar()
    with ZipFile("build/npc-blade.zip", "w") as out:
        for f in mods:
            if not f.name.lower().startswith(client + ("autisnautics-npc-", "massiveturbinesfix-")):
                out.write(f, "base/mods/" + f.name)
        for extra in extras:
            out.write(shared / extra, "base/mods/" + extra)
        out.write("build/npc-test.jar", "base/mods/" + name)
        for f in (mc / "config").glob("*.toml"):
            if f.name.startswith(("sable-", "create-")) and "client" not in f.name:
                out.write(f, "base/config/" + f.name)
        # Only the recipe exercised by the superheated mixer tests. No pack scripts.
        source = shared.parent / "kubejs/server_scripts/recipes/autis_mechanisms.js"
        recipe = source.read_text(encoding="utf-8").split("// --- Shadow Steel ---", 1)[1]
        recipe = recipe.split('.id("kubejs:shadow_steel")', 1)[0]
        ingredients = ["create:chromatic_compound", "minecraft:crying_obsidian",
                       "minecraft:obsidian", "minecraft:echo_shard"]
        if "superheated()" not in recipe or not all(item in recipe for item in ingredients):
            raise ValueError("Check the upstream Shadow Steel recipe")
        data = {"type": "create:mixing", "heat_requirement": "superheated",
                "ingredients": [{"item": item} for item in ingredients],
                "results": [{"id": "create:shadow_steel"}]}
        out.writestr("base/kubejs/data/kubejs/recipe/shadow_steel.json", json.dumps(data))
        add_units(out)
        out.writestr("run.sh", Path("tools/npc-blade.sh").read_text())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("instances", type=Path)
    stage(parser.parse_args().instances)
