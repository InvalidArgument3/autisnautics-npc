# Headless integration report

Log file `multi5.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 26 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Multiplayer checks

The final targeted run used the staged NeoForge pack on Java 21 with NPC_SETTLEMENT_TEST=true. The local ChatGPT-authenticated Codex bridge chose project 0, the only outstanding stock target. Workers produced a crafting table. The visitor exchange, reputation, private scripted reply, pause and registry save/load ran on the GameTest server. An additional standalone call through the built jar returned a valid say action mentioning iron for a visitor asking about an iron contract. A separate request through the final jar turned a personal instruction to stay put into the expected stay action.

The personal relay test simulates replies on the server. It covers a wrong owner, replay, malformed data, a controller switch and disabled server spending. It does not exercise a connected graphical client. The 158 passing unit tests include a parallel burst of 16,384 requests across 64 owners under global and per-owner rate limits. This measures admission control only. No public player load, browser authorization or GUI rendering was tested.

## Passing GameTests

- livelearning
- livedevelop
- orderarrives
- practicefight
- checksjsonorders
- quarrytrial
- strangerswordsdonothing
- settlementcycle
- interruptsgatheringthenresumes
- learnandshare
- personaltickets
- rejectstaleplan
- staffsearch
- monitorrollback
- protectedwildcard
- teamreject
- teaminterrupt
- failedgatherasksonce
- trainerresume
- practicejourney
- workshoptrial
- programrecovery
- ownerleavingdoesnoharm
- pooldelivery
- teamcheckpoint
- ownerteleport
