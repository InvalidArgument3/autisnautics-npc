"""Summarize GameTest logs without treating missing, skipped or third-party tests as NPC coverage."""
import argparse
from collections import Counter
import csv
from pathlib import Path
import re

parser = argparse.ArgumentParser()
parser.add_argument("log", type=Path, nargs="?")
parser.add_argument("--names", action="store_true", help="print the NPC_RETEST list for the current source")
parser.add_argument("--audit", type=Path)
args = parser.parse_args()
root = Path(__file__).resolve().parents[1]
methods = set()
for file in (root / "src/main/java/dev/autisnautics/npc/gametest").glob("*.java"):
    methods.update(name.lower() for name in re.findall(r'@GameTest\s*\([^)]*\)\s*(?:@\w+\([^)]*\)\s*)*public static void (\w+)\s*\(', file.read_text()))
if args.names:
    if not methods:
        parser.error("No NPC tests found")
    print(",".join(sorted(methods)))
    raise SystemExit
if not args.log:
    parser.error("Supply a log file or --names")
results = {}
total = None
with args.log.open(errors="replace") as log:
    for line in log:
        event = re.search(r'NPC_TEST_(PASSED|FAILED) (\S+)(.*)$', line)
        if event:
            status, name, reason = event.groups()
            results[name] = (status, reason.strip())
        match = re.search(r'(\d+) GAME TESTS COMPLETE', line)
        if match:
            total = int(match[1])
print("# Headless integration report\n")
print(f"Log file `{args.log.name}`\n")
if total != len(results) or not total:
    print("**Incomplete run or missing individual results.**\n")
print("| Suite | Passed | Failed |\n|---|---:|---:|")
for label, npc in (("NPC", True), ("Other or unrecognized", False)):
    counts = Counter(status for name, (status, _) in results.items() if (name in methods) == npc)
    print(f"| {label} | {counts['PASSED']} | {counts['FAILED']} |")
print("\nSome optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.")
if args.audit:
    with args.audit.open() as f:
        rows = list(csv.DictReader(f, delimiter="\t"))
    namespaces = {r["item"].split(":")[0] for r in rows}
    locked = [r["item"] for r in rows if r["result"] == "locked"]
    passed = sum(r["result"] == "pass" for r in rows)
    print(f"\n## Wearable default stacks\n\n{passed} of {len(rows)} candidates across {len(namespaces)} namespaces completed an equip and removal cycle. This tests inventory behavior only.")
    if locked:
        print("\nThe following items locked on equip.\n")
        for name in locked:
            print(f"- `{name}`")
    for row in rows:
        if row["result"].startswith("fail"):
            print(f"\nFailed `{row['item']}` with `{row['result'][:200]}`")
for label, npc in (("NPC failures", True), ("Other or unrecognized failures", False)):
    failed = sorted((name, reason) for name, (status, reason) in results.items()
                    if status == "FAILED" and (name in methods) == npc)
    if failed:
        print(f"\n## {label}\n")
        for name, reason in failed:
            print(f"- `{name}` — {reason[:200]}")
