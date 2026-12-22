package dev.autisnautics.npc.skin;

import net.minecraft.world.entity.Entity;

/** Added to the chunk map: every client that sees the entity is told to forget it and then sent it again. */
public interface Retrack {
    void autisnauticsNpc$retrack(Entity entity);
}
