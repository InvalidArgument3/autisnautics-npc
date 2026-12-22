package dev.autisnautics.npc.command;

import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.llm.LlmClient;
import dev.autisnautics.npc.llm.LlmService;
import dev.autisnautics.npc.llm.LlmSettings;
import dev.autisnautics.npc.llm.Request;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.stream.Stream;

/** {@code /npc llm ...}: ops read and change the server's model settings while it runs. No key is ever shown or taken. */
final class LlmCommands {
    private LlmCommands() {}

    private static final Map<String, ModConfigSpec.IntValue> SERVER_LIMITS = Map.of(
        "maxRemoteSettlementWorkers", NpcConfig.FACTION_AREAS,
        "maxRemoteWorkersPerOwner", NpcConfig.OWNER_AREAS);
    private static final String HIRES = "allowServerModelForHires";

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("llm").requires(s -> s.hasPermission(2))
            .then(Commands.literal("status").executes(LlmCommands::status))
            .then(Commands.literal("reload").executes(c -> {
                LlmService.reload();
                return status(c);
            }))
            .then(Commands.literal("test").executes(LlmCommands::test))
            .then(Commands.literal("trust").requires(s -> s.hasPermission(4)).executes(LlmCommands::trust))
            .then(Commands.literal("set")
                .then(Commands.argument("setting", StringArgumentType.word())
                    .suggests((c, b) -> SharedSuggestionProvider.suggest(
                        Stream.concat(LlmSettings.KEYS.stream(), Stream.concat(Stream.of(HIRES), SERVER_LIMITS.keySet().stream())), b))
                    .then(Commands.argument("value", StringArgumentType.greedyString()).executes(LlmCommands::set))));
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        LlmService.Status s = LlmService.status();
        LlmSettings v = s.settings();
        if (s.keyRejected()) say(c, Component.translatable("autisnautics_npc.cmd.llm.rejected"));
        else if (s.offBecause() != null) say(c, Component.translatable("autisnautics_npc.cmd.llm.off", s.offBecause()));
        else say(c, Component.translatable("autisnautics_npc.cmd.llm.on"));
        say(c, Component.translatable("autisnautics_npc.cmd.llm.endpoint", v.url(), v.model(), v.routineModel()));
        say(c, Component.translatable("autisnautics_npc.cmd.llm.limits", String.valueOf(v.enabled()), s.tokensToday(),
            v.maxTokensPerDay(), v.maxRequestsPerMinute(), v.perPlayerPerMinute()));
        say(c, Component.translatable("autisnautics_npc.cmd.llm.hires", String.valueOf(NpcConfig.SERVER_FOR_HIRES.get()),
            NpcConfig.FACTION_AREAS.get(), NpcConfig.OWNER_AREAS.get()));
        say(c, Component.translatable("autisnautics_npc.cmd.llm.file", s.file().toString()));
        if (s.fileProblem() != null) say(c, Component.translatable("autisnautics_npc.cmd.llm.problem", s.fileProblem()));
        return s.offBecause() == null && !s.keyRejected() ? 1 : 0;
    }

    private static int set(CommandContext<CommandSourceStack> c) {
        String setting = StringArgumentType.getString(c, "setting"), value = StringArgumentType.getString(c, "value").strip();
        try {
            if (setting.equals(HIRES)) {
                if (!value.equals("true") && !value.equals("false")) throw new IllegalArgumentException("use true or false");
                NpcConfig.SERVER_FOR_HIRES.set(value.equals("true"));
                NpcConfig.SERVER_FOR_HIRES.save();
            } else if (SERVER_LIMITS.containsKey(setting)) {
                int max = setting.equals("maxRemoteSettlementWorkers") ? 8 : 256;
                int number = Integer.parseInt(value);
                if (number < 0 || number > max) throw new IllegalArgumentException("use 0 to " + max);
                SERVER_LIMITS.get(setting).set(number);
                SERVER_LIMITS.get(setting).save();
            } else {
                LlmService.set(setting, value);
            }
        } catch (LlmSettings.Invalid e) {
            return fail(c, Component.translatable("autisnautics_npc.cmd.llm.refused", e.getMessage()));
        } catch (NumberFormatException e) {
            return fail(c, Component.translatable("autisnautics_npc.cmd.llm.refused", "use a whole number"));
        } catch (IllegalArgumentException e) {
            return fail(c, Component.translatable("autisnautics_npc.cmd.llm.refused", e.getMessage()));
        } catch (IOException e) {
            return fail(c, Component.translatable("autisnautics_npc.cmd.llm.write_failed"));
        }
        status(c);
        return 1;
    }

    private static int trust(CommandContext<CommandSourceStack> c) {
        try {
            String host = LlmService.trust();
            if (host == null) return fail(c, Component.translatable("autisnautics_npc.cmd.llm.no_key"));
            c.getSource().sendSuccess(() -> Component.translatable("autisnautics_npc.cmd.llm.trusted", host), true);
            return 1;
        } catch (IOException e) {
            return fail(c, Component.translatable("autisnautics_npc.cmd.llm.write_failed"));
        }
    }

    /** One real request with a made-up bot: nothing in the world changes, but it counts against the budget. */
    private static int test(CommandContext<CommandSourceStack> c) {
        LlmService.poll();
        LlmClient client = LlmService.client();
        if (client == null) return status(c);
        CommandSourceStack source = c.getSource();
        MinecraftServer server = source.getServer();
        UUID asker = source.getPlayer() == null ? new UUID(0, 0) : source.getPlayer().getUUID();
        Request request = new Request(UUID.randomUUID(), asker, "Tester", "Stay here", 0, 0, 0, 20,
            Map.of(), List.of(), List.of("Stay here"), List.of(), null);
        say(c, Component.translatable("autisnautics_npc.cmd.llm.testing"));
        long start = System.nanoTime();
        client.ask(request).whenComplete((answer, error) -> {
            long ms = (System.nanoTime() - start) / 1_000_000;
            server.execute(() -> source.sendSuccess(() -> error == null
                ? Component.translatable("autisnautics_npc.cmd.llm.test_ok", ms, action(answer))
                : Component.translatable("autisnautics_npc.cmd.llm.test_failed", reason(error)), false));
        });
        return 1;
    }

    private static String action(JsonObject answer) {
        String word = answer.has("action") && answer.get("action").isJsonPrimitive() ? answer.get("action").getAsString() : "";
        word = word.replaceAll("[^A-Za-z0-9_]", "");
        return word.length() > 32 ? word.substring(0, 32) : word;
    }

    /** The clients' own messages are fixed strings; anything else could quote the request. */
    private static String reason(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof IllegalStateException && cause.getMessage() != null && cause.getMessage().startsWith("llm ")
            ? cause.getMessage() : "llm request failed";
    }

    private static void say(CommandContext<CommandSourceStack> c, Component message) {
        c.getSource().sendSuccess(() -> message, false);
    }

    private static int fail(CommandContext<CommandSourceStack> c, Component message) {
        c.getSource().sendFailure(message);
        return 0;
    }
}
