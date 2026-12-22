package dev.autisnautics.npc.sort;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.*;

/**
 * Persists per-owner container sorting roles, filter rules, and smart-match settings
 * in overworld SavedData so any IItemHandler container (or AE2 interface) can participate
 * in Copper-Golem-style NPC sorting without needing a copper chest.
 */
public final class SortRegistry extends SavedData {
    private static final String DATA_NAME = "autisnautics_npc_sort";
    public static final int MAX_CONTAINERS_PER_OWNER = 256;

    private final Map<Key, SortFilter.ContainerEntry> entries = new LinkedHashMap<>();

    public record Key(String dimension, long posLong) {}

    public SortRegistry() {}

    public static SortRegistry get(ServerLevel level) {
        return get(level.getServer());
    }

    public static SortRegistry get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
            new Factory<>(SortRegistry::new, SortRegistry::load),
            DATA_NAME
        );
    }

    public static SortRegistry load(CompoundTag tag, HolderLookup.Provider provider) {
        SortRegistry reg = new SortRegistry();
        ListTag list = tag.getList("containers", Tag.TAG_COMPOUND);
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag c)) continue;
            String dim = c.getString("dim");
            long pos = c.getLong("pos");
            if (dim.isEmpty() || !c.hasUUID("owner")) continue;
            UUID owner = c.getUUID("owner");
            SortFilter.Role role = SortFilter.Role.byName(c.getString("role"));
            boolean smart = !c.contains("smart") || c.getBoolean("smart");
            List<String> rawRules = new ArrayList<>();
            ListTag rt = c.getList("rules", Tag.TAG_STRING);
            for (Tag s : rt) rawRules.add(s.getAsString());
            List<SortFilter.Rule> rules = SortFilter.sanitizeRules(rawRules);
            if (role != SortFilter.Role.NONE || !rules.isEmpty()) {
                reg.entries.put(new Key(dim, pos), new SortFilter.ContainerEntry(dim, pos, owner, role, rules, smart));
            }
        }
        return reg;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        for (SortFilter.ContainerEntry e : entries.values()) {
            CompoundTag c = new CompoundTag();
            c.putString("dim", e.dimension());
            c.putLong("pos", e.posLong());
            c.putUUID("owner", e.owner());
            c.putString("role", e.role().name());
            c.putBoolean("smart", e.smartMatch());
            ListTag rt = new ListTag();
            for (SortFilter.Rule r : e.rules()) {
                rt.add(StringTag.valueOf(r.raw()));
            }
            c.put("rules", rt);
            list.add(c);
        }
        tag.put("containers", list);
        return tag;
    }

    @Nullable
    public SortFilter.ContainerEntry get(String dimension, BlockPos pos) {
        return entries.get(new Key(dimension, pos.asLong()));
    }

    /**
     * Save or remove a container sort entry. Returns false if the owner has hit the container cap.
     */
    public boolean put(String dimension, BlockPos pos, UUID owner, SortFilter.Role role, List<String> rawRules, boolean smartMatch) {
        Key key = new Key(dimension, pos.asLong());
        List<SortFilter.Rule> rules = SortFilter.sanitizeRules(rawRules);
        if (role == SortFilter.Role.NONE && rules.isEmpty()) {
            if (entries.remove(key) != null) setDirty();
            return true;
        }
        if (!entries.containsKey(key)) {
            long owned = entries.values().stream().filter(e -> e.owner().equals(owner)).count();
            if (owned >= MAX_CONTAINERS_PER_OWNER) return false;
        }
        entries.put(key, new SortFilter.ContainerEntry(dimension, pos.asLong(), owner, role, rules, smartMatch));
        setDirty();
        return true;
    }

    public boolean remove(String dimension, BlockPos pos) {
        boolean removed = entries.remove(new Key(dimension, pos.asLong())) != null;
        if (removed) setDirty();
        return removed;
    }

    public List<SortFilter.ContainerEntry> forOwner(UUID owner, String dimension) {
        List<SortFilter.ContainerEntry> out = new ArrayList<>();
        for (SortFilter.ContainerEntry e : entries.values()) {
            if (e.owner().equals(owner) && e.dimension().equals(dimension)) {
                out.add(e);
            }
        }
        return out;
    }

    public List<SortFilter.ContainerEntry> inboxes(UUID owner, String dimension) {
        List<SortFilter.ContainerEntry> out = new ArrayList<>();
        for (SortFilter.ContainerEntry e : entries.values()) {
            if (e.owner().equals(owner) && e.dimension().equals(dimension) && e.role() == SortFilter.Role.INBOX) {
                out.add(e);
            }
        }
        return out;
    }

    public int countForOwner(UUID owner) {
        int n = 0;
        for (SortFilter.ContainerEntry e : entries.values()) {
            if (e.owner().equals(owner)) n++;
        }
        return n;
    }
}
