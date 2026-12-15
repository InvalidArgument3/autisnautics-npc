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
import java.util.List;
import java.util.UUID;

/**
 * Parties of team mods. Any number of them can say who is a friend; one (FTB Teams) also lets bots have parties
 * of their own, as members with their own UUID like any player.
 */
public final class Teams {
    /** Who is with whom. */
    @FunctionalInterface
    interface Friends {
        /** True if {@code other} is a member or ally of the party that {@code player} is in. */
        boolean counts(MinecraftServer server, UUID player, UUID other);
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

    static final List<Friends> FRIENDS = new ArrayList<>();
    @Nullable static Parties parties;

    private Teams() {}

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

    /** The owner of this player if it is a bot (awake or not), otherwise the player. */
    static UUID master(UUID player) {
        BotManager m = BotManager.getOrNull();
        BotRecord r = m == null ? null : m.registry.get(player);
        return r == null ? player : r.owner;
    }
}
