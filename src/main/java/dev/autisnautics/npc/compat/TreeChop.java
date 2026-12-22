package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

/**
 * HT's TreeChop answers a player breaking a log of a tree with one "chop": the log stays, as a chopped log
 * that remembers what it was, until enough chops bring the whole tree down at once.
 */
public final class TreeChop {
    private static final TagKey<Block> CHOPPABLES = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("treechop", "choppables"));
    private static Class<?> choppedBlock;
    private static Method logState, getTree, streamLogs, properTree, instance, chopData, settings, needLeaves;

    private TreeChop() {}

    static void init() throws ReflectiveOperationException {
        var util = Class.forName("ht.treechop.common.chop.ChopUtil");
        var data = Class.forName("ht.treechop.api.TreeData");
        var server = Class.forName("ht.treechop.server.Server");
        logState = util.getMethod("getLogState", Level.class, BlockPos.class);
        getTree = util.getMethod("getTree", Level.class, BlockPos.class);
        streamLogs = data.getMethod("streamLogs");
        properTree = data.getMethod("isAProperTree", boolean.class);
        instance = server.getMethod("instance");
        chopData = server.getMethod("getPlayerChopData", net.minecraft.world.entity.player.Player.class);
        settings = Class.forName("ht.treechop.common.settings.SyncedChopData").getMethod("getSettings");
        needLeaves = Class.forName("ht.treechop.common.settings.ChopSettings").getMethod("getTreesMustHaveLeaves");
        choppedBlock = Class.forName("ht.treechop.common.block.ChoppedLogBlock");
    }

    /** A log that has been chopped at and still stands. */
    public static boolean chopped(Level level, BlockPos pos) {
        return choppedBlock != null && choppedBlock.isInstance(level.getBlockState(pos).getBlock());
    }

    /** The block at pos, seeing a chopped log as the log it was. */
    public static BlockState original(Level level, BlockPos pos) {
        if (!chopped(level, pos)) return level.getBlockState(pos);
        return Compat.attempt("TreeChop", level.getBlockState(pos), () -> (BlockState) logState.invoke(null, level, pos));
    }

    /** The logs that would come down with the one at pos, as they are now. Empty if it is not part of a tree. */
    public static Map<BlockPos, BlockState> tree(BotPlayer bot, BlockPos pos) {
        var state = bot.level().getBlockState(pos);
        if (choppedBlock == null || !chopped(bot.level(), pos) && !state.is(BlockTags.LOGS)
                && !state.is(CHOPPABLES)) return Map.of();
        return Compat.attempt("TreeChop", Map.of(), () -> {
            var tree = getTree.invoke(null, bot.level(), pos);
            var choice = settings.invoke(chopData.invoke(instance.invoke(null), bot));
            if (tree == null || !(boolean) properTree.invoke(tree, needLeaves.invoke(choice))) return Map.of();
            var logs = new LinkedHashMap<BlockPos, BlockState>();
            try (var stream = (Stream<?>) streamLogs.invoke(tree)) {
                stream.forEach(p -> {
                    var at = ((BlockPos) p).immutable();
                    logs.put(at, original(bot.level(), at));
                });
            }
            return logs;
        });
    }
}
