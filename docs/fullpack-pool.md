# Headless integration report

Log file `npc-pool1.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 23 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Shared materials and delivery

The staged Autisnautics server pack ran 23 selected GameTests. The build also passed 142 unit tests with no skips, including delivery accounting across a simulated checkpoint and worker sleep.

* `pooldelivery` used one live Muse Ember 1.1 request. Worker A started with eight planks and three sticks. Worker B started empty six blocks away, approached A, received four planks and replanned. Each crafted eight sticks. The barrel received sixteen sticks. A retained its original three and neither worker had planks remaining.
* `blockedport` used the exact command with zero model calls. Only two sticks fit. The barrel went from 62 to 64 and the worker retained six. The team recorded six undelivered.
* These tests used vanilla barrels and ordinary inventory stacks. They did not exercise every modded endpoint, backpack type or a live multiplayer restart.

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
- pooldelivery
- blockedport
- learnandshare
- recipesurplus
- teamcheckpoint
- ownerteleport
