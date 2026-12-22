# Headless integration report

Log file `npc-labs2.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 28 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Trial scenes

The staged Autisnautics GameTest server ran all 28 selected tests. One worker turned an iron ingot into a Create iron sheet in the workshop. Another gathered an oak log in the quarry. The heated mixer was present but these checks did not run a mixing recipe.

Astra generated the table program below. The prepared read-only build ran two additional workshop trials on a separate GameTest server. They produced one table each at costs of 11 and 9. The original worker retained four planks through promotion and earned one table with the planner disconnected. The trial process ran for about two minutes on this host. Running both pack servers together left less than 1 GiB of available RAM at one point.

## Model output and result

```text
NPC_DEVELOP_CANDIDATE {"action":"plan","skill":"table","goal":{"item":"minecraft:crafting_table","count":1},"steps":[{"action":"sense","source":"stock","item":"minecraft:oak_planks","var":"wood"},{"action":"if","var":"wood","op":"ge","value":4,"then":[{"action":"craft","item":"minecraft:crafting_table","count":1}]}]}
NPC_DEVELOP_STATUS Promoted table after two trials. Mean cost 10.0. Ready to run.
NPC_DEVELOP_REPLAY earned one table after promotion
```

## Selected checks

- localmodelplan
- orderarrives
- emberteam
- checksjsonorders
- quarrytrial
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
- workshoptrial
- programrecovery
- samefailingordertwicethennomore
- ownerleavingdoesnoharm
- pooldelivery
- recipesurplus
- teamcheckpoint
- ownerteleport

## Separate service checks

All four Python checks passed with NPC_QUARRY_TEST enabled. Both quarry bots earned one log, at costs of 68 and 66, but the worker rejected the candidate because the required wait was in an untaken branch. These two additional trials did not call a model. The other checks covered extension isolation, source reload and exclusion of fixture-only tests from generic Java patch evaluation.
