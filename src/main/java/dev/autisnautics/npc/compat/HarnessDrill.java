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

/** One native click per requested block. Only release a job started by this gatherer. */
public final class HarnessDrill {
    private static final String NAME = "Harness mining";
    private static Method tier, builtIns, find, tool, peek, setMode, click, flag, number;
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
        ready = true;
    }

    private static boolean funded(BotPlayer bot, boolean commit) throws ReflectiveOperationException {
        return HarnessFuel.prepare(bot,(int)number.invoke(null,cost),commit);
    }

    public static List<ItemStack> tools(BotPlayer bot) {
        if (!ready) return List.of();
        return Compat.attempt(NAME,List.<ItemStack>of(),() -> {
            Object t = tier.invoke(null,bot);
            if (t == null || !(boolean)flag.invoke(null,enabled) || !funded(bot,false)) return List.of();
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
    private BlockPos block;
    private BlockState original;

    public boolean permits(BotPlayer bot, BlockPos pos, BlockState state) {
        return pos.equals(block) && state == original && running(bot)
            && Protection.canBreak(bot,pos) && supports(bot,state);
    }

    public boolean start(BotPlayer bot, BlockPos target, BlockState state) {
        if (!supports(bot,state)) return false;
        return Compat.attempt(NAME,false,() -> {
            Object s = peek.invoke(null,bot);
            if (s != null && (mode.getInt(s)!=0 || job.get(s)!=null)) return false;
            if (!funded(bot,true)) return false;
            try {
                setMode.invoke(null,bot,1,0);
                click.invoke(null,bot,target);
                owned = activeJob(bot);
                if (owned == null) return false;
                block = target.immutable();
                original = state;
                bot.brain.activeDrill = this;
                return true;
            } finally {
                if (owned == null) setMode.invoke(null,bot,0,0);
            }
        });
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
        owned = null;
    }
}
