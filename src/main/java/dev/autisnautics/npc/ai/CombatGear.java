package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import java.util.List;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;

/** Supply the normal combat scorers. Leave unusual ammunition for explicit use. */
final class CombatGear {
    static void prepare(BotPlayer bot, boolean ranged, net.minecraft.world.level.ChunkPos target) {
        var packed = Packs.contents(bot);
        if (packed.isEmpty()) return;
        var inv = bot.getInventory();
        int slot = InventoryHelper.bestWeapon(bot);
        double damage = slot < 0 ? 1 : InventoryHelper.attackDamage(inv.getItem(slot));
        ItemStack best = ItemStack.EMPTY;
        for (var s : packed) {
            if (InventoryHelper.nearlyBroken(s) || Packs.isPack(s)) continue;
            double candidate = InventoryHelper.attackDamage(s);
            if (candidate > damage + 0.01) {
                damage = candidate;
                best = s;
            }
        }
        if (!best.isEmpty()) Packs.retrieve(bot, best, 1);
        if (!ranged) return;
        var guns = dev.autisnautics.npc.ai.weapon.Gun.api;
        if (guns != null && dev.autisnautics.npc.compat.Protection.fullAccess(bot,target.x,target.z)
                && guns.prepare(bot,packed)) return;
        for (var s : inv.items) if (bow(s) && ready(bot, s)) return;
        for (var s : inv.items) if (bow(s) && supply(bot, s, packed)) return;
        for (var s : packed) {
            if (!bow(s)) continue;
            if ((ready(bot, s) || supply(bot, s, packed)) && Packs.retrieve(bot, s, 1) == 1) return;
        }
    }

    private static boolean bow(ItemStack s) {
        return (s.getItem() instanceof BowItem || s.getItem() instanceof CrossbowItem)
            && !InventoryHelper.nearlyBroken(s);
    }

    private static boolean ready(BotPlayer bot, ItemStack s) {
        return s.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(s) || !bot.getProjectile(s).isEmpty();
    }

    private static boolean supply(BotPlayer bot, ItemStack bow, List<ItemStack> packed) {
        var accepts = ((ProjectileWeaponItem)bow.getItem()).getAllSupportedProjectiles();
        for (var arrow : packed) {
            if (arrow.is(Items.ARROW) && accepts.test(arrow) && Packs.retrieve(bot, arrow, 8) > 0)
                return ready(bot, bow);
        }
        return false;
    }
}
