package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

/** Run Cobblemon's own decision engine for a single bot-initiated wild battle. */
public final class Training {
    private static final String ROOT = "com.cobblemon.mod.common.";
    private Object battle, actor, ai;
    private long lastChoice;
    private int errors;

    public boolean active() { return battle != null; }

    public String start(BotPlayer bot) {
        if (battle != null || bot.brain.fighting() || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu)
            return "is busy.";
        var target = Cobble.nearby(bot);
        if (target == null) return "can't see an eligible wild Pokémon within six blocks.";
        return Compat.attempt("Cobblemon training", "couldn't start training.", () -> {
            var registry = Class.forName(ROOT + "battles.BattleRegistry");
            if (registry.getMethod("getBattleByParticipatingPlayer", ServerPlayer.class).invoke(null, bot) != null)
                return "is already battling.";
            boolean ready = false;
            for (var member : Cobble.team(bot)) {
                if ((int)member.getClass().getMethod("getCurrentHealth").invoke(member) > 0) ready = true;
            }
            if (!ready) return "needs a healthy Pokémon.";
            var builder = Class.forName(ROOT + "battles.BattleBuilder");
            var engine = Class.forName(ROOT + "battles.ai.StrongBattleAI").getConstructor(int.class).newInstance(3);
            var result = builder.getMethod("pve", ServerPlayer.class, Class.forName(ROOT + "entity.pokemon.PokemonEntity"))
                .invoke(builder.getField("INSTANCE").get(null), bot, target);
            if (!Class.forName(ROOT + "battles.SuccessfulBattleStart").isInstance(result))
                return "couldn't start a wild battle.";
            battle = result.getClass().getMethod("getBattle").invoke(result);
            actor = battle.getClass().getMethod("getActor", ServerPlayer.class).invoke(battle, bot);
            ai = engine;
            lastChoice = bot.level().getGameTime();
            errors = 0;
            return "started training against " + target.getName().getString() + ".";
        });
    }

    public boolean tick(BotPlayer bot) {
        if (battle == null) return false;
        long now = bot.level().getGameTime();
        if (now - lastChoice < 4 || now % 4 != 0) return true;
        boolean ok = Compat.attempt("Cobblemon turn", false, () -> {
            if ((boolean)battle.getClass().getMethod("getEnded").invoke(battle)) {
                battle = actor = ai = null;
                bot.brain.say(net.minecraft.network.chat.Component.literal("Training finished. My party " + Cobble.roster(bot)));
                return true;
            }
            if (now - lastChoice > 1200) return false;
            var type = actor.getClass();
            var request = type.getMethod("getRequest").invoke(actor);
            if (request == null || !(boolean)type.getMethod("getMustChoose").invoke(actor)
                    || (boolean)request.getClass().getMethod("getWait").invoke(request)) return true;
            var active = type.getMethod("getActivePokemon").invoke(actor);
            var side = type.getMethod("getSide").invoke(actor);
            var choose = ai.getClass().getMethod("choose", Class.forName(ROOT + "battles.ActiveBattlePokemon"),
                Class.forName(ROOT + "api.battles.model.PokemonBattle"), Class.forName(ROOT + "battles.BattleSide"),
                Class.forName(ROOT + "battles.ShowdownMoveset"), boolean.class);
            var function = Class.forName("kotlin.jvm.functions.Function3");
            var decision = Proxy.newProxyInstance(function.getClassLoader(), new Class<?>[]{function},
                (proxy, method, args) -> switch (method.getName()) {
                    case "invoke" -> choose.invoke(ai, args[0], battle, side, args[1], args[2]);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "NPC battle choice";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
            var responses = request.getClass().getMethod("iterate", List.class, function).invoke(request, active, decision);
            type.getMethod("setActionResponses", List.class).invoke(actor, responses);
            lastChoice = now;
            errors = 0;
            return true;
        });
        if (!ok && ++errors >= 3) {
            Compat.attempt("Cobblemon stop", false, () -> {
                battle.getClass().getMethod("stop").invoke(battle);
                return true;
            });
            battle = actor = ai = null;
            bot.brain.say(net.minecraft.network.chat.Component.literal("Training stalled. I stopped the battle."));
        }
        return battle != null;
    }
}
