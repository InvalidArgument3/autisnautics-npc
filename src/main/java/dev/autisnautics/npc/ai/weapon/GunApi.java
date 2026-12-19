package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

public interface GunApi {
    record Profile(double speed, double gravity, int maxDistance) {}

    /** Null for unsupported or block-breaking items. */
    Profile profile(BotPlayer bot, ItemStack stack);
    boolean isGun(ItemStack stack);
    boolean loaded(ItemStack stack);
    boolean reloading(ItemStack stack);
    boolean waiting(BotPlayer bot, ItemStack stack);
    int bullets(BotPlayer bot);
    boolean prepare(BotPlayer bot, java.util.List<ItemStack> packed);
    void reload(BotPlayer bot, ItemStack stack);
    boolean fire(BotPlayer bot, Vec3 direction);
}
