package dev.autisnautics.npc.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.autisnautics.npc.ai.Gatherer;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.compat.Wearables;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * /npc ... — everything the Command Staff does, plus hiring for ops and inspection.
 * Bots answer only to their owner; ops (level 2) may command any bot.
 */
public final class NpcCommands {
    private static final SimpleCommandExceptionType NO_BOT = new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.no_bot"));
    private static final SimpleCommandExceptionType NOT_LIVING = new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.not_living"));
    private static final SimpleCommandExceptionType BAD_BLOCK = new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.bad_block"));

    private static final SimpleCommandExceptionType BAD_ITEM = new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.bad_item"));

    private NpcCommands() {}

    private static final SuggestionProvider<CommandSourceStack> BOT_NAMES = (ctx, b) -> {
        BotManager m = BotManager.getOrNull();
        if (m == null) return b.buildFuture();
        ServerPlayer p = ctx.getSource().getPlayer();
        boolean op = ctx.getSource().hasPermission(2);
        Stream<String> names = m.registry.all().stream().filter(r -> op || p != null && r.owner.equals(p.getUUID())).map(r -> r.name);
        return SharedSuggestionProvider.suggest(Stream.concat(Stream.of("all"), names), b);
    };

    private static final SuggestionProvider<CommandSourceStack> BLOCK_IDS = (ctx, b) ->
        SharedSuggestionProvider.suggestResource(BuiltInRegistries.BLOCK.keySet(), b);

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("npc")
            .then(Commands.literal("hire").requires(s -> s.hasPermission(2))
                .then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> hire(c, null, false))
                    .then(Commands.argument("skin", StringArgumentType.word())
                        .executes(c -> hire(c, StringArgumentType.getString(c, "skin"), false))
                        .then(Commands.argument("alwaysActive", BoolArgumentType.bool())
                            .executes(c -> hire(c, StringArgumentType.getString(c, "skin"), BoolArgumentType.getBool(c, "alwaysActive")))))))
            .then(Commands.literal("spawn").requires(s -> s.hasPermission(2)) // console/admin: hire on behalf of a named owner
                .then(Commands.argument("owner", StringArgumentType.word())
                    .then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                            .executes(NpcCommands::spawn)))))
            .then(Commands.literal("list").executes(NpcCommands::list))
            .then(bots("dismiss", c -> {
                List<BotRecord> bots = resolve(c, false);
                for (BotRecord r : bots) BotManager.get().dismiss(r);
                return reply(c, Component.translatable("autisnautics_npc.cmd.dismissed", bots.size()));
            }))
            .then(bots("info", NpcCommands::info))
            .then(bots("inventory", c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                BotRecord r = resolve(c, true).get(0);
                if (r.entity == null) throw NO_BOT.create();
                r.entity.openInventoryFor(p);
                return 1;
            }))
            .then(bots("follow", c -> order(c, b -> Order.follow())))
            .then(bots("stay", c -> order(c, b -> Order.stay(Ships.nativeBlock(b)))))
            .then(bots("come", c -> {
                BlockPos here = here(c);
                return order(c, b -> Order.goTo(here));
            }))
            .then(Commands.literal("goto").then(botArg().then(Commands.argument("pos", BlockPosArgument.blockPos())
                .executes(c -> {
                    BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                    return order(c, b -> Order.goTo(pos));
                }))))
            .then(Commands.literal("guard").then(botArg()
                .executes(c -> {
                    BlockPos here = here(c);
                    return order(c, b -> Order.guard(here, 8));
                })
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                    .executes(c -> {
                        BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                        return order(c, b -> Order.guard(pos, 8));
                    })
                    .then(Commands.argument("radius", IntegerArgumentType.integer(1, 64))
                        .executes(c -> {
                            BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                            int r = IntegerArgumentType.getInteger(c, "radius");
                            return order(c, b -> Order.guard(pos, r));
                        })))))
            .then(Commands.literal("attack").then(botArg().then(Commands.argument("target", EntityArgument.entity())
                .executes(c -> {
                    Entity e = EntityArgument.getEntity(c, "target");
                    if (!(e instanceof LivingEntity)) throw NOT_LIVING.create();
                    return order(c, b -> Order.attack(e.getUUID(), b.record.order));
                }))))
            .then(Commands.literal("gather").then(botArg()
                .then(Commands.literal("tag").then(gatherArgs("tag", true)))
                .then(gatherArgs("block", false))))
            .then(Commands.literal("craft").then(botArg().then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .executes(c -> craft(c, 1))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 2304))
                    .executes(c -> craft(c, IntegerArgumentType.getInteger(c, "count")))))))
            .then(haul("deposit", Order::deposit))
            .then(haul("withdraw", Order::withdraw))
            .then(items("equip", (b, which) -> {
                List<ItemStack> on = Wearables.equip(b, which != null ? which : s -> true);
                return Component.translatable(on.isEmpty() ? "autisnautics_npc.cmd.equip_none" : "autisnautics_npc.cmd.equipped", b.getName(), names(on));
            }))
            .then(items("unequip", (b, which) -> {
                List<ItemStack> off = Wearables.unequip(b, which != null ? which : s -> true);
                return Component.translatable(off.isEmpty() ? "autisnautics_npc.cmd.unequip_none" : "autisnautics_npc.cmd.unequipped", b.getName(), names(off));
            }))
            .then(items("stow", (b, which) -> Packs.has(b)
                ? Component.translatable("autisnautics_npc.cmd.stowed", b.getName(), Packs.stow(b, which != null ? which : Packs.goods(b)))
                : Component.translatable("autisnautics_npc.cmd.no_pack", b.getName())))
            .then(items("unstow", (b, which) -> Packs.has(b)
                ? Component.translatable("autisnautics_npc.cmd.unstowed", b.getName(), Packs.fetch(b, which != null ? which : s -> true, Integer.MAX_VALUE))
                : Component.translatable("autisnautics_npc.cmd.no_pack", b.getName())))
            .then(Commands.literal("party")
                .then(Commands.literal("create").then(botArg()
                    .executes(c -> party(c, (p, bots) -> p.create(bots, null)))
                    .then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(c -> party(c, (p, bots) -> p.create(bots, StringArgumentType.getString(c, "name")))))))
                .then(Commands.literal("invite").then(botArg().then(Commands.argument("player", EntityArgument.player())
                    .executes(c -> {
                        ServerPlayer guest = EntityArgument.getPlayer(c, "player");
                        return party(c, (p, bots) -> p.invite(bots.get(0), guest));
                    }))))
                .then(bots("join", c -> party(c, (p, bots) -> each(bots, b -> p.join(b, BotManager.get().onlineOwner(b.record))))))
                .then(bots("leave", c -> party(c, (p, bots) -> each(bots, p::leave))))
                .then(bots("info", c -> party(c, (p, bots) -> each(bots, b -> {
                    Component in = p.describe(b.record);
                    return in != null ? in : Component.translatable("autisnautics_npc.party.none", b.getName());
                })))))
            .then(Commands.literal("stats").requires(s -> s.hasPermission(2))
                .executes(c -> {
                    for (String line : BotManager.get().stats()) c.getSource().sendSuccess(() -> Component.literal(line), false);
                    return 1;
                })
                .then(Commands.literal("json").executes(c -> {
                    c.getSource().sendSuccess(() -> Component.literal(BotManager.get().statsJson()), false);
                    return 1;
                })))
            .then(Commands.literal("recipes").requires(s -> s.hasPermission(2)).executes(c -> {
                CommandSourceStack src = c.getSource();
                BotManager.get().crafting.stats(src.getServer()).thenAccept(s -> src.getServer().execute(() -> src.sendSuccess(() -> Component.literal(s), false)));
                return 1;
            })));
    }

    private static final SuggestionProvider<CommandSourceStack> ITEM_IDS = (ctx, b) ->
        SharedSuggestionProvider.suggestResource(BuiltInRegistries.ITEM.keySet(), b);

    private static int craft(CommandContext<CommandSourceStack> c, int count) throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(c, "item");
        if (!BuiltInRegistries.ITEM.containsKey(id)) throw BAD_ITEM.create();
        return order(c, b -> Order.craft(id.toString(), count, Ships.nativeBlock(b), NpcConfig.CRAFT_SEARCH_RADIUS.get(), b.record.order.standing()));
    }

    private interface Haul {
        Order make(BlockPos pos, String item, int count, Order resume);
    }

    /** name bot pos [item [count]] */
    private static ArgumentBuilder<CommandSourceStack, ?> haul(String name, Haul make) {
        return Commands.literal(name).then(botArg().then(Commands.argument("pos", BlockPosArgument.blockPos())
            .executes(c -> {
                BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                return order(c, b -> make.make(pos, null, 0, b.record.order.standing()));
            })
            .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .executes(c -> haul(c, make, 0))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000))
                    .executes(c -> haul(c, make, IntegerArgumentType.getInteger(c, "count")))))));
    }

    private static int haul(CommandContext<CommandSourceStack> c, Haul make, int count) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
        ResourceLocation id = ResourceLocationArgument.getId(c, "item");
        if (!BuiltInRegistries.ITEM.containsKey(id)) throw BAD_ITEM.create();
        return order(c, b -> make.make(pos, id.toString(), count, b.record.order.standing()));
    }

    private interface OnItems {
        Component run(BotPlayer bot, @Nullable Predicate<ItemStack> which);
    }

    /** name bot [item]: something done at once with the bot's things. */
    private static ArgumentBuilder<CommandSourceStack, ?> items(String name, OnItems run) {
        return Commands.literal(name).then(botArg()
            .executes(c -> items(c, run, null))
            .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .executes(c -> {
                    ResourceLocation id = ResourceLocationArgument.getId(c, "item");
                    if (!BuiltInRegistries.ITEM.containsKey(id)) throw BAD_ITEM.create();
                    Item item = BuiltInRegistries.ITEM.get(id);
                    return items(c, run, s -> s.is(item));
                })));
    }

    /** @param which null if no item was named */
    private static int items(CommandContext<CommandSourceStack> c, OnItems run, @Nullable Predicate<ItemStack> which) throws CommandSyntaxException {
        int n = 0;
        for (BotRecord r : resolve(c, false)) {
            if (r.entity == null || !r.entity.isAlive()) continue;
            Component msg = run.run(r.entity, which);
            c.getSource().sendSuccess(() -> msg, false);
            n++;
        }
        if (n == 0) throw NO_BOT.create();
        return n;
    }

    private interface OnParty {
        Component run(Teams.Parties parties, List<BotPlayer> bots);
    }

    /** Something a bot does in a party of the team mod. */
    private static int party(CommandContext<CommandSourceStack> c, OnParty run) throws CommandSyntaxException {
        if (Teams.parties() == null) return reply(c, Component.translatable("autisnautics_npc.party.no_mod"));
        List<BotPlayer> awake = resolve(c, false).stream().map(r -> r.entity).filter(b -> b != null && b.isAlive()).toList();
        if (awake.isEmpty()) throw NO_BOT.create();
        return reply(c, run.run(Teams.parties(), awake));
    }

    private static Component each(List<BotPlayer> bots, Function<BotPlayer, Component> f) {
        return ComponentUtils.formatList(bots.stream().map(f).distinct().toList(), Component.literal("\n"), Function.identity());
    }

    private static Component names(List<ItemStack> stacks) {
        return Component.literal(String.join(", ", stacks.stream().map(s -> s.getHoverName().getString()).toList()));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> gatherArgs(String arg, boolean tag) {
        var a = Commands.argument(arg, ResourceLocationArgument.id());
        if (!tag) a.suggests(BLOCK_IDS);
        else a.suggests((c, b) -> SharedSuggestionProvider.suggestResource(BuiltInRegistries.BLOCK.getTagNames().map(t -> t.location()), b));
        return a.executes(c -> gather(c, arg, tag, 24, 0))
            .then(Commands.argument("radius", IntegerArgumentType.integer(1, 64))
                .executes(c -> gather(c, arg, tag, IntegerArgumentType.getInteger(c, "radius"), 0))
                .then(Commands.argument("count", IntegerArgumentType.integer(0, 100000))
                    .executes(c -> gather(c, arg, tag, IntegerArgumentType.getInteger(c, "radius"), IntegerArgumentType.getInteger(c, "count")))));
    }

    /** Where the command's source stands; on a ship, the spot on the ship. */
    private static BlockPos here(CommandContext<CommandSourceStack> c) {
        Entity e = c.getSource().getEntity();
        return e != null && e.position().equals(c.getSource().getPosition()) ? Ships.nativeBlock(e) : BlockPos.containing(c.getSource().getPosition());
    }

    private static int gather(CommandContext<CommandSourceStack> c, String arg, boolean tag, int radius, int count) throws CommandSyntaxException {
        String spec = (tag ? "#" : "") + ResourceLocationArgument.getId(c, arg);
        if (Gatherer.parse(spec) == null) throw BAD_BLOCK.create();
        return order(c, b -> Order.gather(spec, Ships.nativeBlock(b), radius, count));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> botArg() {
        return Commands.argument("bot", StringArgumentType.word()).suggests(BOT_NAMES);
    }

    private interface Run {
        int run(CommandContext<CommandSourceStack> c) throws CommandSyntaxException;
    }

    private static ArgumentBuilder<CommandSourceStack, ?> bots(String literal, Run run) {
        return Commands.literal(literal).then(botArg().executes(run::run));
    }

    /** Bots named by the "bot" argument that the source may command. */
    private static List<BotRecord> resolve(CommandContext<CommandSourceStack> c, boolean single) throws CommandSyntaxException {
        BotManager m = BotManager.get();
        String name = StringArgumentType.getString(c, "bot");
        ServerPlayer p = c.getSource().getPlayer();
        boolean op = c.getSource().hasPermission(2);
        List<BotRecord> out = new ArrayList<>();
        if (name.equalsIgnoreCase("all") && !single) {
            if (p != null) out.addAll(m.botsOf(p.getUUID()));
        } else {
            BotRecord r = m.byName(name);
            if (r != null && (op || p != null && r.owner.equals(p.getUUID()))) out.add(r);
        }
        if (out.isEmpty()) throw NO_BOT.create();
        return out;
    }

    private static int order(CommandContext<CommandSourceStack> c, Function<BotPlayer, Order> make) throws CommandSyntaxException {
        int n = 0;
        Order last = null;
        for (BotRecord r : resolve(c, false)) {
            if (r.entity == null) continue; // asleep: comes back with its old order
            last = make.apply(r.entity);
            r.entity.brain.accept(last);
            n++;
        }
        if (n == 0) throw NO_BOT.create();
        Order shown = last;
        int count = n;
        c.getSource().sendSuccess(() -> Component.translatable("autisnautics_npc.cmd.ordered", count, shown.describe()), false);
        return n;
    }

    private static int hire(CommandContext<CommandSourceStack> c, String skin, boolean alwaysActive) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        String name = StringArgumentType.getString(c, "name");
        Component err = BotManager.get().validateNewName(name);
        if (err != null) {
            c.getSource().sendFailure(err);
            return 0;
        }
        BotManager.get().hire(p.getUUID(), p.getGameProfile().getName(), name, p.serverLevel(), p.position(), skin, alwaysActive);
        return reply(c, Component.translatable("autisnautics_npc.msg.hired", name));
    }

    private static int spawn(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        String ownerName = StringArgumentType.getString(c, "owner");
        String name = StringArgumentType.getString(c, "name");
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
        Component err = BotManager.get().validateNewName(name);
        if (err != null) {
            c.getSource().sendFailure(err);
            return 0;
        }
        var server = c.getSource().getServer();
        ServerPlayer online = server.getPlayerList().getPlayerByName(ownerName);
        java.util.UUID owner = online != null ? online.getUUID()
            : server.usesAuthentication() && server.getProfileCache() != null && server.getProfileCache().get(ownerName).isPresent()
                ? server.getProfileCache().get(ownerName).get().getId()
                : net.minecraft.core.UUIDUtil.createOfflinePlayerUUID(ownerName);
        // the owner may be offline, so keep the bot awake: this is for admins and headless tests
        BotManager.get().hire(owner, ownerName, name, c.getSource().getLevel(), net.minecraft.world.phys.Vec3.atBottomCenterOf(pos), null, true);
        return reply(c, Component.translatable("autisnautics_npc.msg.hired", name));
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        BotManager m = BotManager.get();
        ServerPlayer p = c.getSource().getPlayer();
        boolean op = c.getSource().hasPermission(2);
        int n = 0;
        for (BotRecord r : m.registry.all()) {
            if (!op && (p == null || !r.owner.equals(p.getUUID()))) continue;
            n++;
            c.getSource().sendSuccess(() -> describe(r), false);
        }
        if (n == 0) c.getSource().sendSuccess(() -> Component.translatable("autisnautics_npc.cmd.none"), false);
        return n;
    }

    private static int info(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        for (BotRecord r : resolve(c, false)) c.getSource().sendSuccess(() -> describe(r), false);
        return 1;
    }

    private static Component describe(BotRecord r) {
        BotPlayer b = r.entity;
        String where = b != null
            ? String.format("%s %d %d %d, %.0f hp, food %d", b.level().dimension().location(), b.getBlockX(), b.getBlockY(), b.getBlockZ(), b.getHealth(), b.getFoodData().getFoodLevel())
            : r.dimension.location() + " " + r.lastPos.toShortString();
        return Component.literal(r.name).withStyle(ChatFormatting.AQUA)
            .append(Component.literal(" (" + r.ownerName + ") ").withStyle(ChatFormatting.GRAY))
            .append(Component.translatable(b != null ? "autisnautics_npc.cmd.awake" : "autisnautics_npc.cmd.asleep"))
            .append(" " + where + " — ")
            .append(r.order.describe());
    }

    private static int reply(CommandContext<CommandSourceStack> c, Component msg) {
        c.getSource().sendSuccess(() -> msg, false);
        return 1;
    }
}
