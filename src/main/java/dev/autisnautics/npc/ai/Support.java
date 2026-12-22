package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.ai.weapon.Caster;
import dev.autisnautics.npc.ai.weapon.SpellApi;
import dev.autisnautics.npc.ai.weapon.SpellApi.SupportType;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Teams;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.List;

final class Support {
    private final BotPlayer bot;
    private final Navigator nav;
    private final Combat combat;
    private int nextScan;
    private ServerPlayer castingAt;

    Support(BotPlayer bot, Navigator nav, Combat combat) {
        this.bot = bot;
        this.nav = nav;
        this.combat = combat;
    }

    ServerPlayer target() {
        return castingAt;
    }

    boolean tick(LivingEntity danger) {
        var api = Caster.api;
        if (api == null) return false;
        if (castingAt != null) {
            if (api.casting(bot)) {
                if (castingAt == bot) return true;
                if (reachable(castingAt)) {
                    aim(castingAt);
                    return true;
                }
                api.cancel(bot);
            }
            castingAt = null;
        }
        // Once a mob has targeted us there may still be time to protect
        // ourselves before melee. Avoid starting a cast at point-blank range.
        if (danger != null && (bot.distanceToSqr(danger) <= 36 || bot.getHealth() >= bot.getMaxHealth() * .8f))
            return false;
        if (bot.tickCount < nextScan || combat.busy() || bot.isUsingItem()) return false;
        nextScan = bot.tickCount + bot.brain.practice.work().choose(20,15,12);
        var choices = api.available(bot);
        if (hurt(bot) && support(choices, SupportType.SELF, bot)) return true;
        if (choices.isEmpty() && !bot.record.autoEquip) return false;
        var owner = BotManager.get().onlineOwner(bot.record);
        if (owner != null && owner.level() != bot.level()) owner = null;
        if (danger == null && (bot.record.autoEquip || choices.stream().anyMatch(c -> c.support() == SupportType.PARTY))) {
            if (owner != null && reachable(owner) && hurt(owner) && support(choices, SupportType.PARTY, owner)) return true;
            for (var member : Teams.party(bot)) {
                if (member != bot && member != owner && reachable(member) && hurt(member)
                        && support(choices, SupportType.PARTY, member)) return true;
            }
        }
        if (bot.getHealth() >= bot.getMaxHealth() * .8f) return false;
        var threat = combat.findThreat(bot.position(), 12, owner);
        if (threat == null || bot.distanceToSqr(threat) > 144) return false;
        return support(choices, SupportType.PROTECT, threat);
    }

    private boolean support(List<SpellApi.Choice> choices, SupportType type, LivingEntity target) {
        var api = Caster.api;
        if (choices.stream().noneMatch(c -> c.support()==type)) {
            if (!api.equipBook(bot,c -> c.support()==type)) return false;
            choices = api.available(bot);
        }
        if (type==SupportType.PROTECT) {
            if (choices.stream().noneMatch(c -> c.support()==type)) return false;
            aim(target);
            return cast(choices,type,bot);
        }
        return cast(choices,type,(ServerPlayer)target);
    }

    private boolean reachable(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.level() == bot.level()
                && bot.distanceToSqr(player) <= 64 && bot.hasLineOfSight(player);
    }

    private static boolean hurt(ServerPlayer player) {
        return player.getHealth() < player.getMaxHealth() * .6f;
    }

    private void aim(LivingEntity target) {
        var center = target.getBoundingBox().getCenter();
        Look.at(bot, center.x, center.y, center.z);
    }

    private boolean cast(List<SpellApi.Choice> choices, SupportType type, ServerPlayer target) {
        for (var choice : choices) {
            if (choice.support() != type) continue;
            combat.reset();
            nav.stop();
            if (!choice.hand().isEmpty()) {
                int slot = bot.getInventory().items.indexOf(choice.hand());
                if (slot < 0) continue;
                InventoryHelper.select(bot, slot);
            }
            if (target != bot) aim(target);
            if (Caster.api.cast(bot, choice)) {
                castingAt = target;
                return true;
            }
        }
        return false;
    }
}
