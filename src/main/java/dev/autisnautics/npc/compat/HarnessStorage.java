package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import dev.autisnautics.npc.ai.InventoryHelper;
import java.util.function.Predicate;
import net.minecraft.world.item.SwordItem;
import java.util.List;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/** Expose only the worn harness's tool and block rows. Read live data on each transfer
 * so that harness movement, fuel and other slots are preserved. */
public record HarnessStorage(ItemStack harness) implements IItemHandler {
    private static final String NAME = "Harness storage";
    private static Method find, tool, blocks, setTool, setBlocks, isTool;
    private static int blockSlots;

    static void init() throws ReflectiveOperationException {
        String root = "com.kompot.adventurersharness.";
        var data = Class.forName(root+"harness.HarnessData");
        blockSlots = data.getField("BLOCK_SLOTS").getInt(null);
        tool = data.getMethod("tool",ItemStack.class);
        blocks = data.getMethod("blocks",ItemStack.class);
        setTool = data.getMethod("setTool",ItemStack.class,ItemStack.class);
        setBlocks = data.getMethod("setBlocks",ItemStack.class,ItemStack[].class);
        isTool = Class.forName(root+"menu.HarnessMenu").getMethod("isTool",ItemStack.class);
        find = Class.forName(root+"harness.WornHarness").getMethod("find",LivingEntity.class);
    }

    static void add(BotPlayer bot,List<IItemHandler> handlers) {
        if (find == null || bot.containerMenu.getClass().getName().equals("com.kompot.adventurersharness.menu.HarnessMenu")) return;
        var worn = Compat.attempt(NAME,ItemStack.EMPTY,() -> (ItemStack)find.invoke(null,bot));
        if (worn.getCount()==1) handlers.add(new HarnessStorage(worn));
    }

    public static String weapon(BotPlayer bot, Predicate<ItemStack> selection) {
        if (find == null) return "Harness storage unavailable.";
        if (bot.containerMenu != bot.inventoryMenu || bot.isUsingItem()) return "I am busy.";
        return Compat.attempt(NAME,"Could not change the harness weapon.",() -> {
            var worn = (ItemStack)find.invoke(null,bot);
            String root = "com.kompot.adventurersharness.";
            if (worn.isEmpty() || !(boolean)Class.forName(root+"harness.HarnessKinds")
                    .getMethod("combat",ItemStack.class).invoke(null,worn)) return "Wear a combat harness first.";
            var data = Class.forName(root+"harness.HarnessData");
            var current = (ItemStack)data.getMethod("weapon",ItemStack.class).invoke(null,worn);
            var set = data.getMethod("setWeapon",ItemStack.class,ItemStack.class);
            var inv = bot.getInventory();
            if (selection == null) {
                if (current.isEmpty()) return "The harness weapon slot is empty.";
                int slot = inv.getFreeSlot();
                if (slot < 0) return "I need a free inventory slot.";
                var copy = current.copy();
                set.invoke(null,worn,ItemStack.EMPTY);
                inv.setItem(slot,copy);
                inv.setChanged();
                return "Unloaded "+copy.getHoverName().getString()+".";
            }
            if (!current.isEmpty()) return "Unload the current harness weapon first.";
            var check = Class.forName(root+"menu.HarnessMenu").getMethod("isWeapon",ItemStack.class);
            Predicate<ItemStack> valid = s -> !s.isEmpty() && selection.test(s) && !Packs.isPack(s)
                    && s.canFitInsideContainerItems() && Compat.attempt(NAME,false,() -> (boolean)check.invoke(null,s));
            if (inv.items.stream().noneMatch(valid)) {
                var packed = Packs.contents(bot).stream().filter(valid).findFirst().orElse(ItemStack.EMPTY);
                if (packed.isEmpty()) return "No matching harness weapon.";
                if (Packs.retrieve(bot,packed,1)!=1) return "Could not unpack the weapon.";
            }
            for (var stack : inv.items) if (valid.test(stack)) {
                var one = stack.copyWithCount(1);
                set.invoke(null,worn,one);
                stack.shrink(1);
                inv.setChanged();
                return "Loaded "+one.getHoverName().getString()+".";
            }
            return "No matching harness weapon.";
        });
    }

