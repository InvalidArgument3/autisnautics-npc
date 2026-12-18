package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;

/** LogProt normally waits for movement packets. A bot has no client loading screen. */
public final class LoginProtection {
    private static Method manager, ready;

    static void init() throws ReflectiveOperationException {
        var type = Class.forName("com.logprot.players.PlayerManager");
        manager = type.getMethod("getInstance");
        ready = type.getMethod("removeProtection", ServerPlayer.class);
    }

    public static void ready(net.minecraft.server.level.ServerPlayer bot) {
        if (!(bot instanceof BotPlayer) && !(bot.server instanceof net.minecraft.gametest.framework.GameTestServer)) return;
        if (ready == null) return;
        Compat.attempt("LogProt", false, () -> {
            ready.invoke(manager.invoke(null), bot);
            return true;
        });
    }
}
