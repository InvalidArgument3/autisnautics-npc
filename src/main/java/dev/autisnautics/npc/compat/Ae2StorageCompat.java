package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.function.Predicate;

/**
 * Optional AE2 ME storage bridge for nearby owner-permitted nodes/interfaces.
 * Isolated behind {@code ModList.get().isLoaded("ae2")} using reflection so
 * offline builds and servers without AE2 have zero hard dependency.
 */
public final class Ae2StorageCompat {
    private static final String MOD_ID = "ae2";
    private static boolean initialized;
    private static boolean available;

    private static Class<?> inWorldGridNodeHostClass;
    private static Class<?> storageServiceClass;
    private static Class<?> aeItemKeyClass;
    private static Class<?> actionableClass;
    private static Class<?> actionSourceClass;
    private static Method getGridNodeMethod;
    private static Method getGridMethod;
    private static Method getStorageServiceMethod;
    private static Method getInventoryMethod;
    private static Method keyOfMethod;
    private static Method extractMethod;
    private static Method insertMethod;
    private static Method emptySourceMethod;
    private static Object simulateAction;
    private static Object modulateAction;

    private Ae2StorageCompat() {}

    public static boolean isAvailable() {
        if (!ModList.get().isLoaded(MOD_ID)) return false;
        if (!initialized) init();
        return available;
    }

    private static void init() {
        initialized = true;
        try {
            inWorldGridNodeHostClass = Class.forName("appeng.api.networking.IInWorldGridNodeHost");
            Class<?> gridNodeClass = Class.forName("appeng.api.networking.IGridNode");
            Class<?> gridClass = Class.forName("appeng.api.networking.IGrid");
            storageServiceClass = Class.forName("appeng.api.networking.storage.IStorageService");
            Class<?> meStorageClass = Class.forName("appeng.api.storage.MEStorage");
            aeItemKeyClass = Class.forName("appeng.api.stacks.AEItemKey");
            Class<?> aeKeyClass = Class.forName("appeng.api.stacks.AEKey");
            actionableClass = Class.forName("appeng.api.config.Actionable");
            actionSourceClass = Class.forName("appeng.api.networking.security.IActionSource");

            getGridNodeMethod = inWorldGridNodeHostClass.getMethod("getGridNode", net.minecraft.core.Direction.class);
            getGridMethod = gridNodeClass.getMethod("getGrid");
            getStorageServiceMethod = gridClass.getMethod("getStorageService");
            getInventoryMethod = storageServiceClass.getMethod("getInventory");
            keyOfMethod = aeItemKeyClass.getMethod("of", ItemStack.class);
            extractMethod = meStorageClass.getMethod("extract", aeKeyClass, long.class, actionableClass, actionSourceClass);
            insertMethod = meStorageClass.getMethod("insert", aeKeyClass, long.class, actionableClass, actionSourceClass);
            emptySourceMethod = actionSourceClass.getMethod("empty");
            simulateAction = actionableClass.getField("SIMULATE").get(null);
            modulateAction = actionableClass.getField("MODULATE").get(null);
            available = true;
        } catch (Throwable t) {
            available = false;
        }
    }

    /** True if the block entity at {@code pos} is an AE2 grid host node. */
    public static boolean isGridHost(ServerLevel level, BlockPos pos) {
        if (!isAvailable()) return false;
        BlockEntity be = level.getBlockEntity(pos);
        return be != null && inWorldGridNodeHostClass.isInstance(be);
    }

