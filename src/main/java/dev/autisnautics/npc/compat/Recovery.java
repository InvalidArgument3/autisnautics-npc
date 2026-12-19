package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;

import java.util.Comparator;
import java.util.UUID;

/** Collect only the bot's own death storage, respecting interaction range and normal mod checks. */
public final class Recovery {
    private static final String CORPSE = "de.maxhenkel.corpse.entities.CorpseEntity";
    private static final String TOTEM = "org.violetmoon.quark.addons.oddities.entity.TotemOfHoldingEntity";
    private Recovery() {}

    public static boolean isCorpse(Entity e) { return CORPSE.equals(e.getClass().getName()); }
    public static boolean isTotem(Entity e) { return TOTEM.equals(e.getClass().getName()); }

    public static boolean owned(Entity e, UUID id) {
        if (isTotem(e)) return id.toString().equals(e.saveWithoutId(new CompoundTag()).getString("owner"));
        return isCorpse(e) && Compat.attempt("Corpse", false, () -> {
            var death = e.getClass().getMethod("getDeath").invoke(e);
            return death != null && id.equals(death.getClass().getMethod("getPlayerUUID").invoke(death));
        });
    }

    public static String collect(BotPlayer bot) {
        if (bot.containerMenu != bot.inventoryMenu || bot.isUsingItem()) return "is busy.";
        Entity e = bot.level().getEntities(bot, bot.getBoundingBox().inflate(5), candidate ->
            candidate.isAlive() && (isCorpse(candidate) || isTotem(candidate))
                && bot.canInteractWithEntity(candidate, 0) && bot.hasLineOfSight(candidate)
                && bot.level().mayInteract(bot, candidate.blockPosition()) && owned(candidate, bot.getUUID()))
            .stream().min(Comparator.comparingDouble(bot::distanceToSqr)).orElse(null);
        if (e == null) return "can't reach any of my own remains.";
        if (isTotem(e)) {
            if (!Protection.canAttack(bot, e)) return "can't touch my totem.";
            var inv = bot.getInventory();
            int previous = inv.selected;
            int free = bot.getMainHandItem().isEmpty() ? previous : inv.getFreeSlot();
            if (free < 0) return "need room to empty my hand.";
            // A pack's starter items can occupy every hotbar slot. Swap back even
            // if the mod put a recovered stack in our temporarily empty hand.
            java.util.Collections.swap(inv.items, previous, free);
            try {
                bot.attack(e);
            } finally {
                java.util.Collections.swap(inv.items, previous, free);
                inv.setChanged();
            }
            return "tried to reclaim my totem.";
        }
        if (!Protection.canUse(bot, e.blockPosition())) return "can't access my corpse.";
        return Compat.attempt("Corpse", "couldn't transfer my items.", () -> {
            try {
                bot.interactOn(e, InteractionHand.MAIN_HAND);
                var menu = bot.containerMenu;
                var transfer = Class.forName("de.maxhenkel.corpse.gui.ITransferrable");
                if (!transfer.isInstance(menu) || !menu.stillValid(bot)) return "couldn't open my corpse.";
                transfer.getMethod("transferItems").invoke(menu);
                return "used the corpse transfer button.";
            } finally {
                if (bot.containerMenu != bot.inventoryMenu) bot.closeContainer();
            }
        });
    }
}
