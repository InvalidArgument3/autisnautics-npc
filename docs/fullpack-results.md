# Building deployed Create schematics

The [previous build](fullpack-schematics.sha256) passed 132 unit tests and [218 targeted checks](fullpack-schematics.md). See [earlier results](fullpack-fan-zones-history.md).

The [pattern schematic build](fullpack-patterns.sha256) passed [three focused schematic tests](fullpack-patterns.md).

The [coin storage build](fullpack-numismatics.sha256) passed 132 unit tests and [three storage checks](fullpack-numismatics.md).

The [vendor purchase build](fullpack-vendor.sha256) passed 132 unit tests and [four purchase and storage checks](fullpack-vendor.md).

The [vendor sale build](fullpack-sale.sha256) passed 132 unit tests and [five trade and storage checks](fullpack-sale.md).

The [banking build](fullpack-bank.sha256) passed 132 unit tests and [six banking, trade and storage checks](fullpack-bank.md).

The [turtle cargo build](fullpack-turtles.sha256) passed 132 unit tests and [ten cargo, banking and trade checks](fullpack-turtles.md).

The [printer build](fullpack-printer.sha256) passed 132 unit tests and [eleven printer, cargo, banking and trade checks](fullpack-printer.md).

The [disk drive build](fullpack-disks.sha256) passed 132 unit tests and [twelve disk, printer, cargo, banking and trade checks](fullpack-disks.md).

The [solid keg build](fullpack-keg.sha256) passed 132 unit tests and [fifteen fermentation, disk, printer, cargo, banking and trade checks](fullpack-keg.md).

The [water fermentation build](fullpack-drinks.sha256) passed 132 unit tests and [eighteen fermentation, disk, printer, cargo, banking and trade checks](fullpack-drinks.md).

The [liquid fermentation build](fullpack-bases.sha256) passed 132 unit tests and [22 fermentation, disk, printer, cargo, banking and trade checks](fullpack-bases.md).

The [Sable boarding build](fullpack-boarding.sha256) passed 132 unit tests and [13 headless checks](fullpack-boarding.md) covering paged accessories, mixed ores, Sable boarding, teleportation, owner filtering, recall and schematic prerequisites.

The [search radius build](fullpack-radius.sha256) passed 132 unit tests and [9 headless checks](fullpack-radius.md) including a loaded target at 512 blocks and a compass-guided sand trip to the search boundary.

The [staff and gathering build](fullpack-issues.sha256) passed 132 unit tests and [20 headless checks](fullpack-issues.md) covering optional networking, staff selection and supplies, protected wildcard gathering, nearby wood, ores, schematics, harnesses and exploration.

The [autonomous trainer build](fullpack-autonomous.sha256) passed 132 unit tests and [56 headless checks](fullpack-autonomous.md) covering autonomous training, trading, evolution, EVs, ability items, team optimization, mounts, travel and other NPC regressions.

The [adaptive build](fullpack-adaptive.sha256) passed 135 unit tests and [17 headless checks](fullpack-adaptive.md) including an OpenRouter Muse Ember 1.1 plan executed by a bot.

The [team build](fullpack-teams.sha256) passed 141 unit tests and [21 headless checks](fullpack-teams.md) including shared targets from Muse Ember 1.1, worker interruption and registry checkpointing.

The [pooling build](fullpack-pool.sha256) passed 142 unit tests and [23 headless checks](fullpack-pool.md) including a real Ember team request, material sharing and partial delivery to a nearly full barrel.

The [Astra build](fullpack-astra.sha256) passed 142 unit tests and [23 headless checks](fullpack-astra.md) with the local [Astra adapter](astra.md).

The [initial development build](fullpack-development.sha256) passed 145 unit tests and [26 headless checks](fullpack-development.md) including Astra program generation, two isolated trials and live replay without another inference call.

The [scenes build](fullpack-scenes.sha256) passed 148 unit tests and [28 headless checks](fullpack-scenes.md), including quarry gathering, powered pressing and a live Astra development cycle.

The [live skills build](fullpack-live.sha256) passed 151 unit tests and [18 headless checks](fullpack-live.md) including same-world skill development and revision with a scripted planner.

The [autonomous tactics build](fullpack-autonomy.sha256) passed 153 unit tests and [33 headless checks](fullpack-autonomy.md) including same-world tactic comparisons and an Astra storage recommendation.

The [autonomous settlement build](fullpack-multiplayer.sha256) passed 158 unit tests and [26 multiplayer and regression checks](fullpack-multiplayer.md) with a live Codex project decision. See the [setup guide](multiplayer.md).

The [account bridge build](fullpack-accounts.sha256) passed 160 unit tests and PortableMC offline verification. The [account bridges](multiplayer.md#personal-account-bridges-on-linux) used simulated CLI responses and signed-out checks with Gemini CLI 0.71.1 and Grok Build 2.0.25. Browser approval, authenticated inference and the client UI were not exercised.

The [direct chat build](fullpack-chat.sha256) passed 162 unit tests and PortableMC offline verification. The built jar recognized an existing ChatGPT login, listed cached Codex models and passed a live direct chat follow-up and separate NPC stay order. No graphical client or new browser login was tested.

The [installed build](fullpack-jar.sha256) passed 165 unit tests and six targeted NeoForge GameTests with ChTR, Sable and Create. A live Astra handoff placed Mara in the gather order for 16 andesite. A simulated planner handled a global mention once. The tests covered dispatch, ownership, disconnect, stale replies and service availability. They did not check client rendering or mining completion.