    /**
     * Simulate-then-modulate extraction of up to {@code needed} items matching {@code sample}
     * from an owner-permitted AE2 node at {@code pos}. Returns actual count extracted.
     */
    public static int extract(BotPlayer bot, BlockPos pos, ItemStack sample, int needed) {
        if (needed <= 0 || sample.isEmpty() || !isAvailable()) return 0;
        if (!Protection.canUse(bot, pos)) return 0;
        ServerLevel level = bot.serverLevel();
        if (!level.isLoaded(pos)) return 0;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !inWorldGridNodeHostClass.isInstance(be)) return 0;
        try {
            Object node = getGridNodeMethod.invoke(be, (Object) null);
            if (node == null) return 0;
            Object grid = getGridMethod.invoke(node);
            if (grid == null) return 0;
            Object service = getStorageServiceMethod.invoke(grid);
            if (service == null) return 0;
            Object me = getInventoryMethod.invoke(service);
            if (me == null) return 0;
            Object key = keyOfMethod.invoke(null, sample);
            if (key == null) return 0;
            Object src = emptySourceMethod.invoke(null);
            long sim = (long) extractMethod.invoke(me, key, (long) needed, simulateAction, src);
            if (sim <= 0) return 0;
            long taken = (long) extractMethod.invoke(me, key, Math.min(sim, needed), modulateAction, src);
            return (int) Math.min(Integer.MAX_VALUE, taken);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Simulate whether at least one matching item exists in the AE2 node at {@code pos}. */
    public static boolean contains(BotPlayer bot, BlockPos pos, ItemStack sample) {
        if (sample.isEmpty() || !isAvailable()) return false;
        if (!Protection.canUse(bot, pos)) return false;
        ServerLevel level = bot.serverLevel();
        if (!level.isLoaded(pos)) return false;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !inWorldGridNodeHostClass.isInstance(be)) return false;
        try {
            Object node = getGridNodeMethod.invoke(be, (Object) null);
            if (node == null) return false;
            Object grid = getGridMethod.invoke(node);
            if (grid == null) return false;
            Object service = getStorageServiceMethod.invoke(grid);
            if (service == null) return false;
            Object me = getInventoryMethod.invoke(service);
            if (me == null) return false;
            Object key = keyOfMethod.invoke(null, sample);
            if (key == null) return false;
            Object src = emptySourceMethod.invoke(null);
            long sim = (long) extractMethod.invoke(me, key, 1L, simulateAction, src);
            return sim > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** How many of {@code stack} the ME network behind {@code pos} would accept now. Changes nothing. */
    public static int room(BotPlayer bot, BlockPos pos, ItemStack stack) {
        return insert(bot, pos, stack, true);
    }

    /**
     * Simulate-then-modulate insert of {@code stack} into an owner-permitted AE2 node at {@code pos}.
     * Returns actual count inserted.
     */
    public static int insert(BotPlayer bot, BlockPos pos, ItemStack stack) {
        return insert(bot, pos, stack, false);
    }

    private static int insert(BotPlayer bot, BlockPos pos, ItemStack stack, boolean simulate) {
        if (stack.isEmpty() || !isAvailable() || insertMethod == null) return 0;
        if (!Protection.canUse(bot, pos)) return 0;
        ServerLevel level = bot.serverLevel();
        if (!level.isLoaded(pos)) return 0;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !inWorldGridNodeHostClass.isInstance(be)) return 0;
        try {
            Object node = getGridNodeMethod.invoke(be, (Object) null);
            if (node == null) return 0;
            Object grid = getGridMethod.invoke(node);
            if (grid == null) return 0;
            Object service = getStorageServiceMethod.invoke(grid);
            if (service == null) return 0;
            Object me = getInventoryMethod.invoke(service);
            if (me == null) return 0;
            Object key = keyOfMethod.invoke(null, stack);
            if (key == null) return 0;
            Object src = emptySourceMethod.invoke(null);
            long amount = stack.getCount();
            long sim = (long) insertMethod.invoke(me, key, amount, simulateAction, src);
            if (sim <= 0) return 0;
            if (simulate) return (int) Math.min(amount, sim);
            long inserted = (long) insertMethod.invoke(me, key, Math.min(sim, amount), modulateAction, src);
            return (int) Math.min(Integer.MAX_VALUE, inserted);
        } catch (Throwable t) {
            return 0;
        }
    }
}
