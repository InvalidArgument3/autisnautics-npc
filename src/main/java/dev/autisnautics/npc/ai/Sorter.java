package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ae2StorageCompat;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.sort.SortContainers;
import dev.autisnautics.npc.sort.SortFilter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one-shot sort job: take what has somewhere to go out of the owner's inboxes, walk it there, and repeat until
 * the inboxes hold nothing it can place. Modelled on {@link Hauler}.
 * <p>
 * What it takes stays in the bot's own inventory and is listed in {@link Order#cargo}, so its own things are never
 * sorted away and the usual rules for carried items apply when it dies, is dismissed or gets another order. Every
 * take and deposit happens within one tick, after asking again whether the bot may use that container from where it
 * stands.
 */
final class Sorter {
    private static final int CLICK_EVERY = 2;
    /** Inbox slots looked at per tick: each one may be compared with every configured container. */
    private static final int SLOTS_PER_TICK = 4;
    private static final int LISTED = 6;

    private final BotPlayer bot;
    private final Navigator nav;
    private final BotBrain brain;
    private int wait;
    private boolean delivering;
    private int inbox, slot;
    private int delivered, fruitless;
    @Nullable private BlockPos target; // where the current delivery goes
    private boolean returning;          // ... or back to the inbox it came from
    @Nullable private BlockPos open;
    private final Set<BlockPos> unreachable = new HashSet<>();
    private final Set<String> refused = new HashSet<>();
    private final Map<String, Component> problems = new LinkedHashMap<>();

    Sorter(BotPlayer bot, Navigator nav, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.brain = brain;
    }

    void reset() {
        close();
        wait = 0;
        delivering = returning = false;
        inbox = slot = delivered = fruitless = 0;
        target = null;
        unreachable.clear();
        refused.clear();
        problems.clear();
    }

    void tick(Order o) {
        clampCargo(o);
        List<SortFilter.ContainerEntry> entries = SortContainers.owned(bot.serverLevel(), bot.record.owner);
        if (delivering) deliver(o, entries);
        else take(o, entries);
    }

    // ------------------------------------------------------------------ taking

    private void take(Order o, List<SortFilter.ContainerEntry> entries) {
        ServerLevel level = bot.serverLevel();
        List<BlockPos> inboxes = entries.stream().filter(e -> e.role() == SortFilter.Role.INBOX)
            .map(e -> BlockPos.of(e.posLong()))
            .sorted(Comparator.<BlockPos>comparingDouble(p -> p.distSqr(o.pos)).thenComparingLong(BlockPos::asLong))
            .toList();
        if (inboxes.isEmpty() && o.cargo.isEmpty()) {
            // With nothing done and nothing to report, the only thing to say is that there is nowhere to start.
            finish(o, o.progress == 0 && problems.isEmpty() ? Component.translatable("autisnautics_npc.sort.no_inbox") : null);
            return;
        }
        // Report what the last look over the inboxes found, and anything it is left holding.
        if (inbox == 0 && slot == 0) problems.keySet().removeIf(k -> !k.startsWith("kept "));
        int budget = SLOTS_PER_TICK;
        while (inbox < inboxes.size()) {
            BlockPos pos = inboxes.get(inbox);
            IItemHandler source = usable(level, pos) ? handler(level, pos) : null;
            if (source == null) {
                problems.put("inbox " + pos.asLong(), Component.translatable("autisnautics_npc.sort.inbox", pos.toShortString()));
                nextInbox();
                continue;
            }
            if (slot >= source.getSlots()) {
                nextInbox();
                continue;
            }
            if (budget-- <= 0) return;
            ItemStack stack = source.getStackInSlot(slot);
            if (stack.isEmpty()) {
                slot++;
                continue;
            }
            int n = takeable(o, level, entries, pos, stack);
            if (n <= 0 || source.extractItem(slot, n, true).isEmpty()) {
                if (n > 0) problem(stack, "stuck");
                slot++;
                continue;
            }
            if (!approach(pos)) return;
            if (--wait > 0) return;
            if (!open(pos)) {
                unreachable.add(pos);
                return;
            }
            wait = bot.brain.practice.work().choose(CLICK_EVERY, 1, 3);
            ItemStack got = source.extractItem(slot, n, false);
            slot++;
            if (got.isEmpty()) return;
            int count = got.getCount();
            int kept = stow(got);
            if (kept < count) { // a handler that gave more than asked
                ItemStack back = ItemHandlerHelper.insertItemStacked(source, got.copyWithCount(count - kept), false);
                if (!back.isEmpty()) bot.drop(back, false);
            }
            if (kept > 0) {
                remember(o, got.copyWithCount(1), kept, pos);
            }
            return;
        }
        inbox = slot = 0;
        if (!o.cargo.isEmpty()) {
            delivering = true;
            close();
        } else {
            finish(o, null);
        }
    }

