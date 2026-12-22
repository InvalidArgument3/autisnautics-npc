package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import javax.annotation.Nullable;

/**
 * What land protection lets a bot do, asked before it tries. The protection mod still enforces its own rules
 * when the bot acts; asking first is what keeps the pathfinder, gatherer and fighter from picking things they
 * would only be refused.
 */
public final class Protection {
    public interface Rules {
        /** True when nothing in the chunk is off limits for the bot (the common case, answered once per chunk). */
        boolean fullAccess(BotPlayer bot, int chunkX, int chunkZ);
        boolean canBreak(BotPlayer bot, BlockPos pos);
        boolean canPlace(BotPlayer bot, BlockPos pos);
        boolean canUse(BotPlayer bot, BlockPos pos);
        boolean canAttack(BotPlayer bot, Entity target);
        /** The same question for a real player, who is asking to change settings on a block rather than to click it. */
        default boolean canUse(ServerPlayer player, BlockPos pos) { return true; }
    }

    @Nullable private static Rules rules;

    private Protection() {}

    public static void install(@Nullable Rules r) {
        rules = r;
    }

    public static boolean active() {
        var m=dev.autisnautics.npc.bot.BotManager.getOrNull();
        return rules!=null || m!=null && !m.registry.zones.empty() || LandClaims.active();
    }

    public static boolean protectedTerrain(BotPlayer bot, BlockPos pos) {
        var m=dev.autisnautics.npc.bot.BotManager.getOrNull();
        return m!=null && m.registry.zones.blocked(bot,pos);
    }

    public static boolean fullAccess(BotPlayer bot, int chunkX, int chunkZ) {
        var m=dev.autisnautics.npc.bot.BotManager.getOrNull();
        if(m!=null && m.registry.zones.intersects(bot,chunkX,chunkZ)) return false;
        if(LandClaims.barred(bot,chunkX,chunkZ)) return false;
        return rules == null || rules.fullAccess(bot, chunkX, chunkZ);
    }

    public static boolean canBreak(BotPlayer bot, BlockPos pos) {
        if(bot.record!=null && bot.record.order!=null && bot.record.order.reservedForBuild(pos)) return false;
        if(protectedTerrain(bot,pos) || LandClaims.barred(bot,pos)) return false;
        return rules == null || rules.canBreak(bot, pos);
    }

    public static boolean canPlace(BotPlayer bot, BlockPos pos) {
        if(protectedTerrain(bot,pos) || LandClaims.barred(bot,pos)) return false;
        return rules == null || rules.canPlace(bot, pos);
    }

    public static boolean canUse(BotPlayer bot, BlockPos pos) {
        return !LandClaims.barred(bot,pos) && (rules == null || rules.canUse(bot, pos));
    }

    public static boolean canUse(ServerPlayer player, BlockPos pos) {
        return rules == null || rules.canUse(player, pos);
    }

    public static boolean canAttack(BotPlayer bot, Entity target) {
        if(LandClaims.barred(bot,target.blockPosition()) || LandClaims.barred(bot,bot.blockPosition())) return false;
        return rules == null || rules.canAttack(bot, target);
    }
}
