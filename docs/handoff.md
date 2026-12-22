# Handoff: what is left to build, task by task

For whoever works on this next, with no memory of how it got here. Phases 0 to 3 of the [roadmap](architecture.md#8-roadmap) and the scaling work (worker threads, cheaper bodies, remote brains) are done. This file plans the rest. The design decisions are made; follow them unless the code proves one wrong, and then write down why.

**How to use it.** Take the first task in the suggested order whose dependencies are done. Read sections 1 to 3 once, then only your task. Do one task per session: build it, test it, document it, commit it. Do not start the next thing "while you are there".

Contents: [1 Getting started](#1-getting-started) · [2 Rules](#2-rules-that-break-things-if-ignored) · [3 Task list](#3-task-list) · [4 Combat](#4-combat) · [5 Formations and groups](#5-formations-and-groups) · [6 Building](#6-building) · [7 LLM mode](#7-llm-mode) · [8 Small jobs](#8-small-jobs-textures-remote-test) · [9 Stretch](#9-stretch) · [10 Known limits](#10-known-limits) · [11 Owner decisions](#11-decisions-only-the-owner-can-make) · [12 Mod API facts](#12-mod-api-facts)

---

## 1. Getting started

Java 21. All paths below are relative to `src/main/java/dev/autisnautics/npc/` unless they start with `src/` or `docs/`.

| To do this | Run this (bash, repo root) |
|---|---|
| Unit tests (no Minecraft) | `./gradlew test --rerun` |
| In-world tests | `rm -rf run/world; ./gradlew runGameTestServer` |
| Build the jar | `./gradlew jar` → `build/libs/autisnautics-npc-0.2.0.jar` |
| Try it by hand | `./gradlew runClient` |

A good gametest run ends with `All N required tests passed`. Never use `-x test`. If Java says "insufficient memory", add `-Dorg.gradle.jvmargs=-Xmx900M`.

**Testing with other mods.** Put their jars in `run/mods/` (ignored by git) and run the gametests as usual; a production NeoForge jar loads in the dev run. Coordinates are in [section 12](#12-mod-api-facts). Empty `run/mods/` afterwards. Two tests (`followsTheOwnerUpALedge`, `comesDownToTheOwnerInsteadOfBridging`) always fail while Iron's Spellbooks is installed, because it sends a packet to vanilla's mock player. That is not our bug: run everything once without mods, and expect exactly those two to fail with it.

**What to read first** (about 20 minutes): `docs/architecture.md` sections 1, 2, 3b and 7; `ai/BotBrain.java`; `ai/Order.java`; `ai/Hauler.java` (the simplest complete skill: go there, click with waits, report); the first 100 lines of `gametest/NpcGameTests.java` (helpers).

**How the pieces fit**

```
command / staff / (LLM) --> Order (plain data) --> BotBrain.accept --> saved in BotRecord
every tick: BotBrain.tick --> breathe, else eat, else fight (Combat), else the order's skill
skill --> Navigator (moves the body), Miner, Clicks --> the same server calls a client's packets make
Navigator --> PathService --> worker thread or remote brain --> answer next tick or later
```

**Recipe: a new order type.**

1. `Order.Type`, a static factory, `describe()`; `standing()` if it is an errand; a null check in `load`.
2. A skill class with `reset()` and `tick(Order)`, modelled on `Hauler`. Create it in the `BotBrain` constructor, reset it in `accept` and `onWake`, call it in the `switch` of `tick`.
3. `command/NpcCommands`: a literal using `botArg()` and `order(c, b -> ...)`.
4. `item/CommandStaffItem.Mode` and the `switch` in `order` (the mode is saved by name, so adding one is safe).
5. Language keys in `src/main/resources/assets/autisnautics_npc/lang/en_us.json`: `autisnautics_npc.order.<x>`, `autisnautics_npc.msg.<x>`, `autisnautics_npc.staff.mode.<x>`.
6. A gametest.

**Recipe: support for another mod.**

1. `build.gradle`: `compileOnly("maven.modrinth:<slug>:<version id>") { transitive = false }`, plus the libraries its classes extend.
2. `src/main/resources/META-INF/neoforge.mods.toml`: an optional dependency, copied from `curios`.
3. One class `compat/<Mod>.java`, the only one that names the mod's classes.
4. `Compat.init()`: `if (loaded("<modid>")) enable("<Name>", <Mod>::init);`
5. Every call into the mod goes through `Compat.attempt("<Name>", fallback, () -> ...)`. Copy the shape of `compat/CuriosSlots.java`. Everything must still work with the mod absent.

**Recipe: a gametest that needs a mod.** Put it in a new class `gametest/<Mod>Tests.java`, registered in `NpcMod.gameTests` only if `ModList.get().isLoaded("<modid>")`. Otherwise the class fails to load without the mod.

**Commits.** Small, message `feat:`, `fix:` or `docs:`. Update `docs/architecture.md` in the same commit as the behaviour. The repository is public: no machine names, addresses, local paths, logs, jars or quotes from private talks.

---

## 2. Rules that break things if ignored

1. **Threads.** The level, entities, inventories and config are touched on the server thread only. The packages `think`, `path` and `remote` must not import any `net.minecraft` or `net.neoforged` class: they also run in a process without Minecraft, and one such import crashes it. After touching them, check that `java -jar build/libs/autisnautics-npc-0.2.0.jar` still prints its usage. The server thread never waits for a worker, a socket or a web service: no `join`, `get()`, `sleep` or blocking `take`. Results go into a queue that `BotManager.tick` empties.
2. **Snapshots.** Workers see immutable copies (`think/Section`), which may be old. Whatever comes back is checked against the live world before it is acted on (`predicate.test(level.getBlockState(pos))`, see `act` in `ai/Gatherer`). Never hand a worker a `BlockState`, `Level` or `BotPlayer`. A new property of blocks that a search needs is a new bit in `think/Kinds`, filled in by `ai/Snapshots`; if it changes the messages, raise the protocol version in `remote/`.
3. **Claims.** Ask `compat/Protection` (`canBreak`, `canPlace`, `canUse`, `canAttack`) before every act, and act through the calls a client's packets make (`bot.gameMode.useItemOn`, `bot.gameMode.useItem`, `bot.attack`, `menu.clicked`), because claim mods listen there. Never change the world with `level.setBlock` on a bot's behalf. The one exception is spelled out in task B4.
4. **Ship frames.** A position may be in a Sable ship's own coordinates, millions of blocks away. Before measuring between a block and an entity: `Ships.toWorld(level, pos)`. Positions stored in an order: `Ships.nativePos(e)` or `Ships.nativeBlock(e)`. A `Target` takes native positions. `pos.distSqr(bot.blockPosition())` is wrong on a ship.
5. **Body detail.** With no real player within 64 blocks a bot is "far": it looks for items and pushes entities every 4th tick only, and if it also idles, its whole tick, brain and attack cooldown included, runs every 4th tick. `brain.fighting()`, being hurt, riding, swimming and using an item switch it back to full. A new activity that needs every tick must make `BotBrain.idle()` false. Never count ticks by how often your code was called; compare `bot.tickCount`. Gametests have no real player near, so an idle bot in a test is a far bot and its sword recharges at a quarter of the speed. Call `NpcConfig.FAR_IDLE_INTERVAL.set(1)` in such a test and set it back to 4 at the end (`idleBotWakesUpForItemsAndEnemies` fails otherwise).
6. **One driver.** In a tick exactly one behaviour sets `bot.xxa`, `bot.zza`, jump, sneak and sprint. `BotBrain.tick` clears them first. Do not set inputs from events, commands or other classes.
7. **The main hand is shared.** Eating, digging and fighting all call `InventoryHelper.select`. Anything that takes several ticks with an item in hand (drawing a bow, reloading) must report `busy()` so nothing else selects (task C1).
8. **Saved data.** `Order.load` and `BotRecord.load` must accept data from older versions: check `contains`, use a default, never throw.
9. **Cost.** Nothing that runs every tick may allocate lists or scan entities for every bot. Scans run every 10 ticks. Hundreds of bots is the goal; `/npc stats` shows time per part.
10. **Licences.** This mod is GPL-3.0-or-later. Iron's Arms & Artifice, Iron's Spellbooks and Better Combat are *all rights reserved*, Simply Swords has its own licence, Cobblemon is MPL-2.0: call their public methods, copy no code, no assets, no data files, and commit no jars. Ancient Warfare 2 code is GPL-3.0 and may be ported with a credit in the file header. Do not decompile Warhost. Baritone is LGPL: ideas only.

---

## 3. Task list

Rating: **cheap** = fine for a small model that follows the text. **strong** = needs a stronger model, for the reason given.

| # | Task | Needs | Rating |
|---|---|---|---|
| **C1** | Ways of fighting behind one interface | – | cheap: moves code, behaviour stays |
| **C2** | Aim maths and clear-shot check | C1 | cheap: formulas are given |
| **C3** | Bows and crossbows | C2 | cheap |
| **C4** | Shields | C1 | cheap |
| **C5** | Guns (Iron's Arms & Artifice) | C3 | cheap: calls tested |
| **C6** | Better Combat swings | C1 | strong: timing and hit shape must be judged by eye with a client |
| **C7** | Simply Swords abilities | C1 | cheap: call tested |
| **C8** | Attack spells (Iron's Spellbooks) | C2 | cheap: calls tested |
| **C9** | Healing and protective spells | C8 | cheap |
| **F1** | Formation shapes | – | cheap: pure geometry |
| **F2** | Groups | – | cheap |
| **F3** | Follow in formation | F1 | strong: movement feel, ships, narrow places |
| **B1** | Read `.aws` templates | – | cheap |
| **B2** | Old block names to 1.21 | B1 | cheap: the game does it, tested |
| **B3** | Turn a template into a build list | B2 | cheap |
| **B4** | The build order: a bot builds | B3 | strong: navigation, scaffolding and repair interact |
| **B5** | Material list and fetching | B4 | cheap |
| **B6** | Bundled hut presets | B4 | cheap |
| **L1** | Orders from checked JSON | – | cheap |
| **L2** | The web client and budget | L1 | strong: secrets, threads, untrusted text |
| **L3** | Talking to a bot | L2 | cheap |
| **L4** | Ask when stuck | L3 | cheap |
| **T1** | Item textures | – | cheap |
| **R1** | Remote brain between two computers | hardware | cheap: run and write down |
| **S1** | Bots hand things to each other | – | cheap |
| **S2** | Radial command wheel | F2 | strong: first client code, needs eyes |
| **S3** | Cobblemon battles | – | strong: Kotlin API, asynchronous |
| **S4** | Cobblemon catching and training | S3 | strong, same reason |

Suggested order: C1 C2 C3 C4 C5 C8 C9 C7 C6, F1 F2 F3, T1, B1 to B6, L1 to L4, S1, the rest. R1 whenever two free computers are at hand.

---

## 4. Combat

Today `ai/Combat.java` chooses the target (`findThreat`, `isThreat`), walks to it and swings the best melee weapon. Keep target choice as it is.

### C1. Ways of fighting behind one interface

**Goal.** `Combat` picks one of several `Weapon`s for the target; melee becomes the first. Nothing a player can see changes.

**Start from** `ai/Combat.java` (`tick`, `reset`), `ai/BotBrain.java` (`tick`, `eating`, `accept`, `onWake`, `onDeath`), `ai/InventoryHelper.java` (`bestWeapon`, `select`).

**Design.** New package `ai/weapon`. Make public what it needs.

```java
/** One way to fight. Server thread only; every bot has its own. */
public interface Weapon {
    /** Slot (0-35) to hold, or -1 if this cannot be used on that target now. Called often: cheap, no changes. */
    int slot(LivingEntity target, double dist, boolean visible);
    /** Higher wins among those with a slot. Melee: 10. */
    double score(LivingEntity target, double dist, boolean visible);
    /** One tick of using it; its slot is already in the hand. Sets all inputs, moving included. */
    void tick(LivingEntity target, double dist, boolean visible);
    /** In the middle of something (drawing, reloading, casting): do not switch, do not eat. */
    default boolean busy() { return false; }
    /** Let go of everything. Must be safe to call at any time, also twice. */
    default void stop() {}
}
```

- `ai/weapon/Melee`: the body of today's `Combat.tick`, with `waitingCrit` and `critWait`. `slot` is `InventoryHelper.bestWeapon(bot)`, or the selected slot if that is -1, so bare hands still work. `bestWeapon` looks through 36 slots and their attributes, as today once a tick: remember the answer for the same `bot.tickCount`, so that asking twice in a tick costs nothing. Melee never returns -1. Its constructor takes `(BotPlayer, Navigator, Combat)`.
- `Combat` gets `List<Weapon> weapons`, `Weapon current`, `int chooseAt`. `tick(target)`: compute `dist` and `visible` once. If `current == null`, or `!current.busy()` and (`bot.tickCount >= chooseAt` or `current.slot(...) < 0`), choose the best score, call `stop()` on the old one if it changes, set `chooseAt = bot.tickCount + 10`. The current weapon gets +3, so that it does not flap. Then, unless `busy()`, ask for the slot and `select` it if it is not selected; then `current.tick(...)`.
- `Combat.approach(LivingEntity, boolean visible, double dist)`: today's "not in reach" branch (run at it, or path with `repathCooldown`), used by all weapons. It uses nothing of melee: `Melee.tick` sets its own `waitingCrit = false` before calling it, and `Melee.stop()` sets `waitingCrit = false` and `critWait = 0`.
- `Combat.reset()` calls `stop()` and sets `current = null`. Add `Combat.rest()`, called by `BotBrain.tick` when `target == null`: returns at once if `current == null`, else `reset()`. Add `Combat.busy()`: `current != null && current.busy()`.
- In `BotBrain.eating()`, before everything else: `if (combat.busy()) { if (bot.getHealth() > 8) return false; combat.reset(); }`. The `reset` must come there and not later: the next line leaves the method while any item is in use, so a bot with a drawn bow would never eat.
- `BotBrain.onDeath` calls `combat.reset()`.

**Do not touch** `isThreat`, both `findThreat`s, or the jump timing for critical hits.

**Edge cases.** The target changes every few ticks (no `stop` needed, same weapon). The weapon breaks or is taken away in the give/take screen: `slot` changes or becomes -1. The bot dies while busy.

**Tests.** The existing `killsZombieWithSword`, `defendsTheOwnersParty` and `idleBotWakesUpForItemsAndEnemies` must pass unchanged. New gametest `fightsWithBareHands`: no items, one zombie with 4 health, dead within 600 ticks (copy `killsZombieWithSword`).

**Done when** all gametests pass, `Combat.java` contains no call to `bot.attack`, and `docs/architecture.md` section 2 names the interface.

### C2. Aim maths and clear-shot check

**Goal.** One tested place that says where to aim and whether a friend is in the way.

**Design.** `ai/weapon/Ballistics.java`, no Minecraft classes:

```java
/** Direction (unit vector) to launch at so a projectile meets the target, or null if it cannot. Units: blocks and ticks. */
public static double[] aim(double dx, double dy, double dz, double vx, double vy, double vz, double speed, double gravity, double drag)
```

`d` is target minus muzzle, `v` the target's movement per tick, `drag` the factor per tick (arrows 0.99; 1 = none).

- Distance flown in `t` ticks: `S(t) = speed * (1 - drag^t) / (1 - drag)`, or `speed * t` for drag 1.
- Fall in `t` ticks: `F(t) = gravity * (t - (1 - drag^t) / (1 - drag)) / (1 - drag)`, or `gravity * t * (t - 1) / 2` for drag 1 (a projectile moves first and is pulled down afterwards).
- Start with `t = |d| / speed`. Repeat 6 times: `a = d + v * t + (0, F(t), 0)`, then solve `S(t) = |a|`: `t = ln(1 - |a| * (1 - drag) / speed) / ln(drag)`, or `|a| / speed` for drag 1. If the argument of the first `ln` is ≤ 0, or `t > 100`, return null.
- Result: `a / |a|`. For a target on the ground pass `vy = 0`.

`Combat.clearShot(LivingEntity target, Vec3 from, Vec3 to)`: false if `level.clip(new ClipContext(from, to, COLLIDER, NONE, bot))` hits a block, or if the line crosses the box (inflated by 0.4, `AABB.clip`) of any living entity other than the bot and the target that is *not* a threat (`!isThreat(e, owner)`; the owner from `BotManager.get().onlineOwner(bot.record)`). Get candidates once with `level.getEntitiesOfClass(LivingEntity.class, new AABB(from, to).inflate(1))`. Call it right before a shot, not every tick.

`Combat.keepDistance(LivingEntity target, double min, double max, boolean visible, double dist)`: farther than `max` or not visible → `approach`. Nearer than `min` → back off: face the target, `bot.zza = -1`, but only if `Ships.under(bot) == null` and the cell one block behind the bot has a solid floor at the same level or one lower and no fluid; otherwise stand still. "Behind" is opposite to the target, seen from the bot. In between: `nav.stop()` and stand still. When a weapon finds `clearShot` false it calls `Combat.sidestep()`, which only sets `sidestepUntil = bot.tickCount + 10` and swaps the side, and does nothing while one is under way. `keepDistance` carries it out: while `bot.tickCount < sidestepUntil` it sets `bot.xxa = ±0.7`, with the same floor check for the cell on that side.

**Tests.** `src/test/java/dev/autisnautics/npc/ai/weapon/BallisticsTest.java`: simulate tick by tick (`pos += v; v *= drag; v.y -= gravity`) and assert that the projectile passes within 0.5 blocks of the target for distances 5, 15, 30, 45 at speed 3, gravity 0.05, drag 0.99; the same with a target walking sideways at 0.2 per tick; heights ±10; null when out of reach (speed 0.5, 60 blocks); drag 1 and gravity 0 gives the straight line; drag 1 and gravity 0.05 hits as well.

**Done when** those tests pass. No behaviour changes yet.

### C3. Bows and crossbows

**Goal.** A bot with a bow or crossbow and arrows shoots what is far, and takes its sword when the enemy is close.

**Design.** `ai/weapon/Bow.java implements Weapon`.

- `slot`: first slot (0-35) with a `BowItem` or `CrossbowItem`, not `InventoryHelper.nearlyBroken`, and `!bot.getProjectile(stack).isEmpty()` (a charged crossbow, `CrossbowItem.isCharged(stack)`, needs no arrow). -1 if none. Keep the answer for the same `tickCount`.
- `score`: 20 if visible and `dist` is 6 to 40; 12 if visible and 4 to 6; otherwise 0. With a score of 0 melee wins and walks closer.
- Bow: `combat.keepDistance(target, 8, 30, visible, dist)`, then aim with speed 3.0, gravity 0.05, drag 0.99 from the eyes to the target's middle, and `Look.at(bot, eye.x + a[0] * 10, eye.y + a[1] * 10, eye.z + a[2] * 10)`. Not using an item → `bot.gameMode.useItem(bot, bot.serverLevel(), stack, InteractionHand.MAIN_HAND)`. Using it for `bot.getTicksUsingItem() >= 20`, and `clearShot` → `bot.releaseUsingItem()`.
- Crossbow: not charged → `useItem` once, then when `getTicksUsingItem() >= CrossbowItem.getChargeDuration(stack, bot)` → `releaseUsingItem()`, which loads it. Charged and clear → aim (speed 3.15), then `useItem`, which shoots.
- `busy()`: `bot.isUsingItem()` and `bot.getUseItem()` is a `BowItem` or a `CrossbowItem`: drawing the one, loading the other. `stop()`: if so, `bot.stopUsingItem()` (does not shoot).

Tested with a bot: a bow at full draw by exactly these calls used 8 arrows in 180 ticks and did 43 damage at 9 blocks; the arrows came from the main inventory. The crossbow calls compile but have not been run.

**Edge cases.** Arrows run out (slot -1 → melee). Multishot fires sideways: fine. Endermen teleport away from arrows: if the target is an `EnderMan`, score 0. If 5 shots in a row do nothing (remember the target's id and its health at each shot, and compare at the next; a new target or less health starts the count again), score 0 for 100 ticks, so a target behind glass does not take all arrows.

**Tests.** Gametests: `shootsWithABow` (a zombie at 12 blocks behind a pit 3 deep and the full width of the lane; bow and 16 arrows; it dies, the bot has lost no health); `shootsWithACrossbow`; `takesTheSwordWhenClose` (bow, sword, zombie at 3 blocks: the sword is in the hand within 40 ticks); `doesNotShootThroughAFriend` (a second bot of the same owner stands between in a corridor 1 wide: no arrow is used in 100 ticks).

**Done when** they pass and `docs/architecture.md` lists bows.

### C4. Shields

**Goal.** A bot with a shield blocks between its own blows and against arrows.

**Design.** `ai/Shield.java`, owned by `Combat`, not a `Weapon` (it goes with melee).

- Have one: offhand `stack.canPerformAction(ItemAbilities.SHIELD_BLOCK)` (`net.neoforged.neoforge.common.ItemAbilities`). If the offhand is empty and the inventory holds a shield, move it there. Never replace another offhand item.
- Raise with `bot.gameMode.useItem(bot, bot.serverLevel(), bot.getOffhandItem(), InteractionHand.OFF_HAND)` when `!bot.isUsingItem()`, `!bot.getCooldowns().isOnCooldown(shield.getItem())`, and one of: melee is current, the target is within 4 blocks and `bot.getAttackStrengthScale(0.5f) < 0.5`; or the target is a `RangedAttackMob` farther than 4 and visible; or the target is a creeper with `getSwellDir() > 0`.
- Lower with `bot.releaseUsingItem()` as soon as the charge is ≥ 0.9 and the target is in melee reach. A shield protects only after 5 ticks of use. With a fast weapon (full charge in under 10 ticks) do not bother.
- Call it from `Melee.tick`: while raised, no jump for a critical hit, keep facing the target (blocking works to the front only), walk at `zza * 0.2`.

Tested with a bot: while `bot.isBlocking()` was true a 6-damage hit from the front did nothing; lowered, the same hit took 6.

**Edge cases.** An axe disables it for 100 ticks (the cooldown check). Two-handed Better Combat weapons: skip if `WeaponAttributes.isTwoHanded()` once C6 exists. A nearly broken shield: do not raise.

**Tests.** `blocksWithAShield`: two bots side by side, a wall between, each with a sword against a vindicator with 100 health, one with a shield; after 300 ticks that one has lost less than half as much health. `raisesTheShieldAgainstArrows`: a skeleton at 12 blocks, a pit between, the bot under a `stay` order: `isBlocking()` is seen within 200 ticks.

**Done when** they pass.

### C5. Guns

**Goal.** Bots use guns of Iron's Arms & Artifice (mod id `irons_artifice`): aim, fire, reload, keep distance.

**Design.** `compat/Guns.java` (all mod calls), `ai/weapon/Gun.java` (behaviour, no mod classes), joined by a small interface in `ai/weapon`:

```java
public interface GunApi { // Gun.api is null when the mod is missing: then Gun.slot is always -1
    boolean isGun(ItemStack s);
    boolean loaded(ItemStack s);                // !GunItem.getMagazine(s).isEmpty()
    boolean reloading(ItemStack s);             // GunItem.isReloading(s)
    boolean waiting(BotPlayer b, ItemStack s);  // FireDelayState.isActive(b, s)
    int bullets(BotPlayer b);                   // GunplayManager.countBullets(b)
    void reload(BotPlayer b, ItemStack s);      // GunplayManager.attemptStartReload(b, s)
    boolean fire(BotPlayer b, Vec3 dir);        // GunplayManager.tryFire(b, dir) == FireOutcome.FIRED
    double speed(BotPlayer b, ItemStack s);     // compose(b, gun.getGun(), s).value(ShotComponents.BULLET_SPEED)
    double gravity(BotPlayer b, ItemStack s);   // ... ShotComponents.GRAVITY
}
```

- `slot`: a gun that is loaded or reloading, or any gun if `bullets > 0`.
- `score`: 25 if visible and 4 to 48 blocks away, else 0.
- `tick`: `keepDistance(target, 8, 32, visible, dist)`. Reloading or waiting → only move and aim. Empty → `reload`. Otherwise aim with `Ballistics` (drag 1: the bullets' real drag is unknown), `Look.at`, `clearShot`, `fire`. No reloading outside of fights in this task.
- `busy()`: reloading. The gun must stay in the main hand or the reload stops.

Tested with a bot (1.1.1, blackpowder revolver): it fires every 9 to 10 ticks, 10 damage a hit, reloads 6 in about 40 ticks and takes 6 `irons_artifice:bullet` from the inventory. `FireOutcome`: FIRED, INVALID_SHOOTER, NO_GUN, FIRE_DELAY_ACTIVE, RELOADING, EMPTY_MAGAZINE, EVENT_CANCELLED. Three shots through a bot of the same owner did not hurt it and hit the cow behind; whether that always holds is **unknown**, so keep `clearShot`.

**Edge cases.** Some guns break blocks (`ShotComponents.BREAKS_BLOCKS`, name seen in the jar, how to read it unknown); whether claims stop that is **unknown**. So if `!Protection.fullAccess(bot, chunkX, chunkZ)` for the target's chunk, score 0. Blunderbuss: use `max` 12.

**Tests.** `gametest/GunTests.java` (see the recipe in section 1): `shootsAndReloads` (a zombie with 200 health, no AI, at 12 blocks; revolver, 32 bullets; within 300 ticks its health falls by more than 80 and the bullets by at least 6); `keepsTheGunInHandWhileReloading`. Jars: irons-artifice, irons-lib, geckolib.

**Done when** both pass with the mods, and the normal run passes without them.

### C6. Better Combat swings

**Goal.** With Better Combat (mod id `bettercombat`) installed, bots swing its combos: sweeping hits, proper cooldown, animation visible to others. Until then bots use vanilla hits, which work.

**Why strong.** The client normally does the wind-up and hit shape; we have to rebuild both from the weapon's data, and only someone looking at a running client can tell whether the animation fits.

**Design.** `compat/Swings.java` and `ai/weapon/Combo.java`, score 11 (so it replaces `Melee`), same slot as melee. If `PlayerAttackHelper.getCurrentAttack(bot, 0)` is null for the weapon in the hand, remember its item as "plain" and return -1 for it, so `Melee` takes over.

1. Ready when `bot.getAttackStrengthScale(0.5f) >= 0.95` and the nearest point of the target's box is within `PlayerAttackHelper.getRangeForItem(bot, hand.itemStack())` of the eyes.
2. `hand = PlayerAttackHelper.getCurrentAttack(bot, combo)`. Wind-up: `round(hand.upswingRate() * PlayerAttackHelper.getAttackCooldownTicksCapped(bot))` ticks (iron sword: 0.25 × 12.5 = 3).
3. At the start broadcast `ServerNetwork.handleAttackAnimation(new Packets.AttackAnimation(bot.getId(), AnimatedHand.from(hand.isOffHand(), twoHanded), hand.attack().animation(), length, upswing, range, upswingTicks, particles), bot.server, bot)`. The types are int, AnimatedHand, String, float, float, float, int, SwingParticles. What the three floats mean is inferred, not confirmed; *read* the mod's public source to find out.
4. After the wind-up collect targets: living entities in range, within `attack().angle()` of the look direction (half on each side; an angle of 0 means only the one straight ahead), in line of sight, each passing `isThreat` or being the ordered target. Nearest first.
5. `ServerNetwork.handleAttackRequest(new Packets.C2S_AttackRequest(combo, false, bot.getInventory().selected, target, targets), bot.server, bot, bot.connection)`; `combo++`; back to 0 after 30 ticks without an attack.

Tested with a bot: step 5 with an iron sword did 6 damage each for combos 0 to 5 at 20 ticks apart, going through three animations. Steps 3 and 4 are untested.

**Edge cases.** Never include owners, friends or tame animals in `targets`; do not count on the server to filter them. Respect `CombatFlags.isAttackDisabled(bot)`. No jump for critical hits here.

**Tests.** `gametest/SwingTests.java`: `sweepsTwoZombies`, `sparesTheSheepBesideTheZombie`. Jars: better-combat, playeranimator, cloth-config. Then a client next to a fighting bot, with a screen recording.

**Done when** the tests pass and someone has watched the swing from another player's client.

### C7. Simply Swords abilities

**Goal.** Bots trigger the ability of a unique sword (mod id `simplyswords`) in a fight.

**Design.** `compat/SwordAbilities.java`, called from the top of `Melee.tick` (and `Combo.tick` once it exists), at most once every 20 ticks, when the target is within 5 blocks and visible:

- It applies if the main hand item is an instance of `net.sweenus.simplyswords.item.UniqueWeaponItem` or `UniqueSwordItem`, `AwakeningApi.isAbilityUnlocked(stack)`, and `!bot.getCooldowns().isOnCooldown(item)`.
- Trigger: `net.sweenus.simplyswords.world.PlayerWeaponAbilityManager.handleInput(bot, InteractionHand.MAIN_HAND, true)`.
- If `bot.isUsingItem()` afterwards, the ability is a held one: hold for `min(stack.getUseDuration(bot), 60)` ticks, keep facing the target, then `handleInput(bot, InteractionHand.MAIN_HAND, false)`. Meanwhile `busy()` is true.
- If neither a cooldown nor use has started, remember the item and do not try again for 200 ticks.

**Do not** right-click (`gameMode.useItem`): that returns FAIL for nearly all of them; abilities have their own input. Tested on all 57 unique swords, fully awakened, target 2 blocks away: 21 worked through both `handleInput` and the public `SimplySwordsAPI.tryActivateWeaponAbility`; `handleInput` also worked for held ones (`stormbringer`, `emberblade`, `thunderbrand`, `dawnquiver`) and for `icewhisper`, `whisperwind`, `ribboncleaver`, `wraithfang`. The rest did nothing and gave no error. Why is **unknown**.

**Tests.** `gametest/SwordAbilityTests.java`: a bot with `AwakeningApi.initializeFullyAwakened(new ItemStack(item simplyswords:storms_edge))` fights a zombie with 200 health: the item goes on cooldown within 100 ticks. With one not awakened: no error, normal hits. Jars: simply-swords, architectury, fzzy-config, kotlin-for-forge 5.x, simply-tooltips.

**Done when** both pass.

### C8. Attack spells

**Goal.** A bot with an Iron's Spellbooks spell book, or an item with a spell on it, casts attack spells (mod id `irons_spellbooks`).

**Design.** `compat/Spells.java` (calls) and `ai/weapon/Caster.java` (behaviour), joined by an interface as in C5.

- Which spells: tags on the spell registry, so packs can change them. Files: `src/main/resources/data/autisnautics_npc/tags/irons_spellbooks/spells/<name>.json` with entries `{"id": "irons_spellbooks:firebolt", "required": false}`. This path is tested; `tags/spells/` is not read. In code: `TagKey.create(SpellRegistry.SPELL_REGISTRY_KEY, ResourceLocation.fromNamespaceAndPath("autisnautics_npc", "<name>"))`, looked up with `level.registryAccess().registryOrThrow(SpellRegistry.SPELL_REGISTRY_KEY).getTag(tag)`. Read once per reload into a set of ids (from `BotManager.reloaded`, and on first use).

| Tag | Range | Spells |
|---|---|---|
| `attack_far` | 4–24 | firebolt, icicle, magic_missile, magic_arrow, fireball, wither_skull, guiding_bolt, lightning_lance, ball_lightning, acid_orb, poison_arrow, fire_arrow, snowball, blood_slash, blood_needles, ray_of_frost, chain_lightning, sunbeam, eldritch_blast |
| `attack_near` | 0–6 | fire_breath, cone_of_cold, electrocute, poison_breath, dragon_breath, flaming_strike, divine_smite, ray_of_siphoning, shockwave, fang_strike, fang_swirl |

  The sorting is by name and cast type; only magic_missile, fireball, fire_breath and ray_of_frost were cast. Take out what turns out to break blocks. Left out on purpose: teleports, summons, anything that hits everything around (black_hole, earthquake, raise_hell, starfall, blizzard, lob_creeper, chain_creeper), and whatever is not listed.
- What can be cast now: `new SpellSelectionManager(bot).getAllSpells()`; each has `spellData.getSpell()`, `spellData.getLevel()`, `slot`, `globalIndex`. Not on cooldown: `!MagicData.getPlayerMagicData(bot).getPlayerCooldowns().isOnCooldown(spell)`. Mana: `getMana() >= spell.getManaCost(level)`. Build the list at most every 10 ticks and only with a target. A worn spell book (`slot` = `spellbook`) works with anything in the hand; a spell on a sword (`mainhand`) needs the sword in the hand.
- `slot`: the selected slot for a worn book; the item's slot for one with a spell on it (`ISpellContainer.isSpellContainer(stack)`). `score`: 22 if any can be cast in its range and line of sight, else 0.
- Cast: `nav.stop()`, `Look.at` the target's middle **first** (the spell goes where the bot looks), `clearShot`, then `Utils.serverSideInitiateQuickCast(bot, globalIndex)`. False means refused: skip that spell for 40 ticks.
- While `isCasting()`: stand still, keep looking at the target, `busy()` is true. If the target dies or is out of sight for 20 ticks: `Utils.serverSideCancelCast(bot)`. `stop()` does that too, if casting.
- Choice: the one with the highest mana cost in range, so cheap ones fill the gaps.

Tested with a bot (3.16.3): magic_missile (instant), fireball (cast for 40 ticks, then a hit), fire_breath (100 ticks, damage all along), from a worn book and from a sword with a spell. A new bot starts with almost no mana and gains roughly 1 every 4 ticks; the maximum is above 100. Cooldowns are in ticks.

**Edge cases.** Being hit may interrupt long casts (**unknown** how often): fine, it tries again. Spells switched off in the mod's config should be refused by the call.

**Tests.** `gametest/SpellTests.java`: `castsFromABook` (zombie at 10 blocks behind a pit, netherite spell book put on with `Wearables.equip(bot, s -> s.is(book))`, firebolt, `MagicData.setMana(100)`); `doesNotCastThroughAFriend`. To fill a book: `var m = ISpellContainer.getOrCreate(stack).mutableCopy(); m.addSpell(spell, 1, false); ISpellContainer.set(stack, m.toImmutable());`. Jars: irons-spells-n-spellbooks, irons-lib, geckolib, playeranimator, curios.

**Done when** they pass, and the normal run passes without the mod.

### C9. Healing and protective spells

**Goal.** Bots heal themselves and their owner's party, and protect themselves, with spells.

**Design.** `ai/Support.java` using C8's interface. In `BotBrain.tick`, between breathing and eating: `if (support.tick()) return;`. It looks for something to do every 20 ticks and returns true while casting.

| Tag | When | Spells |
|---|---|---|
| `heal_self` | own health < 60 % | heal, greater_heal |
| `heal_others` | owner or party member (`Teams.party(bot)`) within 8 blocks below 60 %, in sight; look at them first | blessing_of_life, healing_circle, cloud_of_regeneration |
| `protect` | a threat within 12 and own health < 80 % | shield, oakskin, fortify, evasion |

Whom each `heal_others` spell reaches is **unknown**: test each with a hurt second bot and leave out those that do not work. Never cast `sacrifice`, `raise_dead` or summons.

**Tests.** `healsItself`: a bot at 6 health with `heal` in its book and no food is above 10 within 200 ticks. `healsTheParty`: a second bot as the hurt party member, put in the party the way `defendsTheOwnersParty` does.

**Done when** they pass.

---

## 5. Formations and groups

### F1. Formation shapes

**Goal.** Move and guard orders for several bots place them in a chosen shape, facing a direction, each on real ground.

**Start from** `item/CommandStaffItem.java`, method `formation` (square spiral, spacing 2) and its callers in `order`.

**Design.** `ai/Formation.java`:

```java
public enum Formation { BLOCK, LINE, COLUMN, WEDGE, CIRCLE;
    /** Offsets {right, back} for n bots, the leader first, spacing 2. No Minecraft classes. */
    public int[][] offsets(int n) }
```

BLOCK: today's spiral. LINE: 0, 2, -2, 4, -4 … to the sides, 9 to a rank, the next rank 2 behind. COLUMN: two wide, going back. WEDGE: leader in front, then pairs, each 2 further out and 2 further back. CIRCLE: radius `max(2, ceil(n * 2 / 6.28))`, evenly spaced, rounded, duplicates moved to the next free cell.

`Formations.ground(Level, BlockPos)`: the nearest height within 4 up or down with a solid floor and two free blocks, else null. `List<BlockPos> Formations.place(Level, BlockPos center, Direction facing, Formation f, int n)`: turn the offsets by the facing, apply `ground`; a null spot takes the next offset beyond `n`. Give spots to bots nearest first (greedy), so they do not cross. If `center` is on a ship, do the whole computation in the ship's coordinates and take the facing from the player's look turned into the ship's frame.

The player's choice is stored in the staff's custom data as `shape` (string), next to `mode`. New staff mode `FORMATION`: a click cycles the shape. Command `/npc formation <bot|all> <shape> [pos]` gives `goTo` orders, around the player if there is no position.

**Tests.** Unit test: for each shape and n = 1 to 40, n different cells; the first is {0, 0} (not for CIRCLE). Gametest `linesUp`: 4 bots, LINE, each within 1.3 of its own spot. With BLOCK the staff behaves as before.

**Done when** they pass and the staff's tooltip shows the shape.

### F2. Groups

**Goal.** Groups 1 to 9, so that orders go to "group 2" without clicking each bot.

**Design.** `int group` in `bot/BotRecord` (0 = none; saved as `group` if not 0). A bot is in one group at most.

- `/npc group <bot|all> <0-9>` sets it. `NpcCommands.resolve` understands `g1` to `g9` wherever it takes `all`; suggestions show those in use. No name can clash: names have at least 3 letters (`BotManager.validateNewName`). In `resolve` the test for `g1` to `g9` stands beside the one for `all`, under the same `!single`, and takes only bots the caller may command, as `all` does.
- Staff mode `GROUP`: right-click a bot of yours: it joins the group shown. Right-click anything else: the number goes up by one and the members of that group become the selection. The number is in the stack's custom data (`group`), next to the selection that is already there (`selected`, see `write` in `item/CommandStaffItem`): making a group the selection means writing its members' ids to `selected`. `GROUP` gives no order: treat it where `CLEAR_SELECTION` is treated, and return null for it in the `switch` that makes orders.
- `/npc list` shows the group.

**Edge cases.** An order to an empty group says so. A member that is dead or not spawned is passed over, as with `all`.

**Tests.** Gametest `groupsTakeOrders`: 3 bots, two in group 1; run `npc stay g1` through `server.getCommands().performPrefixedCommand(owner.createCommandSourceStack().withPermission(2), ...)`, with the mock player as `owner` (like `all`, a group is the caller's own, so the console has none); the third still follows. `BotRecord.load(record.save())` keeps the group.

**Done when** it passes and `docs/architecture.md` section 4 lists it.

### F3. Follow in formation

**Goal.** Bots that follow keep their place behind the owner instead of crowding.

**Why strong.** It has to look right while walking, in tunnels, on stairs and on moving ships, and one bad constant makes bots jitter.

**Design.** `BotRecord.formation` (shape) and `place` (index), set by `/npc formation <bots> <shape> follow`. In `BotBrain.follow`: if a shape is set, the goal is the owner's native position plus the offset of the bot's place, turned by a *heading*: the direction in which the owner last walked 2 blocks, not where they look. Recompute when the owner has moved more than 2 blocks. If `Formations.ground` finds nothing there, or the path fails, use today's behaviour for 100 ticks. The front row is 3 behind the owner. Start moving at more than 3 from the spot, stop within 1.

**Tests.** Gametest: the mock owner walks 12 blocks; 3 bots in COLUMN end within 2 of their spots; through a door 1 wide all still arrive. Plus a look with a client.

**Done when** both hold and the existing follow tests pass with no shape set.

---

## 6. Building

Templates come from Ancient Warfare 2's `.aws` text format (GPL-3.0, repository `P3pp3rF1y/AncientWarfare2`, branch `1.12.x`). Neither its code nor any template is in this repository: clone that one beside it (`git clone --depth 1 -b 1.12.x https://github.com/P3pp3rF1y/AncientWarfare2`), and never commit from it. The templates are the `.aws` files under its `src/main/resources`. Code to consult, under `src/main/java/net/shadowmage/ancientwarfare/structure/template/`: `load/TemplateParser.java`, `StructureTemplate.java`, `build/StructureBuilder.java`, `build/StructureBB.java`. Credit it in the header of files that follow it. New package `build/`. B1 to B3 never touch a level.

**The format** (from the parser and 39 real files, versions 2.6 to 2.11):

```
# comment
header:
version=2.11
name=Hut
size=5,4,5            x,y,z
offset=2,1,4          where the clicked block is
:endheader
validation: ... :endvalidation          skip
layer: 0                                or "layer: 3-5" for several equal layers
1,1,1,1,1                               one row per z, entries by x
1|3,0,2                                 id|count = repeated within the row
3x1|5                                   the whole row 3 times
:endlayer
rule:
plugin=vanillaBlocks
number=1                                the id used in the layers; 0 = nothing
data:
JSON:{blockState:{blockName:"minecraft:stone",properties:{variant:"stone"}}}
:enddata
:endrule
entity: ... :endentity                  skip
```

Cell (x, y, z) has index `y * sizeX * sizeZ + z * sizeX + x`.

### B1. Read `.aws` templates

**Design.** `build/Template.java`: `record Template(String name, int sx, int sy, int sz, int ox, int oy, int oz, short[] cells, Map<Integer, Rule> rules)` and `record Rule(String plugin, String data)`. `build/AwsReader.read(BufferedReader)` throws `IOException` with the line number on anything wrong. Limits: 128 per side, 500,000 cells, 2,000 rules, 4 MB of text. Unknown sections are skipped to their `:end…` line. Cells of unknown rules stay, and are reported by B2. Compare with `TemplateParser.java` before you call it done: the summary above may miss a rare form.

**Tests.** Unit tests (`src/test/java/.../build/AwsReaderTest.java`) with small texts written by you: every feature shown above, Windows line ends, a row too short or too long (error naming the line), a `size` that does not match the layers (fewer or more layers than its y, rows than its z, or entries than its x: an error each; a layer that is absent is empty).

**Done when** they pass. Try 20 real files from the Ancient Warfare repository by hand; do not commit them.

### B2. Old block names to 1.21

**Goal.** `build/LegacyStates.convert(String data) -> BlockState or null`.

**Design.** The game's own data fixer does it. No table needed:

```java
CompoundTag rule = TagParser.parseTag(json);               // what follows "JSON:"
CompoundTag old = rule.getCompound("blockState"), t = new CompoundTag();
t.putString("Name", old.getString("blockName"));
if (old.contains("properties")) t.put("Properties", old.getCompound("properties"));
Tag now = DataFixers.getDataFixer().update(References.BLOCK_STATE, new Dynamic<>(NbtOps.INSTANCE, (Tag) t), 1343,
    SharedConstants.getCurrentVersion().getDataVersion().getVersion()).getValue();
BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), (CompoundTag) now);
```

Tested on the 493 different `minecraft:` states of those 39 templates: 476 came out with every property kept. The other 17:

- 16 are leaves: the block is right, but old properties remain in the tag. That does no harm; set `persistent=true` on all leaves.
- `minecraft:skull`: the result is named `%%FILTER_ME%%`, and `readBlockState` throws on the `%`. Check for `%` first; return null.

Also return null for a block of another mod that is not installed (the result is air though the name was not air), and for names starting with `ancientwarfare`. Beds: the colour is in `bedColor` (0-15) beside `blockState`; swap it in with `DyeColor.byId`. Plugins to accept: `vanillaBlocks`, `blockTile`, `doors`, `bed`, `vine`, `inventory` (contents dropped). `fluid` and all others: null. Convert each rule once. Report "n kinds of block left out: …".

**Tests.** Gametest (it needs registries): stone with a variant, `double_wooden_slab`, `stained_hardened_clay` silver → light gray terracotta, stairs with a facing, oak leaves → persistent, skull → null.

**Done when** they pass.

### B3. Turn a template into a build list

**Design.** `build/BuildPlan.of(Template, Map<Integer, BlockState> byRule, BlockPos clicked, Direction facing) -> List<Cell>` with `record Cell(BlockPos pos, BlockState state)`.

- World position: `c1 = clicked.relative(facing.getCounterClockWise(), ox).relative(facing, oz).above(-oy)`; cell = `c1.relative(facing.getClockWise(), x).relative(facing, -z).above(y)`.
- Turn the state with `state.rotate(Rotation)`: NORTH = NONE, EAST = CLOCKWISE_90, SOUTH = CLOCKWISE_180, WEST = COUNTERCLOCKWISE_90.
- Leave out air, the upper half of doors and tall plants (`DOUBLE_BLOCK_HALF` = UPPER) and the head of beds: placing the other half makes them.
- Order: pass 1, blocks that hold themselves (full cubes, stairs, slabs, fences), by layer upwards; pass 2, the rest (torches, doors, ladders, vines, carpets, beds), by layer upwards. Within a layer: rows along z, every second one backwards.
- `Map<Item, Integer> materials()`: `state.getBlock().asItem()`; double slabs count 2. Blocks without an item are left out and reported.

**Tests.** Gametest class without a world: a 2×2×3 template with one stair, in all four directions, positions and facing as worked out by hand; a door gives one cell.

**Done when** they pass.

### B4. The build order

**Goal.** `/npc build <bot> <name> [pos] [facing]`: the bot builds the template from what it carries, as a player would.

**Why strong.** The bot's own walls block it, the path finder may dig through fresh work or leave scaffold in it, and saving, restart and shortage all meet here.

**Design.** `Order.Type.BUILD`: `pos` = clicked block, `blocks` = template name, `count` = facing (2D index). `ai/Builder.java`, modelled on `Hauler`.

- Templates are read off the server thread, the way `craft/CraftPlanning` plans, from `config/autisnautics_npc/buildings/*.aws`, then from the jar's `data/autisnautics_npc/npc_buildings/`. The name must match `[a-z0-9_-]+`. Never build a file path from anything else.
- Before starting: every cell's chunk is loaded and `Protection.canPlace` holds; no block entity inside the box; not on a ship (`Ships.at(level, pos) == null`) for now. Say how many of what is missing; with less than 80 % of it, do not start.
- No saved position: walk the list from the start and take the first cell whose block is not yet right. A cursor in memory speeds this up. That makes restarts, griefing and interruptions work by themselves.
- A cell holds something else: replaceable → place over it; ground or plants that `Protection.canBreak` allows and that are not in `NpcTags.NEVER_BREAK` → dig with `Miner`; otherwise skip the cell and report it at the end.
- Reach: `nav.moveTo(Target.near(Vec3.atCenterOf(cell), 4.0), cell.asLong())`. If the bot's own box touches the cell, step away first.
- Place: hold the item, find a neighbour with a solid face, `Clicks.use(bot, neighbour, face)`. One block every 4 ticks. No neighbour: put the cell off until the rest of its layer is done; if still none, place a scaffold block beneath and note it.
- Direction: after placing, if the block is right but the state differs, correct it with `level.setBlock(cell, wanted, 3)`. **This is the one allowed direct change**: only after the bot itself placed that block in that cell in the same tick, only for the same block.
- Digging through its own work: add `boolean mayBreak = true` to `Navigator`, used in `submit` as `NpcConfig.ALLOW_BREAKING.get() && mayBreak`. The builder sets it false while building and true in `reset()`. A cell that cannot be reached without breaking is put off; after all others, allow breaking once; walking the list again repairs the hole.
- Scaffold: record every block the navigator places for PILLAR and BRIDGE (a callback in `Navigator`). At the end take back those that are not part of the plan, top first, with `Gatherer.takeBack`.

**Tests.** Gametest `buildsAHut`: a 5×4×5 hut with a door, stairs as roof and a torch, all material given; every cell of the plan right and no stray scaffold within 3 blocks, within 6000 ticks. `goesOnAfterARestart`: sleep and wake in the middle, as `craftOrderSurvivesRestart` does. `leavesClaimedLandAlone`, with a fake `Protection.Rules`.

**Done when** they pass.

### B5. Material list and fetching

**Goal.** A bot short of material gets it with the skills it has.

**Design.** `/npc build … dry` lists materials: have and missing. When something is missing, the builder gives itself a craft order for the missing item with the largest count (`Order.craft(item, n, pos, radius, buildOrder)`; `resume` brings the build back), one item at a time, at most 64 each. If that ends without the item, finish with the list of what is missing. Remember items that could not be had (a transient list on the order), or it loops.

**Tests.** `gathersForTheHut`: the hut of B4 in oak planks, a small forest (the `wilderness` helper), no material given.

**Done when** it passes.

### B6. Bundled hut presets

**Goal.** Three small buildings made by us: `hut` (5×5, door, bed, torch), `watchtower` (5×5, 10 high, ladder), `wall` (9 long, 4 high). "Build shelter" = `hut`.

**Design.** Write the `.aws` files by hand, in 1.12 block names (B2 converts them). Only things a bot can craft from wood, cobblestone and wool. No templates from Ancient Warfare 2 unless the owner decides so ([section 11](#11-decisions-only-the-owner-can-make)).

**Tests.** A gametest loads each, converts it with nothing left out, and compares the counted material with fixed numbers.

**Done when** it passes, and a picture of each was looked at.

---

## 7. LLM mode

A language model turns what a player says into the same `Order`s as everyone else gives. It never moves a bot, runs a command or sees code. Off by default.

**Reference for this work:** [Mindcraft](https://github.com/mindcraft-bots/mindcraft) — an open-source framework for LLM-driven Minecraft bots. Useful for prompt/context layout, the task loop, and how to turn model intent into validated game actions; read it before implementing L1–L4. (See also the Mindcraft CE fork noted in `docs/cognito-report.md`.) See [Mineflayer reference](mineflayer-reference.md) for lessons, client/server limits and gaps mapped to our code.

### L1. Orders from checked JSON

**Design.** `llm/OrderReader.read(JsonObject, BotPlayer, ServerPlayer asker) -> Result(Order order, String error)`.

```json
{"action": "gather", "block": "#minecraft:logs", "count": 20, "radius": 24}
```

Actions: `follow`, `stay`, `come`, `goto` {x,y,z}, `guard` {radius}, `attack` {entity_type}, `gather` {block,count,radius}, `craft` {item,count}, `deposit` and `withdraw` {x,y,z,item,count}, `say` {text}, `none`. Anything else is an error. Checks: block and item ids exist (`Gatherer.parse`, `BuiltInRegistries.ITEM`); count 0 to 2304; radius 1 to 48; positions within 128 blocks of the bot and loaded; `attack` takes an entity *type* and picks the nearest that is a threat or an untamed animal, **never a player**; the asker owns the bot. `say` is cut to 200 characters and sent as plain text (`Component.literal`). The error is one short English sentence, since it goes back to the model.

**Tests.** Gametest with a table of good and bad inputs, at least: unknown action, unknown block, negative count, a position 10,000 away, a player as target, missing fields, wrong types, a text of 5,000 characters.

**Done when** they pass. No network in this task.

### L2. The web client and budget

**Why strong.** Keys, money, threads and untrusted text. Have it reviewed.

**Design.** Interface `llm/LlmClient`: `CompletableFuture<JsonObject> ask(Request)`; `llm/AnthropicClient` with the JDK's `HttpClient` and gson. No new dependency.

- Server config `[llm]`: `enabled = false`, `url`, `model`, `maxTokensPerDay = 200000`, `maxRequestsPerMinute = 20`, `perPlayerPerMinute = 4`. The key is in `config/autisnautics_npc-llm.key` or the environment variable `NPC_LLM_KEY`, never in the TOML (server configs are sent to clients), a log or an error message. See `ai/RemoteBrains` for how the brain secret's file is read.
- Request (Messages API; check the current documentation first): POST `/v1/messages`, headers `x-api-key` and `anthropic-version`; a fixed `system` text; one tool `give_order` with the schema of L1; `tool_choice` forcing that tool; `max_tokens` 300. Default model `claude-haiku-5-5`.
- Sent: the bot's name, its order, position, health, its inventory counted by item, names of block types nearby, the last 6 messages with this player. Not sent: other players' names, UUIDs, addresses, claims.
- Threads: `HttpClient` has its own. The result goes into a `ConcurrentLinkedQueue` that `BotManager.tick` empties, where L1 checks it against the world as it is *then*. Timeout 15 s; one retry on 429 and 5xx after the time asked for. One open request per bot.
- What players type is data. A hostile text can at worst give the sender's *own* bot a legal order.

**Tests.** Unit tests against a local `com.sun.net.httpserver.HttpServer`: a good answer, 401 (switches off with one log line), 429 then good, garbage, a 10 MB answer (cut off at 1 MB), no answer (timeout), budget used up. One test that the key is in no log line or exception text. No real service in tests.

**Done when** they pass and, with `enabled = false`, no request is ever made and no thread started.

### L3. Talking to a bot

**Design.** `/npc ask <bot> <text>`, and chat that starts with `@<bot name>` (`ServerChatEvent`; do not cancel it). Only the owner's words count. The bot says what it understood (`describe()`), then does it. `/npc mode <bot> script|llm` is saved in `BotRecord`; `script` is the default and ignores chat. With the service down: "I can't think right now, use commands."

**Tests.** Gametest with a fake `LlmClient`: the order arrives; a stranger's words do nothing; the owner leaving before the answer does no harm.

**Done when** they pass.

### L4. Ask when stuck

**Design.** `BotBrain.finish` gets a second form with a flag for failure; use it at the calls in `Gatherer`, `Crafter` and `Hauler` that report one. In LLM mode, send the order and the report, and accept one new order. At most 2 in a row without success, and one per minute per bot. Never for `ATTACK`.

**Tests.** Fake client: a failed gather leads to one question and the new order; a client that always answers with the same failing order is asked twice, then no more.

**Done when** they pass.

---

## 8. Small jobs: textures, remote test

### T1. Item textures

**Goal.** Our own 16×16 icons instead of vanilla's blaze rod and paper.

**Design.** `src/main/resources/assets/autisnautics_npc/textures/item/command_staff.png` and `hire_contract.png`. Point `layer0` in `src/main/resources/assets/autisnautics_npc/models/item/*.json` at `autisnautics_npc:item/<name>`; keep the parents (`handheld`, `generated`). Staff: diagonal dark wooden shaft from bottom left, brass ring, teal gem top right. Contract: parchment with three ink lines and a red wax seal bottom right. At most 12 colours each, transparent background, a darker outline 1 pixel wide. Draw them from a text grid with a short script; do not commit the script. No pixels from other packs or mods.

**Done when** `runClient` shows both in the inventory and in the hand, there is no "missing texture" line in the log, and an enlarged picture was looked at.

### R1. Remote brain between two computers

**Goal.** The numbers that are still missing: what a brain on a second computer does for the server, and what it costs on the network. Setup: [remote-brains.md](remote-brains.md).

**State.** Connecting, thinking, refusing a wrong secret, taking over when a brain is killed, and a second brain joining were all tested with both processes on *one* computer. That proves the function only. No timing from such a run counts.

**Steps.** Same world, seed, bots and waypoints for each run; 200, 400 and 800 bots; 60 s to settle, 180 s to measure; `/npc stats json` at both ends of the measured time.

1. `workerThreads` at its default, no brain.
2. `workerThreads = 1`, no brain.
3. `workerThreads = 1`, one brain on computer B.
4. The same with two brains, on B and C, if there is a C.
5. Run 3 at 400 bots with the brain killed after 90 s and started again after 150 s.

Write down per run: mean and 95th percentile tick time, searches per second, mean wait per search, share of trips that arrive, processor use of the server and of the brain, bytes per second each way (`/sys/class/net/<if>/statistics`), fallbacks and rejected answers.

**Expected**, so that a surprise is noticed: hardly any change in tick time, because the worker threads use only about two thirds of one core at 800 bots. A brain pays off only where the server has no spare cores.

**Done when** the table is in `docs/remote-brains.md` and its advice fits the numbers.

---

## 9. Stretch

### S1. Bots hand things to each other

**Design.** `Order.give(UUID to, String item, int count, Order resume)`, `/npc give <bot> <to> <item> [count]`. Walk within 3 blocks of the receiver (a player, or a bot of the same owner). For a bot: `to.getInventory().add(stack)` and keep what does not fit. For a real player: look at them and `bot.drop(stack, false)`. Each stack leaves and arrives in the same tick, so nothing is doubled or lost. Model: `Hauler`.

**Tests.** `handsOver`: 20 of 30 ingots arrive, the sum stays 30; receiver full; receiver gone on the way.

**Done when** they pass.

### S2. Radial command wheel

**Design.** The mod's first client code: package `client/`, entry point `@Mod(value = NpcMod.MODID, dist = Dist.CLIENT)`. A key (default `R`, only while holding the staff) opens a `Screen` that draws the `Mode` values in a ring; letting go sends a payload with the mode's number and the hand (`RegisterPayloadHandlersEvent`, `playToServer`). The server checks that the player holds the staff and that the number is in range, then writes the mode. Nothing under `client/` may be named from common code: start a dedicated server to prove it.

**Done when** a dedicated server starts, the wheel sets each mode, and pictures at two GUI scales were looked at.

### S3. Cobblemon battles

**Design.** `compat/Cobble.java`, mod id `cobblemon` (1.8.4). Needs `compileOnly "org.jetbrains.kotlin:kotlin-stdlib:2.0.21"`. Start: `BattleBuilder.INSTANCE.pve(bot, pokemonEntity)`. A player's side waits for choices from the client, so the bot must answer itself. Every 10 ticks: `BattleRegistry.getBattleByParticipatingPlayer(bot)`; for its actor (`isForPlayer(bot)`) with `getMustChoose()`: one answer for each active Pokémon from `new StrongBattleAI(3).choose(active, battle, actor.getSide(), moveset, forceSwitch)`, all together in `actor.setActionResponses(list)`. The moveset comes from `actor.getRequest().getActive()` (may be null: a forced switch).

These calls compile against 1.8.4; **none has been run with a bot**. Unknown: whether a battle starts for a player without a client, what `choose` wants on a forced switch, when the battle counts as over.

**First step**: a gametest with a bot whose party holds one Pokémon against a wild one, logging each request. Stop and report if no request arrives.

**Done when** a bot wins a battle against a level 5 wild one in a gametest.

### S4. Catching and training

After S3. Catch: weaken to below 30 %, then throw a ball (`PokeBallItem.use(level, bot, hand)` after `Look.at`; the result comes from `EmptyPokeBallEntity.getCaptureFuture()`, which must be handled on the server thread). Train: fight wild ones near a guard post, heal at 40 %. Both names were seen in the jar, not compiled. Trading Pokémon: no server-side entry point found; leave it out.

---

## 10. Known limits

Not planned. Take one on only if the owner asks.

| Limit | Where |
|---|---|
| Bots do not board ships that are fast, turning, or 2 or more blocks above the dock; a ship that flips throws them off | `ai/Navigator`, `compat/Ships` |
| They do not call lifts; a gantry's moving shaft pushes them | `compat/Contraptions` |
| No stonecutting, smithing, campfires or other mods' machines in craft plans | `craft/RecipeBook`, `craft/Planner` |
| No exploring beyond the search radius (48), no hunting, no harvesting of crops as material | `craft/Survey`, `ai/Gatherer` |
| Names of some missing Create parts in the craft report do not help | `craft/Plan` |
| A used backpack is not taken as an ingredient | `ai/Crafter` |
| Climbing out of a deep mine takes about a second a block | `path/Costs`, PILLAR in `ai/Navigator` |
| Under water a bot works one breath at a time and gives a block up after two dives; it does not use doors, potions or conduits for air, and the path finder does not know about air. Deep flooded caves still drown a bot now and then | `ai/Breath`, `MAX_DIVES` in `ai/Gatherer` |
| FTB Teams cannot mark enemies | `compat/FtbTeams` |
| Accessories' slots have no names in the give/take screen | `menu/BotInventoryMenu` |
| `/npc party join` when an officer, not the owner, invites: not tested | `compat/FtbTeams` |
| Recorded brain traffic can be read by someone who gets the secret later | `remote/Line` |
| Most of the cost of hundreds of bots is vanilla player physics and collision on the server thread. More threads or brains do not help there | `tick` in `bot/BotPlayer` |
| The far-bot savings were measured with no real player online; the cost with many players near bots was not measured | `isFar` in `bot/BotPlayer` |
| Hundreds of bots in the full mod pack were not measured | – |

---

## 11. Decisions only the owner can make

Each has a default. Build with the default; no task waits for an answer.

| Question | Default until answered | Affects |
|---|---|---|
| May bots use guns or spells that break blocks? | No | C5, C8 |
| May bots shoot at players who attacked their owner, or only hit them? | Same rule as melee: yes, if PvP is on and claims allow it | C3, C5, C8 |
| Should bots use up arrows and bullets, or keep a reserve? | Use them | C3, C5 |
| May templates from Ancient Warfare 2's pack be bundled? The code is GPL-3.0; the pack credits its builders in a separate document | No; only our own three, players can add files | B6 |
| May a bot build without material? | No | B4 |
| Which LLM service and model, who pays, what limit? | Off; Anthropic, `claude-haiku-5-5`, 200,000 tokens a day, the server owner's key | L2 |
| May what players type to a bot go to an outside service? | Only with `enabled = true`, only text addressed to a bot in LLM mode, and the bot says so once to each player | L2, L3 |
| Full mod pack load test: when, and on which machine? | Not done; ask first | – |
| Look of the two items | As described in T1 | T1 |
| May bots catch and fight with Pokémon for players? | Only for their owner, never against players | S3, S4 |

---

## 12. Mod API facts

"Run" = called with a real bot in a throwaway gametest. "Compiled" = the signature was checked by compiling against the jar. "Seen" = the name is in the jar, nothing more. All with the versions below.

**Versions and coordinates** (`maven.modrinth:<slug>:<id>`)

| Mod (mod id) | Slug | Version | Id | Needs at run time |
|---|---|---|---|---|
| Iron's Arms & Artifice (`irons_artifice`) | `irons-artifice` | 1.1.1 (1.2.0 exists, not checked) | `ttABG4v0` | irons-lib, geckolib |
| Iron's Lib | `irons-lib` | 2.3.0 | `dgH7P81J` | |
| Iron's Spellbooks (`irons_spellbooks`) | `irons-spells-n-spellbooks` | 3.16.3 (3.16.4 exists, not checked) | `slKLosTb` | irons-lib, geckolib, playeranimator, curios |
| Better Combat (`bettercombat`) | `better-combat` | 2.4.0 | `VhIOvcXP` | playeranimator, cloth-config |
| Simply Swords (`simplyswords`) | `simply-swords` | 1.70.2 | `nS0Yahr5` | architectury, fzzy-config, kotlin-for-forge 5.x, simply-tooltips |
| Cobblemon (`cobblemon`) | `cobblemon` | 1.8.4 | `xsVHrAsY` | kotlin-for-forge |
| GeckoLib | `geckolib` | 4.9.6 | `k7D9pAsm` | |
| playerAnimator | `playeranimator` | 2.0.4 | `HJZB6bmA` | |
| Cloth Config | `cloth-config` | 15.0.166 | `hKRoaPL6` | |
| Architectury | `architectury-api` | 13.0.12 | `xGfBrBzj` | |
| Fzzy Config | `fzzy-config` | 0.7.7+fix1 | `jRuOkBAG` | |
| Kotlin for Forge | `kotlin-for-forge` | 5.13.0 | `9ZlVvei8` | |
| Simply Tooltips | project id `6avVoBVB` | 0.1.5 | `Zb6dytvm` | |
| Curios | `curios` | 9.5.1 | already in `build.gradle` | |

To compile against guns or spells also add geckolib (their items implement its interfaces); for Simply Swords also architectury and fzzy-config; for Better Combat also playeranimator. All `compileOnly`, `transitive = false`. The easiest way to get a jar for `run/mods`: after a build, copy it from the Gradle cache, `~/.gradle/caches/modules-2/files-2.1/maven.modrinth/<slug>/`.

**Iron's Arms & Artifice**, package `io.redspace.irons_artifice`.
- Run: `item.GunItem` (`getGun()`; static `getMagazine(ItemStack)` with `isEmpty()`, `count()`; static `isReloading(ItemStack)`); `item.GunplayManager` static `tryFire(LivingEntity, Vec3)`, `attemptStartReload(LivingEntity, ItemStack)` → `data.ReloadResult` {FINISHED_RELOAD, STARTING_RELOAD, ALREADY_FULL, NO_AMMO}, `countBullets(Player)`; items `registry.ItemRegistry.BLACKPOWDER_REVOLVER`, `BULLET`.
- Compiled: `GunplayManager.compose(LivingEntity, GunProfile, ItemStack).value(...)` with `data.ShotComponents.BULLET_SPEED` and `GRAVITY`; `item.FireDelayState.isActive(LivingEntity, ItemStack)`.
- Seen: items FLINTLOCK_PISTOL, MUSKET, SIX_SHOOTER, CLOCKWORK_RIFLE; ShotComponents SPREAD, DAMAGE, PROJECTILE_COUNT, BREAKS_BLOCKS; event `api.GunAboutToShootEvent` (cancellable).

**Iron's Spellbooks**, package `io.redspace.ironsspellbooks`.
- Run: `api.magic.SpellSelectionManager(Player).getAllSpells()` (fields `spellData`, `slot`, `globalIndex`); `api.util.Utils.serverSideInitiateQuickCast(ServerPlayer, int)`; `api.magic.MagicData.getPlayerMagicData(LivingEntity)` (`getMana`, `setMana`, `isCasting`, `getPlayerCooldowns().isOnCooldown(AbstractSpell)`); `api.spells.AbstractSpell` (`getSpellId`, `getCastType` {INSTANT, LONG, CONTINUOUS}, `getManaCost(int)`, `getCastTime(int)`, `getSpellCooldown`, `getSchoolType`); `api.spells.ISpellContainer`; `api.registry.SpellRegistry` (`SPELL_REGISTRY_KEY`, `FIREBALL_SPELL` and so on); `registries.ItemRegistry.NETHERITE_SPELL_BOOK`.
- Compiled: `Utils.serverSideCancelCast(ServerPlayer)`.

**Better Combat**, package `net.bettercombat`.
- Run: `logic.PlayerAttackHelper.getCurrentAttack(Player, int)` → `api.AttackHand` (`attack()`, `upswingRate()`, `itemStack()`), `getAttackCooldownTicksCapped(Player)`, `getRangeForItem(Player, ItemStack)`; `network.ServerNetwork.handleAttackRequest(C2S_AttackRequest, MinecraftServer, ServerPlayer, ServerGamePacketListenerImpl)`; `network.Packets.C2S_AttackRequest(int, boolean, int, Entity, List<Entity>)`.
- Seen: `api.WeaponAttributes.Attack` (`hitbox()`, `damageMultiplier()`, `angle()`, `upswing()`, `animation()`), `Packets.AttackAnimation(...)`, `ServerNetwork.handleAttackAnimation(AttackAnimation, MinecraftServer, ServerPlayer)`, `logic.TargetHelper.getRelation(Player, Entity)`, `CombatFlags.isAttackDisabled(Player)`.

**Simply Swords**, package `net.sweenus.simplyswords`.
- Run: `world.PlayerWeaponAbilityManager.handleInput(ServerPlayer, InteractionHand, boolean pressed)`; `api.SimplySwordsAPI.canActivateWeaponAbility`, `tryActivateWeaponAbility`, `getWeaponAbilityCooldownTicks` (each takes a `WeaponAbilityContext`); `api.AwakeningApi.initializeFullyAwakened(ItemStack)`.
- Seen: `api.AwakeningApi.isAbilityUnlocked(ItemStack)`.

**Cobblemon**, package `com.cobblemon.mod.common`.
- Compiled: `util.PlayerExtensionsKt.party(ServerPlayer)`, `isInBattle(ServerPlayer)`; `battles.BattleBuilder.INSTANCE.pve(ServerPlayer, PokemonEntity)`; `battles.BattleRegistry.getBattleByParticipatingPlayer(ServerPlayer)`; `battles.ai.StrongBattleAI(int).choose(...)`; of an actor: `getMustChoose`, `getRequest`, `getActivePokemon`, `getSide`, `isForPlayer`, `setActionResponses`.

**Vanilla, with a bot.**
- Run: bow (`gameMode.useItem`, `getTicksUsingItem()`, `releaseUsingItem()`), shield in the offhand (`gameMode.useItem(..., OFF_HAND)`, `isBlocking()`).
- Compiled: `CrossbowItem.isCharged(ItemStack)`, `CrossbowItem.getChargeDuration(ItemStack, LivingEntity)`, `Player.getProjectile(ItemStack)`, `ItemStack.canPerformAction(ItemAbilities.SHIELD_BLOCK)`.
