package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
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

    /** Best tool for the block, preferring one that gets drops. -1 = hand is as good as anything. */
    public static int bestTool(Player p, BlockState state) {
        Inventory inv = p.getInventory();
        int best = -1;
        float bestScore = state.requiresCorrectToolForDrops() ? 0f : 1f;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || nearlyBroken(s)) continue;
            float speed = s.getDestroySpeed(state);
            boolean drops = !state.requiresCorrectToolForDrops() || s.isCorrectToolForDrops(state);
            float score = drops ? speed : speed * 0.01f;
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    /** Destroy speed of the best tool, for planning (ignores enchantments and effects). */
    public static float bestSpeed(Player p, BlockState state) {
        int slot = bestTool(p, state);
        return slot < 0 ? 1f : Math.max(1f, p.getInventory().getItem(slot).getDestroySpeed(state));
    }

    public static boolean canHarvest(Player p, BlockState state) {
        if (!state.requiresCorrectToolForDrops()) return true;
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (inv.getItem(i).isCorrectToolForDrops(state)) return true;
        return false;
    }

    public static boolean nearlyBroken(ItemStack s) {
        return s.isDamageableItem() && s.getMaxDamage() - s.getDamageValue() <= 2;
    }

    public static int scaffoldSlot(Player p) {
        Inventory inv = p.getInventory();
        if (isScaffold(inv.getSelected())) return inv.selected;
        for (int i = 0; i < 36; i++) if (isScaffold(inv.getItem(i))) return i;
        return -1;
    }

    static int scaffolds(Player p) {
        int n = 0;
        for (ItemStack s : p.getInventory().items) if (isScaffold(s)) n += s.getCount();
        return n;
    }

    public static boolean isScaffold(ItemStack s) {
        return !s.isEmpty() && s.getItem() instanceof BlockItem && s.is(NpcTags.SCAFFOLD);
    }

    /** Food with no bad effects. */
    public static boolean goodFood(ItemStack s) {
        FoodProperties food = s.get(DataComponents.FOOD);
        return food != null && food.nutrition() > 0 && food.effects().stream().allMatch(e -> e.effect().getEffect().value().isBeneficial()
            && !e.effect().getEffect().is(MobEffects.HUNGER));
    }

    /** The most filling ordinary food, or -1. Golden apples and the like are kept for an emergency. */
    public static int foodSlot(Player p) {
        Inventory inv = p.getInventory();
        int best = -1, bestNutrition = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!goodFood(s)) continue;
            FoodProperties food = s.get(DataComponents.FOOD);
            if (!food.canAlwaysEat() && food.nutrition() > bestNutrition) {
                bestNutrition = food.nutrition();
                best = i;
            }
        }
        return best;
    }

    /** A golden apple or anything else that can be eaten on a full stomach for its effect, or -1. */
    public static int healingFoodSlot(Player p) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (goodFood(s) && s.get(DataComponents.FOOD).canAlwaysEat() && !s.get(DataComponents.FOOD).effects().isEmpty()) return i;
        }
        return -1;
    }

    public static boolean isFull(Player p) {
        return p.getInventory().getFreeSlot() < 0;
    }
}
