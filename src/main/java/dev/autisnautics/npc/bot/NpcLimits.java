package dev.autisnautics.npc.bot;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player and global NPC group size limits, persisted in data/autisnautics_npc_limits.dat.
 */
public final class NpcLimits extends SavedData {
    public static final String ID = "autisnautics_npc_limits";
    public static final SavedData.Factory<NpcLimits> FACTORY = new SavedData.Factory<>(NpcLimits::new, NpcLimits::load, null);

    @Nullable
    private Integer globalLimit;
    private final Map<UUID, Integer> playerLimits = new LinkedHashMap<>();

    public void setGlobalLimit(int max) {
        this.globalLimit = Math.max(0, max);
        setDirty();
    }

    public void clearGlobalLimit() {
        this.globalLimit = null;
        setDirty();
    }

    public void setPlayerLimit(UUID player, int max) {
        this.playerLimits.put(player, Math.max(0, max));
        setDirty();
    }

    public void clearPlayerLimit(UUID player) {
        if (this.playerLimits.remove(player) != null) setDirty();
    }

    @Nullable
    public Integer getGlobalLimit() {
        return globalLimit;
    }

    @Nullable
    public Integer getPlayerLimit(UUID player) {
        return playerLimits.get(player);
    }

    public int getEffectiveLimit(UUID player, int defaultLimit) {
        Integer specific = playerLimits.get(player);
        if (specific != null) return specific;
        return globalLimit != null ? globalLimit : defaultLimit;
    }

    public int getEffectiveGlobalLimit(int defaultLimit) {
        return globalLimit != null ? globalLimit : defaultLimit;
    }

    public static NpcLimits load(CompoundTag tag, HolderLookup.Provider provider) {
        NpcLimits limits = new NpcLimits();
        if (tag.contains("globalLimit", Tag.TAG_INT)) {
            limits.globalLimit = Math.max(0, tag.getInt("globalLimit"));
        }
        ListTag list = tag.getList("playerLimits", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (entry.hasUUID("uuid") && entry.contains("limit", Tag.TAG_INT)) {
                limits.playerLimits.put(entry.getUUID("uuid"), Math.max(0, entry.getInt("limit")));
            }
        }
        return limits;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        if (globalLimit != null) {
            tag.putInt("globalLimit", globalLimit);
        }
        ListTag list = new ListTag();
        for (Map.Entry<UUID, Integer> e : playerLimits.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("uuid", e.getKey());
            entry.putInt("limit", e.getValue());
            list.add(entry);
        }
        tag.put("playerLimits", list);
        return tag;
    }
}