    private void nextInbox() {
        inbox++;
        slot = 0;
    }

    /** How much of an inbox stack is worth picking up now; notes why when the answer is none. */
    private int takeable(Order o, ServerLevel level, List<SortFilter.ContainerEntry> entries, BlockPos from, ItemStack stack) {
        int room = room(stack);
        if (room <= 0) {
            problem(stack, "no_room");
            return 0;
        }
        int planned = 0;
        for (Order.Cargo c : o.cargo) if (ItemStack.isSameItemSameComponents(c.item(), stack)) planned += c.count();
        BlockPos to = destination(level, entries, from, stack, planned);
        if (to == null) {
            boolean ruled = select(level, entries, stack, p -> p != from.asLong()) != null;
            problem(stack, ruled ? "full" : "no_rule");
            return 0;
        }
        int spare = accepted(level, to, stack, planned + stack.getCount()) - planned;
        return Math.min(Math.min(stack.getCount(), room), spare);
    }

    // ------------------------------------------------------------------ delivering

    private void deliver(Order o, List<SortFilter.ContainerEntry> entries) {
        ServerLevel level = bot.serverLevel();
        if (o.cargo.isEmpty()) {
            fruitless = delivered == 0 ? fruitless + 1 : 0;
            delivered = 0;
            delivering = false;
            target = null;
            close();
            // Two trips that put nothing down: something keeps saying yes and then taking none of it.
            if (fruitless >= 2) finish(o, null);
            return;
        }
        if (target == null) {
            Order.Cargo first = o.cargo.getFirst();
            target = destination(level, entries, first.from(), first.item(), 0);
            returning = target == null;
            if (returning) {
                if (!usable(level, first.from()) || handler(level, first.from()) == null) {
                    keep(o, 0);
                    return;
                }
                target = first.from();
            }
        }
        BlockPos pos = target;
        if (!usable(level, pos)) {
            target = null;
            return;
        }
        if (!approach(pos)) return;
        if (--wait > 0) return;
        if (!open(pos)) {
            unreachable.add(pos);
            target = null;
            return;
        }
        wait = bot.brain.practice.work().choose(CLICK_EVERY, 1, 3);
        for (int i = 0; i < o.cargo.size(); i++) {
            Order.Cargo c = o.cargo.get(i);
            BlockPos wanted = destination(level, entries, c.from(), c.item(), 0);
            if (returning ? wanted != null || !c.from().equals(pos) : !pos.equals(wanted)) continue;
            int moved = put(level, pos, c);
            if (moved <= 0) {
                if (returning) keep(o, i);
                else refused.add(key(pos, c.item()));
                return;
            }
            if (moved >= c.count()) o.cargo.remove(i);
            else o.cargo.set(i, new Order.Cargo(c.item(), c.count() - moved, c.from()));
            if (!returning) {
                delivered += moved;
                o.progress += moved;
            }
            return;
        }
        target = null; // nothing left for this one
        close();
    }

    /** It cannot be put anywhere: stop tracking it and leave it in the bot's inventory. */
    private void keep(Order o, int index) {
        problem(o.cargo.remove(index).item(), "kept");
        target = null;
    }

    /** Move one stack of cargo into the container; returns how many went in. */
    private int put(ServerLevel level, BlockPos pos, Order.Cargo c) {
        ItemStack moving = c.item().copyWithCount(Math.min(c.count(), c.item().getMaxStackSize()));
        int n = moving.getCount(), moved = 0;
        IItemHandler handler = handler(level, pos);
        if (handler != null) moved = n - ItemHandlerHelper.insertItemStacked(handler, moving.copy(), false).getCount();
        if (moved == 0 && Ae2StorageCompat.isAvailable() && Ae2StorageCompat.isGridHost(level, pos))
            moved = Ae2StorageCompat.insert(bot, pos, moving.copy());
        drop(moving, moved);
        return moved;
    }

    // ------------------------------------------------------------------ containers

    private static @Nullable IItemHandler handler(ServerLevel level, BlockPos pos) {
        return level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
    }

