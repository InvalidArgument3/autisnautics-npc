"""Map the installed pack to source references. References do not prove compatibility."""
import argparse
import csv
from pathlib import Path
import re
import tomllib
import zipfile

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("minecraft", type=Path)
parser.add_argument("--out", type=Path, default=root / "docs/pack-inventory.csv")
args = parser.parse_args()
with (root / "run-fullpack/inventory.csv").open() as stream:
    staged = {row["jar"]: row for row in csv.DictReader(stream)}
installed = sorted((args.minecraft / "mods").glob("*.jar"))
if {jar.name for jar in installed} != set(staged):
    parser.error("Stage the current pack before creating the reference inventory")

references = {}
for file in (root / "src").rglob("*.java"):
    group = "tests" if "gametest" in file.parts or "test" in file.parts else "runtime"
    text = file.read_text()
    keys = set(re.findall(r'"([a-z][a-z0-9_]+)(?=[:"])', text))
    keys.update(re.findall(r'(?:import |")(?:com|net|org|dev)\.([a-z][a-z0-9_]+)\.', text))
    for key in keys:
        references.setdefault((group, key), set()).add(file.stem)

def identifiers(jar):
    with zipfile.ZipFile(jar) as archive:
        for file in ("META-INF/neoforge.mods.toml", "META-INF/mods.toml"):
            if file in archive.namelist():
                data = archive.read(file).decode("utf-8-sig")
                try:
                    return [m["modId"] for m in tomllib.loads(data).get("mods", [])]
                except tomllib.TOMLDecodeError:
                    return re.findall(r'(?m)^\s*modId\s*=\s*"([a-z0-9_]+)"', data.split("[[dependencies.")[0])
    return []

with args.out.open("w", newline="") as stream:
    out = csv.writer(stream, lineterminator="\n")
    out.writerow(["jar", "side", "staged", "mod_id", "runtime_literals", "test_literals"])
    for jar in installed:
        row = staged[jar.name]
        for identifier in identifiers(jar) or [""]:
            refs = [" ".join(sorted(references.get((group, identifier), ()))) for group in ("runtime","tests")]
            out.writerow([jar.name, row["side"], row["staged"], identifier, *refs])
