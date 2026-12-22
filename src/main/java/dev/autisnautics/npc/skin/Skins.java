package dev.autisnautics.npc.skin;

import com.mojang.authlib.properties.Property;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Changing what an NPC wears. Everything here is for the server thread; only the look-ups leave it. */
public final class Skins {
    private static final Logger LOG = LoggerFactory.getLogger(NpcMod.MODID);
    private static final UUID CONSOLE = new UUID(0, 0);
    /** Replaced by tests. */
    public static volatile SkinSource source = new SkinLookup(Skins::mineskinKey);
    // MineSkin allows 10 requests a minute without a key; Mojang's account look-ups are rationed too.
    private static final SkinLimits PLAYERS = new SkinLimits(5_000, 30), LINKS = new SkinLimits(15_000, 8);
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(4, task -> {
        var thread = new Thread(task, "npc-skin-lookup");
        thread.setDaemon(true);
        return thread;
    });

    private Skins() {}

    /** Null: back to the skin from hiring, or the game's own pick for the NPC if it had none. */
    public static void wear(MinecraftServer server, BotRecord r, BotRecord.Worn worn) {
        r.skinRequest++;
        r.worn = worn;
        refresh(server, r);
    }

    /**
     * Brings a live NPC's profile up to date and, if that changed it, has every client build the NPC anew. The
     * server's own entity stays as it is, so its items, orders and seat are untouched.
     */
    public static void refresh(MinecraftServer server, BotRecord r) {
        BotPlayer bot = r.entity;
        if (bot == null || !r.dress(bot.getGameProfile())) return;
        var players = server.getPlayerList();
        players.broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(bot.getUUID())));
        players.broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(bot)));
        // A client's copy of the entity holds on to the old profile, so it is sent again, after the new one.
        ((Retrack) bot.serverLevel().getChunkSource().chunkMap).autisnauticsNpc$retrack(bot);
    }

    public static void fromPlayer(CommandSourceStack from, List<BotRecord> bots, String name) throws CommandSyntaxException {
        if (!SkinLookup.playerName(name)) throw error("unknown_player", name);
        Component done = Component.translatable("autisnautics_npc.skin.player", name);
        // Someone who is here may wear a skin another mod gave them: copy what they wear now.
        for (ServerPlayer player : from.getServer().getPlayerList().getPlayers()) {
            if (player instanceof BotPlayer || !player.getGameProfile().getName().equalsIgnoreCase(name)) continue;
            Property worn = player.getGameProfile().getProperties().get("textures").stream().findFirst().orElse(null);
            if (worn != null && worn.signature() != null && SkinLookup.hasSkin(worn.value())) {
                for (BotRecord r : bots) {
                    wear(from.getServer(), r, new BotRecord.Worn(null, worn.value(), worn.signature()));
                    tell(from, r, done);
                }
                return;
            }
        }
        lookUp(from, bots, PLAYERS, "looking", () -> source.player(name), done, name);
    }

    public static void fromLink(CommandSourceStack from, List<BotRecord> bots, String url, Boolean slim)
            throws CommandSyntaxException {
        if (!NpcConfig.SKIN_LINKS.get()) throw error("links_off");
        if (!SkinLookup.link(url)) throw error("bad_link", SkinLookup.MAX_LINK);
        lookUp(from, bots, LINKS, "signing", () -> source.link(url, slim),
            Component.translatable("autisnautics_npc.skin.link"), "");
    }

    private interface Look {
        SkinSource.Signed get() throws SkinSource.Failed;
    }

    private static void lookUp(CommandSourceStack from, List<BotRecord> bots, SkinLimits limits, String waiting,
                               Look look, Component done, String name) throws CommandSyntaxException {
        ServerPlayer player = from.getPlayer();
        UUID who = player == null ? CONSOLE : player.getUUID();
        boolean op = from.hasPermission(2);
        long wait = limits.start(who, System.currentTimeMillis());
        if (wait < 0) throw error("running");
        if (wait > 0) throw error("wait", wait);
        int[] tickets = bots.stream().mapToInt(r -> ++r.skinRequest).toArray();
        BotManager manager = BotManager.get();
        MinecraftServer server = from.getServer();
        from.sendSuccess(() -> Component.translatable("autisnautics_npc.skin." + waiting), false);
        WORKERS.execute(() -> {
            SkinSource.Signed signed = null;
            SkinSource.Failed failed = null;
            try {
                signed = look.get();
            } catch (SkinSource.Failed e) {
                failed = e;
            } catch (RuntimeException e) {
                LOG.warn("[autisnautics_npc] skin look-up failed", e);
                failed = new SkinSource.Failed(SkinSource.Reason.SERVICE);
            } finally {
                limits.done(who);
            }
            SkinSource.Signed found = signed;
            SkinSource.Failed problem = failed;
            server.execute(() -> {
                if (BotManager.getOrNull() != manager) return;
                if (problem != null) {
                    from.sendFailure(Component.translatable(
                        "autisnautics_npc.skin." + problem.reason.name().toLowerCase(Locale.ROOT), name, problem.getMessage()));
                    return;
                }
                for (int i = 0; i < bots.size(); i++) {
                    BotRecord r = bots.get(i);
                    // Dismissed, packed into a contract or handed on while we waited.
                    if (manager.registry.get(r.id) != r || !op && !r.owner.equals(who)) {
                        from.sendFailure(Component.translatable("autisnautics_npc.skin.gone", r.name));
                    } else if (r.skinRequest == tickets[i]) {
                        r.worn = new BotRecord.Worn(null, found.value(), found.signature());
                        refresh(server, r);
                        tell(from, r, done);
                    }
                }
            });
        });
    }

    public static void tell(CommandSourceStack to, BotRecord r, Component what) {
        to.sendSuccess(() -> Component.translatable("autisnautics_npc.skin.changed", r.name, what), false);
    }

    public static CommandSyntaxException error(String key, Object... args) {
        return new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.skin." + key, args)).create();
    }

    /** Optional, and only ever read from this file: never from a synced config, a command or a log. */
    private static String mineskinKey() {
        Path file = FMLPaths.CONFIGDIR.get().resolve(NpcMod.MODID + "-mineskin.key");
        try {
            return Files.isRegularFile(file) && Files.size(file) <= 512 ? Files.readString(file).trim() : null;
        } catch (IOException e) {
            return null;
        }
    }
}
