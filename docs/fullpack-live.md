# Headless integration report

Log file `npc-live-verified.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 18 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Same-world learning

The staged pack used a deterministic planner stub. These checks exercised live program execution, scoring and promotion in a single server session. They did not call a hosted model or deploy to multiplayer.

* A new skill waited for two owner requests and produced two crafting tables from eight planks with the planner disconnected after proposal.
* A worker produced four tables from sixteen planks. Two baseline jobs triggered one revision. The original stayed verified through job three. Job four promoted the faster plan. Rollback restored the original.
* Separate unit checks covered candidate retention across save and load, rejection of slower and failed candidates, disabling the feature and validation of nested actions.

## Selected checks
- rejectstaleplan
- monitorrollback
- localmodelplan
- livelearning
- protectedwildcard
- livedevelop
- orderarrives
- teaminterrupt
- failedgatherasksonce
- checksjsonorders
- quarrytrial
- strangerswordsdonothing
- workshoptrial
- programrecovery
- ownerleavingdoesnoharm
- learnandshare
- recipesurplus
- teamcheckpoint
