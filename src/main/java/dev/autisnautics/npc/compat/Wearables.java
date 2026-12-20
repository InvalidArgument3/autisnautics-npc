package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** The slots other mods add for worn items (Curios, Accessories), and putting things on and off in general. */
public final class Wearables {
    public interface Slot {
        String name();
        ItemStack get();
        void set(ItemStack stack);
        boolean fits(ItemStack stack);
        /** False for what cannot be taken off (a curse). */
        boolean removable();
    }

    interface Provider {
        List<Slot> slots(BotPlayer bot);
    }

    static final List<Provider> PROVIDERS = new ArrayList<>(2);
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private Wearables() {}

    public static boolean automatic(ItemStack stack) {
        return !stack.is(dev.autisnautics.npc.NpcTags.MANUAL_EQUIP)
            && !net.minecraft.world.item.enchantment.EnchantmentHelper.has(stack,
                net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE);
    }

    public static List<Slot> slots(BotPlayer bot) {
        if (PROVIDERS.isEmpty()) return List.of();
        List<Slot> out = new ArrayList<>();
        for (Provider p : PROVIDERS) out.addAll(p.slots(bot));
        return out;
    }

    private record EquipmentAccess(java.util.function.Supplier<ItemStack> read, java.util.function.Consumer<ItemStack> write) {
        boolean put(ItemStack item) {
            if (!read.get().isEmpty()) return false;
            write.accept(item);
            return !read.get().isEmpty();
        }
    }

    private static EquipmentAccess armor(BotPlayer bot, EquipmentSlot slot) {
        return new EquipmentAccess(() -> bot.getItemBySlot(slot), item -> bot.setItemSlot(slot, item));
    }