    private static void loadSpare(BotPlayer bot) {
        var swords = java.util.stream.Stream.concat(bot.getInventory().items.stream(),Packs.contents(bot).stream())
                .filter(s -> s.getItem() instanceof SwordItem && !InventoryHelper.nearlyBroken(s))
                .sorted(java.util.Comparator.comparingDouble(InventoryHelper::attackDamage).reversed()).limit(2).toList();
        if (swords.size() < 2) return;
        var spare = swords.get(1).copy();
        weapon(bot,s -> ItemStack.isSameItemSameComponents(s,spare));
    }

    static String toggleCombat(BotPlayer bot,java.util.function.Predicate<ItemStack> which) {
        if (find == null) return null;
        return Compat.attempt("Harness combat","Could not switch harness combat mode.",() -> {
            var worn = (ItemStack)find.invoke(null,bot);
            if (worn.isEmpty() || !which.test(worn)) return null;
            String root = "com.kompot.adventurersharness.";
            var data = Class.forName(root+"harness.HarnessData");
            var combat = data.getMethod("combat",ItemStack.class);
            boolean on = (boolean)combat.invoke(null,worn);
            // Always allow shutdown, including gear previously configured by its owner.
            if (!on) {
                if (!(boolean)Class.forName(root+"harness.HarnessKinds").getMethod("combat",ItemStack.class).invoke(null,worn))
                    return "This harness does not support combat mode.";
                if ((int)data.getMethod("targeting",ItemStack.class).invoke(null,worn) != data.getField("TARGET_HOSTILE").getInt(null))
                    return "Set the harness to hostile targeting before enabling combat mode.";
            }
            Class.forName(root+"ability.HarnessServer").getMethod("toggleCombat",net.minecraft.server.level.ServerPlayer.class)
                    .invoke(null,bot);
            if ((boolean)combat.invoke(null,worn) == on) return "Harness combat mode did not switch.";
            if (!on && bot.record.autoEquip) loadSpare(bot);
            return on ? "Disabled harness combat mode." : "Enabled harness combat mode.";
        });
    }

    public int getSlots() { return 1 + blockSlots; }
    public int getSlotLimit(int slot) { return slot == 0 ? 1 : 64; }

    public boolean isItemValid(int slot,ItemStack stack) {
        if (stack.isEmpty() || Packs.isPack(stack) || !stack.canFitInsideContainerItems()) return false;
        return slot == 0 ? Compat.attempt(NAME,false,() -> (boolean)isTool.invoke(null,stack))
                : stack.getItem() instanceof BlockItem;
    }

    private ItemStack read(int slot) throws ReflectiveOperationException {
        return slot == 0 ? (ItemStack)tool.invoke(null,harness)
                : ((ItemStack[])blocks.invoke(null,harness))[slot-1];
    }

    private void write(int slot,ItemStack value) throws ReflectiveOperationException {
        if (slot == 0) setTool.invoke(null,harness,value);
        else {
            var row = ((ItemStack[])blocks.invoke(null,harness)).clone();
            row[slot-1] = value;
            setBlocks.invoke(null,harness,row);
        }
    }

    public ItemStack getStackInSlot(int slot) {
        return Compat.attempt(NAME,ItemStack.EMPTY,() -> read(slot).copy());
    }

    public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
        if (!isItemValid(slot,stack)) return stack;
        return Compat.attempt(NAME,stack,() -> {
            var old = read(slot);
            if (!old.isEmpty() && !ItemStack.isSameItemSameComponents(old,stack)) return stack;
            int space = Math.min(getSlotLimit(slot),stack.getMaxStackSize()) - old.getCount();
            if (space <= 0) return stack;
            int n = Math.min(space,stack.getCount());
            if (!simulate) write(slot,stack.copyWithCount(old.getCount()+n));
            return stack.copyWithCount(stack.getCount()-n);
        });
    }

    public ItemStack extractItem(int slot,int amount,boolean simulate) {
        if (amount <= 0) return ItemStack.EMPTY;
        return Compat.attempt(NAME,ItemStack.EMPTY,() -> {
            var old = read(slot);
            if (old.isEmpty()) return ItemStack.EMPTY;
            int n = Math.min(amount,old.getCount());
            if (!simulate) write(slot,old.copyWithCount(old.getCount()-n));
            return old.copyWithCount(n);
        });
    }
}
