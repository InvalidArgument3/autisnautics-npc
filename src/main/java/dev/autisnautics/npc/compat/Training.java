package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

/** Run Cobblemon's own decision engine for a single bot-initiated wild battle. */
public final class Training {
    private static final String ROOT = "com.cobblemon.mod.common.";
    private Object battle, actor, ai;
    public final Trainer trainer = new Trainer();
    boolean won;
    private void join(BotPlayer bot, Object match) throws ReflectiveOperationException {
        actor = match.getClass().getMethod("getActor", ServerPlayer.class).invoke(match, bot);
        ai = Class.forName(ROOT+"battles.ai.StrongBattleAI").getConstructor(int.class).newInstance(3);
        battle = match;
        won = false;
        errors = 0;
        started = lastChoice = bot.level().getGameTime();
    }

    static String duel(BotPlayer bot, ServerPlayer other) throws ReflectiveOperationException {
        if (bot == other || other.level()!=bot.level() || bot.distanceToSqr(other)>1024 || !other.isAlive()
                || bot.brain.fighting() || bot.brain.training.active()
                || other instanceof BotPlayer b && (b.brain.fighting() || b.brain.training.active())) return "cannot battle right now.";
        var registry = Class.forName(ROOT+"battles.BattleRegistry").getMethod("getBattleByParticipatingPlayer",ServerPlayer.class);
        if (registry.invoke(null,bot)!=null || registry.invoke(null,other)!=null) return "already in battle.";
        var builder = Class.forName(ROOT+"battles.BattleBuilder");
        var result = builder.getMethod("pvp1v1",ServerPlayer.class,ServerPlayer.class)
            .invoke(builder.getField("INSTANCE").get(null),bot,other);
        if (!Class.forName(ROOT+"battles.SuccessfulBattleStart").isInstance(result)) return "couldn't start the duel.";
        var match = result.getClass().getMethod("getBattle").invoke(result);
        try {
            bot.brain.training.join(bot,match);
            if (other instanceof BotPlayer b) b.brain.training.join(b,match);
        } catch (ReflectiveOperationException e) {
            match.getClass().getMethod("stop").invoke(match);
            throw e;
        }
        return "started a duel.";
    }
    private long lastChoice, started;
    private int errors;

    public boolean active() { return battle != null; }

    public String start(BotPlayer bot) {
        if (battle != null || bot.brain.fighting() || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu)
            return "is busy.";
        return start(bot,Cobble.nearby(bot));
    }
    String start(BotPlayer bot, net.minecraft.world.entity.LivingEntity target) {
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
            won = false;
            battle = result.getClass().getMethod("getBattle").invoke(result);
            actor = battle.getClass().getMethod("getActor", ServerPlayer.class).invoke(battle, bot);
            ai = engine;
            started = lastChoice = bot.level().getGameTime();
            errors = 0;
            return "started training against " + target.getName().getString() + ".";
        });
    }

    public boolean tick(BotPlayer bot) {
        if (battle == null) return false;
        long now = bot.level().getGameTime();
        int interval=bot.brain.practice.style("TRAINING").choose(4,3,5);
        if (now - lastChoice < interval || now % interval != 0) return true;
        boolean ok = Compat.attempt("Cobblemon turn", false, () -> {
            if ((boolean)battle.getClass().getMethod("getEnded").invoke(battle)) {
                won = ((List<?>)battle.getClass().getMethod("getWinners").invoke(battle)).contains(actor);
                bot.brain.practice.training(won,(int)Math.max(0,now-started));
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
