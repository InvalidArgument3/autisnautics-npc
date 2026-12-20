package dev.autisnautics.npc.bot;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** All bots on the server, stored in data/autisnautics_npc_bots.dat of the overworld. */
public final class BotRegistry extends SavedData {
    public static final String ID = "autisnautics_npc_bots";
    public final TerrainZones zones=new TerrainZones();
    private final Map<UUID, BotRecord> bots = new LinkedHashMap<>();

    public static final SavedData.Factory<BotRegistry> FACTORY = new SavedData.Factory<>(BotRegistry::new, BotRegistry::load, null);

    public static BotRegistry load(CompoundTag tag, HolderLookup.Provider provider) {
        BotRegistry r = new BotRegistry();
        ListTag list = tag.getList("bots", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            BotRecord rec = BotRecord.load(list.getCompound(i));
            r.bots.put(rec.id, rec);
        }
        r.zones.load(tag.getList("terrainZones",Tag.TAG_COMPOUND));
        return r;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        for (BotRecord r : bots.values()) list.add(r.save());
        tag.put("bots", list);
        tag.put("terrainZones",zones.save());
        return tag;
    }

    @Override
    public boolean isDirty() {
        return true; // orders and positions change all the time; the file is small
    }

    public Collection<BotRecord> all() { return bots.values(); }
    public BotRecord get(UUID id) { return bots.get(id); }
    public void add(BotRecord r) { bots.put(r.id, r); }
    public void remove(UUID id) { bots.remove(id); }
}
