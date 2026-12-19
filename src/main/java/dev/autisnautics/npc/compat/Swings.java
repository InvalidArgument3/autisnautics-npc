package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.ai.weapon.Combo;
import dev.autisnautics.npc.bot.BotPlayer;
import net.bettercombat.api.AttackHand;
import net.bettercombat.api.CombatFlags;
import net.bettercombat.logic.AnimatedHand;
import net.bettercombat.logic.PlayerAttackHelper;
import net.bettercombat.network.Packets;
import net.bettercombat.network.ServerNetwork;
import net.minecraft.world.entity.Entity;

import java.util.List;

/** The server-side part of the Better Combat client swing protocol. */
public final class Swings {
    private static final String MOD = "bettercombat";

    static void init() {
        Combo.api = new Swings();
    }

    public boolean disabled(BotPlayer bot) {
        return Compat.attempt(MOD, false, () -> CombatFlags.isAttackDisabled(bot));
    }

    public static final class Swing {
        private final AttackHand hand;
        private final double range;
        private final double angle;
        private final boolean twoHanded;

        private Swing(BotPlayer bot, AttackHand hand) {
            this.hand = hand;
            range = PlayerAttackHelper.getRangeForItem(bot, hand.itemStack());
            angle = hand.attack().angle();
            twoHanded = hand.attributes().isTwoHanded();
        }

        public double range() { return range; }
        public double angle() { return angle; }
        public boolean twoHanded() { return twoHanded; }

        public int start(BotPlayer bot) {
            return Compat.attempt(MOD, 0, () -> {
                float length = PlayerAttackHelper.getAttackCooldownTicksCapped(bot);
                float upswing = (float) hand.upswingRate();
                int ticks = Math.max(1, Math.round(length * upswing));
                // The visual uses static range. Trail appearance resolution lives on the client.
                var packet = new Packets.AttackAnimation(bot.getId(), AnimatedHand.from(hand.isOffHand(), twoHanded),
                        hand.attack().animation(), length, upswing,
                        (float) PlayerAttackHelper.getStaticRange(bot, hand.itemStack()), ticks, Packets.SwingParticles.EMPTY);
                ServerNetwork.handleAttackAnimation(packet, bot.server, bot);
                return ticks;
            });
        }
    }

    public Swing prepare(BotPlayer bot, int combo) {
        return Compat.attempt(MOD, null, () -> {
            var hand = PlayerAttackHelper.getCurrentAttack(bot, combo);
            return hand == null ? null : new Swing(bot, hand);
        });
    }

    public void cancel(BotPlayer bot) {
        Compat.attempt(MOD, null, () -> {
            ServerNetwork.handleAttackAnimation(Packets.AttackAnimation.stop(bot.getId(), 2), bot.server, bot);
            return null;
        });
    }

    public boolean hit(BotPlayer bot, int combo, Entity target, List<Entity> targets) {
        return Compat.attempt(MOD, false, () -> {
            var packet = new Packets.C2S_AttackRequest(combo, false, bot.getInventory().selected, target, targets);
            ServerNetwork.handleAttackRequest(packet, bot.server, bot, bot.connection);
            return true;
        });
    }
}
