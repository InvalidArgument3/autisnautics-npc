package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Borrow an empty offhand for Create's own reach modifier. */
final class ReachGrip {
    private ItemStack borrowed=ItemStack.EMPTY;
    private int retryAt;

    private static boolean grip(ItemStack stack) {
        return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("create:extendo_grip");
    }

    boolean equip(BotPlayer bot) {
        if (!bot.record.autoEquip || !bot.getOffhandItem().isEmpty() || bot.isUsingItem()
                || bot.containerMenu!=bot.inventoryMenu || bot.tickCount<retryAt) return false;
        var inv=bot.getInventory();
        retryAt=bot.tickCount+20;
        if (inv.items.stream().noneMatch(ReachGrip::grip)) Packs.fetch(bot,ReachGrip::grip,1);
        for (int i=0;i<inv.items.size();i++) {
            if (!grip(inv.getItem(i))) continue;
            borrowed=inv.removeItem(i,1);
            bot.setItemInHand(InteractionHand.OFF_HAND,borrowed);
            inv.setChanged();
            return true; // Wait for Create's next player tick before testing range.
        }
        return false;
    }

    void release(BotPlayer bot) {
        if (borrowed.isEmpty() || bot.getOffhandItem()!=borrowed) {
            borrowed=ItemStack.EMPTY;
            return;
        }
        var inv=bot.getInventory();
        int slot=inv.getFreeSlot();
        if (slot<0) return;
        bot.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
        inv.setItem(slot,borrowed);
        borrowed=ItemStack.EMPTY;
        inv.setChanged();
    }
}
