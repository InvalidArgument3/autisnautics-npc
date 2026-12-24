package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.ai.MachineFields;
import dev.autisnautics.npc.ai.PathService;
import dev.autisnautics.npc.ai.Thinking;
import dev.autisnautics.npc.ai.weapon.Caster;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.craft.CraftPlanning;
import dev.autisnautics.npc.llm.LlmService;
import dev.autisnautics.npc.llm.OrderReader;
import dev.autisnautics.npc.llm.Request;
import dev.autisnautics.npc.remote.RemoteRunner;
import dev.autisnautics.npc.think.Metrics;
import net.minecraft.network.chat.ChatType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Owns every bot's lifecycle. A bot is either awake (a {@link BotPlayer} in the player list, holding a small
 * chunk ticket) or asleep (only its {@link BotRecord} plus its playerdata file). Sleeping bots cost nothing.
 */
public final class BotManager {
    private static final Logger LOG = LogUtils.getLogger();
    public static final TicketType<UUID> TICKET = TicketType.create("autisnautics_npc_bot", Comparator.<UUID>naturalOrder());
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    @Nullable private static BotManager instance;

    public final MinecraftServer server;
    public final dev.autisnautics.npc.ai.BlockClaims claims;
    public final BotRegistry registry;
    public final dev.autisnautics.npc.network.Personal personal=new dev.autisnautics.npc.network.Personal();
    public final NpcLimits limits;
    public final DebugViewers debug = new DebugViewers();
    public final Metrics metrics = new Metrics();
    public Thinking thinking = new Thinking(metrics);
    public PathService paths = thinking.paths;
    public final CraftPlanning crafting = new CraftPlanning();
    private int tickCount, lastCraft, realPlayersTick;
    @Nullable private List<ServerPlayer> realPlayers;

    private BotManager(MinecraftServer server) {
        this.server = server;
        claims = new dev.autisnautics.npc.ai.BlockClaims(() -> server.overworld().getGameTime());
        this.registry = server.overworld().getDataStorage().computeIfAbsent(BotRegistry.FACTORY, BotRegistry.ID);
        this.limits = server.overworld().getDataStorage().computeIfAbsent(NpcLimits.FACTORY, NpcLimits.ID);
    }

    public static BotManager get() {
        if (instance == null) throw new IllegalStateException("BotManager used while no server is running");
        return instance;
    }

    @Nullable
    public static BotManager getOrNull() {
        return instance;
    }

    public static void start(MinecraftServer server) {
        instance = new BotManager(server);
        instance.crafting.prepare(server);
        var overworld = server.overworld();
        dev.autisnautics.npc.ai.OreDistribution.rebuild(server.registryAccess(), overworld.getMinBuildHeight(), overworld.getMaxBuildHeight() - 1);
        dev.autisnautics.npc.llm.LlmService.start(server);
        LOG.info("[autisnautics_npc] {} bot(s) registered", instance.registry.all().size());
    }

    public static void stop() {
        if (instance == null) return;
        for (BotRecord r : new ArrayList<>(instance.registry.all())) instance.sleep(r);
        instance.areas.clearAll();
        instance.crafting.stop();
        dev.autisnautics.npc.llm.LlmService.stop();
        instance.thinking.stop();
        dev.autisnautics.npc.ai.OreDistribution.clear();
        Teams.forget();
        instance = null;
    }

    /** Tags and with them what the workers were told about blocks may be different now: start over. */
    public void reloaded() {
        Caster.reloaded();
        var overworld = server.overworld();
        dev.autisnautics.npc.ai.OreDistribution.rebuild(server.registryAccess(), overworld.getMinBuildHeight(), overworld.getMaxBuildHeight() - 1);
        thinking.stop();
        thinking = new Thinking(metrics);
        paths = thinking.paths;
        for (BotRecord r : registry.all()) if (r.entity != null) r.entity.brain.rethink();
    }

    public static boolean isBot(@Nullable Player p) {
        return p instanceof BotPlayer;
    }

    // ------------------------------------------------------------------ queries

    public int maxBotsFor(UUID owner) {
        return limits.getEffectiveLimit(owner, NpcConfig.MAX_BOTS_PER_PLAYER.get());
    }

    public List<BotRecord> botsOf(UUID owner) {
        List<BotRecord> out = new ArrayList<>();
        for (BotRecord r : registry.all()) if (r.owner.equals(owner)) out.add(r);
        return out;
    }

    @Nullable
    public BotRecord byId(UUID id) {
        return registry.get(id);
    }

    public BotRecord byName(String name) {
        for (BotRecord r : registry.all()) if (r.name.equalsIgnoreCase(name)) return r;
        return null;
    }

    @Nullable
    public ServerPlayer onlineOwner(BotRecord r) {
        ServerPlayer p = server.getPlayerList().getPlayer(r.owner);
        return p instanceof BotPlayer ? null : p;
    }

    // ------------------------------------------------------------------ hiring

    /** Returns null on success, otherwise the reason it failed. */
    @Nullable
    public Component validateNewName(String name) {
        if (!NAME.matcher(name).matches()) return Component.translatable("autisnautics_npc.msg.bad_name", name);
        // (no profile-cache lookup: on an online-mode server that can block on a Mojang request)
        if (byName(name) != null || server.getPlayerList().getPlayerByName(name) != null) {
            return Component.translatable("autisnautics_npc.msg.name_taken", name);
        }
        return null;
    }

    public BotRecord hire(UUID owner, String ownerName, String name, ServerLevel level, Vec3 pos, @Nullable String skinFrom, boolean alwaysActive) {
        UUID id;
        do {
            id = UUID.randomUUID();
        } while (registry.get(id) != null || Files.exists(playerFile(id, ".dat")));
        BotRecord r = new BotRecord(id, name, owner, ownerName);
        r.starterTicks = 1200;
        r.alwaysActive = alwaysActive;
        r.dimension = level.dimension();
        r.lastPos = BlockPos.containing(pos);
        registry.add(r);
        if (skinFrom != null && !skinFrom.isBlank()) {
            r.pendingSpawn = true;
            SkullBlockEntity.fetchGameProfile(skinFrom).whenComplete((profile, err) -> server.execute(() -> {
                profile.flatMap(p -> p.getProperties().get("textures").stream().findFirst()).ifPresent(tex -> {
                    r.skinValue = tex.value();
                    r.skinSignature = tex.signature();
                });
                r.pendingSpawn = false;
                if (registry.get(r.id) == r) wake(r, level, pos);
            }));
        } else {
            wake(r, level, pos);
        }
        LOG.info("[autisnautics_npc] {} hired bot {} ({})", ownerName, name, id);
        return r;
    }

