package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import dev.autisnautics.npc.ai.Formation;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.llm.WorkGoal;
import dev.autisnautics.npc.llm.Reminders;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * What survives a restart besides the bot's own playerdata file (which vanilla writes: inventory, equipment,
 * position, health, effects, and any player attachments other mods keep, e.g. curios).
 */
public final class BotRecord {
    public final UUID id;
    public final String name;
    public UUID owner;
    public String ownerName;
    @Nullable public String skinValue, skinSignature;
    public final dev.autisnautics.npc.ai.StorageRoutes supplies = new dev.autisnautics.npc.ai.StorageRoutes();
    public final dev.autisnautics.npc.ai.StorageRoutes routes = new dev.autisnautics.npc.ai.StorageRoutes();
    // Membership is serialized once per team by BotRegistry.
    public dev.autisnautics.npc.ai.TeamGoal team;
    public int teamSlot;
    public Order order = Order.follow();
    public ResourceKey<Level> dimension = Level.OVERWORLD;
    public BlockPos lastPos = BlockPos.ZERO;
    @Nullable public Formation formation;
    public int place, formationRight, formationBack;
    public int group; // 0 = ungrouped
    public boolean autoEquip;
    public int starterTicks;
    public boolean gotStarter;
    public String trainerStyle = "balanced", favorite = "";
    public String trainingPlan="";
    public BlockPos trainingHome;
    public UUID trainingMember;
    public String specialty = "balanced";
    public boolean autoWaystones;
    public final dev.autisnautics.npc.llm.SkillBook skills=new dev.autisnautics.npc.llm.SkillBook();
    public boolean personal;
    public final dev.autisnautics.npc.llm.Assignment assignment=new dev.autisnautics.npc.llm.Assignment();
    public final dev.autisnautics.npc.llm.Landmarks places=new dev.autisnautics.npc.llm.Landmarks();
    public final dev.autisnautics.npc.llm.Projects projects=new dev.autisnautics.npc.llm.Projects();
    public int reviewAbove=64;
    public final java.util.Set<String> reviewActions=new java.util.TreeSet<>();
    public WorkGoal work=new WorkGoal();
    public final dev.autisnautics.npc.llm.WorkJournal journal=new dev.autisnautics.npc.llm.WorkJournal();
    public WorkGoal chatWork=new WorkGoal();
    public WorkGoal currentWork(){return chatWork.active()?chatWork:work;}
    public final dev.autisnautics.npc.llm.MachineWatches watches=new dev.autisnautics.npc.llm.MachineWatches();
    public final Reminders reminders=new Reminders();
    public boolean llmMode; // driven by the language service when its owner asks (L3); script orders otherwise
    /** Never put to sleep (tests and admin-spawned bots). */
    public boolean alwaysActive;
    /** Bot died and still needs to respawn at its spawn point (persisted across logout/restart). */
    public boolean pendingRespawn;

    // runtime only
    @Nullable public transient BotPlayer entity;
    public transient boolean sleeping = true;
    public transient int deadTicks;
    public transient boolean pendingSpawn;
    public transient String areaState = "dormant";
    public transient boolean lookaheadBlocked;
    public transient String planSource = "";
    transient int areaAge, idleTicks, retryArea;
    transient net.minecraft.world.level.ChunkPos checkedArea;

    public BotRecord(UUID id, String name, UUID owner, String ownerName) {
        this.id = id;
        this.name = name;
        this.owner = owner;
        this.ownerName = ownerName;
    }

    public boolean isOwner(ServerPlayer p) {
        return p.getUUID().equals(owner);
    }

    public static final String BOT_PROPERTY = "autisnautics_npc:bot";

