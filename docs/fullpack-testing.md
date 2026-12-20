# Full pack headless tests

Use a Java 21 shell from the NPC source directory. Stage from `~/.var/app/org.prismlauncher.PrismLauncher/data/PrismLauncher/instances/Autisnautics-1.21/minecraft`. The staging script excludes the installed autisnautics-npc jar because Gradle supplies the source build.

```sh
tools/fullpack_test.sh "/path/to/PrismLauncher/instances/Autisnautics-1.21/minecraft" "/path/to/Autisnautics-1.21"
```

The script stages the installed jars and gameplay data under `run-fullpack`. It records filenames and side decisions in `inventory.csv`. Client-only jars and the updater stay out of the dedicated server. Unclassified candidates stay in by default. The server uses creative mode, with survival bots. No Prism session or normal Minecraft server is launched. Test worlds are kept under timestamped names. Run with enough disk space for the pack copy, generated chunks and logs.

The installed Portal Mount Fix 1.0.0 requests the old mod ID `imm_ptl_core`. The staging script changes this dependency only in the isolated copy when paired with IP Aeronautics 2.8.17, whose portal core is `immersive_portals_core`. No live pack files are patched. This test environment is therefore a compatibility experiment, not an unmodified pack launch.

The test process supplies an offline GameTest profile cache for Open Parties and Claims and removes NeoVitae development auto-op from bots. The server records individual NPC_TEST_PASSED and NPC_TEST_FAILED lines. Check the end-of-run GameTest totals as well as the Gradle result. Loader failures sometimes exit with code zero. Keep the full run's separate Gradle project cache to prevent incremental compilation of a focused run deleting its live classes.

## Interpreting the equipment audit

The equipment test scans the live item registry for default stacks accepted by an armor slot or a bot accessory slot, equips them, verifies the item is physically present, and attempts to remove it. See `run-fullpack/equipment-audit.tsv` for the item, candidate slot and result. Locked accessories are identified separately. This checks inventory movement for ordinary default stacks. It does not verify individual powers, upgraded stacks, every generated tool combination or interactions between accessories. Optional GameTests can skip missing mods, so a pass count alone cannot establish coverage across packs.

### Neruina development fixtures

The staged Neruina 3.3.5 mixin list omits its four deliberate development crashes for zombies, campfires, compasses and farmland. Each is checked for the mod's DevOnly annotation. In the unadjusted Gradle development server every zombie stopped on its first tick, so those combat results could not represent production play. Normal Neruina exception handlers remain enabled. The installed jar stays untouched.

### Targeted checks

To rerun a subset, prefix the normal command with `NPC_RETEST=raisestheshieldagainstarrows,interruptsgatheringthenresumes`. Use exact comma-separated test names from the log. The test server rejects unknown names. The wrapper verifies the subset marker and a pass for each requested name. Unset the variable for a complete suite. A targeted result only covers its selected tests.

Generate a Markdown report with `python3 tools/headless_report.py run-fullpack/test-YYYYMMDD-HHMMSS.log`. Add `--audit run-fullpack/equipment-audit.tsv` only when that run completed the equipment audit. The audit file is reused between runs.

To select every NPC GameTest and exclude other mods’ own test suites, run the following in the source directory.

```sh
export NPC_RETEST="$(python3 tools/headless_report.py --names)"
tools/fullpack_test.sh "/path/to/PrismLauncher/instances/Autisnautics-1.21/minecraft" "/path/to/Autisnautics-1.21"
unset NPC_RETEST
```

The Nether anchor scenario generates Nether terrain. The server can spend several minutes waiting for chunks in this batch. Check the final test totals before interpreting a quiet log.

## Installed pack reference inventory

After staging, run `python3 tools/pack_inventory.py /path/to/instance/minecraft` to regenerate [the inventory](pack-inventory.csv). Each row lists a jar, the staging decision and one top-level mod ID if available. Embedded dependencies are excluded. The Kotlin language provider has no ordinary mod descriptor.

The last columns list Java classes mentioning the ID as a string, resource namespace or leading package component after com, net, org or dev. These are leads for review. Generic handlers can cover mods without any direct reference. Package names can differ from mod IDs, unrelated literals can match and tests may skip missing dependencies. Use runtime assertions for verification.
