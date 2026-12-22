# Headless integration report

Log file `npc-dev3.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 26 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Runtime development

The staged server-compatible Autisnautics pack ran the development, Astra and NPC regression checks. The isolated trials below ran in a second offline GameTest process. They are separate from the 26 outer checks.

* Astra generated a program that reads inventory into wood, checks for at least four oak planks, and crafts a crafting table. Both trial NPCs achieved a net gain of one table. The original worker's four planks remained untouched until replay. The server installed the program and the original worker crafted a table after inference was disabled.
* The recovery fixture read a barrel's slot count, joined parallel waits and observations, handled an intentionally failed check and retained the measured value in saved bot data.
* The monitoring fixture exercised version rollback and a cancelled repair with a controlled model reply. The slower replacement comparison was covered by unit tests. The full live-model development test exercised initial promotion.
* Two standalone extension runner tests also passed, including a reviewed Java source change and rejection of unapproved paths and invalid output. No generated JVM code was installed into Minecraft. The runtime tests did not cover every modded machine, fluid transfer, or an actual dedicated multiplayer deployment.

### Model output and result

```text
NPC_DEVELOP_CANDIDATE {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},"steps":[{"action":"sense","source":"stock","item":"minecraft:oak_planks","var":"wood"},{"action":"if","var":"wood","op":"ge","value":4,"then":[{"action":"craft","item":"minecraft:crafting_table","count":1}]}]}
NPC_DEVELOP_STATUS Promoted table after two trials. Mean cost 9.5. Ready to run.
NPC_DEVELOP_REPLAY earned one table after promotion
```

### Selected checks

- localmodelplan
- orderarrives
- emberteam
- checksjsonorders
- strangerswordsdonothing
- blockedport
- learnandshare
- runtimedevelopment
- rejectstaleplan
- staffsearch
- monitorrollback
- optionalchannels
- protectedwildcard
- teamreject
- nearbytaggedwood
- teaminterrupt
- modecommandandservicedown
- failedgatherasksonce
- trainerresume
- programrecovery
- samefailingordertwicethennomore
- ownerleavingdoesnoharm
- pooldelivery
- recipesurplus
- teamcheckpoint
- ownerteleport
