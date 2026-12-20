package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.craft.CraftPlanning;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.List;

/** A dedicated downward deployer. Create owns the workpiece, step counter and random roll. */
final class CreateDeployment {
    enum Result { WAIT, PRESS, COMPLETE, SCRAP, INTERRUPTED }
    private record Ports(BlockEntity head, BlockEntity depot, IItemHandler hand, IItemHandler tray) {}

    private final Ports original;
    private final ResourceLocation recipe;
    private final List<Item> parts;
    private final ItemStack output;
    private final List<ItemStack> rolls = new ArrayList<>();
    private final DataComponentType<?> progress;
    private final boolean finishAtPress;
    private ItemStack unfinished = ItemStack.EMPTY;
    private int step;
    private long deadline;

    private static boolean sequence(Recipe<?> r) {
        return ResourceLocation.parse("create:sequenced_assembly").equals(BuiltInRegistries.RECIPE_TYPE.getKey(r.getType()));
    }

    static List<Ingredient> inputs(Recipe<?> r) throws ReflectiveOperationException {
        return sequence(r) ? CraftPlanning.assemblyInputs(r) : r.getIngredients();
    }

    private CreateDeployment(BotPlayer bot, Ports ports, RecipeHolder<?> holder, List<Item> parts, boolean finishAtPress)
            throws ReflectiveOperationException {
        this.finishAtPress = finishAtPress;
        original = ports;
        recipe = holder.id();
        this.parts = parts;
        var r = holder.value();
        output = r.getResultItem(bot.level().registryAccess()).copy();
        boolean multi = sequence(r);
        progress = multi ? (DataComponentType<?>)Class.forName("com.simibubi.create.AllDataComponents")
            .getField("SEQUENCED_ASSEMBLY").get(null) : null;
        var pool = (List<?>)(multi ? r.getClass().getField("resultPool").get(r)
            : r.getClass().getMethod("getRollableResults").invoke(r));
        for (var roll : pool) rolls.add(((ItemStack)roll.getClass().getMethod("getStack").invoke(roll)).copy());
    }

