package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.util.function.Predicate;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Use the harness's configured arsenal and native server firing mode. */
public final class HarnessRanged {
    private static final String ROOT = "com.kompot.adventurersharness.";
    private HarnessRanged() {}

    public static String change(BotPlayer bot,Predicate<ItemStack> filter,boolean unload) {
        if (!net.neoforged.fml.ModList.get().isLoaded("adventurers_harness")) return "Harnesses are unavailable.";
        if (bot.containerMenu != bot.inventoryMenu || bot.isUsingItem()) return "I am busy.";
        return Compat.attempt("Harness arsenal","Could not change the harness arsenal.",() -> {
            var worn = (ItemStack)Class.forName(ROOT+"harness.WornHarness").getMethod("find",LivingEntity.class).invoke(null,bot);
            if (worn.isEmpty()) return "Wear a harness first.";
            var data = Class.forName(ROOT+"harness.HarnessData");
            var kinds = Class.forName(ROOT+"harness.HarnessKinds");
            var mode = data.getMethod("rangedOn",ItemStack.class);
            boolean on = (boolean)mode.invoke(null,worn);
            boolean toggle = !unload && filter == null;
            if (on && !toggle) return "Switch off ranged mode before changing equipment.";
            if (!on && !(boolean)kinds.getMethod("ranged",ItemStack.class).invoke(null,worn))
                return "This harness does not support ranged mode.";
            if (toggle) {
                if (!on && (int)data.getMethod("targeting",ItemStack.class).invoke(null,worn) != data.getField("TARGET_HOSTILE").getInt(null))
                    return "Set hostile targeting first.";
                Class.forName(ROOT+"ability.HarnessServer").getMethod("toggleRanged",net.minecraft.server.level.ServerPlayer.class)
                        .invoke(null,bot);
                if ((boolean)mode.invoke(null,worn)==on) return "Ranged mode did not switch.";
                return on ? "Disabled ranged mode." : "Enabled ranged mode.";
            }
            var inv = bot.getInventory();
            var adapters = Class.forName(ROOT+"ranged.RangedWeapons");
            for (boolean ammo : new boolean[]{false,true}) {
                int limit = (int)kinds.getMethod(ammo?"ammoSlots":"weaponSlots",ItemStack.class).invoke(null,worn);
                var row = (ItemStack[])data.getMethod(ammo?"ammo":"rangedWeapons",ItemStack.class).invoke(null,worn);
                var save = data.getMethod(ammo?"setAmmo":"setRangedWeapons",ItemStack.class,ItemStack[].class);
                limit = Math.min(row.length,limit);
                if (unload) {
                    for (int i=0;i<limit;i++) {
                        var old = row[i];
                        if (old.isEmpty() || filter!=null && !filter.test(old)) continue;
                        int slot = inv.getFreeSlot();
                        if (slot<0) return "I need a free inventory slot.";
                        row[i] = ItemStack.EMPTY;
                        save.invoke(null,worn,row);
                        inv.setItem(slot,old);
                        inv.setChanged();
                        return "Unloaded "+old.getCount()+" "+old.getHoverName().getString()+".";
                    }
                    continue;
                }
                var accepts = adapters.getMethod(ammo?"isAmmo":"isWeapon",ItemStack.class);
                Predicate<ItemStack> valid = s -> !s.isEmpty() && filter.test(s) && !Packs.isPack(s)
                        && Compat.attempt("Harness arsenal",false,() -> (boolean)accepts.invoke(null,s));
                var source = inv.items.stream().filter(valid).findFirst();
                var sample = source.orElseGet(() -> Packs.contents(bot).stream().filter(valid).findFirst().orElse(ItemStack.EMPTY));
                if (sample.isEmpty()) continue;
                int cap = ammo ? sample.getMaxStackSize() : 1;
                int slot = -1;
                for (int i=0;i<limit;i++) {
                    if (row[i].isEmpty()) { if (slot<0) slot=i; }
                    else if (row[i].getCount()<cap && ItemStack.isSameItemSameComponents(sample,row[i])) { slot=i; break; }
                }
                if (slot<0) return "No room in the harness.";
                int existing = row[slot].getCount();
                int n = Math.min(cap-existing,sample.getCount());
                var key = sample.copyWithCount(1);
                if (source.isEmpty()) {
                    n = Packs.retrieve(bot,key,n);
                    if (n==0) return "Could not unpack the item.";
                }
                for (var stack : inv.items) if (ItemStack.isSameItemSameComponents(stack,key)) {
                    n = Math.min(n,stack.getCount());
                    row[slot] = key.copyWithCount(existing+n);
                    save.invoke(null,worn,row);
                    stack.shrink(n);
                    inv.setChanged();
                    return "Loaded "+n+" "+key.getHoverName().getString()+".";
                }
            }
            return unload ? "No matching equipment in the harness." : "No compatible weapon or ammunition.";
        });
    }
}
