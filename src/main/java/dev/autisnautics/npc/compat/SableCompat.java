package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision;
import net.minecraft.world.entity.Entity;

/**
 * Lets a bot stand on ships. A real player's client works out its collision with a ship and reports where it
 * ended up, so on the server Sable skips all of that for players. A bot has no client: {@code
 * SableCollisionMixin} has Sable treat it like any other mob, and this class settles the two places where
 * Sable still assumes a client. Only loaded when Sable is installed.
 */
final class SableCompat implements Ships.Physics {
    static void init() {
        Ships.physics = new SableCompat();
    }

    /**
     * At the start of a player's tick Sable moves it along with the ship, to cover for the delay of its client.
     * A bot is already carried by the collision code and would move twice.
     */
    @Override
    public void tick(BotPlayer bot, Runnable playerTick) {
        EntityMovementExtension e = (EntityMovementExtension) (Entity) bot;
        SubLevel on = e.sable$getTrackingSubLevel();
        if (on == null) {
            playerTick.run();
            return;
        }
        e.sable$setTrackingSubLevel(null);
        playerTick.run();
        if (e.sable$getTrackingSubLevel() == null && !bot.isRemoved() && !on.isRemoved()) e.sable$setTrackingSubLevel(on);
    }

    @Override
    public void landed(BotPlayer bot,dev.ryanhcode.sable.companion.SubLevelAccess deck) {
        ((EntityMovementExtension)(Entity)bot).sable$setTrackingSubLevel((SubLevel)deck);
    }

    /** Sable only ever lets a player's client say that it has left the ship. */
    @Override
    public void moved(BotPlayer bot) {
        EntityMovementExtension e = (EntityMovementExtension) (Entity) bot;
        SubLevelEntityCollision.CollisionInfo info = e.sable$getCollisionInfo();
        if (info != null && info.trackingSubLevel == null && e.sable$getTrackingSubLevel() != null && !bot.isPassenger()) e.sable$setTrackingSubLevel(null);
    }
}