    /** May the bot use this container at all, wherever it stands now. */
    private boolean usable(ServerLevel level, BlockPos pos) {
        if (unreachable.contains(pos) || !level.isLoaded(pos) || !SortContainers.isContainer(level, pos)) return false;
        for (BlockPos half : SortContainers.halves(level, pos))
            if (!level.isLoaded(half) || !level.mayInteract(bot, half) || !Protection.canUse(bot, half)) return false;
        return true;
    }

    private @Nullable SortFilter.Destination select(ServerLevel level, List<SortFilter.ContainerEntry> entries, ItemStack stack,
                                                    java.util.function.Predicate<Long> permitted) {
        List<String> tags = stack.getTags().map(t -> t.location().toString()).toList();
        return SortFilter.selectDestination(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), tags, entries, permitted,
            p -> holds(level, BlockPos.of(p), stack));
    }

    /** The best container that can take at least one more of {@code stack} on top of {@code planned}. */
    private @Nullable BlockPos destination(ServerLevel level, List<SortFilter.ContainerEntry> entries, BlockPos from,
                                           ItemStack stack, int planned) {
        var found = select(level, entries, stack, p -> {
            BlockPos pos = BlockPos.of(p);
            return p != from.asLong() && !refused.contains(key(pos, stack)) && usable(level, pos)
                && accepted(level, pos, stack, planned + 1) > planned;
        });
        return found == null ? null : BlockPos.of(found.posLong());
    }

    private boolean holds(ServerLevel level, BlockPos pos, ItemStack sample) {
        if (!level.isLoaded(pos)) return false;
        IItemHandler handler = handler(level, pos);
        if (handler != null) {
            for (int i = 0; i < handler.getSlots(); i++)
                if (handler.getStackInSlot(i).is(sample.getItem())) return true;
        }
        return Ae2StorageCompat.isAvailable() && Ae2StorageCompat.contains(bot, pos, sample);
    }

    /** How many of {@code want} the container would take now. Changes nothing. */
    private int accepted(ServerLevel level, BlockPos pos, ItemStack stack, int want) {
        IItemHandler handler = handler(level, pos);
        int got = handler == null ? 0 : want - ItemHandlerHelper.insertItemStacked(handler, stack.copyWithCount(want), true).getCount();
        if (got == 0 && Ae2StorageCompat.isAvailable() && Ae2StorageCompat.isGridHost(level, pos))
            got = Ae2StorageCompat.room(bot, pos, stack.copyWithCount(want));
        return got;
    }

    private static String key(BlockPos pos, ItemStack stack) {
        return pos.asLong() + " " + BuiltInRegistries.ITEM.getKey(stack.getItem()) + stack.getComponentsPatch();
    }

    /** Walk until the container is within reach; false while still on the way or when there is no way. */
    private boolean approach(BlockPos pos) {
        if (nav.shortcut(pos)) return false;
        if (!bot.canInteractWithBlock(pos, -0.5)) {
            close();
            Navigator.State s = nav.moveTo(Target.near(Vec3.atCenterOf(pos), 3.5), pos.asLong());
            if (s == Navigator.State.FAILED || s == Navigator.State.ARRIVED && !bot.canInteractWithBlock(pos, 0.5)) {
                unreachable.add(pos);
                target = null;
                nav.stop();
                return false;
            }
            if (s != Navigator.State.ARRIVED) {
                nav.tick();
                return false;
            }
        }
        nav.stop();
        return true;
    }

    /** Right-click it the way a player would, so locks, blocked lids and protection mods have their say. */
    private boolean open(BlockPos pos) {
        ServerLevel level = bot.serverLevel();
        var state = level.getBlockState(pos);
        boolean screen = state.getMenuProvider(level, pos) != null || level.getBlockEntity(pos) instanceof MenuProvider;
        if (pos.equals(open) && (!screen || bot.containerMenu != bot.inventoryMenu && bot.containerMenu.stillValid(bot))) return true;
        close();
        if (!screen) {
            Vec3 at = Vec3.atCenterOf(pos);
            Look.at(bot, at.x, at.y, at.z);
        } else {
            // Not holding cargo while clicking: some blocks take what is in the hand.
            if (reserved(bot.getMainHandItem()))
                for (int i = 0; i < Inventory.getSelectionSize(); i++)
                    if (!reserved(bot.getInventory().getItem(i))) {
                        bot.getInventory().selected = i;
                        break;
                    }
            if (!Clicks.open(bot, pos) || bot.containerMenu == bot.inventoryMenu) return false;
        }
        open = pos;
        return true;
    }

    private void close() {
        if (open != null) Clicks.close(bot);
        open = null;
    }

    // ------------------------------------------------------------------ the bot's inventory

    /** Is this something the job is carrying, which the bot must not eat or build with. */
    boolean reserved(ItemStack stack) {
        Order o = bot.record.order;
        if (o.type != Order.Type.SORT || stack.isEmpty()) return false;
        for (Order.Cargo c : o.cargo) if (ItemStack.isSameItemSameComponents(c.item(), stack)) return true;
        return false;
    }

    private int carried(ItemStack like) {
        int n = 0;
        Inventory inv = bot.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++)
            if (ItemStack.isSameItemSameComponents(inv.getItem(i), like)) n += inv.getItem(i).getCount();
        return n;
    }

    /** Never claim more than is still there: cargo can be lost on death or taken out by the owner. */
    private void clampCargo(Order o) {
        List<ItemStack> seen = new ArrayList<>();
        List<Integer> left = new ArrayList<>();
        for (int i = 0; i < o.cargo.size(); i++) {
            Order.Cargo c = o.cargo.get(i);
            int group = 0;
            while (group < seen.size() && !ItemStack.isSameItemSameComponents(seen.get(group), c.item())) group++;
            if (group == seen.size()) {
                seen.add(c.item());
                left.add(carried(c.item()));
            }
            int n = Math.min(c.count(), left.get(group));
            left.set(group, left.get(group) - n);
            if (n <= 0) o.cargo.remove(i--);
            else if (n < c.count()) o.cargo.set(i, new Order.Cargo(c.item(), n, c.from()));
        }
    }

    /** How many like this fit in the main inventory. */
    private int room(ItemStack like) {
        int n = 0;
        for (ItemStack s : bot.getInventory().items) {
            if (s.isEmpty()) n += like.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(s, like)) n += Math.max(0, s.getMaxStackSize() - s.getCount());
        }
        return n;
    }

    /** Put a stack into the main inventory, partial stacks first; returns how many fitted. */
    private int stow(ItemStack stack) {
        int left = stack.getCount();
        var items = bot.getInventory().items;
        for (ItemStack s : items) {
            if (left == 0) break;
            if (!ItemStack.isSameItemSameComponents(s, stack)) continue;
            int n = Math.min(left, s.getMaxStackSize() - s.getCount());
            if (n <= 0) continue;
            s.grow(n);
            left -= n;
        }
        for (int i = 0; i < items.size() && left > 0; i++) {
            if (!items.get(i).isEmpty()) continue;
            int n = Math.min(left, stack.getMaxStackSize());
            items.set(i, stack.copyWithCount(n));
            left -= n;
        }
        bot.getInventory().setChanged();
        return stack.getCount() - left;
    }

    private void drop(ItemStack like, int n) {
        Inventory inv = bot.getInventory();
        for (int i = 0; i < inv.getContainerSize() && n > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!ItemStack.isSameItemSameComponents(s, like)) continue;
            int take = Math.min(n, s.getCount());
            s.shrink(take);
            n -= take;
        }
        inv.setChanged();
    }

    private static void remember(Order o, ItemStack item, int count, BlockPos from) {
        for (int i = 0; i < o.cargo.size(); i++) {
            Order.Cargo c = o.cargo.get(i);
            if (c.from().equals(from) && ItemStack.isSameItemSameComponents(c.item(), item)) {
                o.cargo.set(i, new Order.Cargo(c.item(), c.count() + count, from));
                return;
            }
        }
        o.cargo.add(new Order.Cargo(item, count, from));
    }

    // ------------------------------------------------------------------ the report

    private void problem(ItemStack stack, String why) {
        problems.put(why + " " + BuiltInRegistries.ITEM.getKey(stack.getItem()),
            Component.translatable("autisnautics_npc.sort." + why, stack.getItem().getDescription()));
    }

    private void finish(Order o, @Nullable Component instead) {
        close();
        boolean stuck = instead != null || !problems.isEmpty();
        MutableComponent report = instead != null ? instead.copy()
            : Component.translatable("autisnautics_npc.sort.done", o.progress);
        if (instead == null && !problems.isEmpty()) {
            report.append(" ").append(Component.translatable("autisnautics_npc.sort.left"));
            int listed = 0;
            for (Component problem : problems.values()) {
                if (listed == LISTED) {
                    report.append(Component.translatable("autisnautics_npc.sort.more", problems.size() - listed));
                    break;
                }
                report.append(listed++ == 0 ? " " : "; ").append(problem);
            }
        }
        brain.finish(report, stuck && o.progress == 0);
    }
}
