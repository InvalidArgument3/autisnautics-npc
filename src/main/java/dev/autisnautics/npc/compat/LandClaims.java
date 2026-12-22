package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * The per-claim "other players' NPCs are blocked" setting. A claim here is a claim config of the claim mod: an
 * owner's main claim or one of their sub-claims, with every chunk claimed under it. The setting itself is ours
 * (stored in the bot registry); the claim mod only says whose a chunk is, so without one nothing is ever barred.
 */
public final class LandClaims {
    public record Claim(UUID owner, int sub) {}

    public interface Provider {
        /** The claim this chunk belongs to, or null in the wilderness. */
        @Nullable Claim at(ServerLevel level, int chunkX, int chunkZ);
        /** Whether this player runs the claim owner's party closely enough to change its settings. */
        boolean partyManages(ServerPlayer player, Claim claim);
    }

    @Nullable private static Provider provider;

    private LandClaims() {}

    /** Returns what was installed before, for a test to put back. */
    @Nullable
    public static Provider install(@Nullable Provider p) {
        var before = provider;
        provider = p;
        return before;
    }

    @Nullable
    public static Claim at(ServerLevel level, BlockPos pos) {
        return provider == null ? null : provider.at(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** Whether any claim blocks NPCs at all: the common case is no, and costs nothing more. */
    public static boolean active() {
        var m = BotManager.getOrNull();
        return provider != null && m != null && m.registry.anyNpcsBlocked();
    }

    /** Whether this claim keeps out the NPCs of this player. The claim owner's own are always let in. */
    public static boolean barred(UUID botOwner, Claim claim) {
        var m = BotManager.getOrNull();
        return m != null && !claim.owner().equals(botOwner) && m.registry.npcsBlocked(claim);
    }

    /** Whether the bot is kept out of this chunk of the level it is in. */
    public static boolean barred(BotPlayer bot, int chunkX, int chunkZ) {
        if (bot.record == null || !active()) return false;
        var claim = provider.at(bot.serverLevel(), chunkX, chunkZ);
        return claim != null && barred(bot.record.owner, claim);
    }

    public static boolean barred(BotPlayer bot, BlockPos pos) {
        return barred(bot, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** The claim's owner, someone who runs their party, or a server operator. */
    public static boolean mayManage(ServerPlayer player, Claim claim) {
        return player.hasPermissions(2) || claim.owner().equals(player.getUUID())
            || provider != null && provider.partyManages(player, claim);
    }

    public static boolean installed() {
        return provider != null;
    }
}
