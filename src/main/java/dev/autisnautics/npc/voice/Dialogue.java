package dev.autisnautics.npc.voice;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.server.level.ServerPlayer;

/** Keep voice chat classes out of the ordinary server class loading path. */
public final class Dialogue {
    interface Speaker {
        void speak(BotPlayer bot, ServerPlayer owner, String line);
    }

    static volatile Speaker speaker;

    public static void say(BotPlayer bot, ServerPlayer owner, String line) {
        Speaker active = speaker;
        if (active != null && bot != null && bot.record != null && bot.record.ttsEnabled
                && !line.isBlank() && line.length() <= 200) active.speak(bot, owner, line);
    }
}
