package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.compat.Packs;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Inventory moves a player would make through slot clicks: pick the right hotbar slot, pull an item from the
 * main inventory into the hotbar.
 */
public final class InventoryHelper {
    private InventoryHelper() {}

    /** Make the item in {@code slot} (0-35) the selected hotbar item. */
    public static void select(Player p, int slot) {
        Inventory inv = p.getInventory();
        if (slot < 0) return;
        if (Inventory.isHotbarSlot(slot)) {
            inv.selected = slot;
            return;
        }
        int target = inv.getSuitableHotbarSlot();
        ItemStack a = inv.getItem(target);
        inv.setItem(target, inv.getItem(slot));
        inv.setItem(slot, a);
        inv.selected = target;
    }

    public static double attackDamage(ItemStack stack) {
        if (stack.isEmpty()) return 1.0;
        // Firearms can have attack attributes, but only the ranged selector checks their ammunition.
        var guns = dev.autisnautics.npc.ai.weapon.Gun.api;
        if (guns != null && guns.isGun(stack)) return 1.0;
        double[] dmg = {1.0};
        stack.getAttributeModifiers().forEach(EquipmentSlot.MAINHAND, (attr, mod) -> {
            if (attr.is(Attributes.ATTACK_DAMAGE) && mod.operation() == AttributeModifier.Operation.ADD_VALUE) dmg[0] += mod.amount();
        });
        return dmg[0];
    }

    /** Best melee weapon slot, or -1 if nothing beats the fist. */
    public static int bestWeapon(Player p) {
        Inventory inv = p.getInventory();
        int best = -1;
        double bestDmg = 1.0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || nearlyBroken(s)) continue;
            double d = attackDamage(s);
            if (d > bestDmg + 0.01 || (d > bestDmg - 0.01 && best >= 0 && i == inv.selected)) {
                bestDmg = d;
                best = i;
            }
        }
        return best;
    }

    /** Rates a stack for a block it can harvest; {@code progress} as from {@link BlockState#getDestroyProgress}. */
    public static ToolChoice rate(ItemStack s, BlockState state, float progress) {
        var tool = s.get(DataComponents.TOOL);
        boolean weapon = s.getItem() instanceof SwordItem || tool != null && tool.damagePerBlock() > 1;
        return new ToolChoice(s.getDestroySpeed(state), progress, s.isDamageableItem(), weapon, s.isEnchanted(),
            s.getItem() instanceof ShearsItem, s.getMaxDamage(), s.getDamageValue());
    }

    /** Destroy speed of the fastest tool, for planning (ignores enchantments and effects). {@link Miner} may pick a plainer one. */
    public static float bestSpeed(Player p, BlockState state) {
        float best = 1;
        for (ItemStack s : p.getInventory().items) {
            if (s.isEmpty() || !usable(p, s) || state.requiresCorrectToolForDrops() && !s.isCorrectToolForDrops(state)) continue;
            best = Math.max(best, s.getDestroySpeed(state));
        }
        return best;
    }

    public static boolean canHarvest(Player p, BlockState state) {
        if (!state.requiresCorrectToolForDrops()) return true;
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (usable(p, inv.getItem(i)) && inv.getItem(i).isCorrectToolForDrops(state)) return true;
        return dev.autisnautics.npc.compat.DiggingClaws.canHarvest(p,state);
    }

    /** May this bot wear the tool down further? Only one told to spare its tools leaves the last uses alone. */
    public static boolean usable(Player p, ItemStack tool) {
        return !(p instanceof dev.autisnautics.npc.bot.BotPlayer b && b.record.preserveTools && nearlyBroken(tool));
    }

    public static boolean nearlyBroken(ItemStack s) {
        return s.isDamageableItem() && s.getMaxDamage() - s.getDamageValue() <= 2;
    }

    public static int scaffoldSlot(Player p) {
        Inventory inv = p.getInventory();
        if (isScaffold(inv.getSelected()) && !reserved(p, inv.getSelected())) return inv.selected;
        for (int i = 0; i < 36; i++) if (isScaffold(inv.getItem(i)) && !reserved(p, inv.getItem(i))) return i;
        return -1;
    }

    private static boolean reserved(Player p, ItemStack s) {
        return p instanceof dev.autisnautics.npc.bot.BotPlayer b && b.brain != null && b.brain.reserved(s);
    }

    static int scaffolds(Player p) {
        int n = 0;
        for (ItemStack s : p.getInventory().items) if (isScaffold(s)) n += s.getCount();
        return n;
    }

    public static boolean isScaffold(ItemStack s) {
        return !s.isEmpty() && s.getItem() instanceof BlockItem && s.is(NpcTags.SCAFFOLD);
    }

    /** Ask the item for this eater's properties, including dynamically prepared meals. */
    private static int foodScore(Player player, ItemStack stack, boolean emergency) {
        if (stack.isEmpty() || stack.is(NpcTags.MANUAL_FOOD)) return 0;
        FoodProperties food = stack.getFoodProperties(player);
        if (food == null || food.nutrition() <= 0) return 0;
        // Cuisine Delight marks perfect dishes always edible, even ordinary fried rice.
        boolean reserved = food.canAlwaysEat() && !net.minecraft.core.registries.BuiltInRegistries.ITEM
            .getKey(stack.getItem()).getNamespace().equals("cuisinedelight");
        if (reserved != emergency) return 0;
        var stew = stack.get(DataComponents.SUSPICIOUS_STEW_EFFECTS);
        if (stew != null && stew.effects().stream().anyMatch(e -> !e.effect().value().isBeneficial())) return 0;
        boolean heals = false;
        for (var possible : food.effects()) {
            var effect = possible.effect().getEffect();
            if (!effect.value().isBeneficial() || effect.is(MobEffects.HUNGER)) return 0;
            if (effect.is(MobEffects.REGENERATION) || effect.is(MobEffects.HEAL) || effect.is(MobEffects.ABSORPTION))
                heals = true;
        }
        if (emergency && !heals) return 0;
        return food.nutrition();
    }

    /** Prefer carried food, then retrieve one matching serving without unpacking other rations. */
    public static int foodSlot(dev.autisnautics.npc.bot.BotPlayer bot, boolean emergency) {
        Inventory inv = bot.getInventory();
        int best = -1, score = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            int value = foodScore(bot, inv.getItem(i), emergency);
            if (value > score) {
                best = i;
                score = value;
            }
        }
        if (best >= 0) return best;
        var choices = new java.util.ArrayList<ItemStack>();
        for (var stack : Packs.contents(bot)) {
            int value = foodScore(bot, stack, emergency);
            if (value <= 0) continue;
            if (value > score) {
                choices.addFirst(stack.copyWithCount(1));
                score = value;
            } else choices.add(stack.copyWithCount(1));
        }
        for (var meal : choices) {
            if (Packs.room(inv, meal) == 0 && !Packs.freeOneSlot(bot)) return -1;
            if (Packs.fetch(bot, s -> ItemStack.isSameItemSameComponents(s, meal), 1) != 1) continue;
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++)
                if (ItemStack.isSameItemSameComponents(inv.getItem(i), meal)) return i;
        }
        return -1;
    }

    public static boolean isFull(Player p) {
        return p.getInventory().getFreeSlot() < 0;
    }
}
