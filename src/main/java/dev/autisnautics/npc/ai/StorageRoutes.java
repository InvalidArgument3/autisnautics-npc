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
        if (rules.isEmpty() || craft.supplyAttempts.size() >= 32) return Set.of();
        Set<String> ids = new TreeSet<>();
        for (Rule r : rules) {
            if (!r.dimension.equals(bot.level().dimension().location())) continue;
            if (!r.filter.startsWith("#")) ids.add(r.filter);
            else {
                var tag = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                    ResourceLocation.parse(r.filter.substring(1)));
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getTag(tag).ifPresent(items ->
                    items.forEach(item -> ids.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.value()).toString())));
            }
        }
        ids.removeAll(craft.supplyAttempts);
        if (craft.type == Order.Type.CRAFT) ids.remove(craft.blocks);
        return ids;
    }

    Order supply(BotPlayer bot, Order craft, ItemStack item, String id, int count) {
        Rule rule = match(bot.level().dimension().location(), item);
        if (rule == null || count <= 0 || !craft.supplyAttempts.add(id)) return null;
        Order order = Order.withdraw(rule.ender ? bot.blockPosition() : rule.pos, id, count, craft);
        order.supply = true;
        order.ender = rule.ender;
        order.meCraft = rule.autocraft;
        order.handheld = rule.wireless;
        order.face = rule.face;
        craft.scoutAway = !rule.wireless && !rule.ender;
        return order;
    }

    boolean permitsSupply(BotPlayer bot, Order order, ItemStack stack) {
        Rule rule = match(bot.level().dimension().location(), stack);
        return rule != null && Objects.equals(rule.face, order.face) && rule.autocraft == order.meCraft && rule.ender==order.ender && (rule.ender || rule.pos.equals(order.pos)) && rule.wireless == order.handheld;
    }

    Order poll(BotPlayer bot, Order standing) {
        if (rules.isEmpty() || bot.isPassenger() || bot.containerMenu != bot.inventoryMenu) return null;
        long now = bot.level().getGameTime();
        if (now < next) return null;
        next = now + 40;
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
