package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.ai.TeamGoal;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** All bots on the server, stored in data/autisnautics_npc_bots.dat of the overworld. */
public final class BotRegistry extends SavedData {
    public static final String ID = "autisnautics_npc_bots";
    public final Settlement director=new Settlement();
    public final TerrainZones zones=new TerrainZones();
    private final Set<UUID> markedOnly = new LinkedHashSet<>(); // owners whose bots take only from marked containers
    private final Set<dev.autisnautics.npc.compat.LandClaims.Claim> npcBlocked = new LinkedHashSet<>(); // claims that keep out other players' bots
    private final Map<UUID, BotRecord> bots = new LinkedHashMap<>();
    private final Set<UUID> spentContracts = new LinkedHashSet<>(); // tickets of contracts already placed

    public static final SavedData.Factory<BotRegistry> FACTORY = new SavedData.Factory<>(BotRegistry::new, BotRegistry::load, null);

    public static BotRegistry load(CompoundTag tag, HolderLookup.Provider provider) {
        BotRegistry r = new BotRegistry();
        ListTag list = tag.getList("bots", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            BotRecord rec = BotRecord.load(list.getCompound(i));
            r.bots.put(rec.id, rec);
        }
        ListTag teams = tag.getList("teams", Tag.TAG_COMPOUND);
        for (int i = 0; i < teams.size(); i++) {
            CompoundTag saved = teams.getCompound(i);
            TeamGoal goal = TeamGoal.restore(new TeamGoal.Snapshot(saved.getString("item"),
                    saved.getInt("left"), saved.getInt("failures"), saved.getIntArray("preferences"),
                    saved.getLongArray("retry"),
                    saved.contains("destination") ? new TeamGoal.Destination(saved.getString("destination"), saved.getLong("port")) : null,
                    saved.getIntArray("cargo"), saved.getInt("missed")));
            if (goal == null) continue;
            var item = net.minecraft.resources.ResourceLocation.tryParse(goal.item);
            if (item == null || !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(item)) continue;
            UUID owner = null;
            for (int slot = 0; slot < goal.size(); slot++) {
                String key = "member" + slot;
                if (!saved.hasUUID(key)) continue;
                BotRecord member = r.get(saved.getUUID(key));
                if (member == null || member.team != null || member.order.standing() != member.order) continue;
                if (owner == null) owner = member.owner;
                if (!owner.equals(member.owner)) continue;
                member.team = goal;
                member.teamSlot = slot;
            }
            for (int slot=0;slot<goal.size();slot++) {
                var member = saved.hasUUID("member"+slot) ? r.get(saved.getUUID("member"+slot)) : null;
                if (member==null || member.team!=goal || member.teamSlot!=slot) goal.abandon(slot);
            }
        }
        r.director.load(new String(tag.getByteArray("settlement"),java.nio.charset.StandardCharsets.UTF_8));
        r.zones.load(tag.getList("terrainZones",Tag.TAG_COMPOUND));
        for (Tag ticket : tag.getList("spentContracts", Tag.TAG_INT_ARRAY)) r.spentContracts.add(NbtUtils.loadUUID(ticket));
        for (Tag owner : tag.getList("markedOnly", Tag.TAG_INT_ARRAY)) r.markedOnly.add(NbtUtils.loadUUID(owner));
        for (Tag raw : tag.getList("npcBlockedClaims", Tag.TAG_COMPOUND))
            if (raw instanceof CompoundTag claim && claim.hasUUID("owner"))
                r.npcBlocked.add(new dev.autisnautics.npc.compat.LandClaims.Claim(claim.getUUID("owner"), claim.getInt("sub")));
        return r;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        ListTag list = new ListTag();
        Map<TeamGoal, CompoundTag> members = new LinkedHashMap<>();
        Map<TeamGoal, int[]> progress = new LinkedHashMap<>();
        for (BotRecord r : bots.values()) {
            CompoundTag saved = r.save();
            list.add(saved);
            if (r.team == null) continue;
            int[] counts = progress.computeIfAbsent(r.team, goal -> new int[goal.size()]);
            if (r.entity != null) {
                var brain = r.entity.brain;
                counts[r.teamSlot] = brain.batchProgress();
                saved.put("order", brain.checkpointOrder().save());
            }
            members.computeIfAbsent(r.team, goal -> new CompoundTag()).putUUID("member" + r.teamSlot, r.id);
        }
        ListTag teams = new ListTag();
        members.forEach((goal, ids) -> {
            var snapshot = goal.checkpoint(progress.get(goal));
            ids.putString("item", snapshot.item());
            ids.putInt("left", snapshot.left());
            ids.putInt("failures", snapshot.failures());
            ids.putIntArray("preferences", snapshot.preferences());
            ids.putLongArray("retry", snapshot.retry());
            if (snapshot.destination()!=null) {
                ids.putString("destination",snapshot.destination().dimension());
                ids.putLong("port",snapshot.destination().pos());
                ids.putIntArray("cargo",snapshot.cargo());
                ids.putInt("missed",snapshot.missed());
            }
            teams.add(ids);
        });
        tag.put("teams", teams);
        tag.put("bots", list);
        tag.putByteArray("settlement",director.save().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        tag.put("terrainZones",zones.save());
        ListTag spent = new ListTag();
        for (UUID ticket : spentContracts) spent.add(NbtUtils.createUUID(ticket));
        tag.put("spentContracts", spent);
        ListTag marked = new ListTag();
        for (UUID owner : markedOnly) marked.add(NbtUtils.createUUID(owner));
        tag.put("markedOnly", marked);
        ListTag blocked = new ListTag();
        for (var claim : npcBlocked) {
            CompoundTag saved = new CompoundTag();
            saved.putUUID("owner", claim.owner());
            saved.putInt("sub", claim.sub());
            blocked.add(saved);
        }
        tag.put("npcBlockedClaims", blocked);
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
    public boolean contractSpent(UUID ticket) { return spentContracts.contains(ticket); }
    public void spendContract(UUID ticket) { spentContracts.add(ticket); }
    public boolean markedOnly(UUID owner) { return markedOnly.contains(owner); }
    public boolean anyNpcsBlocked() { return !npcBlocked.isEmpty(); }
    public boolean npcsBlocked(dev.autisnautics.npc.compat.LandClaims.Claim claim) { return npcBlocked.contains(claim); }
    public void setNpcsBlocked(dev.autisnautics.npc.compat.LandClaims.Claim claim, boolean blocked) {
        if (blocked) npcBlocked.add(claim); else npcBlocked.remove(claim);
        // Positions remembered before the change may be stale: a bot now inside is left to walk out.
        for (var record : all()) if (record.entity != null) record.entity.freeLevel = null;
    }
    public void setMarkedOnly(UUID owner, boolean on) {
        if (on) markedOnly.add(owner); else markedOnly.remove(owner);
    }
}
