package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.compat.LandClaims;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

/**
 * What the bots' own checks do not reach: changes a tool, a fall or an explosion makes inside a protected
 * boundary, and anything done in a claim that blocks NPCs.
 */
public final class LandGuards {
    private LandGuards() {}

    public static void init() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((ExplosionEvent.Detonate e) -> {
            var bot = e.getExplosion().getIndirectSourceEntity() instanceof BotPlayer b ? b
                : e.getExplosion().getDirectSourceEntity() instanceof BotPlayer b ? b : null;
            if (bot == null) return;
            e.getAffectedBlocks().removeIf(p -> Protection.protectedTerrain(bot, p) || LandClaims.barred(bot, p));
            e.getAffectedEntities().removeIf(target -> LandClaims.barred(bot, target.blockPosition()));
        });
        bus.addListener((BlockEvent.FarmlandTrampleEvent e) -> {
            if (e.getEntity() instanceof BotPlayer bot && (Protection.protectedTerrain(bot, e.getPos()) || LandClaims.barred(bot, e.getPos())))
                e.setCanceled(true);
        });
        bus.addListener((BlockEvent.BlockToolModificationEvent e) -> { // tilling, stripping, path making
            if (e.getPlayer() instanceof BotPlayer bot && (Protection.protectedTerrain(bot, e.getPos()) || LandClaims.barred(bot, e.getPos())))
                e.setCanceled(true);
        });
        bus.addListener((BlockEvent.BreakEvent e) -> {
            if (e.getPlayer() instanceof BotPlayer bot && LandClaims.barred(bot, e.getPos())) e.setCanceled(true);
        });
        bus.addListener((BlockEvent.EntityPlaceEvent e) -> {
            if (e.getEntity() instanceof BotPlayer bot && LandClaims.barred(bot, e.getPos())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.RightClickBlock e) -> {
            if (e.getEntity() instanceof BotPlayer bot && LandClaims.barred(bot, e.getPos())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.LeftClickBlock e) -> {
            if (e.getEntity() instanceof BotPlayer bot && LandClaims.barred(bot, e.getPos())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteract e) -> {
            if (e.getEntity() instanceof BotPlayer bot && barredAt(bot, e.getTarget())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteractSpecific e) -> {
            if (e.getEntity() instanceof BotPlayer bot && barredAt(bot, e.getTarget())) e.setCanceled(true);
        });
        bus.addListener((AttackEntityEvent e) -> {
            if (e.getEntity() instanceof BotPlayer bot && barredAt(bot, e.getTarget())) e.setCanceled(true);
        });
        bus.addListener((ItemEntityPickupEvent.Pre e) -> {
            if (e.getPlayer() instanceof BotPlayer bot && barredAt(bot, e.getItemEntity())) e.setCanPickup(TriState.FALSE);
        });
    }

    private static boolean barredAt(BotPlayer bot, Entity target) {
        return LandClaims.barred(bot, target.blockPosition());
    }

    /**
     * Sends a bot that has just crossed into a claim that keeps it out back to where it was. One already inside
     * (the setting came later, it woke or respawned there) is left to walk out; one carried over by a ship or a
     * mount is not pulled off it.
     */
    public static void keepOut(BotManager m) {
        if (!LandClaims.active()) return;
        for (var record : m.registry.all()) {
            var bot = record.entity;
            if (bot == null || bot.isRemoved() || !bot.isAlive()) continue;
            if (bot.isPassenger() || Ships.under(bot) != null) {
                bot.freeLevel = null;
            } else if (!LandClaims.barred(bot, bot.blockPosition())) {
                bot.freePos = bot.position();
                bot.freeLevel = bot.level();
            } else if (bot.freeLevel == bot.level() && !LandClaims.barred(bot, BlockPos.containing(bot.freePos))) {
                Vec3 back = bot.freePos;
                bot.teleportTo(back.x, back.y, back.z);
                bot.setDeltaMovement(Vec3.ZERO);
                bot.fallDistance = 0;
                bot.brain.nav.stop();
            }
        }
    }
}
