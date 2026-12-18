package dev.autisnautics.npc.ai.weapon;

import net.minecraft.world.entity.LivingEntity;

/** One way to fight. Server thread only; every bot has its own. */
public interface Weapon {
    /** Slot (0-35) to hold, or -1 if this cannot be used on that target now. Called often: cheap, no changes. */
    int slot(LivingEntity target, double dist, boolean visible);
    /** Higher wins among those with a slot. Melee: 10. */
    double score(LivingEntity target, double dist, boolean visible);
    /** One tick of using it; its slot is already in the hand. Sets all inputs, moving included. */
    void tick(LivingEntity target, double dist, boolean visible);
    /** In the middle of something (drawing, reloading, casting): do not switch, do not eat. */
    default boolean busy() { return false; }
    /** Let go of everything. Must be safe to call at any time, also twice. */
    default void stop() {}
}
