package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.neoforged.neoforge.attachment.AttachmentType;

/** Bots have no picker UI. Follow NeoOrigins' skip_initial_selection branch for bots only. */
public final class NeoOrigins {
    private static Method attachment, selected, markSelected;

    static void init() throws ReflectiveOperationException {
        String base = "com.cyberday1.neoorigins.attachment.";
        Class<?> data = Class.forName(base + "PlayerOriginData");
        selected = data.getMethod("isHadAllOrigins");
        markSelected = data.getMethod("setHadAllOrigins", boolean.class);
        attachment = Class.forName(base + "OriginAttachments").getMethod("originData");
    }

    public static void onLogin(net.minecraft.server.level.ServerPlayer bot) {
        if (!(bot instanceof BotPlayer) && !(bot.server instanceof net.minecraft.gametest.framework.GameTestServer)) return;
        if (attachment == null) return;
        Compat.attempt("NeoOrigins", false, () -> {
            Object data = bot.getData((AttachmentType<?>)attachment.invoke(null));
            if (!(boolean)selected.invoke(data)) markSelected.invoke(data, true);
            return true;
        });
    }
}
