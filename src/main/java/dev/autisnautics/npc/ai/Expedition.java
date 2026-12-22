package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.think.Job;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** Opt-in survival experiment. Dispatch ordinary orders, checking actual stock after each. */
final class Expedition {
    private final BotPlayer bot;
    private int stage, started, next;
    private final int deck = Integer.getInteger("npc.deck", 22);
    private final BlockPos goal = new BlockPos(Integer.getInteger("npc.oreX", 0),
            Integer.getInteger("npc.oreY", -37), Integer.getInteger("npc.oreZ", -5));

    private final BubbleDive dive;
    Expedition(BotPlayer bot) {
        this.bot = bot;
        dive = "dive".equals(System.getProperty("npc.expedition.mode")) ? new BubbleDive(bot) : null;
    }

    Job.Boundary deckBoundary() {
        return new Job.Boundary(-30000000, -2048, -30000000, 30000000, deck, 30000000);
    }

    Job.Boundary overhead() {
        return new Job.Boundary(-30000000, deck + 4, -30000000, 30000000, 2048, 30000000);
    }

    void guardEdge() {
        if (stage >= 8 || !bot.onGround() || bot.getBlockY() < deck + 1) return;
        var foot = bot.blockPosition().atY(deck);
        for (var side : Direction.Plane.HORIZONTAL) {
            if (bot.level().getBlockState(foot.relative(side)).isAir()) {
                bot.setShiftKeyDown(true);
                bot.zza *= 0.3f;
                bot.xxa *= 0.3f;
                bot.setJumping(false);
                break;
            }
        }
    }

    boolean floor(BlockPos p) { return p.getY() <= deck; }

    private int count(Item item) { return bot.getInventory().countItem(item); }

    private void issue(Order order) {
        started = bot.tickCount;
        System.out.println("EXP " + bot.record.name + " " + stage + " " + order.type + " " + order.blocks + " " + order.count);
        bot.brain.accept(order);
    }

    private void gather(String spec, int n) {
        issue(Order.gather(spec, bot.blockPosition(), 32, n));
    }

    private void craft(String item) {
        issue(Order.craft("minecraft:" + item, 1, bot.blockPosition(), 32, null));
    }

    boolean tick() {
        if (bot.tickCount < 80 || bot.tickCount < next) return false;
        var leader = BotManager.get().registry.all().stream().filter(r -> r.name.equals("Ada") && r.owner.equals(bot.record.owner))
                .findFirst().orElse(null);
        if (leader == null || leader.entity == null) return false;
        boolean lead = bot == leader.entity;
        if (stage == 8 && lead) {
            if (dive == null) return shaft();
            if (dive.tick(goal, deck)) {
                stage++;
                System.out.println("EXP returned " + bot.blockPosition() + " diamonds=" + count(Items.DIAMOND));
                issue(Order.stay(bot.blockPosition()));
            }
            return true;
        }
        if (stage == 7 && lead && count(Items.GRAVEL) >= required()) {
            stage++;
            issue(Order.stay(bot.blockPosition()));
            return true;
        }
        if (bot.record.order.type != Order.Type.FOLLOW && bot.record.order.type != Order.Type.STAY
                && bot.tickCount - started < (stage == 7 ? 6000 : 1400)) return false;
        next = bot.tickCount + 20;
        switch (stage) {
            case 0 -> {
                int logs = count(Items.OAK_LOG);
                if (logs < 4) gather("#minecraft:logs", 4 - logs);
                else stage++;
            }
            case 1 -> {
                if (count(Items.WOODEN_PICKAXE) == 0) craft("wooden_pickaxe");
                else stage++;
            }
            case 2 -> {
                int need = (lead ? 12 : 2) - count(Items.COBBLESTONE);
                if (need > 0) gather("minecraft:cobblestone", need);
                else stage++;
            }
            case 3 -> {
                if (!lead) stage = 6;
                else if (count(Items.STONE_PICKAXE) == 0) craft("stone_pickaxe");
                else stage++;
            }
            case 4 -> {
                if (count(Items.COAL) == 0) gather("minecraft:coal_ore", 1);
                else if (count(Items.RAW_IRON) < 3) gather("minecraft:iron_ore", 3 - count(Items.RAW_IRON));
                else stage++;
            }
            case 5 -> {
                if (count(Items.IRON_PICKAXE) == 0) craft("iron_pickaxe");
                else stage++;
            }
            case 6 -> {
                if (dive != null) {
                    stage = lead ? 8 : 9;
                    issue(Order.stay(bot.blockPosition()));
                } else if (count(Items.STONE_SHOVEL) == 0) craft("stone_shovel");
                else stage++;
            }
            case 7 -> {
                int need = required() - leader.entity.getInventory().countItem(Items.GRAVEL);
                if (!lead && count(Items.GRAVEL) > 0) issue(Order.give(leader.id, "minecraft:gravel", 0, null));
                else if (need > 0) gather("#autisnautics_npc:gravity_fill", Math.min(48, need));
                else {
                    stage++;
                    issue(Order.stay(bot.blockPosition()));
                }
            }
        }
        return false;
    }

