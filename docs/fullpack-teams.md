# Headless integration report

Log file `npc-team1.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 21 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Shared goals

This run used the staged Autisnautics server pack and PR #7 at `0e77a1f`. All 141 unit tests also passed.

* Ember returned `{"action":"teamacquire","item":"minecraft:stick","count":16,"batch":8}` in one model request. The two inventories went from 3 and 0 sticks to 11 and 8 respectively.
* With the exact command each NPC reserved eight sticks. After a manual order interrupted the first NPC the other produced all 16 with zero model requests.
* Controlled responses verified cancellation on a new order, fractional count rejection and LLM mode checks. The checkpoint test exercised in-memory registry reloading and sleep.
* The live single-bot planning test still passed. No client or public server was used.

## Selected checks

- rejectstaleplan
- staffsearch
- localmodelplan
- optionalchannels
- protectedwildcard
- teamreject
- orderarrives
- emberteam
- nearbytaggedwood
- teaminterrupt
- modecommandandservicedown
- failedgatherasksonce
- checksjsonorders
- trainerresume
- strangerswordsdonothing
- samefailingordertwicethennomore
- ownerleavingdoesnoharm
- learnandshare
- recipesurplus
- teamcheckpoint
- ownerteleport
