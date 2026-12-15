package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Another mod's grapple, used by a bot through that mod's own server code, as if it pressed the key. */
public interface GrappleTool {
    /** The tools of the installed mods, best first. Filled while mods load. */
    List<GrappleTool> TOOLS = new ArrayList<>();

    /** The bot has it, can pay for it, and the mod allows it. */
    boolean ready(BotPlayer bot);

    /** How far it can grip, in blocks from the eyes. */
    double range(BotPlayer bot);

    /** The speed of the one pull towards the anchor (blocks per tick), or 0 for a cable that hauls the bot in. */
    double flingSpeed();

    /** Where to look so that the shot ends up at {@code anchor}. */
    default Vec3 aim(Vec3 eyes, Vec3 anchor) {
        return anchor;
    }

    /** Shoot where the bot looks. */
    boolean fire(BotPlayer bot);

    /** One tick on the cable. {@code landing} is where the bot wants to be. False once it has let go. */
    boolean tick(BotPlayer bot, Vec3 landing);

    void release(BotPlayer bot);
}
