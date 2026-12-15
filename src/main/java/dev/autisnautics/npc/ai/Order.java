package dev.autisnautics.npc.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * A standing order. This is also the task-call API a later LLM mode sits on: every order is plain data
 * (type plus a few parameters), validated by {@link dev.autisnautics.npc.ai.BotBrain#accept}, and persisted.
 */
public final class Order {
    public enum Type { FOLLOW, STAY, GOTO, GUARD, ATTACK, GATHER }

    public final Type type;
    @Nullable public final BlockPos pos;
    public final int radius;
    @Nullable public final UUID target;
    @Nullable public final String blocks; // block id or #tag for GATHER
    public final int count;               // GATHER: blocks to mine, 0 = until full
    public int progress;                  // GATHER: blocks mined so far
    @Nullable public final Order resume;  // ATTACK: what to go back to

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
        Order o = new Order(type, pos, t.getInt("radius"), t.hasUUID("target") ? t.getUUID("target") : null,
            t.contains("blocks") ? t.getString("blocks") : null, t.getInt("count"),
            t.contains("resume") ? load(t.getCompound("resume")) : null);
        o.progress = t.getInt("progress");
        return o;
    }
}
