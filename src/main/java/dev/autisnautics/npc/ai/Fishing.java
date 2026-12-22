package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.mixin.FishingBite;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;

final class Fishing {
    private final BotPlayer bot;
    private Entity hook;
    private int casts, age, delay;
    private ItemStack catchStack = ItemStack.EMPTY;
    private int fishCount;
    private ItemEntity drop;
    private boolean charging;

    Fishing(BotPlayer bot) { this.bot = bot; }

    void interrupt() {
        if (charging && bot.isUsingItem() && usable(bot.getUseItem())) bot.stopUsingItem();
        charging = false;
        if (hook != null && hook.isAlive()) hook.discard();
        hook = null;
    }

    void reset() {
        interrupt();
        casts = age = delay = 0;
        drop = null;
        catchStack = ItemStack.EMPTY;
    }

    private static boolean usable(ItemStack stack) {
        return stack.getItem() instanceof FishingRodItem && !InventoryHelper.nearlyBroken(stack);
    }

    private int rod() {
        var inv = bot.getInventory();
        if (usable(bot.getMainHandItem())) return inv.selected;
        for (int i=0; i<36; i++) if (usable(inv.getItem(i))) return i;
        return -1;
    }

    private BlockPos aim() {
        var level = bot.serverLevel();
        BlockPos origin = bot.blockPosition(), best = null;
        double score = Double.MAX_VALUE;
        for (var p : BlockPos.betweenClosed(origin.offset(-8,-3,-8),origin.offset(8,0,8))) {
            double distance = Math.sqrt(p.distSqr(origin));
            if (distance < 4 || distance > 8 || !level.isLoaded(p)
                    || !level.getFluidState(p).is(FluidTags.WATER) || !level.isEmptyBlock(p.above())
                    || !Protection.canUse(bot,p)) continue;
            double cost = Math.abs(distance-6) + (level.getFluidState(p.below()).is(FluidTags.WATER) ? 0 : 2);
            for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var side = p.relative(direction,2);
                if (!level.isLoaded(side) || !level.getFluidState(side).is(FluidTags.WATER)) cost += 2;
            }
            if (cost < score) {
                score = cost;
                best = p.immutable();
            }
        }
        return best;
    }

    private void useRod() {
        bot.gameMode.useItem(bot,bot.serverLevel(),bot.getMainHandItem(),InteractionHand.MAIN_HAND);
        bot.swing(InteractionHand.MAIN_HAND,true);
    }

    private Entity currentHook() throws ReflectiveOperationException {
        if (bot.fishing != null && bot.fishing.getClass().getName().equals("com.li64.tide.registries.entities.misc.fishing.HookAccessor"))
            return (Entity) bot.fishing.getClass().getMethod("getHook",Player.class).invoke(null,bot);
        return bot.fishing;
    }

    void tick(Order o) {
        try { fish(o); }
        catch (ReflectiveOperationException | LinkageError e) {
            bot.brain.finish(Component.literal("Unsupported fishing hook: " + e),true);
        }
    }

    private void fish(Order o) throws ReflectiveOperationException {
        if (!catchStack.isEmpty()) {
            int landed = bot.getInventory().countItem(catchStack.getItem()) - fishCount;
            if (landed > 0) {
                Packs.stowCatch(bot,catchStack,landed);
                o.progress++;
                casts = 0;
                catchStack = ItemStack.EMPTY;
                if (o.progress >= o.count) {
                    bot.brain.finish(Component.literal("Landed " + o.progress + (o.progress == 1 ? " catch." : " catches.")));
                    return;
                }
            } else if (++age < 440) {
                if (age > 12 && drop != null && drop.isAlive() && bot.distanceToSqr(drop) < 144
                        && Protection.canUse(bot,drop.blockPosition())) {
                    if (bot.getBoundingBox().inflate(0.8,0.45,0.8).intersects(drop.getBoundingBox())) {
                        bot.brain.nav.stop();
                        drop.playerTouch(bot);
                    } else if (age < 320 && drop.isInWater() && drop.getDeltaMovement().y > 0
                            && drop.getY() < bot.getY() && bot.onGround() && !bot.isInWater()
                            && bot.position().subtract(drop.position()).horizontalDistanceSqr() < 9) {
                        // A reeled item can sink before it floats back to the bank. Approach
                        // the lip on foot instead of diving past it in heavy armor.
                        var edge = new BlockPos(drop.getBlockX(),bot.getBlockY(),drop.getBlockZ())
                            .relative(net.minecraft.core.Direction.getNearest(bot.getX()-drop.getX(),0,bot.getZ()-drop.getZ()));
                        var level = bot.level();
                        if (level.isLoaded(edge) && level.getBlockState(edge.below()).isFaceSturdy(level,edge.below(),net.minecraft.core.Direction.UP)
                                && !Snapshots.isDanger(level.getBlockState(edge.below())) && level.isEmptyBlock(edge)
                                && level.isEmptyBlock(edge.above()))
                            bot.brain.nav.scoutTo(Target.feet(edge.getBottomCenter(),0.5),edge.asLong());
                    } else {
                        bot.brain.nav.scoutTo(Target.feet(drop.position(),0.65),drop.getId() ^ drop.blockPosition().asLong());
                    }
                }
                return;
            } else catchStack = ItemStack.EMPTY;
            drop = null;
            bot.brain.nav.stop();
        }
        if (hook == null && !charging && !bot.blockPosition().closerThan(o.pos,1.5)) {
            var state = bot.brain.nav.scoutTo(Target.feet(net.minecraft.world.phys.Vec3.atBottomCenterOf(o.pos),0.65),o.pos.asLong());
            if (state == Navigator.State.FAILED || state == Navigator.State.ARRIVED) bot.brain.finish(Component.literal("I cannot return to the fishing bank."),true);
            return;
        }
        if (delay > 0) { delay--; return; }
        if (charging) {
            charging = false;
            if (bot.isUsingItem() && usable(bot.getUseItem())) bot.releaseUsingItem();
            hook = currentHook();
            return;
        }
        if (hook == null) {
            if (casts >= 5) {
                bot.brain.finish(Component.literal("No catch after five casts. Try a clearer bank."),true);
                return;
            }
            if (InventoryHelper.isFull(bot)) Packs.stowExtra(bot);
            if (rod() < 0) Packs.fetch(bot,Fishing::usable,1);
            if (InventoryHelper.isFull(bot)) Packs.stowExtra(bot);
            int slot = rod();
            if (slot < 0 || InventoryHelper.isFull(bot)) {
                bot.brain.finish(Component.literal("I need a usable fishing rod and room for the catch."),true);
                return;
            }
            BlockPos water = aim();
            if (water == null) {
                bot.brain.finish(Component.literal("I need open water within casting range."),true);
                return;
            }
            bot.brain.nav.stop();
            InventoryHelper.select(bot,slot);
            Tackle.prepare(bot);
            int ready = rod();
            if (ready<0) {
                bot.brain.finish(Component.literal("I couldn't retrieve my fishing rod from the workstation."),true);
                return;
            }
            InventoryHelper.select(bot,ready);
            Tackle.bait(bot);
            Look.at(bot,water.getX()+0.5,water.getY()+1,water.getZ()+0.5);
            casts++;
            age = 0;
            useRod();
            hook = currentHook();
            charging = hook == null && bot.isUsingItem() && usable(bot.getUseItem());
            delay = charging ? 10 : 5;
            return;
        }
        if (!hook.isAlive() || hook != currentHook() || !usable(bot.getMainHandItem())
                || ++age > 1100 || hook.onGround() && !hook.isInWater() || !Protection.canUse(bot,hook.blockPosition())) {
            if (hook.isAlive()) hook.discard();
            hook = null;
            delay = bot.brain.practice.work().choose(10,7,14);
            return;
        }
        boolean tide = !(hook instanceof FishingBite);
        boolean bite = tide ? (boolean)hook.getClass().getMethod("isFishHooked").invoke(hook)
            : ((FishingBite)hook).npc$nibble() > 0;
        if (!bite) return;
        var level = bot.serverLevel();
        var area = hook.getBoundingBox().inflate(2);
        var previous = level.getEntitiesOfClass(ItemEntity.class,area);
        var inventory = new java.util.HashMap<net.minecraft.world.item.Item,Integer>();
        for (var stack : bot.getInventory().items) if (!stack.isEmpty()) inventory.merge(stack.getItem(),stack.getCount(),Integer::sum);
        // Tide's server retrieval rolls normal loot and charges durability. No perfect bonus.
        if (tide) hook.getClass().getMethod("retrieve").invoke(hook);
        else useRod();
        hook = null;
        age = 0;
        delay = bot.brain.practice.work().choose(10,7,14);
        for (var stack : bot.getInventory().items) {
            if (!stack.isEmpty() && bot.getInventory().countItem(stack.getItem()) > inventory.getOrDefault(stack.getItem(),0)) {
                catchStack = stack.copy();
                fishCount = inventory.getOrDefault(stack.getItem(),0);
                return;
            }
        }
        for (var item : level.getEntitiesOfClass(ItemEntity.class,area)) {
            if (previous.contains(item) || !item.isAlive()) continue;
            drop = item;
            catchStack = item.getItem().copy();
            fishCount = bot.getInventory().countItem(catchStack.getItem());
            break;
        }
    }
}