    private static Ports ports(BotPlayer bot, BlockPos pos) {
        var level = bot.serverLevel();
        var base = pos.below(2);
        if (!level.isLoaded(pos) || !level.isEmptyBlock(pos.below()) || level.hasNeighborSignal(pos)
                || !level.mayInteract(bot, pos) || !level.mayInteract(bot, base)
                || !Protection.canUse(bot, pos) || !Protection.canUse(bot, base)) return null;
        var state = level.getBlockState(pos);
        if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("create:deployer")
                || state.getValue(BlockStateProperties.FACING) != Direction.DOWN
                || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(base).getBlock()).toString().equals("create:depot")) return null;
        var head = level.getBlockEntity(pos);
        var depot = level.getBlockEntity(base);
        if (head == null || depot == null) return null;
        try {
            var mode = head.getClass().getDeclaredField("mode");
            if (!mode.trySetAccessible() || !((Enum<?>)mode.get(head)).name().equals("USE")
                    || head.getClass().getMethod("getPlayer").invoke(head) == null
                    || (float)head.getClass().getMethod("getSpeed").invoke(head) == 0) return null;
        } catch (ReflectiveOperationException | LinkageError e) { return null; }
        var hand = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        var tray = level.getCapability(Capabilities.ItemHandler.BLOCK, base, Direction.UP);
        return hand == null || tray == null || hand.getSlots() != 1 || tray.getSlots() < 1
            ? null : new Ports(head, depot, hand, tray);
    }

    static boolean available(BotPlayer bot, BlockPos pos) {
        var p = ports(bot, pos);
        return p != null && empty(p);
    }

    private static boolean empty(Ports p) {
        if (!p.hand.getStackInSlot(0).isEmpty()) return false;
        for (int i = 0; i < p.tray.getSlots(); i++) if (!p.tray.getStackInSlot(i).isEmpty()) return false;
        return true;
    }

    static CreateDeployment start(BotPlayer bot, BlockPos pos, RecipeHolder<?> holder, List<Item> parts, boolean finishAtPress)
            throws ReflectiveOperationException {
        var p = ports(bot, pos);
        if (p == null || !empty(p) || !bot.canInteractWithBlock(pos, 0)
                || !bot.canInteractWithBlock(pos.below(2), 0) || parts.size() < 2) return null;
        var job = new CreateDeployment(bot, p, holder, parts, finishAtPress);
        if (job.rolls.isEmpty() || !ItemStack.matches(job.rolls.getFirst(), job.output)) return null;
        // Check every stage against the filter before committing the base.
        for (int i = 1; i < parts.size(); i++) {
            var part = new ItemStack(parts.get(i));
            if (part.isDamageableItem() || part.hasCraftingRemainingItem()
                    || !p.hand.insertItem(0, part, true).isEmpty()) return null;
        }
        if (!put(bot, p.tray, parts.getFirst())) return null;
        job.deadline = bot.level().getGameTime() + 1200;
        return job;
    }

    private static boolean put(BotPlayer bot, IItemHandler port, Item item) {
        var inv = bot.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            var s = inv.getItem(i);
            if (!s.is(item) || !RecipeSupplies.plain(s)) continue;
            if (!port.insertItem(0, s.copyWithCount(1), false).isEmpty()) return false;
            inv.removeItem(i, 1);
            return true;
        }
        return false;
    }

    ItemStack unfinished() { return unfinished; }
    ItemStack output() { return output; }

    private Result collect(BotPlayer bot, IItemHandler tray, ItemStack work, boolean transfer) {
        // A component-bearing workpiece needs inventory space for the walk to the press.
        if (bot.getInventory().getFreeSlot() < 0 && !transferFits(bot, work)) return Result.INTERRUPTED;
        var expected = work.copy();
        if (!ItemStack.matches(expected, tray.extractItem(0, expected.getCount(), true))) return Result.WAIT;
        var actual = tray.extractItem(0, expected.getCount(), false);
        boolean valid = ItemStack.matches(expected, actual);
        boolean success = ItemStack.matches(output, actual);
        bot.getInventory().placeItemBackInInventory(actual);
        if (!valid) return Result.INTERRUPTED;
        if (!transfer) return success ? Result.COMPLETE : Result.SCRAP;
        unfinished = expected;
        return Result.PRESS;
    }

    private static boolean transferFits(BotPlayer bot, ItemStack work) {
        int space = 0;
        for (var stack : bot.getInventory().items)
            if (ItemStack.isSameItemSameComponents(stack, work)) space += stack.getMaxStackSize() - stack.getCount();
        return space >= work.getCount();
    }

    Result tick(BotPlayer bot) {
        var pos = original.head.getBlockPos();
        var p = ports(bot, pos);
        if (p == null || p.head != original.head || p.depot != original.depot
                || !bot.canInteractWithBlock(pos, 0) || !bot.canInteractWithBlock(pos.below(2), 0)
                || bot.level().getGameTime() >= deadline) return Result.INTERRUPTED;
        for (int i = 1; i < p.tray.getSlots(); i++) if (!p.tray.getStackInSlot(i).isEmpty()) return Result.INTERRUPTED;
        var held = p.hand.getStackInSlot(0);
        if (!held.isEmpty()) return step > 0 && ItemStack.matches(held, new ItemStack(parts.get(step)))
            ? Result.WAIT : Result.INTERRUPTED;
        var work = p.tray.getStackInSlot(0);
        if (work.isEmpty()) return Result.WAIT;
        if (!finishAtPress && step == parts.size() - 1) {
            if (rolls.stream().noneMatch(r -> ItemStack.matches(r, work))) return Result.INTERRUPTED;
            return collect(bot, p.tray, work, false);
        }
        if (step == 0) {
            if (!ItemStack.matches(work, new ItemStack(parts.getFirst()))) return Result.INTERRUPTED;
        } else {
            var data = work.get(progress);
            try {
                if (data == null || work.getCount() != 1 || !recipe.equals(data.getClass().getMethod("id").invoke(data))
                        || step != (int)data.getClass().getMethod("step").invoke(data)) return Result.INTERRUPTED;
            } catch (ReflectiveOperationException e) { return Result.INTERRUPTED; }
        }
        if (step == parts.size() - 1) return collect(bot, p.tray, work, true);
        if (!put(bot, p.hand, parts.get(step + 1))) return Result.INTERRUPTED;
        step++;
        deadline = bot.level().getGameTime() + 1200;
        return Result.WAIT;
    }
}
