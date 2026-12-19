package dev.autisnautics.npc.compat;

import java.lang.reflect.Method;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Capture only the active Artifacts tier for shared tool tables. Never retain the player. */
public record DiggingClaws(Object tier) {
    private static final DiggingClaws NONE = new DiggingClaws(null);
    private static Method level, configured, maximum, fromLevel, correct, live;
    private static Supplier<?> upgrade;
    private static TagKey<Block> mineable;

    @SuppressWarnings("unchecked")
    static void init() throws ReflectiveOperationException {
        var ability = Class.forName("artifacts.component.ability.ToolTierUpgrade");
        var tier = Class.forName(ability.getName()+"$Tier");
        level = tier.getMethod("getLevel");
        fromLevel = tier.getMethod("fromLevel",int.class);
        configured = ability.getMethod("tier");
        correct = ability.getMethod("isCorrectTierForDrops",tier,BlockState.class);
        mineable = (TagKey<Block>)Class.forName("artifacts.registry.ModTags").getField("MINEABLE_WITH_DIGGING_CLAWS").get(null);
        upgrade = (Supplier<?>)Class.forName("artifacts.registry.ModDataComponents").getField("TOOL_TIER_UPGRADE").get(null);
        maximum = Class.forName("artifacts.equipment.EquipmentHelper").getMethod("maxInt",
                DataComponentType.class,LivingEntity.class,Function.class,boolean.class);
        live = ability.getMethod("canHarvestWithTier",LivingEntity.class,BlockState.class);
    }

    public static boolean canHarvest(LivingEntity bot, BlockState state) {
        return live != null && state.is(mineable) && Compat.attempt("Digging Claws",false,
                () -> (boolean)live.invoke(null,bot,state));
    }

    public static DiggingClaws snapshot(LivingEntity bot) {
        if (live == null) return NONE;
        return Compat.attempt("Digging Claws tier",NONE,() -> {
            Function<Object,Integer> read = ability -> Compat.attempt("Claw level",0,
                    () -> (int)level.invoke(((Supplier<?>)configured.invoke(ability)).get()));
            int best = (int)maximum.invoke(null,upgrade.get(),bot,read,true);
            return best <= 0 ? NONE : new DiggingClaws(fromLevel.invoke(null,best));
        });
    }

    /** Forecast a single eligible stack. Actual mining still checks the equipped ability. */
    public static DiggingClaws forecast(net.minecraft.world.item.ItemStack stack) {
        if (live == null) return NONE;
        return Compat.attempt("Packed claw tier",NONE,() -> {
            Object ability = stack.get((DataComponentType<?>)upgrade.get());
            return ability == null ? NONE : new DiggingClaws(((Supplier<?>)configured.invoke(ability)).get());
        });
    }

    public boolean harvests(BlockState state) {
        return tier != null && state.is(mineable) && Compat.attempt("Claw drops",false,
                () -> (boolean)correct.invoke(null,tier,state));
    }
}
