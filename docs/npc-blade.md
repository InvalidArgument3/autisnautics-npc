# Lightweight NPC compatibility server

The private fixture on bc1 is `/home/tester/npc-pr7/compat`. Claim the blade before use and release it after all processes stop. This is a dedicated headless test fixture. It does not start Prism, update the installed pack or read saves.

## Reuse on a leased blade

Run these from Chimera after a successful lease claim. Run the second command even if the first suite reports failed tests. Each run has its own directory, log, fresh GameTest level and loopback port selection. The built-in reporter prints individual successes and failures when the existing fullPackTest system property is set. The property enables diagnostic hooks only. The fixture contains 64 jars.

```powershell
ssh bc1 'cd /home/tester/npc-pr7/compat && runuser -u tester -- env JAVA_TOOL_OPTIONS=-Dautisnautics_npc.fullPackTest=true bash run.sh 21'
ssh bc1 'cd /home/tester/npc-pr7/compat && runuser -u tester -- env JAVA_TOOL_OPTIONS=-Dautisnautics_npc.fullPackTest=true bash run.sh 25'
```

Check the printed runtime, JUnit totals and each run's server.log. Search for `NPC_TEST_PASSED teamcheckpoint`, `NPC_TEST_FAILED`, `GAME TESTS COMPLETE` and the required-test summary. Some tests return success early when optional content is absent. A green count alone does not demonstrate coverage of every mod.

## Refresh from Chimera

Use JDK 21 and a fresh destination on a leased blade with the existing tester harness, accepted server EULA, NeoForge 21.1.265 libraries, system Java 21 and harness Java 25. Never distribute the archive or the test jar.

```powershell
$env:JAVA_HOME = 'C:/Program Files/Zulu/zulu-21'
.\gradlew.bat -I tools/blade.gradle bladeClasspath test
python tools/npc-blade.py 'U:\Games-NVME\Prism Launcher\instances'
$dest = '/home/tester/npc-' + (git rev-parse --short HEAD) + '-' + (Get-Date -Format yyyyMMddHHmmss)
ssh bc1 "runuser -u tester -- mkdir $dest"
scp build/npc-blade.zip "bc1:$dest/"
ssh bc1 "cd $dest && runuser -u tester -- python3 -m zipfile -e npc-blade.zip ."
```

Substitute the new directory in the reuse commands. The archive embeds the current NPC build, test classes, JUnit dependencies, the server subset of `Autisnautics NPC 1.21.1` and its Create and Sable common/server TOMLs. The staging script omits eight client-side jars and the installed NPC jar. Only six named extras come from Chimera's Autisnautics 1.21 mods directory. Massive Turbines needs its dedicated-side fix. Sophisticated Backpacks and Core provide packed inventory, Immersive Engineering provides jerrycans, and Applied Energistics 2 with GuideME supplies the fluix ingredients.

The only pack recipe added is the superheated Shadow Steel mix from Chimera's `kubejs/server_scripts/recipes/autis_mechanisms.js`. The staging helper checks the inputs and emits an equivalent Create recipe under the scratch KubeJS data directory. No pack scripts or bridge code are copied. Headless logs can still include unrelated optional recipe and loot-table errors, a Flight Control mixin warning and missing Curios slots.

## Why the test jar differs

The base Gradle server lacks Sable's SubLevel class. The lightweight instance supplies Sable 2.0.6, Create 6.0.10 and Aeronautics 1.3.2. Create's Registrate throws on unused callbacks in the development launcher. NeoForge disables GameTest discovery in production. The scratch-only BladeGameTests mixin enables both GameTest checks when the dedicated GameTest property is set. It does not change registration lists or the regular Gradle jar. Every run starts all registered NPC tests unless an explicit NPC_RETEST environment variable is supplied for diagnosis.
