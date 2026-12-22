package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.compat.Protection;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

/**
 * What the bots' own checks do not reach: changes a tool, a fall or an explosion makes inside a protected
 * boundary.
 */
public final class LandGuards {
    private LandGuards() {}

    public static void init() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((ExplosionEvent.Detonate e) -> {
            var bot = e.getExplosion().getIndirectSourceEntity() instanceof BotPlayer b ? b
                : e.getExplosion().getDirectSourceEntity() instanceof BotPlayer b ? b : null;
            if (bot == null) return;
            e.getAffectedBlocks().removeIf(p -> Protection.protectedTerrain(bot, p));
        });
        bus.addListener((BlockEvent.FarmlandTrampleEvent e) -> {
            if (e.getEntity() instanceof BotPlayer bot && (Protection.protectedTerrain(bot, e.getPos())))
                e.setCanceled(true);
        });
        bus.addListener((BlockEvent.BlockToolModificationEvent e) -> { // tilling, stripping, path making
            if (e.getPlayer() instanceof BotPlayer bot && (Protection.protectedTerrain(bot, e.getPos())))
                e.setCanceled(true);
        });
    }
}
