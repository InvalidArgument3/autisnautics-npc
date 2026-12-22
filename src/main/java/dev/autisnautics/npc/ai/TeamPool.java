package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Live supply sources for one crafter. No inventory references cross to the planning thread. */
final class TeamPool {
    private final BotPlayer worker;
    private final Set<String> unavailable = new HashSet<>();
    private int travelTicks;

    TeamPool(BotPlayer worker) { this.worker = worker; }

    void reset() {
        unavailable.clear();
        travelTicks = 0;
    }

    private List<BotPlayer> donors() {
        var list = new ArrayList<BotPlayer>();
        var team = worker.record.team;
        if (team == null) return list;
        for (var r : BotManager.get().botsOf(worker.record.owner)) {
            var donor = r.entity;
            if (r.team == team && donor != null && donor != worker && donor.isAlive()
                    && donor.level() == worker.level() && worker.distanceToSqr(donor) <= 512 * 512)
                list.add(donor);
        }
        list.sort(java.util.Comparator.comparingDouble(b -> worker.distanceToSqr(b)));
        return list;
    }

    private boolean ingredient(ItemStack stack) {
        return RecipeSupplies.plain(stack) && stack.isStackable() && !Packs.isPack(stack)
            && !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(worker.record.team.item);
    }

    Set<String> sources(Order order) {
        var marked = worker.record.supplies.supplyItems(worker, order);
        if (worker.record.team == null) return marked;
        var ids = new HashSet<String>();
        for (var donor : donors()) {
            for (var s : donor.getInventory().items) if (ingredient(s)) ids.add(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
            for (var s : Packs.contents(donor)) if (ingredient(s)) ids.add(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        }
        ids.removeAll(unavailable);
        ids.addAll(marked);
        return Set.copyOf(ids);
    }

    enum Result { BUSY, MOVED, FALLBACK }

    Result fetch(Item item, String id, int count, Navigator nav) {
        if (worker.record.team == null || unavailable.contains(id)) return Result.FALLBACK;
        for (var donor : donors()) {
            var source = donor.getInventory().items.stream().filter(s -> s.is(item) && ingredient(s)).findFirst().orElse(null);
            var packed = source == null ? Packs.contents(donor).stream().filter(s -> s.is(item) && ingredient(s)).findFirst().orElse(null) : null;
            if (source == null && packed == null) continue;
            if (++travelTicks > 600) break;
            if (worker.distanceToSqr(donor) > 9 || !worker.hasLineOfSight(donor)) {
                var state = nav.moveTo(Target.feet(Ships.nativePos(donor), 2), donor.getId());
                if (state == Navigator.State.FAILED || state == Navigator.State.ARRIVED) break;
                nav.tick();
                return Result.BUSY;
            }
            nav.stop();
            if (donor.containerMenu != donor.inventoryMenu || donor.isUsingItem()) return Result.BUSY;
            if (packed != null && Packs.retrieve(donor, packed, count) == 0) break;
            int moved = transfer(donor, item, count);
            if (moved > 0) {
                travelTicks = 0;
                return Result.MOVED;
            }
        }
        unavailable.add(id);
        travelTicks = 0;
        return Result.FALLBACK;
    }

    /** Move only the quantity that fits, synchronously, without drops or creative inventory insertion. */
    private int transfer(BotPlayer donor, Item item, int count) {
        int left = count;
        var dest = worker.getInventory();
        for (var stack : donor.getInventory().items) {
            if (!stack.is(item) || !ingredient(stack)) continue;
            while (!stack.isEmpty() && left > 0) {
                int slot = dest.getSlotWithRemainingSpace(stack);
                if (slot < 0 || slot >= dest.items.size()) slot = dest.getFreeSlot();
                if (slot < 0) break;
                var target = dest.getItem(slot);
                int amount = Math.min(left, Math.min(stack.getCount(), stack.getMaxStackSize() - target.getCount()));
                if (amount <= 0) break;
                if (target.isEmpty()) dest.setItem(slot, stack.split(amount));
                else {
                    stack.shrink(amount);
                    target.grow(amount);
                }
                left -= amount;
            }
            if (left == 0) break;
        }
        if (left < count) {
            donor.getInventory().setChanged();
            dest.setChanged();
        }
        return count - left;
    }
}
