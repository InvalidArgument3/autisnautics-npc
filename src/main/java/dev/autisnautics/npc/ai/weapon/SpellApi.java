package dev.autisnautics.npc.ai.weapon;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public interface SpellApi {
    enum SupportType { SELF, PARTY, PROTECT }

    record Choice(ResourceLocation id, int cost, boolean near, boolean far, boolean area, SupportType support, ItemStack hand) {}

    List<Choice> available(BotPlayer bot);
    boolean isBook(ItemStack stack);
    boolean equipBook(BotPlayer bot, java.util.function.Predicate<Choice> wanted);
    boolean cast(BotPlayer bot, Choice choice);
    boolean casting(BotPlayer bot);
    void cancel(BotPlayer bot);
    void reload();
}
