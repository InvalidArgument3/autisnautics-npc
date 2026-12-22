# Headless integration report

Log file `npc-autonomy2.log`

| Suite | Passed | Failed |
|---|---:|---:|
| NPC | 33 | 0 |
| Other or unrecognized | 0 | 0 |

Some optional tests return successfully when their mod is absent. A passing test count does not establish that every mod feature was exercised.

## Live tactics

* A worker completed four trips. The scripted coach proposed a cautious style after trip two. The test verified the choice, completion of the comparison, request cooldown and deactivation.
* A second worker defeated four stationary zombies with no model. This exercised a complete local melee comparison. Separate regression checks covered moving enemies, skeletons, arrows, creepers and defense during work.
* A third worker deposited one log per job four times. The test used the local Astra adapter after job two and verified the trial style and final inventory. It required NPC_TACTICS_TEST=true and the Prism bridge configuration.
* Unit checks exercised promotion, rejection of failed or slower challengers, persistence and rejection of stale or malformed advice. This suite demonstrates the feedback loop. It does not measure long-term improvement across all activities or cover every third-party integration.

## Model response

    NPC_TACTICS_TEST {"action":"plan","style":"QUICK"}

## Selected checks

- followsmovingownerandstays
- defendsownerwithouthittingfriends
- livelearning
- livedevelop
- raisestheshieldagainstarrows
- orderarrives
- practicefight
- checksjsonorders
- quarrytrial
- practicework
- strangerswordsdonothing
- interruptsgatheringthenresumes
- killszombiewithsword
- ordinaryharnesscombat
- learnandshare
- rejectstaleplan
- monitorrollback
- defendspackedfishing
- protectedwildcard
- fleesanignitedcreeperwhilefightinganotherenemy
- dodgesafterarrowfromnonskeleton
- teaminterrupt
- failedgatherasksonce
- trainerresume
- practicejourney
- workshoptrial
- programrecovery
- ownerleavingdoesnoharm
- swellingcreepermakesswordbotbackaway
- recipesurplus
- walksandjumpsupsteps
- teamcheckpoint
- strafestowardskeleton
