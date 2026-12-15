package dev.autisnautics.npc.compat;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.Team;
import dev.ftb.mods.ftbteams.api.TeamRank;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * FTB Teams. State is read through its API; changes go through its own /ftbteams commands, run as the bot, so
 * its permissions, party size limit and messages apply as they do to a player.
 */
final class FtbTeams implements Teams.Parties, Teams.Friends {
    private static final String NAME = "FTB Teams";
    private static final String JOIN = "/ftbteams party join ";

    static void init() {
        FtbTeams t = new FtbTeams();
        Teams.add(t);
        Teams.parties = t;
    }

    @Override
    public boolean counts(MinecraftServer server, UUID player, UUID other) {
        return Compat.attempt(NAME, false, () -> {
            Team t = party(player);
            if (t == null) return false;
            TeamRank r = t.getRankForPlayer(other);
            return r == TeamRank.ALLY || r.isMemberOrBetter(); // "invited" ranks between the two and is neither
        });
    }

    @Override
    public Collection<UUID> members(MinecraftServer server, UUID player) {
        return Compat.attempt(NAME, List.of(), () -> {
            Team t = party(player);
            return t == null ? List.<UUID>of() : t.getMembers();
        });
    }

    /** The party this player is in. Everyone also has a team of one, which is not a party. */
    @Nullable
    private static Team party(UUID player) {
        if (!FTBTeamsAPI.api().isManagerLoaded()) return null;
        return FTBTeamsAPI.api().getManager().getTeamForPlayerID(player).filter(Team::isPartyTeam).orElse(null);
    }

    /** Runs a /ftbteams party command as this player. Returns why it was refused, or null. */
    @Nullable
    private static Component run(ServerPlayer p, String command) {
        try {
            // straight to the dispatcher: the usual way only queues a command given from within another one
            p.server.getCommands().getDispatcher().execute("ftbteams party " + command, p.createCommandSourceStack().withSuppressedOutput());
            return null;
        } catch (CommandSyntaxException e) {
            return ComponentUtils.fromMessage(e.getRawMessage());
        }
    }

    private static Component msg(String key, Object... args) {
        return Component.translatable("autisnautics_npc.party." + key, args);
    }

    private static Component guarded(Compat.Call<Component> call) {
        return Compat.attempt(NAME, msg("broken"), call);
    }

    @Override
    public Component create(List<BotPlayer> bots, @Nullable String name) {
        return guarded(() -> {
            BotPlayer first = bots.get(0);
            Component err = party(first.getUUID()) != null ? msg("already", first.getName())
                : run(first, "create " + (name != null ? name : first.getGameProfile().getName() + "'s Party"));
            if (err != null) return err;
            Team t = party(first.getUUID());
            List<String> in = new ArrayList<>(List.of(first.getGameProfile().getName()));
            List<Component> refused = new ArrayList<>();
            for (BotPlayer b : bots.subList(1, bots.size())) {
                Component why = party(b.getUUID()) != null ? msg("already", b.getName()) : bring(first, b, t);
                if (why == null) in.add(b.getGameProfile().getName());
                else refused.add(why);
            }
            // its owner stays out of it, but the party should know them as a friend
            ServerPlayer owner = first.server.getPlayerList().getPlayer(first.record.owner);
            if (owner != null) run(first, "allies add " + owner.getGameProfile().getName());
            Component made = msg("created", t.getName(), String.join(", ", in));
            return refused.isEmpty() ? made : made.copy().append(" ").append(refused.get(0));
        });
    }

    /** {@code host} invites {@code guest}, who accepts. Returns why not, or null. */
    @Nullable
    private static Component bring(ServerPlayer host, BotPlayer guest, Team t) {
        if (!t.getRankForPlayer(guest.getUUID()).isInvitedOrBetter()) {
            Component err = run(host, "invite " + guest.getGameProfile().getName());
            if (err != null) return err;
        }
        return run(guest, "join " + t.getShortName());
    }

    @Override
    public Component invite(BotPlayer bot, ServerPlayer player) {
        return guarded(() -> {
            Team t = party(bot.getUUID());
            if (t == null) return msg("none", bot.getName());
            if (t.getRankForPlayer(player.getUUID()).isMemberOrBetter() || party(player.getUUID()) != null) return msg("already", player.getName());
            Component err = run(bot, "invite " + player.getGameProfile().getName());
            return err != null ? err : msg("invited", bot.getName(), player.getName(), t.getName());
        });
    }

