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
    /** A skin chosen after hiring: a base skin ("slim/alex") or a signed texture. Null: the one from hiring. */
    public record Worn(@Nullable String base, @Nullable String value, @Nullable String signature) {}
    @Nullable public Worn worn;
    /** Counts skin commands, so that a slow look-up never replaces a later choice. */
    public transient int skinRequest;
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
    /** Stop using a tool just before it breaks. Off: tools are used up. */
    public boolean preserveTools;
    public final dev.autisnautics.npc.llm.SkillBook skills=new dev.autisnautics.npc.llm.SkillBook();
    public boolean personal;
    public final dev.autisnautics.npc.llm.Assignment assignment=new dev.autisnautics.npc.llm.Assignment();
    public final dev.autisnautics.npc.llm.Landmarks places=new dev.autisnautics.npc.llm.Landmarks();
    public final dev.autisnautics.npc.llm.Projects projects=new dev.autisnautics.npc.llm.Projects();
    public int reviewAbove=dev.autisnautics.npc.llm.OrderReview.OFF;
    public final java.util.Set<String> reviewActions=new java.util.TreeSet<>();
    public WorkGoal work=new WorkGoal();
    public final dev.autisnautics.npc.llm.WorkJournal journal=new dev.autisnautics.npc.llm.WorkJournal();
    public WorkGoal chatWork=new WorkGoal();
    public WorkGoal currentWork(){return chatWork.active()?chatWork:work;}
    public final dev.autisnautics.npc.llm.MachineWatches watches=new dev.autisnautics.npc.llm.MachineWatches();
    public final Reminders reminders=new Reminders();
    public final TodoList todo = new TodoList();
    public boolean llmMode; // driven by the language service when its owner asks (L3); script orders otherwise
    @Nullable public String llmProfile; // optional server LLM profile override (null/empty = active default)
    public boolean ttsEnabled; // opt-in per-bot TTS synthesis (default off)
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
        dress(p);
        return p;
    }

    public static final String SKIN_PROPERTY = "autisnautics_npc:skin";

    /** Puts the current skin on a profile. @return whether that changed it. */
    public boolean dress(GameProfile profile) {
        var properties = profile.getProperties();
        var textures = java.util.List.copyOf(properties.get("textures"));
        var base = java.util.List.copyOf(properties.get(SKIN_PROPERTY));
        properties.removeAll("textures");
        properties.removeAll(SKIN_PROPERTY);
        if (worn != null && worn.base() != null) {
            properties.put(SKIN_PROPERTY, new Property(SKIN_PROPERTY, worn.base()));
        } else {
            String value = worn != null ? worn.value() : skinValue;
            String signature = worn != null ? worn.signature() : skinSignature;
            if (value != null) properties.put("textures", new Property("textures", value, signature));
        }
        return !textures.equals(java.util.List.copyOf(properties.get("textures")))
            || !base.equals(java.util.List.copyOf(properties.get(SKIN_PROPERTY)));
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
        if (worn != null) {
            var skin = new CompoundTag();
            if (worn.base() != null) skin.putString("base", worn.base());
            else {
                skin.putString("value", worn.value());
                skin.putString("signature", worn.signature());
            }
            t.put("worn", skin);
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
        if (preserveTools) t.putBoolean("preserveTools", true);
        t.put("routes", routes.save());
        t.put("supplies", supplies.save());
        t.put("assignment",assignment.save());
        t.put("order", order.save());
        t.put("watches",watches.save());
        t.put("reminders",reminders.save());
        if (!todo.isEmpty() || todo.running) t.put("todo", TodoNbt.save(todo));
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
        if (llmProfile != null && !llmProfile.isBlank()) t.putString("llmProfile", llmProfile);
        if (ttsEnabled) t.putBoolean("ttsEnabled", true);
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
        var worn = t.getCompound("worn");
        if (dev.autisnautics.npc.skin.BaseSkins.valid(worn.getString("base")))
            r.worn = new Worn(worn.getString("base"), null, null);
        else if (worn.contains("value") && worn.contains("signature"))
            r.worn = new Worn(null, worn.getString("value"), worn.getString("signature"));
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
        r.preserveTools = t.getBoolean("preserveTools");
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
        if (t.contains("todo")) TodoNbt.load(r.todo, t.getCompound("todo"));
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
        String lp = t.getString("llmProfile");
        r.llmProfile = lp.isBlank() ? null : lp;
        r.ttsEnabled = t.getBoolean("ttsEnabled");
        r.alwaysActive = t.getBoolean("alwaysActive");
        r.pendingRespawn = t.getBoolean("pendingRespawn");
        return r;
    }
}
