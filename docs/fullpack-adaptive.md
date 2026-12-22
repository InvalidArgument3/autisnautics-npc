# Headless integration report

Log file `npc-run9.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 17 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Adaptive behavior

The final build passed 135 unit tests. The 17 selected GameTests ran in the staged server-compatible subset of the Autisnautics Prism instance.

* With `NPC_EMBER_TEST=true`, `localmodelplan` requested an actual plan from OpenRouter with `meta/muse-ember-1.1`. The NPC walked to the requested position and crafted one crafting table from four planks. A prior build also passed using local Qwen.
* `learnandshare` used controlled model replies for failure feedback, revision, repeat success, persistence, same-owner sharing and replay.
* `recipesurplus` started with six sticks and requested three additional sticks. One recipe produced four. The bot stopped with ten and recorded one surplus.
* This suite does not exercise team scheduling in PR #7, live multiplayer, publishing or the client UI.

### Selected tests

- rejectstaleplan
- staffsearch
- localmodelplan
- optionalchannels
- protectedwildcard
- orderarrives
- nearbytaggedwood
- modecommandandservicedown
- failedgatherasksonce
- checksjsonorders
- trainerresume
- strangerswordsdonothing
- samefailingordertwicethennomore
- ownerleavingdoesnoharm
- learnandshare
- recipesurplus
- ownerteleport

### Separate Java generation trial

With a specific method signature, a public Create API excerpt and instructions for the test fixture, Muse Ember 1.1 wrote a reflective speed sensor and a GameTest. Its generated files passed the offline sandbox build, unit tests, `idleshaft`, `orderarrives` and a patch applicability check. This was a stopped shaft test only. The proposed sensor is separate from the installed jar. An independent deterministic endpoint fixture also passed the sandbox tests.