    private int required() { return 5 * (deck - goal.getY() - 1) + 28; }

    private int column, lastPlace, settled, base;
    private boolean atSite, aligned, ascending;

    // Drop the core first, using its settled top as the placement face for the walls.
    private boolean shaft() {
        var mouth = goal.atY(deck);
        var stand = mouth.south().east().above();
        var level = bot.serverLevel();
        var nav = bot.brain.nav;
        if (column < 5) {
            if (!Vec3.atBottomCenterOf(stand).closerThan(bot.position(), 0.8)) {
                atSite = false;
                nav.moveTo(Target.feet(Vec3.atBottomCenterOf(stand), 0.65), stand.asLong());
                nav.tick();
                return true;
            }
            // Stopping navigation resets the shared miner, so only stop on arrival.
            if (!atSite) {
                nav.stop();
                atSite = true;
            }
            bot.setShiftKeyDown(true);
            BlockPos drop = switch (column) {
                case 0 -> mouth;
                case 1 -> mouth.north();
                case 2 -> mouth.west();
                case 3 -> mouth.east();
                default -> mouth.south();
            };
            var state = level.getBlockState(drop);
            if (state.is(Blocks.GRAVEL)) {
                if (++settled >= 10) {
                    System.out.println("EXP settled " + drop);
                    column++;
                    settled = 0;
                }
            } else if (state.is(Blocks.COBBLESTONE) && Protection.canBreak(bot, drop)) {
                bot.brain.miner.tick(bot, drop);
            } else if (state.canBeReplaced() && bot.tickCount - lastPlace >= 4) {
                settled = 0;
                var anchor = column == 0 ? mouth.south() : mouth;
                place(anchor, Direction.fromDelta(drop.getX()-anchor.getX(), 0, drop.getZ()-anchor.getZ()));
            }
            return true;
        }
        if (!aligned) {
            var center = Vec3.atBottomCenterOf(mouth.above());
            if (center.distanceToSqr(bot.position()) > 0.02) {
                Look.face(bot, center.x, center.z);
                bot.setShiftKeyDown(true);
                bot.zza = 0.3f;
                return true;
            }
            aligned = true;
        }
        if (!ascending) {
            if (count(Items.DIAMOND) > 0 && bot.onGround()) {
                ascending = true;
                base = bot.getBlockY();
                System.out.println("EXP recovered diamond " + bot.blockPosition());
            } else if (bot.onGround()) {
                var below = bot.blockPosition().below();
                if (below.getX() == goal.getX() && below.getZ() == goal.getZ() && below.getY() >= goal.getY()
                        && Protection.canBreak(bot, below)) {
                    bot.setXRot(90);
                    bot.brain.miner.tick(bot, below);
                }
            }
        } else if (bot.onGround()) {
            base = bot.getBlockY();
            if (base > deck) {
                System.out.println("EXP returned " + bot.blockPosition() + " diamonds=" + count(Items.DIAMOND));
                stage++;
                issue(Order.stay(bot.blockPosition()));
            } else bot.setJumping(true);
        } else if (bot.getY() >= base + 1) {
            place(goal.atY(base - 1), Direction.UP);
        }
        return true;
    }

    private void place(BlockPos anchor, Direction face) {
        if (!bot.canInteractWithBlock(anchor, 0) || !Protection.canPlace(bot, anchor.relative(face))) return;
        for (int i = 0; i < 36; i++) {
            if (bot.getInventory().getItem(i).is(Items.GRAVEL)) {
                InventoryHelper.select(bot, i);
                Clicks.use(bot, anchor, face);
                lastPlace = bot.tickCount;
                return;
            }
        }
    }
}
