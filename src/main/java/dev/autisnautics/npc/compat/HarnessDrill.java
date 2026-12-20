package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Native single-block and rectangular jobs. Only release jobs owned by this instance. */
public final class HarnessDrill {
    private static final String NAME = "Harness mining";
    private static Method select, selection, reach, tier, builtIns, find, tool, peek, setMode, click, flag, number;
    private static Field job, mode;
    private static Object enabled, builtin, cost;
    private static boolean ready;

    static void init() throws ReflectiveOperationException {
        String root = "com.kompot.adventurersharness.";
        var worn = Class.forName(root+"harness.WornHarness");
        tier = worn.getMethod("tier",LivingEntity.class);
        builtIns = tier.getReturnType().getMethod("builtInTools");
        find = worn.getMethod("find",LivingEntity.class);
        tool = Class.forName(root+"harness.HarnessData").getMethod("tool",ItemStack.class);
        peek = Class.forName(root+"ability.HarnessServer").getMethod("peek",ServerPlayer.class);
        job = peek.getReturnType().getField("job");
        mode = peek.getReturnType().getField("mode");
        var mining = Class.forName(root+"ability.HarnessMining");
        setMode = mining.getMethod("setMode",ServerPlayer.class,int.class,int.class);
        click = mining.getMethod("click",ServerPlayer.class,BlockPos.class);
        var config = Class.forName(root+"config.HarnessConfig");
        flag = config.getMethod("get",ModConfigSpec.BooleanValue.class);
        number = config.getMethod("get",ModConfigSpec.IntValue.class);
        enabled = config.getField("MINING_ENABLED").get(null);
        builtin = config.getField("MINING_BUILT_IN_TOOLS").get(null);
        cost = config.getField("COST_MINING").get(null);
        select = mining.getMethod("select",ServerPlayer.class,BlockPos.class,BlockPos.class);
        selection = worn.getMethod("selection",LivingEntity.class);
        reach = worn.getMethod("reach",LivingEntity.class);
        ready = true;
    }

    private static boolean funded(BotPlayer bot, boolean commit) throws ReflectiveOperationException {
        return HarnessFuel.prepare(bot,(int)number.invoke(null,cost),commit);
    }

    public static List<ItemStack> tools(BotPlayer bot) {
        return tools(bot,true);
    }

    /** A fuel stop is useful only if the equipped bit or built-in tools can harvest the block. */
    public static boolean supportsAfterRefuel(BotPlayer bot, BlockState state) {
        return tools(bot,false).stream().anyMatch(s -> !state.requiresCorrectToolForDrops() || s.isCorrectToolForDrops(state));
    }

    private static List<ItemStack> tools(BotPlayer bot, boolean requireFuel) {
        if (!ready) return List.of();
        return Compat.attempt(NAME,List.<ItemStack>of(),() -> {
            Object t = tier.invoke(null,bot);
            if (t == null || !(boolean)flag.invoke(null,enabled) || requireFuel && !funded(bot,false)) return List.of();
            var slot = (ItemStack)tool.invoke(null,find.invoke(null,bot));
            if (!slot.isEmpty() && InventoryHelper.nearlyBroken(slot)) return List.of();
            List<ItemStack> result = new ArrayList<>();
            if ((boolean)flag.invoke(null,builtin)) java.util.Collections.addAll(result,(ItemStack[])builtIns.invoke(t));
            if (!slot.isEmpty()) result.add(slot);
            return result;
        });
    }

    public static boolean supports(BotPlayer bot, BlockState state) {
        return tools(bot).stream().anyMatch(s -> !state.requiresCorrectToolForDrops() || s.isCorrectToolForDrops(state));
    }

    public static Object activeJob(BotPlayer bot) {
        if (!ready) return null;
        return Compat.attempt(NAME,null,() -> {
            Object s = peek.invoke(null,bot);
            return s != null && mode.getInt(s)==1 ? job.get(s) : null;
        });
    }

    private Object owned;
    private final java.util.Map<BlockPos,BlockState> targets = new java.util.HashMap<>();
    private final java.util.Set<BlockPos> breaking = new java.util.HashSet<>();

    public static int span(BotPlayer bot) {
        return ready ? Compat.attempt(NAME,1,() -> (int)selection.invoke(null,bot)) : 1;
    }

    public static int range(BotPlayer bot) {
        return ready && HarnessClimb.equipped(bot) ? Compat.attempt(NAME,0,() -> (int)reach.invoke(null,bot)) : 0;
    }

    public int size() { return targets.size(); }

    // Break events run before removal. Credit only approved positions actually cleared.
    public int completed(BotPlayer bot) {
        int count = 0;
        for (var it = breaking.iterator(); it.hasNext();) {
            BlockPos pos = it.next();
            if (bot.level().isLoaded(pos) && bot.level().getBlockState(pos).isAir()) {
                targets.remove(pos);
                count++;
            }
            it.remove();
        }
        return count;
    }

    public boolean permits(BotPlayer bot, BlockPos pos, BlockState state) {
        if (targets.get(pos)!=state || !running(bot) || !Protection.canBreak(bot,pos)
                || !supports(bot,state)) return false;
        breaking.add(pos.immutable());
        return true;
    }

    public boolean start(BotPlayer bot, BlockPos target, BlockState state) {
        return start(bot,target,state,stack -> true);
    }

    public boolean start(BotPlayer bot, BlockPos target, BlockState state, java.util.function.Predicate<ItemStack> allowed) {
        var tools = tools(bot);
        if (tools.isEmpty() || !tools.stream().allMatch(allowed) || !Protection.canBreak(bot,target)
                || state.requiresCorrectToolForDrops() && tools.stream().noneMatch(s -> s.isCorrectToolForDrops(state))) return false;
        return start(bot,target,target);
    }

    public boolean start(BotPlayer bot, BlockPos target, BlockPos end) {
        if (!ready || bot.brain.activeDrill!=null) return false;
        return Compat.attempt(NAME,false,() -> {
            Object s = peek.invoke(null,bot);
            if (s != null && (mode.getInt(s)!=0 || job.get(s)!=null)) return false;
            if (!funded(bot,true)) return false;
            try {
                setMode.invoke(null,bot,1,0);
                if (target.equals(end)) click.invoke(null,bot,target);
                else select.invoke(null,bot,target,end);
                owned = activeJob(bot);
                if (owned == null) return false;
                for (BlockPos p : BlockPos.betweenClosed(target,end))
                    targets.put(p.immutable(),bot.level().getBlockState(p));
                bot.brain.activeDrill = this;
                return true;
            } finally {
                if (owned == null) setMode.invoke(null,bot,0,0);
            }
        });
    }

    public boolean refuel(BotPlayer bot) {
        return owned!=null && Compat.attempt(NAME,false,() -> funded(bot,true));
    }

    public boolean running(BotPlayer bot) { return owned != null && owned == activeJob(bot); }

    public void stop(BotPlayer bot) {
        if (owned == null) return;
        Compat.attempt(NAME,false,() -> {
            Object s = peek.invoke(null,bot);
            if (s != null && mode.getInt(s)==1 && (job.get(s)==null || job.get(s)==owned))
                setMode.invoke(null,bot,0,0);
            return true;
        });
        if (bot.brain.activeDrill == this) bot.brain.activeDrill = null;
        targets.clear();
        breaking.clear();
        owned = null;
    }
}