    public GameProfile profile() {
        GameProfile p = new GameProfile(id, name);
        p.getProperties().put(BOT_PROPERTY, new Property(BOT_PROPERTY, "true"));
        if (skinValue != null) p.getProperties().put("textures", new Property("textures", skinValue, skinSignature));
        return p;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putUUID("id", id);
        t.putString("name", name);
        t.putUUID("owner", owner);
        t.putString("ownerName", ownerName);
        if (skinValue != null) {
            t.putString("skin", skinValue);
            if (skinSignature != null) t.putString("skinSig", skinSignature);
        }
        t.putInt("starterTicks", starterTicks);
        t.putBoolean("gotStarter", gotStarter);
        t.putString("trainingPlan",trainingPlan);
        if(trainingMember!=null) t.putUUID("trainingMember",trainingMember);
        if(trainingHome!=null) t.putLong("trainingHome",trainingHome.asLong());
        t.putString("trainerStyle",trainerStyle);
        t.putString("favorite",favorite);
        t.putString("specialty", specialty);
        t.putBoolean("autoEquip", autoEquip);
        t.putBoolean("autoWaystones", autoWaystones);
        t.put("routes", routes.save());
        t.put("supplies", supplies.save());
        t.put("assignment",assignment.save());
        t.put("order", order.save());
        t.put("watches",watches.save());
        t.put("reminders",reminders.save());
        t.putString("dim", dimension.location().toString());
        t.putLong("pos", lastPos.asLong());
        if (formation != null) {
            t.putString("formation", formation.name());
            t.putInt("place", place);
            t.putInt("right", formationRight);
            t.putInt("back", formationBack);
        }
        if (group != 0) t.putInt("group", group);
        var memory=new CompoundTag();
        skills.save().forEach(memory::putString);
        t.put("skills",memory);
        var memoryLog=new CompoundTag();
        journal.save().forEach((key,lines)->{
            var list=new net.minecraft.nbt.ListTag();
            lines.forEach(line->list.add(net.minecraft.nbt.StringTag.valueOf(line)));
            memoryLog.put(key,list);
        });
        t.put("journal",memoryLog);
        t.put("chatWork",chatWork.save());
        t.putInt("reviewAbove",reviewAbove);
        t.putString("reviewActions",String.join(",",reviewActions));
        t.put("places",places.save());
        t.put("projects",projects.save());
        t.put("workGoal",work.save());
        if(personal) t.putBoolean("personal",true);
        if (llmMode) t.putBoolean("llmMode", true);
        if (alwaysActive) t.putBoolean("alwaysActive", true);
        if (pendingRespawn) t.putBoolean("pendingRespawn", true);
        return t;
    }

    public static BotRecord load(CompoundTag t) {
        BotRecord r = new BotRecord(t.getUUID("id"), t.getString("name"), t.getUUID("owner"), t.getString("ownerName"));
        if (t.contains("skin")) {
            r.skinValue = t.getString("skin");
            r.skinSignature = t.contains("skinSig") ? t.getString("skinSig") : null;
        }
        r.starterTicks = t.getInt("starterTicks");
        r.gotStarter = t.getBoolean("gotStarter");
        r.trainingPlan=t.getString("trainingPlan");
        if(t.hasUUID("trainingMember")) r.trainingMember=t.getUUID("trainingMember");
        if(t.contains("trainingHome")) r.trainingHome=BlockPos.of(t.getLong("trainingHome"));
        if (t.contains("trainerStyle")) r.trainerStyle=t.getString("trainerStyle");
        r.favorite=t.getString("favorite");
        if (t.contains("specialty")) r.specialty = t.getString("specialty");
        r.autoEquip = t.getBoolean("autoEquip");
        r.autoWaystones = t.getBoolean("autoWaystones");
        r.routes.load(t);
        r.supplies.load(t.getList("supplies", net.minecraft.nbt.Tag.TAG_COMPOUND));
        r.order = Order.load(t.getCompound("order"));
        r.assignment.load(t.getCompound("assignment"),r.order);
        ResourceLocation dim = ResourceLocation.tryParse(t.getString("dim"));
        if (dim != null) r.dimension = ResourceKey.create(Registries.DIMENSION, dim);
        r.lastPos = BlockPos.of(t.getLong("pos"));
        if (t.contains("formation") && t.getInt("place") >= 0 && t.getInt("back") >= 3) {
            try {
                r.formation = Formation.valueOf(t.getString("formation"));
                r.place = t.getInt("place");
                r.formationRight = t.getInt("right");
                r.formationBack = t.getInt("back");
            } catch (IllegalArgumentException ignored) { /* unknown shape: ordinary follow */ }
        }
        int group = t.getInt("group");
        if (group >= 1 && group <= 9) r.group = group;
        var memory=t.getCompound("skills");
        for(String key:memory.getAllKeys()) r.skills.load(key,memory.getString(key));
        r.personal=t.getBoolean("personal");
        r.watches.load(t.getList("watches",10),r.order);
        r.reminders.load(t.getList("reminders",10));
        var memoryLog=t.getCompound("journal");
        var history=new java.util.HashMap<String,java.util.List<String>>();
        for(String key:memoryLog.getAllKeys())
            history.put(key,memoryLog.getList(key,8).stream().map(net.minecraft.nbt.Tag::getAsString).toList());
        r.journal.load(history);
        r.chatWork.load(t.getCompound("chatWork"));
        if(t.contains("reviewAbove"))r.reviewAbove=t.getInt("reviewAbove");
        for(String name:t.getString("reviewActions").split(","))
            if(dev.autisnautics.npc.llm.OrderReview.OPTIONS.contains(name))r.reviewActions.add(name);
        r.places.load(t.getCompound("places"));
        r.projects.load(t.getCompound("projects"));
        r.work.load(t.getCompound("workGoal"));
        r.llmMode = t.getBoolean("llmMode");
        r.alwaysActive = t.getBoolean("alwaysActive");
        r.pendingRespawn = t.getBoolean("pendingRespawn");
        return r;
    }
}
