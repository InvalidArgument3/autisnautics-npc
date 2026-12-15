package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Parties of team mods. Any number of them can say who is a friend; one (FTB Teams) also lets bots have parties
 * of their own, as members with their own UUID like any player.
 */
public final class Teams {
    /** Who is with whom. */
    public interface Friends {
        /** True if {@code other} is a member or ally of the party that {@code player} is in. */
        boolean counts(MinecraftServer server, UUID player, UUID other);
        /** The members of the party that {@code player} is in, no allies; none if in no party. */
        Collection<UUID> members(MinecraftServer server, UUID player);
    }

    /** What a bot can do in a party. The answers are for the one who gave the command. */
    public interface Parties {
        /** The first bot makes a party, the others join it. */
        Component create(List<BotPlayer> bots, @Nullable String name);
        Component invite(BotPlayer bot, ServerPlayer player);
        /** Into the party of {@code owner}, or else into one that has invited the bot. */
        Component join(BotPlayer bot, @Nullable ServerPlayer owner);
        Component leave(BotPlayer bot);
        /** Name and members of the bot's party; null if it is in none. */
        @Nullable
        Component describe(BotRecord bot);
        /** A chat message the bot got: invitations come that way. */
        void onMessage(BotPlayer bot, Component message);
    }

    private static final int MEMBERS_TICKS = 40;

    private static final List<Friends> FRIENDS = new ArrayList<>();
    private static final Map<UUID, Members> MEMBERS = new HashMap<>();
    @Nullable static Parties parties;

    private record Members(List<ServerPlayer> online, int tick) {}

    private Teams() {}

    public static void add(Friends f) {
        FRIENDS.add(f);
    }

    public static void remove(Friends f) {
        FRIENDS.remove(f);
        MEMBERS.clear();
    }

    @Nullable
    public static Parties parties() {
        return parties;
    }

    /**
     * Whether the bot should leave this player (or bot) alone. The bot's own party counts and so does its owner's;
     * another bot counts as itself and as its owner.
     */
    public static boolean friends(BotPlayer bot, Player other) {
        if (FRIENDS.isEmpty()) return false;
        UUID[] mine = {bot.getUUID(), bot.record.owner};
        UUID[] theirs = other instanceof BotPlayer b ? new UUID[]{b.getUUID(), b.record.owner} : new UUID[]{other.getUUID()};
        for (Friends f : FRIENDS) {
            for (UUID m : mine) {
                for (UUID t : theirs) if (f.counts(bot.server, m, t)) return true;
            }
        }
        return false;
    }

    /**
     * Everyone online in the party of the bot's owner, whom the bot defends like its owner. Other bots in it count;
     * the list is the same for all bots of one owner and may be two seconds old.
     */
    public static List<ServerPlayer> party(BotPlayer bot) {
        if (FRIENDS.isEmpty()) return List.of();
        int now = bot.server.getTickCount();
        Members m = MEMBERS.get(bot.record.owner);
        if (m == null || now - m.tick >= MEMBERS_TICKS || now < m.tick) {
            Set<UUID> ids = new HashSet<>();
            for (Friends f : FRIENDS) ids.addAll(f.members(bot.server, bot.record.owner));
            List<ServerPlayer> online = new ArrayList<>();
            for (UUID id : ids) {
                ServerPlayer p = bot.server.getPlayerList().getPlayer(id);
                if (p != null) online.add(p);
            }
            if (MEMBERS.size() > 1000) MEMBERS.clear();
            MEMBERS.put(bot.record.owner, m = new Members(online, now));
        }
        return m.online;
    }

    /** The server has stopped: do not keep its players. */
    public static void forget() {
        MEMBERS.clear();
    }

    /** The owner of this player if it is a bot (awake or not), otherwise the player. */
    static UUID master(UUID player) {
        BotManager m = BotManager.getOrNull();
        BotRecord r = m == null ? null : m.registry.get(player);
        return r == null ? player : r.owner;
    }
}
