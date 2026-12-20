package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/** Opening blocks and clicking in their screens, with the same calls a client's packets lead to. */
final class Clicks {
    private Clicks() {}

    /** Right-click a block without sneaking. True if that opened a screen. */
    static boolean open(BotPlayer bot, BlockPos pos) {
        close(bot);
        BlockState st = bot.level().getBlockState(pos);
        // This display swaps the held item on use and never opens a storage menu.
        if (net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock())
                .toString().equals("supplementaries:item_shelf")) return false;
        if (!st.hasBlockEntity() && st.getMenuProvider(bot.level(), pos) == null) return false;
        var id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock());
        if(id.getNamespace().equals("cookingforblockheads") && id.getPath().endsWith("_fridge")) {
            // Dye recolors the fridge and an open door accepts the held stack directly.
            bot.setShiftKeyDown(false);
            if(!bot.getMainHandItem().isEmpty()) {
                int free=bot.getInventory().getFreeSlot();
                if(free>=0) InventoryHelper.select(bot,free);
                else if(bot.getOffhandItem().isEmpty()) {
                    // Empty offhand interactions do not trigger vanilla's default block action.
                    var held=bot.getMainHandItem();
                    bot.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                    bot.setItemInHand(InteractionHand.OFF_HAND,held);
                    try {
                        use(bot,pos,Direction.getNearest(Ships.toLocal(Ships.at(bot.level(),pos),bot.getEyePosition()).subtract(Vec3.atCenterOf(pos))));
                    } finally {
                        var main=bot.getMainHandItem();
                        bot.setItemInHand(InteractionHand.MAIN_HAND,bot.getOffhandItem());
                        bot.setItemInHand(InteractionHand.OFF_HAND,main);
                    }
                    return bot.containerMenu!=bot.inventoryMenu;
                } else return false;
            }
        } else emptyHand(bot);
        use(bot, pos, Direction.getNearest(Ships.toLocal(Ships.at(bot.level(), pos), bot.getEyePosition()).subtract(Vec3.atCenterOf(pos))));
        return bot.containerMenu != bot.inventoryMenu;
    }

    private static void emptyHand(BotPlayer bot) {
        Inventory inv = bot.getInventory();
        if (!(inv.getSelected().getItem() instanceof BlockItem)) return;
        for (int i = 0; i < Inventory.getSelectionSize(); i++) {
            if (inv.getItem(i).getItem() instanceof BlockItem) continue;
            inv.selected = i;
            return;
        }
    }

    static boolean use(BotPlayer bot, BlockPos pos, Direction face) {
        Vec3 hit = Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        Vec3 w = Ships.toWorld(bot.level(), hit);
        Look.at(bot, w.x, w.y, w.z);
        var r = bot.gameMode.useItemOn(bot, bot.serverLevel(), bot.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, pos, false));
        bot.swing(InteractionHand.MAIN_HAND, true);
        return r.consumesAction();
    }

    static void close(BotPlayer bot) {
        if (bot.containerMenu != bot.inventoryMenu) bot.closeContainer();
    }

    static boolean own(BotPlayer bot, Slot s) {
        return s.container == bot.getInventory();
    }

    /** Shift-click. Returns how many items left the slot. */
    static int shift(BotPlayer bot, AbstractContainerMenu menu, Slot s) {
        int before = s.getItem().getCount();
        if (before == 0 || !s.mayPickup(bot)) return 0;
        menu.clicked(s.index, 0, ClickType.QUICK_MOVE, bot);
        return before - s.getItem().getCount();
    }

    /** Pick up a stack, put {@code n} of it into another slot one by one, and put the rest back. Returns how many went. */
    static int move(BotPlayer bot, AbstractContainerMenu menu, Slot from, Slot to, int n) {
        int have = from.getItem().getCount();
        if (have == 0 || !menu.getCarried().isEmpty()) return 0;
        menu.clicked(from.index, 0, ClickType.PICKUP, bot);
        if (n >= menu.getCarried().getCount()) {
            menu.clicked(to.index, 0, ClickType.PICKUP, bot);
        } else {
            for (int i = 0; i < n; i++) menu.clicked(to.index, 1, ClickType.PICKUP, bot);
        }
        int left = menu.getCarried().getCount();
        if (left > 0) menu.clicked(from.index, 0, ClickType.PICKUP, bot);
        return have - left;
    }

    static Slot find(BotPlayer bot, AbstractContainerMenu menu, Predicate<ItemStack> which) {
        for (Slot s : menu.slots) if (own(bot, s) && s.hasItem() && which.test(s.getItem())) return s;
        return null;
    }
}
