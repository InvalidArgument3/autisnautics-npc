package dev.autisnautics.npc.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A standing order. This is also the task-call API a later LLM mode sits on: every order is plain data
 * (type plus a few parameters), validated by {@link dev.autisnautics.npc.ai.BotBrain#accept}, and persisted.
 */
public final class Order {
    public enum Type { FOLLOW, STAY, GOTO, GUARD, ATTACK, GATHER, CRAFT, DEPOSIT, WITHDRAW }

    public final Type type;
    @Nullable public final BlockPos pos;
    public final int radius;
    @Nullable public final UUID target;
    @Nullable public final String blocks; // GATHER: block id or #tag; CRAFT: item id, or @block for a tool that can harvest it; DEPOSIT, WITHDRAW: item id or #tag, null = all
    public final int count;               // GATHER: blocks to mine, 0 = until full; CRAFT: how many to make; DEPOSIT, WITHDRAW: how many items, 0 = all
    public int progress;                  // how much of count is done
    @Nullable public final Order resume;  // what to go back to
    /** CRAFT: its own crafting table and furnace, to be picked up again. */
    public final List<BlockPos> placed = new ArrayList<>(0);
    /** GATHER: has already tried to get a better tool (not saved). */
    boolean triedTool;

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

    /**
     * @param item   what to make, or "@block" for any tool that can harvest the block
     * @param around look for material within radius of here
     */
    public static Order craft(String item, int count, BlockPos around, int radius, @Nullable Order resume) {
        return new Order(Type.CRAFT, around.immutable(), radius, null, item, count, resume);
    }
    public static Order deposit(BlockPos container, @Nullable String item, int count, @Nullable Order resume) {
        return new Order(Type.DEPOSIT, container.immutable(), 0, null, item, count, resume);
    }
    public static Order withdraw(BlockPos container, @Nullable String item, int count, @Nullable Order resume) {
        return new Order(Type.WITHDRAW, container.immutable(), 0, null, item, count, resume);
    }

    /** What a bot returns to after an errand: its standing order, not another errand. */
    @Nullable
    public Order standing() {
        return switch (type) {
            case FOLLOW, STAY, GUARD -> this;
            case GATHER, GOTO -> null;
            default -> resume == null ? null : resume.standing();
        };
    }

    public Component describe() {
        return switch (type) {
            case FOLLOW -> Component.translatable("autisnautics_npc.order.follow");
            case STAY -> Component.translatable("autisnautics_npc.order.stay", pos.toShortString());
            case GOTO -> Component.translatable("autisnautics_npc.order.goto", pos.toShortString());
            case GUARD -> Component.translatable("autisnautics_npc.order.guard", pos.toShortString(), radius);
            case ATTACK -> Component.translatable("autisnautics_npc.order.attack");
            case GATHER -> count > 0
                ? Component.translatable("autisnautics_npc.order.gather_n", blocks, progress, count)
                : Component.translatable("autisnautics_npc.order.gather", blocks, progress);
            case CRAFT -> Component.translatable("autisnautics_npc.order.craft", Crafter.goalName(this), progress, count);
            case DEPOSIT -> Component.translatable("autisnautics_npc.order.deposit", pos.toShortString());
            case WITHDRAW -> Component.translatable("autisnautics_npc.order.withdraw", pos.toShortString());
        };
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putString("type", type.name());
        if (pos != null) t.putLong("pos", pos.asLong());
        if (radius != 0) t.putInt("radius", radius);
        if (target != null) t.putUUID("target", target);
        if (blocks != null) t.putString("blocks", blocks);
        if (count != 0) t.putInt("count", count);
        if (progress != 0) t.putInt("progress", progress);
        if (!placed.isEmpty()) t.putLongArray("placed", placed.stream().mapToLong(BlockPos::asLong).toArray());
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
        if (pos == null && type != Type.FOLLOW && type != Type.ATTACK) return follow();
        if ((type == Type.CRAFT || type == Type.GATHER) && !t.contains("blocks")) return follow();
        Order o = new Order(type, pos, t.getInt("radius"), t.hasUUID("target") ? t.getUUID("target") : null,
            t.contains("blocks") ? t.getString("blocks") : null, t.getInt("count"),
            t.contains("resume") ? load(t.getCompound("resume")) : null);
        o.progress = t.getInt("progress");
        for (long p : t.getLongArray("placed")) o.placed.add(BlockPos.of(p));
        return o;
    }
}
