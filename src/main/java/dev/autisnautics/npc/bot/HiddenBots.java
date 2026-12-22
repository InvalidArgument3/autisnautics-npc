package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Keeps bots out of everything that lists or counts players for people: tab list, /list, server list ping, query. */
public final class HiddenBots {
    private HiddenBots() {}

    /** The same list without bots (the list itself when there are none). */
    public static List<ServerPlayer> realPlayers(List<ServerPlayer> players) {
        int bots = count(players);
        if (bots == 0) return players;
        List<ServerPlayer> out = new ArrayList<>(players.size() - bots);
        for (ServerPlayer p : players) if (!(p instanceof BotPlayer)) out.add(p);
        return out;
    }

    public static int count(List<?> players) {
        int n = 0;
        for (Object o : players) if (o instanceof BotPlayer) n++;
        return n;
    }

    public static List<ClientboundPlayerInfoUpdatePacket.Entry> unlist(List<ClientboundPlayerInfoUpdatePacket.Entry> entries, Collection<ServerPlayer> players) {
        Set<UUID> bots = null;
        for (ServerPlayer p : players) {
            if (p instanceof BotPlayer) {
                if (bots == null) bots = new HashSet<>();
                bots.add(p.getUUID());
            }
        }
        if (bots == null) return entries;
        List<ClientboundPlayerInfoUpdatePacket.Entry> out = new ArrayList<>(entries.size());
        for (ClientboundPlayerInfoUpdatePacket.Entry e : entries) {
            out.add(bots.contains(e.profileId())
                ? new ClientboundPlayerInfoUpdatePacket.Entry(e.profileId(), copy(e.profile()), false, e.latency(), e.gameMode(), e.displayName(), e.chatSession())
                : e);
        }
        return List.copyOf(out);
    }

    /**
     * The network thread writes the packet later. A bot's live profile is edited when its skin changes (also just
     * after it joins), and a list that changes mid-write garbles the packet and disconnects whoever receives it.
     */
    private static GameProfile copy(GameProfile live) {
        GameProfile copy = new GameProfile(live.getId(), live.getName());
        copy.getProperties().putAll(live.getProperties());
        return copy;
    }
}
