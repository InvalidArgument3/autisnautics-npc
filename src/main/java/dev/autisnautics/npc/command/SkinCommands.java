package dev.autisnautics.npc.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.skin.BaseSkins;
import dev.autisnautics.npc.skin.Skins;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** /npc skin &lt;bot&gt; player|default|url|reset, for the NPC's owner and ops like the other orders. */
final class SkinCommands {
    private static final SuggestionProvider<CommandSourceStack> PLAYERS = (ctx, b) -> SharedSuggestionProvider.suggest(
        ctx.getSource().getServer().getPlayerList().getPlayers().stream()
            .filter(p -> !(p instanceof BotPlayer)).map(p -> p.getGameProfile().getName()), b);

    /** After the link: the arm model. */
    private static final SuggestionProvider<CommandSourceStack> MODELS = (ctx, b) -> {
        int space = b.getRemaining().lastIndexOf(' ');
        return space < 0 ? b.buildFuture()
            : SharedSuggestionProvider.suggest(Stream.of("classic", "slim"), b.createOffset(b.getStart() + space + 1));
    };

    private SkinCommands() {}

    static ArgumentBuilder<CommandSourceStack, ?> skin() {
        var base = Commands.argument("skin", StringArgumentType.word())
            .suggests((ctx, b) -> SharedSuggestionProvider.suggest(BaseSkins.NAMES, b))
            .executes(c -> base(c, null))
            .then(Commands.literal("classic").executes(c -> base(c, "classic")))
            .then(Commands.literal("slim").executes(c -> base(c, "slim")));
        return Commands.literal("skin").then(NpcCommands.botArg()
            .then(Commands.literal("player").then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYERS)
                .executes(c -> {
                    Skins.fromPlayer(c.getSource(), bots(c), StringArgumentType.getString(c, "player"));
                    return 1;
                })))
            .then(Commands.literal("default").then(base))
            .then(Commands.literal("url").then(Commands.argument("url", StringArgumentType.greedyString()).suggests(MODELS)
                .executes(SkinCommands::url)))
            .then(Commands.literal("reset").executes(c -> {
                for (BotRecord r : bots(c)) {
                    Skins.wear(c.getSource().getServer(), r, null);
                    Skins.tell(c.getSource(), r, Component.translatable("autisnautics_npc.skin.reset"));
                }
                return 1;
            })));
    }

    private static List<BotRecord> bots(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        return NpcCommands.resolve(c, false);
    }

    private static int base(CommandContext<CommandSourceStack> c, String model) throws CommandSyntaxException {
        String name = StringArgumentType.getString(c, "skin").toLowerCase(Locale.ROOT);
        if (!BaseSkins.NAMES.contains(name)) throw Skins.error("unknown_default", name, String.join(", ", BaseSkins.NAMES));
        String id = BaseSkins.id(name, model);
        Component what = Component.translatable("autisnautics_npc.skin.default", name,
            Component.translatable("autisnautics_npc.skin." + (id.startsWith("slim/") ? "slim" : "classic")));
        for (BotRecord r : bots(c)) {
            Skins.wear(c.getSource().getServer(), r, new BotRecord.Worn(id, null, null));
            Skins.tell(c.getSource(), r, what);
        }
        return 1;
    }

    private static int url(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        String[] words = StringArgumentType.getString(c, "url").trim().split(" +");
        String model = words.length == 2 ? words[1].toLowerCase(Locale.ROOT) : null;
        if (words.length > 2 || model != null && !model.equals("classic") && !model.equals("slim"))
            throw Skins.error("bad_model");
        Skins.fromLink(c.getSource(), bots(c), words[0], model == null ? null : model.equals("slim"));
        return 1;
    }
}