    /** Remove a bot for good. Its inventory drops where it stands. */
    public void dismiss(BotRecord r) {
        r.assignment.lost(r);
        r.currentWork().pause(r);
        BotPlayer bot = r.entity;
        Teams.Parties parties = Teams.parties();
        if (bot != null && parties != null && parties.describe(r) != null) parties.leave(bot);
        if (bot != null && bot.isAlive()) {
            bot.getInventory().dropAll();
        }
        sleep(r);
        if (r.team!=null) r.team.abandon(r.teamSlot);
        registry.remove(r.id);
        for (String ext : new String[]{".dat", ".dat_old"}) {
            try {
                Files.deleteIfExists(playerFile(r.id, ext));
            } catch (Exception e) {
                LOG.warn("Could not delete playerdata of dismissed bot {}", r.name, e);
            }
        }
        try {
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(r.id + ".json"));
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR).resolve(r.id + ".json"));
        } catch (Exception ignored) {
        }
        LOG.info("[autisnautics_npc] dismissed bot {}", r.name);
    }

    /**
     * Package a bot into a CompoundTag (Record + Player NBT) and remove it from the world and registry
     * without dropping any items.
     */
    public CompoundTag packageBot(BotRecord r) {
        BotPlayer bot = r.entity;
        Teams.Parties parties = Teams.parties();
        if (bot != null && parties != null && parties.describe(r) != null) parties.leave(bot);

        CompoundTag playerTag = new CompoundTag();
        if (bot != null) {
            bot.saveWithoutId(playerTag);
        } else {
            Path dat = playerFile(r.id, ".dat");
            if (Files.exists(dat)) {
                try {
                    playerTag = NbtIo.readCompressed(dat, NbtAccounter.unlimitedHeap());
                } catch (Exception e) {
                    LOG.warn("Could not read playerdata of packaged bot {}", r.name, e);
                }
            }
        }

        sleep(r);
        if (r.team!=null) r.team.abandon(r.teamSlot);
        registry.remove(r.id);
        for (String ext : new String[]{".dat", ".dat_old"}) {
            try {
                Files.deleteIfExists(playerFile(r.id, ext));
            } catch (Exception e) {
                LOG.warn("Could not delete playerdata of packaged bot {}", r.name, e);
            }
        }
        try {
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(r.id + ".json"));
            Files.deleteIfExists(server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR).resolve(r.id + ".json"));
        } catch (Exception ignored) {
        }

        CompoundTag out = new CompoundTag();
        var packed=r.save();
        packed.remove("journal");
        out.put("Record", packed);
        out.put("Player", playerTag);
        out.putUUID("Owner", r.owner);
        out.putString("OwnerName", r.ownerName);
        out.putString("BotName", r.name);
        LOG.info("[autisnautics_npc] packaged bot {} ({})", r.name, r.id);
        return out;
    }

    /**
     * Restore a packaged bot from a CompoundTag, write its playerdata, and wake it at the given position.
     */
    public BotRecord unpackBot(CompoundTag data, ServerLevel level, Vec3 pos) {
        BotRecord r = BotRecord.load(data.getCompound("Record"));
        registry.add(r);
        if (data.contains("Player")) {
            Path dat = playerFile(r.id, ".dat");
            try {
                Files.createDirectories(dat.getParent());
                NbtIo.writeCompressed(data.getCompound("Player"), dat);
            } catch (Exception e) {
                LOG.warn("Could not write playerdata for unpacked bot {}", r.name, e);
            }
        }
        try {
            wake(r, level, pos);
        } catch (RuntimeException e) {
            registry.remove(r.id);
            throw e;
        }
        LOG.info("[autisnautics_npc] unpacked bot {} ({})", r.name, r.id);
        return r;
    }

    private Path playerFile(UUID id, String ext) {
        return server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ext);
    }

    // ------------------------------------------------------------------ awake / asleep

    /**
     * Put the bot into the world. Without a position it appears where it was saved (its playerdata), with one
     * it is moved there.
     */
    public BotPlayer wake(BotRecord r, @Nullable ServerLevel at, @Nullable Vec3 pos) {
        return wake(r, at, pos, 0f, 0f, false);
    }

    private BotPlayer wake(BotRecord r, @Nullable ServerLevel at, @Nullable Vec3 pos, float yRot, float xRot, boolean respawning) {
        if (r.entity != null) return r.entity;
        ServerLevel targetLevel;
        if (at != null && pos != null) {
            if (!at.isLoaded(BlockPos.containing(pos)))
                throw new IllegalStateException("Cannot wake outside loaded terrain");
            targetLevel = at;
        } else {
            ServerLevel savedLevel = server.getLevel(r.dimension);
            if (savedLevel == null) savedLevel = server.overworld();
            if (!savedLevel.isLoaded(r.lastPos))
                throw new IllegalStateException("Cannot wake outside loaded terrain");
            if (!savedLevel.isNaturalSpawningAllowed(new ChunkPos(r.lastPos)))
                throw new IllegalStateException("Cannot wake outside entity-ticking terrain");
            targetLevel = savedLevel;
        }
        GameProfile profile = r.profile();
        boolean firstTime = !Files.exists(playerFile(r.id, ".dat"));
        BotPlayer bot = new BotPlayer(server, targetLevel, profile, r);
        if (at != null && pos != null) {
            bot.setPendingSpawn(at, pos, yRot, xRot, respawning);
        } else if (firstTime) {
            bot.setPendingSpawn(targetLevel, new Vec3(r.lastPos.getX() + 0.5, r.lastPos.getY(), r.lastPos.getZ() + 0.5), 0f, 0f, respawning);
        }
        r.entity = bot;
        r.sleeping = false;
        r.deadTicks = 0;
        r.pendingRespawn = false;
        try {
            server.getPlayerList().placeNewPlayer(new BotConnection(), bot,
                new CommonListenerCookie(profile, 0, BotPlayer.CLIENT_INFO, false, ConnectionType.NEOFORGE));
        } catch (RuntimeException e) {
            r.entity = null;
            r.sleeping = true;
            if (respawning) r.pendingRespawn = true;
            throw e;
        }
        // A skin mod may dress joining players with a skin it saved for them; a skin chosen for the NPC wins.
        if (r.worn != null) dev.autisnautics.npc.skin.Skins.refresh(server, r);
        dev.autisnautics.npc.compat.NeoOrigins.onLogin(bot);
        dev.autisnautics.npc.compat.LoginProtection.ready(bot);
        // NeoVitae grants operators on every development login, including synthetic players.
        if (server instanceof net.minecraft.gametest.framework.GameTestServer && server.getPlayerList().isOp(profile))
            server.getPlayerList().deop(profile);
        // A login hook may have restored the death coordinates in the new dimension.
        // Only reassert the already validated respawn, never an ordinary login.
        if (respawning && pos != null && bot.level() == targetLevel && bot.distanceToSqr(pos) > 0.0001
                && targetLevel.isLoaded(BlockPos.containing(pos))) {
            bot.connection.teleport(pos.x, pos.y, pos.z, yRot, xRot);
        }
        bot.clearPendingSpawn();
        if (firstTime) bot.setGameMode(net.minecraft.world.level.GameType.SURVIVAL); // bots play survival, whatever the server default
        r.dimension = bot.level().dimension();
        r.lastPos = bot.blockPosition();
        bot.brain.onWake();
        return bot;
    }

    /** Save the bot (vanilla playerdata) and take it out of the world. */
    public void sleep(BotRecord r) {
        areas.release(r);
        park(r);
    }

    private void park(BotRecord r) {
        BotPlayer bot = r.entity;
        if (bot == null) return;
        claims.releaseAll(bot.getUUID());
        paths.cancel(bot);
        if (!bot.isRemoved() || bot.isDeadOrDying()) {
            r.dimension = bot.level().dimension();
            r.lastPos = bot.blockPosition();
        }
        bot.brain.suspendTeam();
        r.entity = null;
        r.sleeping = true;
        if (server.getPlayerList().getPlayer(bot.getUUID()) == bot) {
            server.getPlayerList().remove(bot);
        }
    }

    public void onKicked(BotPlayer bot) {
        server.execute(() -> sleep(bot.record));
    }

    /** Respawn a dead bot at its bed, respawn anchor, or world spawn, matching real player respawn semantics. */
    private void respawn(BotRecord r) {
        BotPlayer old = r.entity;
        if (old != null) {
            areas.release(r);
            old.brain.suspendTeam();
            paths.cancel(old);
            r.entity = null;
            if (server.getPlayerList().getPlayer(r.id) == old) server.getPlayerList().remove(old);
        }
        if (!ownerAllowsAwake(r)) {
            r.pendingRespawn = true;
            return;
        }
        BotPlayer source = old;
        if (source == null) {
            source = new BotPlayer(server, server.overworld(), r.profile(), r);
            server.getPlayerList().load(source);
        }
        DimensionTransition transition = source.findRespawnPositionAndUseSpawnBlock(false, DimensionTransition.DO_NOTHING);
        var event = net.neoforged.neoforge.event.EventHooks.firePlayerRespawnPositionEvent(source, transition, false);
        transition = event.getDimensionTransition();
        ServerLevel targetLevel = transition.newLevel();
        Vec3 targetPos = transition.pos();
        targetLevel.getChunk(BlockPos.containing(targetPos));

        if (r.order.type == Order.Type.ATTACK) r.order = r.order.resume != null ? r.order.resume : Order.follow();
        r.dimension = targetLevel.dimension();
        r.lastPos = BlockPos.containing(targetPos);

        BotPlayer bot = wake(r, targetLevel, targetPos, transition.yRot(), transition.xRot(), true);
        if (event.copyOriginalSpawnPosition()) {
            bot.copyRespawnPosition(source);
        } else {
            bot.setRespawnPosition(Level.OVERWORLD, null, 0f, false, false);
        }
        net.neoforged.neoforge.event.EventHooks.firePlayerRespawnEvent(bot, false);
        tell(r, Component.translatable("autisnautics_npc.msg.respawned"));
    }

    // ------------------------------------------------------------------ chunk tickets

    public final WorkAreas areas = new WorkAreas();

    // ------------------------------------------------------------------ ticking

    /** Finished llm questions drained each tick and applied there (L3). */
    public final List<LlmService.Result> llmResults = new ArrayList<>();
    public void resetConversation(BotRecord bot){
        bot.currentWork().pause(bot);
        bot.journal.clear();
        if(bot.entity!=null){
            if(bot.watches.active())bot.watches.stop(bot.entity);
            bot.entity.brain.behavior.stop();
            bot.entity.brain.practice.reset();
        }
    }


    /** What became of an owner's words to a bot in llm mode. */
    public enum AskResult { ASKED, MODE_OFF, DOWN, NOT_YOURS }

    /**
     * The owner's words to a bot in llm mode: sends one question to the language service (off this
     * thread); the answer is applied in {@link #tick} when it comes back. Only the owner's words count.
     */
    public AskResult ask(BotPlayer bot, ServerPlayer asker, String text) {
        if (!bot.record.llmMode) return AskResult.MODE_OFF;
        if (!bot.record.owner.equals(asker.getUUID())) return AskResult.NOT_YOURS;
        var r=bot.record;
        if(bot.brain.behavior.review.command(bot,text))return AskResult.ASKED;
        String place=r.places.command(bot,text);
        if(place!=null){tell(r,Component.literal(place));return AskResult.ASKED;}
        String project=r.projects.command(bot,text);
        if(project!=null){tell(r,Component.literal(project));return AskResult.ASKED;}
        if(text.strip().equalsIgnoreCase("materials")){
            tell(r,Component.literal(r.currentWork().materials(bot)));return AskResult.ASKED;
        }
        String watch=r.watches.command(bot,text);
        if(watch!=null){tell(r,Component.literal(watch));return AskResult.ASKED;}
        String memory=r.journal.command(text);
        if(memory!=null){tell(r,Component.literal(memory));return AskResult.ASKED;}
        if(r.reminders.command(bot,text) || r.currentWork().queue(bot,text)) return AskResult.ASKED;
        String key=text.strip().toLowerCase(java.util.Locale.ROOT);
        if(key.matches("approve skill [a-z0-9_]{1,40}")){
            tell(r,Component.literal(bot.brain.behavior.command(asker,"approve "+key.substring(14))));
            return AskResult.ASKED;
        }
        if(r.assignment.busy())r.assignment.cancel(bot);
        if(key.matches("stop[.!]?")){
            if(r.watches.active())r.watches.stop(bot);
            r.currentWork().pause(r);
            bot.brain.behavior.cancel();
            bot.brain.accept(Order.stay(bot.blockPosition()));
            tell(r,Component.literal("Stopped."));return AskResult.ASKED;
        }
        if(r.chatWork.active() && (key.equals("status") || key.equals("task status") || key.equals("goal status"))){
            tell(r,Component.literal(r.chatWork.status())); return AskResult.ASKED;
        }
        if(r.chatWork.active() && key.startsWith("goal steer ")) {
            r.chatWork.command(bot,text);return AskResult.ASKED;
        }
        if(key.equals("resume task") || key.equals("task resume")){
            if(!r.work.active())r.chatWork.command(bot,"goal resume");
            else tell(r,Component.literal("Pause the active goal first."));
            return AskResult.ASKED;
        }
        if(r.currentWork().steer(bot,text))return AskResult.ASKED;
        r.chatWork.pause(r);
        if(r.work.command(bot,text)) return AskResult.ASKED;
        r.work.pause(r);
        r.chatWork.pause(r);
        if (!bot.record.personal && (!NpcConfig.SERVER_FOR_HIRES.get() || !LlmService.active())) {
            bot.brain.say(Component.literal(LlmService.downReason()));
            return AskResult.DOWN;
        }
        submit(bot,asker,"",r.journal.owner(text));
        return AskResult.ASKED;
    }

    public Request workRequest(BotPlayer bot,ServerPlayer player,String context,String task){
        return submit(bot,player,context+" | ",List.of(task));
    }

    private Request submit(BotPlayer bot,ServerPlayer asker,String context,List<String> messages){
        java.util.Map<String, Integer> inventory = new java.util.LinkedHashMap<>();
        for (int i = 0; i < bot.getInventory().getContainerSize(); i++) {
            var stack = bot.getInventory().getItem(i);
            if (!stack.isEmpty()) inventory.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        java.util.Set<String> nearby = new java.util.LinkedHashSet<>();
        BlockPos c = bot.blockPosition();
        for (int dx = -2; dx <= 2 && nearby.size() < 16; dx++)
            for (int dy = -1; dy <= 1 && nearby.size() < 16; dy++)
                for (int dz = -2; dz <= 2 && nearby.size() < 16; dz++) {
                    var st = bot.level().getBlockState(c.offset(dx, dy, dz));
                    if (!st.isAir()) {
                        String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
                        if(nearby.add(id) && (st.hasBlockEntity() || id.endsWith("_ore")))
                            bot.record.skills.remember(id,bot.level().dimension().location()+" "+c.offset(dx,dy,dz).toShortString());
                    }
                }
        Request request = new Request(bot.record.id, asker.getUUID(), bot.record.name,
            context+bot.record.order.describe().getString()+(context.isEmpty()?" | Helpers "+dev.autisnautics.npc.llm.Assignment.roster(bot):"")+" | "+bot.record.skills.context()+" | "+bot.brain.behavior.learningContext()+bot.record.journal.context(messages.getLast())+" | "+bot.record.watches.summary()+bot.record.places.context(bot,messages.getLast()), bot.getX(), bot.getY(), bot.getZ(), bot.getHealth(),
            inventory, List.copyOf(nearby), messages, List.of(), null);
        bot.brain.behavior.sent(request);
        dev.autisnautics.npc.status.NpcStatusSync.beginThinking(bot);
        LlmService.ask(request,bot.record.personal?personal:NpcConfig.SERVER_FOR_HIRES.get()?LlmService.directorClient():null);
        return request;
    }

    /** Capture the exact selection. Only one provider request is made for the whole team. */
    public boolean askTeam(List<BotRecord> members, ServerPlayer owner, String text) {
        return askTeam(members,owner,text,null);
    }

    public boolean askTeam(List<BotRecord> members, ServerPlayer owner, String text,
                           dev.autisnautics.npc.ai.TeamGoal.Destination destination) {
        if (members.isEmpty() || (!members.getFirst().personal && (!NpcConfig.SERVER_FOR_HIRES.get() || !LlmService.active())) || members.size()>8 ||
            members.stream().map(r -> r.id).distinct().count()!=members.size()) return false;
        for (var r : members) {
            if (r.personal!=members.getFirst().personal || !owner.getUUID().equals(r.owner) || !r.llmMode || r.entity==null ||
                    !r.entity.isAlive() || !r.entity.brain.availableForTeam()) return false;
        }
        var lead=members.getFirst().entity;
        var request=new Request(lead.record.id, owner.getUUID(), lead.record.name,
                lead.record.order.describe().getString(), lead.getX(), lead.getY(), lead.getZ(),
                lead.getHealth(), java.util.Map.of(), List.of(), List.of(text),
                members.stream().map(r -> r.id).toList(),destination);
        for (var r : members) {
            r.entity.brain.behavior.sent(request);
            dev.autisnautics.npc.status.NpcStatusSync.beginThinking(r.entity);
        }
        LlmService.ask(request,lead.record.personal?personal:LlmService.directorClient());
        return true;
    }

    private void applyTeam(LlmService.Result result) {
        var request=result.request();
        var owner=server.getPlayerList().getPlayer(request.askerId());
        var members=new ArrayList<BotPlayer>();
        // Consume every matching ticket even if another worker left or got a newer order.
        for (var id : request.workers()) {
            var record=registry.get(id);
            if (record==null || record.entity==null) continue;
            var worker=record.entity;
            boolean received = worker.brain.behavior.receive(request);
            if (received) dev.autisnautics.npc.status.NpcStatusSync.endThinking(worker);
            if (received && worker.isAlive() && worker.brain.availableForTeam())
                members.add(worker);
        }
        if (owner==null) return;
        if (members.size()!=request.workers().size()) {
            owner.sendSystemMessage(Component.literal("Team changed while waiting. No work started."));
            return;
        }
        var spec=result.answer();
        try {
            if (result.error()!=null || spec==null || !"teamacquire".equals(spec.get("action").getAsString()))
                throw new IllegalArgumentException();
            var id=net.minecraft.resources.ResourceLocation.parse(spec.get("item").getAsString());
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElseThrow();
            if (item==net.minecraft.world.item.Items.AIR) throw new IllegalArgumentException();
            int count=teamNumber(spec,"count",2304);
            int batch=spec.has("batch") ? teamNumber(spec,"batch",32) : 8;
            var target=request.destination();
            if (target!=null && members.stream().anyMatch(b -> !target.dimension().equals(b.level().dimension().location().toString())))
                throw new IllegalArgumentException();
            var goal=new dev.autisnautics.npc.ai.TeamGoal(id.toString(),count,members.size(),key -> batch).deliverTo(target);
            for (int i=0;i<members.size();i++) members.get(i).brain.joinTeam(goal,i);
            owner.sendSystemMessage(Component.literal("Team acquiring "+count+" "+id+" across "+members.size()+" workers."));
        } catch (RuntimeException invalid) {
            owner.sendSystemMessage(Component.literal("No valid team target. Use /npc teamacquire for an exact item and count."));
        }
    }

    private static int teamNumber(com.google.gson.JsonObject spec, String key, int max) {
        var n=spec.getAsJsonPrimitive(key);
        if (!n.isNumber()) throw new IllegalArgumentException();
        int value=n.getAsBigDecimal().intValueExact();
        if (value<1 || value>max) throw new IllegalArgumentException();
        return value;
    }

    /** Fallback for clients without the mention shortcut. Leave ordinary chat alone. */
    public static boolean chat(ServerPlayer player,String rawText){
        var m=getOrNull();
        if(m==null || rawText==null)return false;
        var address=dev.autisnautics.npc.llm.Address.parse(rawText,false);
        if(address==null)return false;
        var r=m.byName(address.name());
        if(r==null || !r.isOwner(player))return false;
        if(r.entity==null || !r.entity.isAlive())player.sendSystemMessage(Component.literal(r.name+" is unavailable."));
        else switch(m.ask(r.entity,player,address.message())){
            case ASKED -> player.sendSystemMessage(Component.translatable("autisnautics_npc.msg.llm_asked",r.name));
            case MODE_OFF -> player.sendSystemMessage(Component.translatable("autisnautics_npc.msg.llm_mode_off_one",r.name,r.name));
            default -> { }
        }
        return true;
    }

    /** Applies one finished llm question: the checked order, said first, then done. A vanished bot or owner is no harm. */
    private void applyLlmResult(LlmService.Result result) {
        if (!result.request().workers().isEmpty()) { applyTeam(result); return; }
        BotRecord r = registry.get(result.request().botId());
        if (r == null || r.entity == null || !r.entity.isAlive()) return;
        BotPlayer bot = r.entity;
        var behavior=bot.brain.behavior;
        if(!behavior.receive(result.request())) return;
        dev.autisnautics.npc.status.NpcStatusSync.endThinking(bot);
        if(r.currentWork().receive(bot,onlineOwner(r),result)) return;
        if (result.error() != null || result.answer() == null) {
            Throwable err = result.error();
            Throwable cause = err instanceof java.util.concurrent.CompletionException && err.getCause() != null ? err.getCause() : err;
            LOG.warn("[autisnautics_npc] {} llm request failed: {}", r.name, cause == null ? "null answer" : cause.toString());
            if(behavior.revising()) { behavior.rejected("No revision available."); return; }
            bot.brain.say(Component.literal(LlmService.describeFailure(cause)));
            return;
        }
        ServerPlayer asker = server.getPlayerList().getPlayer(result.request().askerId());
        if (asker == null) return; // owner left before the answer came back: drop it quietly
        var action=result.answer().get("action");
        if(action!=null && action.isJsonPrimitive() && action.getAsString().equals("reuse") && !behavior.revising()) {
            var skill=result.answer().get("skill");
            if(skill!=null && skill.isJsonPrimitive())
                bot.brain.say(Component.literal(behavior.command(asker,"run "+skill.getAsString())));
            return;
        }
        if(!behavior.revising() && action!=null && action.isJsonPrimitive()){
            if("maintain".equals(action.getAsString())){
                r.watches.propose(bot,result.answer());return;
            }
            if("inspect".equals(action.getAsString())){
                String value=behavior.inspect(result.answer());
                r.journal.event(value);
                tell(r,Component.literal(value));return;
            }
            if("objective".equals(action.getAsString())){
                r.chatWork=new dev.autisnautics.npc.llm.WorkGoal();
                r.chatWork.startChat(bot,asker,result.request().recentMessages().getLast(),result.answer());
                return;
            }
            if("remind".equals(action.getAsString())){
                try {
                    r.reminders.add(bot,dev.autisnautics.npc.llm.Wake.parse(bot,result.answer().getAsJsonObject("wake")),
                        result.answer().get("text").getAsString());
                } catch(RuntimeException invalid){tell(r,Component.literal("Please specify a valid reminder time or event."));}
                return;
            }
            String response=behavior.learningAction(asker,result.answer(),result.request().recentMessages().getLast());
            if(response!=null) { tell(r,Component.literal(response)); return; }
            if("say".equals(action.getAsString())){
                var read=OrderReader.read(result.answer(),bot,asker);
                if(read.error()==null)r.journal.event("Reply: "+read.order().blocks);
                if(read.error()!=null) tell(r,Component.literal(read.error()));
                else for(String part : splitReply(read.order().blocks, 200, 6)) tell(r,Component.literal(part));
                return;
            }
            if("none".equals(action.getAsString())){
                tell(r,Component.literal("I need more detail. What should I do?"));
                return;
            }
        }
        if(result.answer().has("steps")) {
            behavior.proposed(result.answer(),asker,result.request().recentMessages().getLast());
            return;
        }
        if(behavior.revising()) { behavior.rejected("Expected revised behavior."); return; }
        OrderReader.Result read = OrderReader.read(result.answer(), bot, asker);
        if (read.error() != null) {
            LOG.warn("[autisnautics_npc] {} order rejected: reason={} raw={}", r.name, read.error(), result.answer());
            bot.brain.say(Component.literal(read.error()));
            return;
        }
        behavior.review.dispatch(bot,read.order(),()->{
            bot.brain.say(read.order().describe());
            bot.brain.accept(read.order());
        });
    }

    public void tick() {
        tickCount++;
        personal.tick();
        registry.director.tick(this,tickCount);
        areas.tick(tickCount);
        if (tickCount % 20 == 0) LlmService.poll();
        llmResults.addAll(LlmService.drain());
        for (LlmService.Result result : new ArrayList<>(llmResults)) {
            try {
                applyLlmResult(result);
            } catch (RuntimeException e) {
                LOG.error("[autisnautics_npc] llm answer could not be applied", e);
            }
        }
        llmResults.clear();
        metrics.tick(paths.queued());
        long t = System.nanoTime();
        thinking.tick();
        t = metrics.part(Metrics.Part.PATHS, t);
        boolean slow = tickCount % 20 == 0;
        for (BotRecord r : registry.all().toArray(new BotRecord[0])) {
            BotPlayer bot = r.entity;
            if (!ownerAllowsAwake(r)) {
                areas.release(r);
                if (bot == null || bot.serverLevel().players().stream().noneMatch(p -> p != bot && p.getCamera() == bot)) sleep(r);
                continue;
            }
            if (bot != null) {
                if (bot.isDeadOrDying()) {
                    r.assignment.lost(r);
                    areas.release(r);
                    if (!bot.isRemoved() && !bot.serverLevel().isPositionEntityTicking(bot.blockPosition())) {
                        bot.tickDeadAnimation();
                    }
                    // Release remote areas and cancel paths once the death animation finishes.
                    // Keep the bot in the player list until respawn when it stays awake so
                    // death does not look like a player disconnect/reconnect.
                    if (bot.isRemoved() && server.getPlayerList().getPlayer(r.id) == bot) {
                        areas.release(r);
                        claims.releaseAll(bot.getUUID());
                        paths.cancel(bot);
                        if (BotRespawn.shouldRemoveFromPlayerListOnDeath(ownerAllowsAwake(r))) {
                            server.getPlayerList().remove(bot);
                        }
                    }
                    r.deadTicks = BotRespawn.nextDeadTicks(r.deadTicks);
                    if (BotRespawn.shouldAttemptRespawn(true, true, r.pendingRespawn, r.deadTicks, NpcConfig.RESPAWN_DELAY_TICKS.get())) {
                        respawn(r);
                    }
                    continue;
                }
                if (bot.isRemoved()) { // changed dimension or removed by something else
                    if (server.getPlayerList().getPlayer(r.id) != bot) {
                        bot.brain.suspendTeam();
                        r.entity = null;
                        areas.release(r);
                    }
                    continue;
                }
                r.dimension = bot.level().dimension();
                r.lastPos = bot.blockPosition();
                if(slow){
                    var owner=onlineOwner(r);
                    if(owner!=null){r.reminders.tick(bot);if(r.llmMode)r.watches.tick(bot);}
                    r.assignment.tick(bot);
                    r.currentWork().tick(bot,owner);
                }
                boolean active = registry.director.awake(r) || hasWork(r) || (r.alwaysActive && server instanceof net.minecraft.gametest.framework.GameTestServer);
                int dormancy = NpcConfig.IDLE_DORMANCY_TICKS.get();
                if (active || !shouldSleep(r, bot)) r.idleTicks = 0;
                else r.idleTicks++;
                if (r.idleTicks >= dormancy) {
                    sleep(r);
                } else {
                    ChunkPos lookahead = active ? bot.brain.nav.lookaheadChunk() : null;
                    boolean allowGrace = !active && areas.holdsRemote(r) && r.idleTicks < dormancy;
                    if (!areas.admit(r, bot.serverLevel(), bot.chunkPosition(), lookahead, active, allowGrace)) {
                        if (!active) sleep(r);
                        else {
                            boolean transientLoad = ("checking terrain".equals(r.areaState) || "loading".equals(r.areaState))
                                && bot.serverLevel().isLoaded(bot.blockPosition());
                            if (!transientLoad) park(r);
                        }
                    }
                }
            } else if (r.pendingRespawn) {
                r.deadTicks = BotRespawn.nextDeadTicks(r.deadTicks);
                if (BotRespawn.shouldAttemptRespawn(true, false, true, r.deadTicks, NpcConfig.RESPAWN_DELAY_TICKS.get())) {
                    respawn(r);
                }
            } else if (!r.pendingSpawn && (slow || areas.isQueued(r) || "checking terrain".equals(r.areaState) || "loading".equals(r.areaState))) {
                ServerLevel level = server.getLevel(r.dimension);
                if (level == null || !shouldWake(r)) { areas.release(r); continue; }
                if (!areas.admit(r, level, new ChunkPos(r.lastPos), null, registry.director.awake(r) || hasWork(r), false)) continue;
                try {
                    wake(r, null, null);
                } catch (RuntimeException e) {
                    areas.release(r);
                    LOG.error("[autisnautics_npc] could not wake bot {}", r.name, e);
                    r.entity = null;
                }
            }
        }
        metrics.part(Metrics.Part.MANAGER, t);
    }

    /** Everyone but the bots. Half a second old at most. */
    public List<ServerPlayer> realPlayers() {
        if (realPlayers == null || tickCount - realPlayersTick >= 10) {
            realPlayers = List.copyOf(HiddenBots.realPlayers(server.getPlayerList().getPlayers()));
            realPlayersTick = tickCount;
        }
        return realPlayers;
    }

    /** One bot may craft per tick. True if it is the caller's turn. */
    public boolean craftTurn() {
        if (lastCraft == tickCount) return false;
        lastCraft = tickCount;
        return true;
    }

    boolean ownerAllowsAwake(BotRecord r) {
        return registry.director.awake(r) || BotRespawn.ownerAllowsAwake(
            onlineOwner(r) != null,
            NpcConfig.SLEEP_WHEN_OWNER_OFFLINE.get(),
            r.alwaysActive,
            server instanceof net.minecraft.gametest.framework.GameTestServer);
    }

    /** Send a bot on one sort job. False when its owner has no inbox in the dimension it is in. */
    public boolean sort(BotRecord r) {
        net.minecraft.server.level.ServerLevel level = r.entity != null ? r.entity.serverLevel() : null;
        String dimension = level != null ? level.dimension().location().toString() : r.dimension.location().toString();
        var overworld = server.overworld();
        if (dev.autisnautics.npc.sort.SortRegistry.get(overworld).inboxes(r.owner, dimension).isEmpty()) return false;
        BlockPos from = r.entity != null ? dev.autisnautics.npc.compat.Ships.nativeBlock(r.entity) : r.lastPos;
        issueOrder(r, Order.sort(from, r.order.standing()));
        return true;
    }

    private boolean hasWork(BotRecord r) {
        if(r.reminders.pending() || ((r.watches.active() || r.currentWork().active()) && r.llmMode)) return true;
        if (r.entity!=null && !r.entity.brain.behavior.idle()) return true;
        if (r.team != null && !r.team.finished()) return true;
        if(!r.trainingPlan.isEmpty() && dev.autisnautics.npc.compat.Cobble.ready()) return true;
        return switch (r.order.type) {
            // A resumed stay order still has to cross chunks to return from a delivery.
            case STAY -> r.entity != null && r.entity.brain.nav.busy();
            case FOLLOW, GOTO, GUARD, GATHER, ATTACK, BREED, FISH, CRAFT, DEPOSIT, WITHDRAW, ENCODE, INSTALL_PATTERN, ME_FLUID, BUILD, GIVE, SORT -> true;
            default -> false;
        };
    }

    /**
     * Deliver an order to a bot, waking or queueing it for remote chunk loading if it is
     * currently dormant/unloaded so execution begins as soon as its chunk is ready.
     */
    public void issueOrder(BotRecord r, Order order) {
        if(r.entity!=null)r.assignment.cancel(r.entity);
        r.currentWork().pause(r);
        r.trainingPlan=""; r.trainingHome=null; r.trainingMember=null;
        r.idleTicks = 0;
        if (r.entity != null && r.entity.isAlive()) {
            r.entity.brain.accept(order);
            if (hasWork(r) && ownerAllowsAwake(r)) {
                areas.admit(r, r.entity.serverLevel(), r.entity.chunkPosition(), r.entity.brain.nav.lookaheadChunk(), true, false);
            }
            return;
        }
        if (r.team!=null) r.team.abandon(r.teamSlot);
        r.team = null;
        r.order = order;
        r.formation = null;
        if (r.pendingSpawn || r.pendingRespawn || !ownerAllowsAwake(r)) return;
        ServerLevel level = server.getLevel(r.dimension);
        if (level == null || !shouldWake(r)) return;
        if (areas.admit(r, level, new ChunkPos(r.lastPos), null, registry.director.awake(r) || hasWork(r), false)) {
            try {
                wake(r, null, null);
            } catch (RuntimeException e) {
                areas.release(r);
                LOG.error("[autisnautics_npc] could not wake bot {} for order", r.name, e);
                r.entity = null;
            }
        }
    }

    private boolean shouldSleep(BotRecord r, BotPlayer bot) {
        if (ownerAllowsAwake(r)) {
            if (registry.director.awake(r) || hasWork(r) || (r.alwaysActive && server instanceof net.minecraft.gametest.framework.GameTestServer)) return false;
            int d = NpcConfig.IDLE_SLEEP_DISTANCE.get();
            if (d <= 0 || realPlayerNear(bot.serverLevel(), bot.position(), d)) return false;
        }
        // A spectator following the bot is a viewer even though proximity ignores spectators.
        for (ServerPlayer p : bot.serverLevel().players()) {
            if (p != bot && p.getCamera() == bot) return false;
        }
        return true;
    }

    private boolean shouldWake(BotRecord r) {
        if (!ownerAllowsAwake(r)) return false;
        if (registry.director.awake(r) || hasWork(r) || (r.alwaysActive && server instanceof net.minecraft.gametest.framework.GameTestServer)) return true;
        int d = NpcConfig.IDLE_SLEEP_DISTANCE.get();
        if (d <= 0) return true;
        ServerLevel level = server.getLevel(r.dimension);
        // wake a bit closer than we sleep, so a player on the border does not flip it every second
        if (level == null) return false;
        if (realPlayerNear(level, Vec3.atCenterOf(r.lastPos), d * 3 / 4)) return true;
        // told to stay on a ship: the ship may have moved on since the bot fell asleep
        return r.order.pos != null && Ships.at(level, r.order.pos) != null
            && realPlayerNear(level, Ships.toWorld(level, Vec3.atCenterOf(r.order.pos)), d * 3 / 4);
    }

    private static boolean realPlayerNear(ServerLevel level, Vec3 pos, double dist) {
        double d2 = dist * dist;
        for (ServerPlayer p : level.players()) {
            if (!(p instanceof BotPlayer) && !p.isSpectator() && p.distanceToSqr(pos) <= d2) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ figures

    /** What {@code /npc stats} shows: the last ten seconds. */
    public List<String> stats() {
        Metrics.Window w = metrics.recent();
        List<String> out = new ArrayList<>();
        out.add(areas.stats());
        long awake = registry.all().stream().filter(r -> r.entity != null).count();
        out.add(String.format("%d bots, %d awake. Server thread: %.2f ms per tick for bots", registry.all().size(), awake, w.botMillisPerTick()));
        StringBuilder parts = new StringBuilder();
        for (Metrics.Part p : Metrics.Part.values()) {
            if (parts.length() > 0) parts.append(", ");
            parts.append(String.format(p.nested() ? "(%s %.2f)" : "%s %.2f", p.label, w.perTickMillis(p)));
        }
        out.add(parts.toString());
        out.add(String.format("Paths: %d waiting (average %.1f, most %d), %.1f searches/s, %.1f%% partial, %.1f%% failed, %d cancelled",
            paths.queued(), w.ticks == 0 ? 0.0 : (double) w.queueSum / w.ticks, w.queueMax, w.finished() / w.seconds(),
            100.0 * w.ends[Metrics.End.PARTIAL.ordinal()] / Math.max(1, w.finished()), 100.0 * w.ends[Metrics.End.FAILED.ordinal()] / Math.max(1, w.finished()),
            w.ends[Metrics.End.CANCELLED.ordinal()]));
        out.add(String.format("Workers: %d threads %.0f%% busy, %d running, %.1f block scans/s, %.1f sections copied/s (%d live, %d remembered). %d paths shared, %d backed off, %d stale, %d from others rejected, %d taken over",
            thinking.workers(), w.busyNanos / 1e7 / w.seconds() / thinking.workers(), thinking.dispatcher.running(), w.scans / w.seconds(), w.snapshots / w.seconds(),
            thinking.snapshots.liveSections(), thinking.snapshots.rememberedSections(),
            w.shared, w.backedOff, w.stale, w.rejected, w.fallbacks));
        for (RemoteRunner r : thinking.brains()) {
            out.add(String.format("Brain %s: %d threads, %d running, %d answered, %.1f MB sent, %.1f MB received, %d s of processor time", r.name(), r.threads(),
                thinking.dispatcher.running(r), r.answered, r.bytesOut() / 1e6, r.bytesIn() / 1e6, r.cpuMillis / 1000));
        }
        out.add(String.format("Bodies: %.0f%% of the ticks were those of far bots", 100.0 * w.reducedTicks / Math.max(1, w.botTicks)));
        out.add(String.format("Wait: mean %.1f, 95%% %.1f, most %.1f ms. Search: mean %.2f, 95%% %.2f, most %.2f ms, %d nodes each", w.wait.meanMillis(),
            w.wait.millis(0.95), w.wait.maxMillis(), w.search.meanMillis(), w.search.millis(0.95), w.search.maxMillis(), w.nodes / Math.max(1, w.finished())));
        return out;
    }

    public String statsJson() {
        StringBuilder sb = new StringBuilder(",\"areas\":");
        sb.append(areas.statsJson());
        sb.append(",\"liveSections\":").append(thinking.snapshots.liveSections());
        sb.append(",\"rememberedSections\":").append(thinking.snapshots.rememberedSections());
        sb.append(",\"remotes\":[");
        for (RemoteRunner r : thinking.brains()) {
            if (sb.charAt(sb.length() - 1) != '[') sb.append(',');
            sb.append(String.format(java.util.Locale.ROOT, "{\"name\":\"%s\",\"threads\":%d,\"in\":%d,\"out\":%d,\"jobs\":%d,\"cpuMs\":%d}",
                r.name(), r.threads(), r.bytesIn(), r.bytesOut(), r.answered, r.cpuMillis));
        }
        return metrics.json(paths.queued(), sb.append(']').toString());
    }

    // ------------------------------------------------------------------ messages

    /** Split a long reply at word boundaries into at most {@code maxParts} chunks of {@code maxLen} chars. */
    public static List<String> splitReply(String text, int maxLen, int maxParts) {
        if (text == null || text.isEmpty()) return List.of();
        String s = text.strip();
        if (s.length() <= maxLen || maxParts <= 1) {
            return List.of(s.length() <= maxLen ? s : s.substring(0, Math.max(1, maxLen - 3)).stripTrailing() + "...");
        }
        List<String> parts = new ArrayList<>();
        int pos = 0;
        while (pos < s.length() && parts.size() < maxParts) {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
            if (pos >= s.length()) break;
            if (s.length() - pos <= maxLen) {
                parts.add(s.substring(pos).stripTrailing());
                break;
            }
            if (parts.size() == maxParts - 1) {
                int cut = pos + Math.max(1, maxLen - 3);
                int space = lastWhitespace(s, pos, cut);
                if (space > pos) cut = space;
                parts.add(s.substring(pos, cut).stripTrailing() + "...");
                break;
            }
            int limit = pos + maxLen;
            int space = lastWhitespace(s, pos, limit);
            int end = space > pos ? space : limit;
            parts.add(s.substring(pos, end).stripTrailing());
            pos = end;
        }
        return parts;
    }

    private static int lastWhitespace(String s, int from, int to) {
        for (int i = Math.min(to, s.length()) - 1; i > from; i--) {
            if (Character.isWhitespace(s.charAt(i))) return i;
        }
        return -1;
    }

    /** Use the recipient's incoming whisper format without dispatching a chat command. */
    public void tell(BotRecord r, Component msg) {
        if(registry.director.awake(r)){registry.director.report(r,msg);return;}
        ServerPlayer owner = onlineOwner(r);
        if (owner == null) return;
        var whisper = ChatType.bind(ChatType.MSG_COMMAND_INCOMING, owner.registryAccess(), Component.literal(r.name));
        owner.sendSystemMessage(whisper.decorate(msg));
        if (r.entity != null) dev.autisnautics.npc.voice.Dialogue.say(r.entity, owner, msg.getString());
    }

    /** Search the ring around the owner, up to three blocks away and one block up or down. */
    public static @Nullable Vec3 findSafeTeleportSpot(ServerLevel level, ServerPlayer owner, net.minecraft.world.phys.AABB box, net.minecraft.util.RandomSource rand) {
        if (level != owner.serverLevel()) return null;
        var fields = MachineFields.forRecall(owner);
        // Crouching, swimming or sleeping bots can stand up immediately after recall.
        box = box.expandTowards(0, Math.max(0,1.8-box.getYsize()),0);
        var ship=Ships.under(owner);
        if(ship!=null) return deckSpot(level,owner,box,ship,fields);
        BlockPos origin = owner.blockPosition();
        double cx = (box.minX + box.maxX) * 0.5;
        double cy = box.minY;
        double cz = (box.minZ + box.maxZ) * 0.5;
        // Start at a random offset, then cover the entire ring before giving up.
        int start = rand.nextInt(49);
        for (int layer = 0; layer < 3; layer++) {
            int dy = layer == 2 ? -1 : layer;
            for (int i = 0; i < 49; i++) {
                int index = (start + i) % 49;
                int dx = index % 7 - 3;
                int dz = index / 7 - 3;
                if (Math.abs(dx) < 2 && Math.abs(dz) < 2) continue;
                BlockPos pos = origin.offset(dx, dy, dz);
                if (canTeleportTo(level, pos, box, cx, cy, cz, fields)) {
                    return Vec3.atBottomCenterOf(pos);
                }
            }
        }
        return null;
    }

    // Search the owner's deck in plot coordinates, then validate the physical landing in the world.
    private static @Nullable Vec3 deckSpot(ServerLevel level,ServerPlayer owner,net.minecraft.world.phys.AABB box,
            dev.ryanhcode.sable.companion.SubLevelAccess ship,java.util.List<net.minecraft.world.phys.AABB> fields) {
        var origin=Ships.nativeBlock(owner);
        var body=box.move(-box.getCenter().x,-box.minY,-box.getCenter().z);
        for(int dy:new int[]{0,-1,1,-2,2}) for(int radius:new int[]{2,1,3,4})
            for(int x=-radius;x<=radius;x++) for(int z=-radius;z<=radius;z++) {
                if(Math.max(Math.abs(x),Math.abs(z))!=radius) continue;
                var floor=origin.offset(x,dy-1,z);
                if(Ships.at(level,floor)!=ship || !level.isLoaded(floor)) continue;
                var state=level.getBlockState(floor);
                if(!state.isFaceSturdy(level,floor,net.minecraft.core.Direction.UP)
                        || !state.getFluidState().isEmpty()) continue;
                var feet=Vec3.atBottomCenterOf(floor.above());
                var local=body.move(feet);
                if(MachineFields.unsafeRecall(level,local,java.util.List.of()) || !level.noCollision(null,local)) continue;
                var world=Ships.toWorld(ship,feet).add(0,0.08,0);
                var landing=body.move(world);
                if(landing.intersects(owner.getBoundingBox()) || MachineFields.unsafeRecall(level,landing,fields)
                        || !level.noCollision(null,landing) || !level.getEntities(owner,landing,e->e.isAlive() && !e.isSpectator() && e instanceof net.minecraft.world.entity.LivingEntity).isEmpty()) continue;
                return world;
            }
        return null;
    }

    private static boolean canTeleportTo(ServerLevel level, BlockPos pos, net.minecraft.world.phys.AABB box, double cx, double cy, double cz,
            java.util.List<net.minecraft.world.phys.AABB> fields) {
        if (!level.isLoaded(pos)) return false;
        BlockPos below = pos.below();
        var belowState = level.getBlockState(below);
        if (!belowState.blocksMotion() && belowState.getFluidState().isEmpty()) return false;
        double tx = pos.getX() + 0.5;
        double ty = pos.getY();
        double tz = pos.getZ() + 0.5;
        var landing = box.move(tx - cx, ty - cy, tz - cz);
        return !MachineFields.unsafeRecall(level,landing,fields) && level.noCollision(null,landing);
    }
}
