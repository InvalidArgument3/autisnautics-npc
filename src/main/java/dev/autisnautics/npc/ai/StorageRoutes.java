package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import java.util.*;
import java.util.function.Predicate;

/** One destination per filter and dimension. Exact items win over tags; ties follow registration order. */
public final class StorageRoutes {
    private record Rule(ResourceLocation dimension, BlockPos pos, String filter, boolean wireless, boolean autocraft, CableFace face, boolean ender, Predicate<ItemStack> test) {}
    private final List<Rule> rules = new ArrayList<>();
    private final Map<Rule, Long> retry = new HashMap<>();
    private long next;
    // A marked inventory is a live, unfiltered supply source. Explicit rules take precedence.
    public String mark(net.minecraft.server.level.ServerLevel level,BlockPos pos,boolean on) {
        var dim=level.dimension().location();
        if(!on) {
            rules.removeIf(r->r.filter.equals("*") && r.dimension.equals(dim) && r.pos.equals(pos));
            return "stopped searching "+pos.toShortString();
        }
        if(marked(dim,pos)) return "will search "+pos.toShortString();
        if(level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,pos,null)==null)
            return "needs an inventory with item storage.";
        return set(dim,pos,"*") ? "will search "+pos.toShortString() : "has too many supply rules.";
    }
    public boolean marked(ResourceLocation dim,BlockPos pos) {
        return rules.stream().anyMatch(r->r.filter.equals("*") && r.pos.equals(pos) && r.dimension.equals(dim));
    }
    /** Marked inventories in one dimension. */
    public List<BlockPos> marks(ResourceLocation dim) {
        return rules.stream().filter(r->r.filter.equals("*") && r.dimension.equals(dim)).map(Rule::pos).toList();
    }
    /** Forgets the marks of containers that are gone. Only loaded chunks are looked at. */
    public void dropGoneMarks(net.minecraft.server.level.ServerLevel level) {
        if(rules.isEmpty()) return;
        var dim=level.dimension().location();
        rules.removeIf(r->r.filter.equals("*") && r.dimension.equals(dim) && level.isLoaded(r.pos) && level.getBlockEntity(r.pos)==null
            && level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,r.pos,null)==null);
    }

    private static boolean markedItems(BotPlayer bot,Rule r,java.util.function.Predicate<ItemStack> visit) {
        var level=bot.serverLevel();
        if(!r.dimension.equals(level.dimension().location()) || !level.isLoaded(r.pos)
                || !dev.autisnautics.npc.compat.Protection.canUse(bot,r.pos)) return false;
        var items=level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,r.pos,null);
        if(items==null) return false;
        for(int i=0;i<items.getSlots();i++) {
            var s=items.getStackInSlot(i);
            if(!s.isEmpty() && RecipeSupplies.supplyCandidate(s) && !Packs.isPack(s) && visit.test(s)) return true;
        }
        return false;
    }

    public boolean set(ResourceLocation dim, BlockPos pos, String filter) {
        return set(dim, pos, filter, false);
    }
    public boolean set(ResourceLocation dim, BlockPos pos, String filter, boolean wireless) {
        return set(dim, pos, filter, wireless, false);
    }
    public boolean set(ResourceLocation dim, BlockPos pos, String filter, boolean wireless, boolean autocraft) {
        return set(dim, pos, filter, wireless, autocraft, null);
    }
    public boolean set(ResourceLocation dim, BlockPos pos, String filter, boolean wireless, boolean autocraft, CableFace face) {
        return set(dim,pos,filter,wireless,autocraft,face,false);
    }
    public boolean set(ResourceLocation dim,BlockPos pos,String filter,boolean wireless,boolean autocraft,CableFace face,boolean ender) {
        if (ender && (wireless || autocraft || face!=null)) return false;
        if (face != null && (face.side() == null || wireless || autocraft && face.buffer())) return false;
        if(filter.equals("*")) {
            if(rules.size()>=64 || wireless || autocraft || face!=null || ender) return false;
            rules.add(new Rule(dim,pos.immutable(),filter,false,false,null,false,s->false));
            return true;
        }
        var test = Hauler.parse(filter);
        if (test == null) return false;
        remove(dim, filter);
        if (rules.size() >= 64) return false;
        rules.add(new Rule(dim, pos.immutable(), filter, wireless, autocraft, face, ender, test));
        rules.sort(Comparator.comparing(r -> r.filter.startsWith("#")));
        return true;
    }
    public void remove(ResourceLocation dim, String filter) {
        rules.removeIf(r -> r.dimension.equals(dim) && r.filter.equals(filter));
        retry.keySet().retainAll(rules);
    }
    public String describe() {
        return rules.stream().map(r -> r.filter + " → " + r.dimension + (r.ender ? " Ender Chest" : (r.wireless ? " wireless " : " ") + r.pos.toShortString()) + (r.face == null ? "" : " " + r.face.side().getName() + " " + r.face.part()) + (r.autocraft ? " autocraft" : "")).toList().toString();
    }
    public ListTag save() {
        ListTag list = new ListTag();
        for (Rule r : rules) {
            CompoundTag t = new CompoundTag();
            t.putString("dim", r.dimension.toString());
            t.putString("filter", r.filter);
            t.putLong("pos", r.pos.asLong());
            if (r.ender) t.putBoolean("ender",true);
            if (r.wireless) t.putBoolean("wireless", true);
            if (r.autocraft) t.putBoolean("autocraft", true);
            if (r.face != null) r.face.save(t);
            list.add(t);
        }
        return list;
    }
    public void load(CompoundTag data) {
        load(data.getList("routes", Tag.TAG_COMPOUND));
    }
    public void load(ListTag list) {
        for (Tag raw : list) {
            CompoundTag t = (CompoundTag) raw;
            ResourceLocation dim = ResourceLocation.tryParse(t.getString("dim"));
            if (dim != null && t.contains("pos")) set(dim, BlockPos.of(t.getLong("pos")), t.getString("filter"), t.getBoolean("wireless"), t.getBoolean("autocraft"), CableFace.load(t),t.getBoolean("ender"));
        }
    }
    private Rule match(ResourceLocation dim, ItemStack stack) {
        if (!stack.isEmpty() && !Packs.isPack(stack))
            for (Rule rule : rules) if (rule.dimension.equals(dim) && rule.test.test(stack)) return rule;
        return null;
    }
    boolean matches(BotPlayer bot, Order order, ItemStack stack) {
        Rule r = match(bot.level().dimension().location(), stack);
        return r != null && Objects.equals(r.face, order.face) && r.wireless == order.handheld && r.ender==order.ender && (r.ender || r.pos.equals(order.pos)) && r.filter.equals(order.blocks);
    }
    /** Resolve datapack tags on the server thread before handing ids to the planner. */
    Set<String> supplyItems(BotPlayer bot, Order craft) {
        if (craft.supplyAttempts.size() >= 32) return Set.of();
        boolean autoPull = StorageIndex.autoPull(bot);
        if (rules.isEmpty() && !autoPull) return Set.of();
        Set<String> ids = new TreeSet<>();
        for (Rule r : rules) {
            if (!r.dimension.equals(bot.level().dimension().location())) continue;
            if(r.filter.equals("*")) {
                markedItems(bot,r,s->{
                    String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                    if(!craft.supplyAttempts.contains(attempt(r,id))) ids.add(id);
                    return false;
                });
            } else if (!r.filter.startsWith("#")) ids.add(r.filter);
            else {
                var tag = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                    ResourceLocation.parse(r.filter.substring(1)));
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getTag(tag).ifPresent(items ->
                    items.forEach(item -> ids.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.value()).toString())));
            }
        }
        if (autoPull) {
            StorageIndex.collectNearbyItems(bot, ids, craft.supplyAttempts);
        }
        ids.removeAll(craft.supplyAttempts);
        if (craft.type == Order.Type.CRAFT) ids.remove(craft.blocks);
        return ids;
    }

    // Trying one marked chest must not rule out a second chest holding the same item.
    private static String attempt(Rule r,String id) {
        return r.filter.equals("*") ? id+"@"+r.pos.asLong() : id;
    }

    Order supply(BotPlayer bot, Order craft, ItemStack item, String id, int count) {
        Rule rule = match(bot.level().dimension().location(), item);
        if(rule==null && !item.isEmpty()) rule=rules.stream()
            .filter(r->r.filter.equals("*") && !craft.supplyAttempts.contains(attempt(r,id)) && markedItems(bot,r,s->s.is(item.getItem())))
            .min(Comparator.comparingDouble(r->bot.distanceToSqr(dev.autisnautics.npc.compat.Ships.toWorld(bot.level(),net.minecraft.world.phys.Vec3.atCenterOf(r.pos)))))
            .orElse(null);
        if (rule == null || count <= 0 || !craft.supplyAttempts.add(attempt(rule,id))) {
            // Priority 2: lazy auto-pull from nearby owner-permitted cached storage.
            if (rule == null && count > 0 && !item.isEmpty() && StorageIndex.autoPull(bot)) {
                BlockPos nearby = StorageIndex.findNearby(bot, item);
                if (nearby != null && craft.supplyAttempts.add(id + "@" + nearby.asLong())) {
                    Order order = Order.withdraw(nearby, id, count, craft);
                    order.supply = true;
                    return order;
                }
            }
            return null;
        }
        Order order = Order.withdraw(rule.ender ? bot.blockPosition() : rule.pos, id, count, craft);
        order.supply = true;
        order.ender = rule.ender;
        order.meCraft = rule.autocraft;
        order.handheld = rule.wireless;
        order.face = rule.face;
        if(craft.type!=Order.Type.GOTO && craft.type!=Order.Type.GATHER)
            craft.scoutAway = !rule.wireless && !rule.ender;
        return order;
    }

    private ItemStack harnessSource(BotPlayer bot,Order trip,boolean atWorksite) {
        if(!rules.isEmpty()) for(var fuel:List.of(net.minecraft.world.item.Items.COAL,net.minecraft.world.item.Items.CHARCOAL)) {
            var sample=new ItemStack(fuel);
            Rule rule=match(bot.level().dimension().location(),sample);
            if(rule==null || rule.autocraft) continue;
            if(atWorksite) {
                if(rule.wireless || rule.ender || rule.face!=null || trip.pos==null
                        || !rule.pos.closerThan(trip.pos,Math.min(8,trip.radius+1))
                        || !bot.level().isLoaded(rule.pos)) continue;
            } else if(!rule.wireless && !rule.ender && !bot.canInteractWithBlock(rule.pos,-0.5)
                    || rule.face!=null && StoragePort.side(bot,rule.pos)!=rule.face.side()) continue;
            String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(fuel).toString();
            if(!trip.supplyAttempts.contains(id)) return sample;
        }
        if(!atWorksite && StorageIndex.autoPull(bot)) {
            for(var fuel:List.of(net.minecraft.world.item.Items.COAL,net.minecraft.world.item.Items.CHARCOAL)) {
                var sample=new ItemStack(fuel);
                String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(fuel).toString();
                BlockPos nearby=StorageIndex.findNearby(bot,sample);
                if(nearby!=null && dev.autisnautics.npc.compat.Protection.canUse(bot,nearby)
                        && !trip.supplyAttempts.contains(id+"@"+nearby.asLong())) return sample;
            }
        }
        return ItemStack.EMPTY;
    }

    boolean canRefuelHere(BotPlayer bot,Order trip) {
        return !harnessSource(bot,trip,false).isEmpty() && dev.autisnautics.npc.compat.HarnessFuel.needsSupply(bot);
    }

    Order harnessSupply(BotPlayer bot,Order trip) {
        return harnessSupply(bot,trip,false);
    }

    Order harnessSupply(BotPlayer bot,Order trip,boolean atWorksite) {
        var sample=harnessSource(bot,trip,atWorksite);
        if(sample.isEmpty() || !dev.autisnautics.npc.compat.HarnessFuel.needsSupply(bot)) return null;
        return supply(bot,trip,sample,net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(sample.getItem()).toString(),1);
    }

    boolean permitsSupply(BotPlayer bot, Order order, ItemStack stack) {
        Rule rule = match(bot.level().dimension().location(), stack);
        if(rule==null && !order.handheld && !order.meCraft && !order.ender && order.face==null) {
            if (order.pos!=null && marked(bot.level().dimension().location(),order.pos)) return true;
            return StorageIndex.autoPull(bot)
                && order.pos != null
                && dev.autisnautics.npc.compat.Protection.canUse(bot, order.pos);
        }
        return rule != null && Objects.equals(rule.face, order.face) && rule.autocraft == order.meCraft && rule.ender==order.ender && (rule.ender || rule.pos.equals(order.pos)) && rule.wireless == order.handheld;
    }

    void delivered(BotPlayer bot, Order order) {
        if(order.progress<=0 || !order.automatic || order.type!=Order.Type.DEPOSIT) return;
        // Keep the retry delay for a partial transfer, including rejected packed goods.
        if(bot.getInventory().items.stream().anyMatch(s->matches(bot,order,s))
                || Packs.contents(bot).stream().anyMatch(s->matches(bot,order,s))) return;
        var dim=bot.level().dimension().location();
        retry.keySet().removeIf(r->r.dimension.equals(dim) && r.filter.equals(order.blocks)
            && Objects.equals(r.face,order.face) && r.wireless==order.handheld && r.ender==order.ender
            && (r.ender || r.pos.equals(order.pos)));
    }

    Order poll(BotPlayer bot, Order standing) {
        if (rules.isEmpty() || bot.isPassenger() || bot.containerMenu != bot.inventoryMenu) return null;
        long now = bot.level().getGameTime();
        // A full gatherer needs an immediate decision even if it just polled while idle.
        if (standing.type!=Order.Type.GATHER && now < next) return null;
        next = now + bot.brain.practice.work().choose(40,25,50);
        ResourceLocation dim = bot.level().dimension().location();
        List<ItemStack> stacks = new ArrayList<>(bot.getInventory().items);
        stacks.addAll(Packs.contents(bot));
        for (ItemStack stack : stacks) {
            Rule r = match(dim, stack);
            if (r == null || r.ender && !dev.autisnautics.npc.compat.EnderRing.available(bot) || retry.getOrDefault(r, 0L) > now) continue;
            retry.put(r, now + 600);
            Order deposit = Order.deposit(r.ender ? bot.blockPosition() : r.pos, r.filter, 0, standing);
            deposit.ender = r.ender;
            deposit.automatic = true;
            deposit.handheld = r.wireless;
            deposit.face = r.face;
            return deposit;
        }
        return null;
    }
}
