package dev.autisnautics.npc.bot;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;

/** NBT serialization adapter for {@link TodoList}, kept separate so {@code TodoList} stays pure Java. */
public final class TodoNbt {
    private TodoNbt() {}

    public static CompoundTag save(TodoList todo) {
        CompoundTag t = new CompoundTag();
        t.putInt("nextId", todo.nextId());
        t.putBoolean("running", todo.running);
        ListTag list = new ListTag();
        for (TodoList.Step s : todo.steps()) {
            CompoundTag st = new CompoundTag();
            st.putString("id", s.id);
            st.putString("action", s.action.key);
            st.putString("target", s.target);
            st.putInt("count", s.count);
            st.putInt("radius", s.radius);
            st.putInt("x", s.x);
            st.putInt("y", s.y);
            st.putInt("z", s.z);
            if (!s.note.isEmpty()) st.putString("note", s.note);
            st.putString("status", s.status.name());
            if (!s.statusNote.isEmpty()) st.putString("statusNote", s.statusNote);
            list.add(st);
        }
        t.put("steps", list);
        return t;
    }

    public static void load(TodoList todo, @Nullable CompoundTag t) {
        todo.clear();
        if (t == null || t.isEmpty()) {
            todo.setNextId(1);
            return;
        }
        todo.setNextId(Math.max(1, t.getInt("nextId")));
        todo.running = t.getBoolean("running");
        ListTag list = t.getList("steps", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && todo.size() < TodoList.MAX_STEPS; i++) {
            CompoundTag st = list.getCompound(i);
            String id = st.getString("id");
            TodoList.Action action = TodoList.Action.parse(st.getString("action"));
            if (id.isEmpty() || action == null) continue;
            int radius = st.contains("radius") ? st.getInt("radius") : TodoList.DEFAULT_RADIUS;
            TodoList.Status status = TodoList.Status.byName(st.getString("status"));
            if (status == TodoList.Status.ACTIVE && !todo.running) status = TodoList.Status.PENDING;
            todo.addLoaded(new TodoList.Step(
                id, action, st.getString("target"), st.getInt("count"), radius,
                st.getInt("x"), st.getInt("y"), st.getInt("z"),
                st.getString("note"), status, st.getString("statusNote")
            ));
        }
    }
}