    private static EquipmentAccess destination(BotPlayer bot, List<Slot> extra, ItemStack s, EquipmentSlot required) {
        if (required != null) return bot.getItemBySlot(required).isEmpty() && s.canEquip(required,bot)
            ? armor(bot,required) : null;
        // Harness and glider mods check the actual chest slot first. Bridged slots can return copies.
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem());
        if (id.toString().equals("quark:backpack")) return bot.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            && s.canEquip(EquipmentSlot.CHEST,bot) ? armor(bot,EquipmentSlot.CHEST) : null;
        boolean harness = (id.getNamespace().equals("adventurers_harness")
                || id.getNamespace().equals("adventurers_harness_portals")
                || id.getNamespace().equals("create_adventurers_harness")) && id.getPath().endsWith("_harness");
        // Keep the back free for packs when wings can fly directly from the chest.
        if (bot.getItemBySlot(EquipmentSlot.CHEST).isEmpty() && s.canEquip(EquipmentSlot.CHEST, bot)
                && (Gliders.isGlider(s) || harness || s.canElytraFly(bot))) return armor(bot, EquipmentSlot.CHEST);
        for (Slot slot : extra) {
            if (slot.get().isEmpty() && slot.fits(s)) return new EquipmentAccess(slot::get, slot::set);
        }
        for (EquipmentSlot slot : ARMOR)
            if (bot.getItemBySlot(slot).isEmpty() && s.canEquip(slot, bot)) return armor(bot, slot);
        return null;
    }

    private static boolean magnet(ItemStack stack) {
        return MagneticRing.matches(stack) || net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
            .toString().equals("artifacts:universal_attractor");
    }

    private static final List<String> MELEE = List.of("power_glove","feral_claws","vampiric_glove","fire_gauntlet");

    private static String glove(ItemStack stack) {
        if (stack.isEmpty()) return "";
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getNamespace().equals("artifacts") && (id.getPath().equals("digging_claws") || MELEE.contains(id.getPath()))
            ? id.getPath() : "";
    }

    public static DiggingClaws miningTier(BotPlayer bot, List<ItemStack> packed) {
        var active = DiggingClaws.snapshot(bot);
        if (active.tier()!=null || !bot.record.autoEquip || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu)
            return active;
        var extra = slots(bot);
        return java.util.stream.Stream.concat(bot.getInventory().items.stream(), packed.stream())
            .filter(s -> glove(s).equals("digging_claws") && automatic(s) && !ArtifactActions.disabled(s)
                    && destination(bot,extra,s,null)!=null)
            .findFirst().map(DiggingClaws::forecast).orElse(active);
    }

    public static void prepareHands(BotPlayer bot, boolean fighting) {
        if (!bot.record.autoEquip || bot.containerMenu != bot.inventoryMenu || bot.isUsingItem()) return;
        if (slots(bot).stream().map(slot -> glove(slot.get())).anyMatch(id -> fighting ? MELEE.contains(id) : id.equals("digging_claws"))) return;
        equipOne(bot,s -> {
            var id = glove(s);
            return (fighting ? MELEE.contains(id) : id.equals("digging_claws")) && automatic(s) && !ArtifactActions.disabled(s);
        });
    }

    public static void autoEquip(BotPlayer bot) {
        if (!bot.record.autoEquip || bot.containerMenu != bot.inventoryMenu || bot.isUsingItem()) return;
        // Defer competing books until the bot knows whether it needs healing, protection or an attack.
        var spells = dev.autisnautics.npc.ai.weapon.Caster.api;
        var packed = Packs.contents(bot);
        boolean defer = spells != null && java.util.stream.Stream.concat(bot.getInventory().items.stream(),
                packed.stream()).filter(s -> !s.isEmpty() && spells.isBook(s) && automatic(s)).limit(2).count()>1;
        var gloves = java.util.stream.Stream.concat(bot.getInventory().items.stream(), packed.stream())
            .filter(s -> !s.isEmpty() && automatic(s)).map(Wearables::glove).filter(id -> !id.isEmpty())
            .map("digging_claws"::equals).distinct().count();
        var chest=bot.getItemBySlot(EquipmentSlot.CHEST);
        boolean reserve=Diving.backtank(chest);
        boolean flying=Jetpacks.jetpack(chest) || slots(bot).stream().anyMatch(s->Jetpacks.jetpack(s.get()));
        equip(bot,s -> (!reserve || !Diving.backtank(s)) && (!flying || !Jetpacks.jetpack(s)) && (gloves < 2 || glove(s).isEmpty()) && !magnet(s) && automatic(s) && (!defer || !spells.isBook(s)));
        prepareMagnet(bot);
    }

    /** Fill one empty slot for collection. Respect a previously disabled or worn magnet. */
    public static void prepareMagnet(BotPlayer bot) {
        if (!bot.record.autoEquip || bot.containerMenu != bot.inventoryMenu || bot.isUsingItem()) return;
        for (var slot : slots(bot)) if (magnet(slot.get())) return;
        var worn = equip(bot,s -> magnet(s) && automatic(s) && !ArtifactActions.disabled(s),null,true);
        if (!worn.isEmpty() && MagneticRing.matches(worn.getFirst())) MagneticRing.activate(bot,false);
    }

    /** Give carried gear priority, then fill remaining slots from accessible storage. */
    public static List<ItemStack> equip(BotPlayer bot, Predicate<ItemStack> which) {
        return equipArmor(bot,which,null);
    }

    static boolean equipOne(BotPlayer bot,Predicate<ItemStack> which) {
        return !equip(bot,which,null,true).isEmpty();
    }

    static List<ItemStack> equipArmor(BotPlayer bot, Predicate<ItemStack> which, EquipmentSlot required) {
        return equip(bot,which,required,false);
    }

    private static List<ItemStack> equip(BotPlayer bot, Predicate<ItemStack> which, EquipmentSlot required, boolean single) {
        List<ItemStack> on = new ArrayList<>();
        List<Slot> extra = slots(bot);
        Inventory inv = bot.getInventory();
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !which.test(s)) continue;
            var dest = destination(bot, extra, s, required);
            if (dest == null) continue;
            var unit = s.copyWithCount(1);
            if (!dest.put(unit)) continue;
            on.add(unit.copy());
            s.shrink(1);
            if (s.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
            if (single) { inv.setChanged(); return on; }
        }
        // Resolve handlers after equipping backpacks. Never move a nested pack into
        // an equipment slot while iterating the handler that contains it.
        for (var pack : Packs.all(bot)) {
            for (int i = 0; i < pack.getSlots(); i++) {
                var stack = pack.getStackInSlot(i);
                if (stack.isEmpty() || Packs.isPack(stack) || !which.test(stack)) continue;
                var dest = destination(bot, extra, stack, required);
                if (dest == null) continue;
                var expected = pack.extractItem(i, 1, true);
                if (expected.getCount() != 1 || !ItemStack.isSameItemSameComponents(stack, expected)) continue;
                var sample = expected.copy();
                var unit = pack.extractItem(i, 1, false);
                if (unit.isEmpty()) continue;
                if (ItemStack.matches(sample, unit) && dest.put(unit)) {
                    on.add(sample);
                    if (single) { inv.setChanged(); return on; }
                } else {
                    var rest = pack.insertItem(i, unit, false);
                    if (!rest.isEmpty()) inv.placeItemBackInInventory(rest);
                }
            }
        }
        if (!on.isEmpty()) inv.setChanged();
        return on;
    }

    private static boolean remove(BotPlayer bot, EquipmentAccess slot, ItemStack item) {
        var inv = bot.getInventory();
        if (inv.getFreeSlot() >= 0) {
            slot.write.accept(ItemStack.EMPTY);
            if (!slot.read.get().isEmpty()) return false;
            inv.placeItemBackInInventory(item.copy());
            return true;
        }
        // Never insert a pack into itself or into a second pack during bulk removal.
        if (Packs.isPack(item) || item.getCount() != 1) return false;
        for (var pack : Packs.all(bot)) {
            if (!ItemHandlerHelper.insertItemStacked(pack, item.copy(), true).isEmpty()) continue;
            slot.write.accept(ItemStack.EMPTY);
            if (!slot.read.get().isEmpty()) return false;
            var rest = ItemHandlerHelper.insertItemStacked(pack, item.copy(), false);
            if (!rest.isEmpty()) {
                if (!slot.put(rest)) inv.placeItemBackInInventory(rest);
                return false;
            }
            inv.setChanged();
            return true;
        }
        return false;
    }

    private static boolean quarkLocked(ItemStack stack) {
        if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("quark:backpack")
                || stack.getOrDefault(net.minecraft.core.component.DataComponents.CONTAINER,
                    net.minecraft.world.item.component.ItemContainerContents.EMPTY).stream().noneMatch(s -> !s.isEmpty())) return false;
        return Compat.attempt("Quark backpack removal",true,() -> !Class.forName(
            "org.violetmoon.quark.addons.oddities.module.BackpackModule").getField("superOpMode").getBoolean(null));
    }

    /** Take matching worn items off, as far as there is room. Returns what came off. */
    public static List<ItemStack> unequip(BotPlayer bot, Predicate<ItemStack> which) {
        List<ItemStack> off = new ArrayList<>();
        for (EquipmentSlot a : ARMOR) {
            ItemStack s = bot.getItemBySlot(a);
            if (s.isEmpty() || !which.test(s) || quarkLocked(s)
                || net.minecraft.world.item.enchantment.EnchantmentHelper.has(s, net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE)) continue;
            var copy = s.copy();
            if (remove(bot, armor(bot, a), copy)) off.add(copy);
        }
        for (Slot slot : slots(bot)) {
            ItemStack s = slot.get();
            if (s.isEmpty() || !which.test(s) || !slot.removable()) continue;
            ItemStack copy = s.copy();
            if (remove(bot, new EquipmentAccess(slot::get, slot::set), copy)) off.add(copy);
        }
        return off;
    }
}
