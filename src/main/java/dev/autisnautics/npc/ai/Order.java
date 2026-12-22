package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.build.CreateSchematic;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A standing order. This is also the task-call API a later LLM mode sits on: every order is plain data
 * (type plus a few parameters), validated by {@link dev.autisnautics.npc.ai.BotBrain#accept}, and persisted.
 */
public final class Order {
    public enum Type { FOLLOW, STAY, GOTO, GUARD, ATTACK, GATHER, CRAFT, DEPOSIT, WITHDRAW, BUILD, SAY, GIVE, SIT, BREED, ENCODE, INSTALL_PATTERN, ME_FLUID, FISH, BUY, SELL, BANK_IN, BANK_OUT, SORT }

    public final Type type;
    @Nullable public final BlockPos pos;
    public final int radius;
    @Nullable public final UUID target;
    @Nullable public final String blocks; // GATHER: block id or #tag; CRAFT: item id, or @block for a tool that can harvest it; DEPOSIT, WITHDRAW: item id or #tag, null = all
    public final int count;               // GATHER: blocks to mine, 0 = until full; CRAFT: how many to make; DEPOSIT, WITHDRAW: how many items, 0 = all; BUILD: facing as a 2D direction value
    public long machineOutput; // Target items collected directly from Create processing handlers.
    public int progress;                  // how much of count is done
    @Nullable public final Order resume;  // what to go back to
    /** CRAFT: its own crafting table and furnace, to be picked up again. */
    public final List<BlockPos> placed = new ArrayList<>(0);
    /** GATHER: has already tried to get a better tool (not saved). */
    int toolAttempts;
    int scoutStops, scoutIndex;
    @Nullable CableFace face;
    @Nullable BlockPos remoteProvider;
    boolean handheld, meBucket, ender;
    boolean meCraft, meSubmitted;
    long meTimeout;
    boolean automatic;
    boolean supply;
    int batchFluid;
    final java.util.Set<String> mixerSupplies = new java.util.HashSet<>();
    final java.util.Set<String> supplyAttempts = new java.util.HashSet<>();
    boolean checkedHarnessSupply;
    int harnessCheckedAt;
    boolean scoutAway;
    public boolean scouting() { return type == Type.CRAFT && scoutAway && pos != null; }
    @Nullable BlockPos scoutSite;
    BlockPos workCenter() { return scoutSite == null ? pos : scoutSite; }
    int initialStock = -1; // CRAFT requests additional items, including picked-up drops
    /** BUILD: item ids fetching already gave up on, so the builder does not loop on them (not saved). */
    public final List<String> gaveUp = new ArrayList<>(0);
    /** BUILD: the item a fetch trip is getting right now, and how many were carried when it set out (not saved). */
    @Nullable public String fetchingItem;
    public int fetchingHave;
    public CreateSchematic schematic;
    /** SORT: what it has taken out of an inbox and not put down yet. Everything else it carries is its own. */
    public final List<Cargo> cargo = new ArrayList<>(0);

    /** {@code count} items like {@code item} (its own count is ignored), taken from the container at {@code from}. */
    public record Cargo(ItemStack item, int count, BlockPos from) {}

    /** One pass of sorting the owner's inboxes; {@code from} is where it started. */
    public static Order sort(BlockPos from, @Nullable Order resume) {
        return new Order(Type.SORT, from.immutable(), 0, null, null, 0, resume);
    }

    public boolean reservedForBuild(BlockPos p) {
        for(Order parent=this;parent!=null;parent=parent.resume)
            if(parent.schematic!=null && parent.schematic.targets().contains(p)) return true;
        return false;
    }

    public static Order schematic(BlockPos anchor, CreateSchematic data) {
        Order o=build("Create",anchor,0);
        o.schematic=data;
        return o;
    }

    private Order(Type type, @Nullable BlockPos pos, int radius, @Nullable UUID target, @Nullable String blocks, int count, @Nullable Order resume) {
        this.type = type; this.pos = pos; this.radius = radius; this.target = target; this.blocks = blocks; this.count = count; this.resume = resume;
    }

    public static Order follow() { return new Order(Type.FOLLOW, null, 0, null, null, 0, null); }
    public static Order stay(BlockPos pos) { return new Order(Type.STAY, pos.immutable(), 0, null, null, 0, null); }
    public static Order goTo(BlockPos pos) { return new Order(Type.GOTO, pos.immutable(), 0, null, null, 0, null); }
    public static Order guard(BlockPos pos, int radius) { return new Order(Type.GUARD, pos.immutable(), radius, null, null, 0, null); }
    public static Order attack(UUID target, @Nullable Order resume) {
        Order r = resume != null && resume.type == Type.ATTACK ? resume.resume : resume;
        return new Order(Type.ATTACK, null, 0, target, null, 0, r);
    }
    public static Order gather(String blocks, BlockPos anchor, int radius, int count) {
        return new Order(Type.GATHER, anchor.immutable(), radius, null, blocks, count, null);
    }

    String marketDimension;
    int priceLimit;
    public boolean banking() { return type==Type.BANK_IN || type==Type.BANK_OUT; }
    public static Order bank(boolean deposit,BlockPos pos,String dimension,String coin,int count,Order resume) {
        var order=new Order(deposit?Type.BANK_IN:Type.BANK_OUT,pos.immutable(),0,null,coin,count,resume);
        order.marketDimension=dimension;
        return order;
    }

    public static Order buy(BlockPos pos,String dimension,String item,int count,int budget,Order resume) {
        return trade(false,pos,dimension,item,count,budget,resume);
    }

    public static Order trade(boolean selling,BlockPos pos,String dimension,String item,int count,int budget,Order resume) {
        var order=new Order(selling?Type.SELL:Type.BUY,pos.immutable(),0,null,item,count,resume);
        order.priceLimit=budget;
        order.marketDimension=dimension;
        return order;
    }

    public static Order fish(BlockPos pos, int count, Order resume) {
        return new Order(Type.FISH, pos.immutable(), 8, null, null, count, resume);
    }
    public static Order breed(String species, BlockPos pos, Order resume) {
        return new Order(Type.BREED, pos.immutable(), 16, null, species, 1, resume);
    }

    /**
     * @param item   what to make, or "@block" for any tool that can harvest the block
     * @param around look for material within radius of here
     */
    public static Order craft(String item, int count, BlockPos around, int radius, @Nullable Order resume) {
        return new Order(Type.CRAFT, around.immutable(), radius, null, item, count, resume);
    }
    public static Order fluidJob(BlockPos pos, String fluid, int amount, Order resume) {
        return new Order(Type.ME_FLUID, pos.immutable(), 0, null, fluid, amount, resume);
    }

    public static Order installPattern(BlockPos pos, String recipe, Order resume) {
        return new Order(Type.INSTALL_PATTERN, pos.immutable(), 0, null, recipe, 1, resume);
    }

    public static Order installVia(BlockPos terminal, CableFace face, BlockPos provider, String recipe, Order resume) {
        var order = installPattern(terminal,recipe,resume);
        order.face = face;
        order.remoteProvider = provider.immutable();
        return order;
    }

    public static Order encode(BlockPos pos, String recipe, CableFace face, Order resume) {
        var order = new Order(Type.ENCODE, pos.immutable(), 0, null, recipe, 1, resume);
        order.face = face;
        return order;
    }

    public static Order meCraft(BlockPos terminal, String item, int count, Order resume, boolean wireless) {
        Order order = withdraw(terminal, item, count, resume);
        order.meCraft = true;
        order.handheld = wireless;
        return order;
    }

    public static Order meBucket(boolean empty,BlockPos pos,String item,int count,Order resume,boolean wireless) {
        var order = empty ? deposit(pos,item,count,resume) : withdraw(pos,item,count,resume);
        order.meBucket = true;
        order.handheld = wireless;
        return order;
    }

    public static Order ender(boolean deposit,BlockPos origin,String item,int count,Order resume) {
        var order = deposit ? deposit(origin,item,count,resume) : withdraw(origin,item,count,resume);
        order.ender = true;
        return order;
    }

    public static Order handheld(boolean deposit, BlockPos origin, String item, int count, Order resume) {
        Order order = deposit ? deposit(origin, item, count, resume) : withdraw(origin, item, count, resume);
        order.handheld = true;
        return order;
    }

    public static Order deposit(BlockPos container, @Nullable String item, int count, @Nullable Order resume) {
        return new Order(Type.DEPOSIT, container.immutable(), 0, null, item, count, resume);
    }
    public static Order withdraw(BlockPos container, @Nullable String item, int count, @Nullable Order resume) {
        return new Order(Type.WITHDRAW, container.immutable(), 0, null, item, count, resume);
    }
    /** BUILD: {@code name} is the template name, {@code pos} the clicked block, {@code facing} a 2D direction value. */
    public static Order build(String name, BlockPos pos, int facing) {
        return new Order(Type.BUILD, pos.immutable(), 0, null, name, facing, null);
    }
    /** GIVE: {@code target} is who receives, {@code blocks} the item id, {@code count} how many (0 = all carried). */
    public static Order give(UUID to, String item, int count, @Nullable Order resume) {
        return new Order(Type.GIVE, null, 0, to, item, count, resume);
    }
    /** SAY: {@code text} in {@code blocks}; said once, then back to {@code resume}. */
    public static Order say(String text, @Nullable Order resume) {
        return new Order(Type.SAY, null, 0, null, text, 0, resume);
    }
    /** SIT: {@code pos} is the seat block, or null to find the nearest available seat. */
    public static Order sit(@Nullable BlockPos pos) {
        return new Order(Type.SIT, pos != null ? pos.immutable() : null, 0, null, null, 0, null);
    }

    /** What a bot returns to after an errand: its standing order, not another errand. */
    @Nullable
    public Order standing() {
        return switch (type) {
            case FOLLOW, STAY, GUARD, SIT -> this;
            case GATHER, GOTO -> null;
            default -> resume == null ? null : resume.standing();
        };
    }

    public Component describe() {
        if (ender) return Component.literal((type==Type.DEPOSIT ? "Ender Chest deposit " : "Ender Chest withdrawal ") + blocks);
        if (meBucket) return Component.literal((type==Type.DEPOSIT ? "Empty into ME " : "Fill from ME ") + blocks + " " + progress + "/" + count);
        return switch (type) {
            case FOLLOW -> Component.translatable("autisnautics_npc.order.follow");
            case STAY -> Component.translatable("autisnautics_npc.order.stay", pos.toShortString());
            case GOTO -> Component.translatable("autisnautics_npc.order.goto", pos.toShortString());
            case GUARD -> Component.translatable("autisnautics_npc.order.guard", pos.toShortString(), radius);
            case ATTACK -> Component.translatable("autisnautics_npc.order.attack");
            case GATHER -> count > 0
                ? Component.translatable("autisnautics_npc.order.gather_n", blocks, progress, count)
                : Component.translatable("autisnautics_npc.order.gather", blocks, progress);
            case ME_FLUID -> Component.literal("Request " + count + " mB of " + blocks + " at " + pos.toShortString());
            case INSTALL_PATTERN -> Component.literal("Install " + blocks + " at " + pos.toShortString());
            case ENCODE -> Component.literal("Encode " + blocks + " at " + pos.toShortString());
            case BANK_IN, BANK_OUT -> Component.literal((type==Type.BANK_IN?"Depositing ":"Withdrawing ")+count+" "+blocks);
            case SELL -> Component.literal("Selling "+count+" "+blocks+" for at least "+priceLimit+" spurs");
            case BUY -> Component.literal("Buying "+count+" "+blocks+" for up to "+priceLimit+" spurs");
            case FISH -> Component.literal("Fishing " + progress + "/" + count);
            case SORT -> Component.translatable("autisnautics_npc.order.sort", progress);
            case BREED -> Component.literal("Breeding " + blocks);
            case CRAFT -> Component.translatable("autisnautics_npc.order.craft", Crafter.goalName(this), progress, count);
            case DEPOSIT -> handheld ? Component.literal("ME deposit " + blocks + (automatic ? " via " + pos.toShortString() : ""))
                : Component.translatable("autisnautics_npc.order.deposit", pos.toShortString());
            case WITHDRAW -> meCraft ? Component.literal("ME request " + progress + "/" + count + " " + blocks
                + (handheld ? " (wireless)" : " at " + pos.toShortString()))
                : Component.translatable("autisnautics_npc.order.withdraw", pos.toShortString());
            case BUILD -> Component.translatable("autisnautics_npc.order.build", blocks, pos.toShortString());
            case SAY -> Component.translatable("autisnautics_npc.order.say", blocks);
            case GIVE -> Component.translatable("autisnautics_npc.order.give", progress, blocks);
            case SIT -> pos != null
                ? Component.translatable("autisnautics_npc.order.sit_at", pos.toShortString())
                : Component.translatable("autisnautics_npc.order.sit");
        };
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putString("type", type.name());
        if (pos != null) t.putLong("pos", pos.asLong());
        if (radius != 0) t.putInt("radius", radius);
        if (target != null) t.putUUID("target", target);
        if(banking()) t.putString("marketDimension",marketDimension);
        if(type==Type.BUY || type==Type.SELL) {
            t.putString("marketDimension",marketDimension);
            t.putInt(type==Type.BUY?"maxSpurs":"minSpurs",priceLimit);
        }
        if (blocks != null) t.putString("blocks", blocks);
        if (count != 0) t.putInt("count", count);
        if (initialStock >= 0) t.putInt("initialStock", initialStock);
        if (meCraft) {
            t.putBoolean("meCraft", true);
            t.putBoolean("meSubmitted", meSubmitted);
            t.putLong("meTimeout", meTimeout);
        }
        if (face != null) face.save(t);
        if (remoteProvider != null) t.putLong("remoteProvider",remoteProvider.asLong());
        if (meBucket) t.putBoolean("meBucket",true);
        if (ender) t.putBoolean("ender",true);
        if (handheld) t.putBoolean("handheld", true);
        if (automatic) t.putBoolean("automatic", true);
        if (supply) t.putBoolean("supply", true);
        if (supply && batchFluid>0) t.putInt("batchFluid",batchFluid);
        if (!mixerSupplies.isEmpty()) {
            var supplies = new net.minecraft.nbt.ListTag();
            for (String id : mixerSupplies) supplies.add(net.minecraft.nbt.StringTag.valueOf(id));
            t.put("mixerSupplies",supplies);
        }
        if (!supplyAttempts.isEmpty()) {
            var attempted = new net.minecraft.nbt.ListTag();
            for (String id : supplyAttempts) attempted.add(net.minecraft.nbt.StringTag.valueOf(id));
            t.put("supplyAttempts", attempted);
        }
        if (scoutAway) t.putBoolean("scoutAway", true);
        if (scoutStops > 0) t.putInt("scoutStops", scoutStops);
        if (scoutIndex > 0) t.putInt("scoutIndex", scoutIndex);
        if (scoutSite != null) t.putLong("scoutSite", scoutSite.asLong());
        if (toolAttempts > 0) t.putInt("toolAttempts", toolAttempts);
        if(machineOutput>0)t.putLong("machineOutput",machineOutput);
        if (progress != 0) t.putInt("progress", progress);
        if (!placed.isEmpty()) t.putLongArray("placed", placed.stream().mapToLong(BlockPos::asLong).toArray());
        if (schematic!=null) {
            t.put("schematic",schematic.save());
            if(fetchingItem!=null) {
                t.putString("fetching",fetchingItem);
                t.putInt("fetchingHave",fetchingHave);
            }
            t.putString("unavailable",String.join(",",gaveUp));
        }
        if (!cargo.isEmpty()) {
            var registries = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().registryAccess();
            var list = new net.minecraft.nbt.ListTag();
            for (Cargo c : cargo) {
                var entry = new CompoundTag();
                entry.put("item", c.item().copyWithCount(1).save(registries));
                entry.putInt("count", c.count());
                entry.putLong("from", c.from().asLong());
                list.add(entry);
            }
            t.put("cargo", list);
        }
        if (resume != null) t.put("resume", resume.save());
        return t;
    }

    public static Order load(CompoundTag t) {
        Type type;
        try {
            type = Type.valueOf(t.getString("type"));
        } catch (IllegalArgumentException e) {
            return follow();
        }
        BlockPos pos = t.contains("pos") ? BlockPos.of(t.getLong("pos")) : null;
        if (pos == null && type != Type.FOLLOW && type != Type.ATTACK && type != Type.SAY && type != Type.GIVE && type != Type.SIT) return follow();
        if ((type == Type.INSTALL_PATTERN || type == Type.BREED || type == Type.CRAFT || type == Type.GATHER || type == Type.BUILD || type == Type.SAY || type == Type.GIVE) && !t.contains("blocks")) return follow();
        if (type == Type.ME_FLUID && (!t.contains("blocks") || t.getInt("count") <= 0)) return follow();
        if (type == Type.GIVE && !t.hasUUID("target")) return follow();
        Order o = new Order(type, pos, t.getInt("radius"), t.hasUUID("target") ? t.getUUID("target") : null,
            t.contains("blocks") ? t.getString("blocks") : null, t.getInt("count"),
            t.contains("resume") ? load(t.getCompound("resume")) : null);
        if(type==Type.BUILD && t.contains("schematic")) {
            o.schematic=CreateSchematic.load(t.getCompound("schematic"));
            if(t.contains("fetching")) {
                o.fetchingItem=t.getString("fetching");
                o.fetchingHave=t.getInt("fetchingHave");
            }
            if(!t.getString("unavailable").isBlank()) o.gaveUp.addAll(List.of(t.getString("unavailable").split(",")));
        }
        if (t.contains("initialStock")) o.initialStock = t.getInt("initialStock");
        o.meCraft = type == Type.WITHDRAW && o.blocks != null && o.count > 0 && t.getBoolean("meCraft");
        o.meSubmitted = o.meCraft && t.getBoolean("meSubmitted");
        o.meTimeout = t.getLong("meTimeout");
        o.face = CableFace.load(t);
        if (type == Type.INSTALL_PATTERN && (o.face != null || t.contains("remoteProvider"))) {
            if (o.face == null || o.face.side()==null || !o.face.part().equals("ae2:pattern_access_terminal")
                    || !t.contains("remoteProvider",4) || pos==null || o.blocks==null) return follow();
            o.remoteProvider=BlockPos.of(t.getLong("remoteProvider"));
        }
        if (type == Type.ENCODE && (o.face == null || o.blocks == null || !o.face.part().equals("ae2:pattern_encoding_terminal"))) return follow();
        o.meBucket = (type==Type.DEPOSIT || type==Type.WITHDRAW) && t.getBoolean("meBucket");
        o.handheld = (type == Type.DEPOSIT || type == Type.WITHDRAW) && t.getBoolean("handheld");
        o.ender = (type==Type.DEPOSIT || type==Type.WITHDRAW) && t.getBoolean("ender");
        o.automatic = type == Type.DEPOSIT && t.getBoolean("automatic");
        o.supply = type == Type.WITHDRAW && t.getBoolean("supply");
        if (o.supply) o.batchFluid=t.getInt("batchFluid");
        for (var id : t.getList("supplyAttempts", net.minecraft.nbt.Tag.TAG_STRING)) o.supplyAttempts.add(id.getAsString());
        o.scoutAway = (type == Type.CRAFT || type == Type.BUILD || type == Type.BREED) && t.getBoolean("scoutAway");
        o.scoutStops = Math.clamp(t.getInt("scoutStops"), 0, ResourceSearch.MAX_POINTS);
        if (t.contains("mixerBucket")) o.mixerSupplies.add(t.getString("mixerBucket"));
        for (var id : t.getList("mixerSupplies",net.minecraft.nbt.Tag.TAG_STRING)) o.mixerSupplies.add(id.getAsString());
        o.scoutIndex = Math.clamp(t.getInt("scoutIndex"), 0, ResourceSearch.MAX_POINTS);
        if (type == Type.CRAFT && t.contains("scoutSite")) {
            BlockPos site = BlockPos.of(t.getLong("scoutSite"));
            if (site.distSqr(pos) <= 140 * 140) o.scoutSite = site;
        }
        o.toolAttempts = t.getInt("toolAttempts");
        if(type==Type.BUY || type==Type.SELL) {
            o.priceLimit=t.getInt(type==Type.BUY?"maxSpurs":"minSpurs");
            if(o.blocks==null || o.count<1 || o.priceLimit<1 || !t.contains("marketDimension")) return follow();
            o.marketDimension=t.getString("marketDimension");
        }
        if(o.banking()) {
            if(o.blocks==null || o.count<1 || o.count>64 || !t.contains("marketDimension")) return follow();
            o.marketDimension=t.getString("marketDimension");
        }
        o.machineOutput=t.getLong("machineOutput");
        o.progress = t.getInt("progress");
        for (long p : t.getLongArray("placed")) o.placed.add(BlockPos.of(p));
        if (type == Type.SORT && t.contains("cargo")) {
            var registries = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().registryAccess();
            for (var raw : t.getList("cargo", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) raw;
                ItemStack.parse(registries, entry.getCompound("item")).ifPresent(item ->
                    o.cargo.add(new Cargo(item, entry.getInt("count"), BlockPos.of(entry.getLong("from")))));
            }
        }
        return o;
    }
}
