package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Full charge only. The mod's packet handler sleeps on the server thread. */
public final class Ornithopter {
    private static Method flying;
    private static ModConfigSpec.IntValue cooldown;
    private int charge;
    private long readyAt;

    static void init() throws ReflectiveOperationException {
        String root="net.lulaboludo.createornithopterglider.";
        cooldown=(ModConfigSpec.IntValue)Class.forName(root+"Config").getField("COOLDOWN_TICKS").get(null);
        flying=Class.forName(root+"item.custom.OrnithopterGliderItem").getMethod("isFlying",Player.class);
    }

    public void cancel() { charge=0; }

    public boolean available(BotPlayer bot) {
        return flying!=null && (charge>=30 || bot.level().getGameTime()>=readyAt)
            && Compat.attempt("Ornithopter",false,()->(boolean)flying.invoke(null,bot));
    }

    public boolean tick(BotPlayer bot) {
        if (!available(bot)) {
            cancel();
            return false;
        }
        // 30 ticks of input, then the payload's 400 ms delay at 20 TPS.
        if (++charge==30) readyAt=bot.level().getGameTime()+cooldown.getAsInt();
        if (charge<38) return false;
        charge=0;
        bot.setXRot(-90);
        float strength=0.2f+30/40f*1.8f;
        bot.addDeltaMovement(bot.getLookAngle().scale(strength).add(0,0.2,0));
        bot.hurtMarked=true;
        return true;
    }
}