    @Override
    public Component join(BotPlayer bot, @Nullable ServerPlayer owner) {
        return guarded(() -> {
            if (party(bot.getUUID()) != null) return msg("already", bot.getName());
            Team t = party(bot.record.owner);
            Component err;
            if (t != null && owner != null && t.getRankForPlayer(owner.getUUID()).isOfficerOrBetter()) {
                err = bring(owner, bot, t);
            } else {
                if (t == null || t.getRankForPlayer(bot.getUUID()) != TeamRank.INVITED) t = invitation(bot);
                if (t == null) return msg("no_invitation", bot.getName());
                err = run(bot, "join " + t.getShortName());
            }
            return err != null ? err : msg("joined", bot.getName(), t.getName());
        });
    }

    @Nullable
    private static Team invitation(BotPlayer bot) {
        for (Team t : FTBTeamsAPI.api().getManager().getTeams()) {
            if (t.isPartyTeam() && t.getRankForPlayer(bot.getUUID()) == TeamRank.INVITED) return t;
        }
        return null;
    }

    @Override
    public Component leave(BotPlayer bot) {
        return guarded(() -> {
            Team t = party(bot.getUUID());
            if (t == null) return msg("none", bot.getName());
            Component name = t.getName();
            if (t.getOwner().equals(bot.getUUID()) && t.getMembers().size() > 1) {
                // a party's owner can't leave it: hand it over, to the bot's own owner if they are in it
                ServerPlayer heir = null;
                for (ServerPlayer p : t.getOnlineMembers()) {
                    if (p == bot) continue;
                    if (heir == null || p.getUUID().equals(bot.record.owner)) heir = p;
                }
                if (heir == null) return msg("no_heir", bot.getName(), name);
                Component err = run(bot, "transfer_ownership " + heir.getGameProfile().getName());
                if (err != null) return err;
            }
            Component err = run(bot, "leave");
            return err != null ? err : msg("left", bot.getName(), name);
        });
    }

    @Nullable
    @Override
    public Component describe(BotRecord bot) {
        return Compat.attempt(NAME, null, () -> {
            Team t = party(bot.id);
            if (t == null) return null;
            List<String> names = new ArrayList<>();
            for (UUID m : t.getMembers()) {
                names.add(FTBTeamsAPI.api().getManager().getPlayerTeamForPlayerID(m).map(p -> p.getName().getString()).orElse(m.toString()));
            }
            return msg("info", t.getName(), String.join(", ", names));
        });
    }

    /** An invitation ends with an [Accept] button. The bot presses it if its owner, or a fellow bot, is in that party. */
    @Override
    public void onMessage(BotPlayer bot, Component message) {
        String command = button(message);
        if (command == null) return;
        // next tick: FTB Teams is still in the middle of inviting
        bot.server.tell(new TickTask(bot.server.getTickCount(), () -> Compat.attempt(NAME, null, () -> {
            if (bot.record.entity != bot || party(bot.getUUID()) != null) return null;
            String id = command.substring(JOIN.length());
            for (Team t : FTBTeamsAPI.api().getManager().getTeams()) {
                if (!t.isPartyTeam() || !t.getShortName().equals(id) || t.getRankForPlayer(bot.getUUID()) != TeamRank.INVITED) continue;
                boolean ours = t.getMembers().stream().anyMatch(m -> Teams.master(m).equals(bot.record.owner));
                Component err = ours ? run(bot, "join " + id) : null;
                bot.brain.say(err != null ? err : msg(ours ? "accepted" : "stranger", t.getName(), bot.getName()));
            }
            return null;
        })));
    }

    @Nullable
    private static String button(Component c) {
        ClickEvent e = c.getStyle().getClickEvent();
        if (e != null && e.getAction() == ClickEvent.Action.RUN_COMMAND && e.getValue().startsWith(JOIN)) return e.getValue();
        for (Component s : c.getSiblings()) {
            String found = button(s);
            if (found != null) return found;
        }
        return null;
    }
}
