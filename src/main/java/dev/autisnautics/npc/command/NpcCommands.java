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
import dev.autisnautics.npc.llm.AskOrder;
import dev.autisnautics.npc.llm.LlmService;
import dev.autisnautics.npc.status.NpcStatusSync;
import dev.autisnautics.npc.ai.Gatherer;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.sort.SortContainers;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.PatchouliGuide;
import dev.autisnautics.npc.ai.Formation;
import dev.autisnautics.npc.ai.Formations;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.compat.Wearables;
import dev.autisnautics.npc.compat.LandClaims;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.ChatFormatting;
import dev.autisnautics.npc.item.HireContractItem;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import dev.autisnautics.npc.build.CreateSchematic;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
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

    private static final SimpleCommandExceptionType BROAD_PATTERN = new SimpleCommandExceptionType(
            Component.translatable("autisnautics_npc.cmd.broad_pattern", Gatherer.MAX_PATTERN_BLOCKS));

    private static final SimpleCommandExceptionType BAD_ITEM = new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.bad_item"));

    private NpcCommands() {}

    private static final SuggestionProvider<CommandSourceStack> BOT_NAMES = (ctx, b) -> {
        BotManager m = BotManager.getOrNull();
        if (m == null) return b.buildFuture();
        ServerPlayer p = ctx.getSource().getPlayer();
        boolean op = p == null && ctx.getSource().hasPermission(2);
        Stream<String> names = m.registry.all().stream().filter(r -> op || p != null && r.owner.equals(p.getUUID())).map(r -> r.name);
        Stream<String> groups = p == null ? Stream.empty() : m.botsOf(p.getUUID()).stream()
            .map(r -> r.group).filter(g -> g != 0).distinct().map(g -> "g" + g);
        return SharedSuggestionProvider.suggest(Stream.concat(Stream.of("all"), Stream.concat(groups, names)), b);
    };

    private static final SuggestionProvider<CommandSourceStack> BLOCK_IDS = (ctx, b) ->
        SharedSuggestionProvider.suggestResource(BuiltInRegistries.BLOCK.keySet(), b);

    private static volatile List<String> blockPatterns;

    // Suggestions are answered on the server thread for each keystroke, so the list is built once; the block
    // registry is frozen before anyone can type a command.
    private static final SuggestionProvider<CommandSourceStack> BLOCK_PATTERNS = (ctx, b) -> {
        var patterns = blockPatterns;
        if (patterns == null) blockPatterns = patterns = PatternSuggestions.of(BuiltInRegistries.BLOCK.stream()
            .filter(block -> !block.defaultBlockState().isAir())
            .map(block -> BuiltInRegistries.BLOCK.getKey(block).getNamespace()), Gatherer.MAX_PATTERN_BLOCKS);
        return SharedSuggestionProvider.suggest(patterns, b);
    };

    private static final SuggestionProvider<CommandSourceStack> RECEIVER_NAMES = (ctx, b) -> {
        BotManager m = BotManager.getOrNull();
        if (m == null) return b.buildFuture();
        ServerPlayer p = ctx.getSource().getPlayer();
        boolean op = p == null && ctx.getSource().hasPermission(2);
        Stream<String> bots = m.registry.all().stream().filter(r -> op || p != null && r.owner.equals(p.getUUID())).map(r -> r.name);
        Stream<String> players = ctx.getSource().getServer().getPlayerList().getPlayers().stream()
            .filter(pl -> !(pl instanceof BotPlayer)).map(pl -> pl.getName().getString());
        return SharedSuggestionProvider.suggest(Stream.concat(bots, players), b);
    };

    public static void register(CommandDispatcher<CommandSourceStack> d, CommandBuildContext build) {
        d.register(Commands.literal("npc").then(LlmCommands.tree())
            .then(Commands.literal("sort")
                .executes(c -> sort(c, null))
                .then(Commands.literal("status")
                    .executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        var reg = dev.autisnautics.npc.sort.SortRegistry.get(p.serverLevel());
                        return reply(c, Component.literal("[NPC Sort] " + reg.countForOwner(p.getUUID()) + " configured containers."));
                    }))
                .then(Commands.literal("role")
                    .then(Commands.argument("role", StringArgumentType.word())
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                            .executes(c -> {
                                ServerPlayer p = c.getSource().getPlayerOrException();
                                BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                                var role = dev.autisnautics.npc.sort.SortFilter.Role.byName(StringArgumentType.getString(c, "role"));
                                Component denied = SortContainers.deny(p, pos);
                                if (denied != null) return reply(c, denied);
                                var existing = SortContainers.entry(p.serverLevel(), pos);
                                var rules = existing == null ? List.<String>of() : existing.rules().stream().map(dev.autisnautics.npc.sort.SortFilter.Rule::raw).toList();
                                boolean smart = existing == null || existing.smartMatch();
                                if (!SortContainers.put(p, pos, role, rules, smart))
                                    return reply(c, Component.literal("[NPC Sort] Container limit reached."));
                                return reply(c, Component.literal("[NPC Sort] Set " + role.label + " at " + pos.toShortString()));
                            }))))
                .then(Commands.literal("clear")
                    .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                            var reg = dev.autisnautics.npc.sort.SortRegistry.get(p.serverLevel());
                            String dim = p.serverLevel().dimension().location().toString();
                            var halves = SortContainers.halves(p.serverLevel(), pos);
                            for (BlockPos half : halves) {
                                var existing = reg.get(dim, half);
                                if (existing != null && !existing.owner().equals(p.getUUID()) && !p.hasPermissions(2))
                                    return reply(c, Component.literal("[NPC Sort] Not your container."));
                            }
                            for (BlockPos half : halves) reg.remove(dim, half);
                            return reply(c, Component.literal("[NPC Sort] Cleared " + pos.toShortString()));
                        })))
                .then(botArg().executes(c -> sort(c, resolve(c, false)))))
            .then(Commands.literal("haltSettlement").requires(source->source.hasPermission(2))
                .executes(c->reply(c,Component.literal(BotManager.get().registry.director.pause()))))
            .then(Commands.literal("settlement").then(Commands.argument("request",StringArgumentType.greedyString()).executes(c->
                reply(c,Component.literal(BotManager.get().registry.director.command(c.getSource().getPlayerOrException(),StringArgumentType.getString(c,"request")))))))
            .then(Commands.literal("storage").then(Commands.literal("marked-only")
                .executes(c->markedOnly(c,null))
                .then(Commands.literal("on").executes(c->markedOnly(c,true)))
                .then(Commands.literal("off").executes(c->markedOnly(c,false)))))
            .then(Commands.literal("claim").then(Commands.literal("npcs")
                .executes(c->claimNpcs(c,null))
                .then(Commands.literal("block").executes(c->claimNpcs(c,true)))
                .then(Commands.literal("allow").executes(c->claimNpcs(c,false)))))
            .then(Commands.literal("protect")
                .then(Commands.literal("list").executes(c->reply(c,Component.literal(BotManager.get().registry.zones.describe(c.getSource().getPlayerOrException())))))
                .then(Commands.literal("remove")
                    .executes(c->reply(c,Component.literal(BotManager.get().registry.zones.edit(c.getSource().getPlayerOrException(),here(c),null))))
                    .then(Commands.argument("inside",BlockPosArgument.blockPos()).executes(c->reply(c,Component.literal(
                        BotManager.get().registry.zones.edit(c.getSource().getPlayerOrException(),BlockPosArgument.getBlockPos(c,"inside"),null))))))
                .then(Commands.argument("radius",IntegerArgumentType.integer(1,512)).executes(c->{
                    int r=IntegerArgumentType.getInteger(c,"radius");
                    var p=here(c);
                    return reply(c,Component.literal(BotManager.get().registry.zones.edit(c.getSource().getPlayerOrException(),p.offset(-r,-r,-r),p.offset(r,r,r))));
                })))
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
            .then(Commands.literal("speak").requires(s -> s.hasPermission(2)).then(botArg()
                .then(Commands.argument("line", StringArgumentType.greedyString()).executes(c -> {
                    BotRecord r = resolve(c, true).getFirst();
                    if (r.entity == null || !r.entity.isAlive()) throw NO_BOT.create();
                    r.entity.brain.say(Component.literal(StringArgumentType.getString(c, "line")));
                    return 1;
                }))))
            .then(SkinCommands.skin())
            .then(TodoCommands.command())
            .then(Commands.literal("list").executes(NpcCommands::list))
            .then(Commands.literal("guide").executes(NpcCommands::guide))
            .then(Commands.literal("group").then(botArg()
                .then(Commands.argument("group", IntegerArgumentType.integer(0, 9)).executes(c -> group(c, IntegerArgumentType.getInteger(c, "group"))))))
            .then(Commands.literal("xray").requires(s -> s.hasPermission(2))
                .executes(c -> reply(c, Component.literal("mineUnseenOre (xray): " + (NpcConfig.MINE_UNSEEN_ORE.get() ? "on" : "off"))))
                .then(Commands.argument("enabled", BoolArgumentType.bool())
                    .executes(c -> {
                        boolean enabled = BoolArgumentType.getBool(c, "enabled");
                        NpcConfig.MINE_UNSEEN_ORE.set(enabled);
                        NpcConfig.MINE_UNSEEN_ORE.save();
                        return reply(c, Component.literal("mineUnseenOre (xray): " + (enabled ? "on" : "off")));
                    })))
            .then(Commands.literal("limit").requires(s -> s.hasPermission(2))
                .then(Commands.literal("all")
                    .then(Commands.argument("max", IntegerArgumentType.integer(0, 256))
                        .executes(c -> setGlobalLimit(c, IntegerArgumentType.getInteger(c, "max")))))
                .then(Commands.literal("get")
                    .executes(c -> getLimit(c, null))
                    .then(Commands.argument("player", EntityArgument.player())
                        .executes(c -> getLimit(c, EntityArgument.getPlayer(c, "player")))))
                .then(Commands.argument("player", EntityArgument.player())
                    .then(Commands.argument("max", IntegerArgumentType.integer(0, 256))
                        .executes(c -> setPlayerLimit(c, EntityArgument.getPlayer(c, "player"), IntegerArgumentType.getInteger(c, "max"))))))
            .then(Commands.literal("dismiss")
                .then(botArg()
                    .executes(c -> {
                        List<BotRecord> bots = resolve(c, false);
                        String target = StringArgumentType.getString(c, "bot");
                        return reply(c, Component.translatable("autisnautics_npc.cmd.dismiss_confirm", bots.size(), target));
                    })
                    .then(Commands.literal("confirm").executes(c -> {
                        List<BotRecord> bots = resolve(c, false);
                        BotManager m = BotManager.get();
                        for (BotRecord r : bots) {
                            ServerPlayer owner = m.server.getPlayerList().getPlayer(r.owner);
                            if (owner != null) {
                                net.minecraft.world.item.ItemStack filled = HireContractItem.createFilled(m.packageBot(r));
                                if (!owner.getInventory().add(filled)) owner.drop(filled, false);
                            } else if (r.entity != null) {
                                net.minecraft.world.level.Level lvl = r.entity.level();
                                net.minecraft.world.phys.Vec3 pos = r.entity.position();
                                net.minecraft.world.item.ItemStack filled = HireContractItem.createFilled(m.packageBot(r));
                                lvl.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(lvl, pos.x, pos.y, pos.z, filled));
                            } else {
                                m.dismiss(r);
                            }
                        }
                        return reply(c, Component.translatable("autisnautics_npc.cmd.dismissed", bots.size()));
                    }))))
            .then(Commands.literal("tp").then(Commands.argument("bot",StringArgumentType.word())
                .suggests((ctx,b)->{
                    var player=ctx.getSource().getPlayerOrException();
                    return SharedSuggestionProvider.suggest(BotManager.get().botsOf(player.getUUID()).stream().map(r->r.name),b);
                }).executes(c->{
                    var player=c.getSource().getPlayerOrException();
                    var record=resolve(c,true).getFirst();
                    if(!record.isOwner(player)) throw NO_BOT.create();
                    return recall(c,List.of(record));
                })))
            .then(Commands.literal("recall")
                .executes(c -> {
                    ServerPlayer caller = c.getSource().getPlayerOrException();
                    List<BotRecord> bots = BotManager.get().registry.all().stream().filter(r -> r.isOwner(caller)).toList();
                    if (bots.isEmpty()) throw NO_BOT.create();
                    return reply(c, Component.translatable("autisnautics_npc.cmd.recall_confirm", bots.size(), "all", "all"));
                })
                .then(botArg()
                    .executes(c -> {
                        List<BotRecord> bots = resolve(c, false);
                        String target = StringArgumentType.getString(c, "bot");
                        return reply(c, Component.translatable("autisnautics_npc.cmd.recall_confirm", bots.size(), target, target));
                    })
                    .then(Commands.literal("confirm").executes(c -> {
                        return recall(c,resolve(c,false));
                    }))))
            .then(bots("info", NpcCommands::info))
            .then(Commands.literal("debug")
                .then(Commands.literal("all").executes(c -> debug(c, true)))
                .then(Commands.literal("off").executes(c -> debug(c, false))))
            .then(bots("inventory", c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                BotRecord r = resolve(c, true).get(0);
                if (r.entity == null) throw NO_BOT.create();
                r.entity.openInventoryFor(p);
                return 1;
            }))
            .then(Commands.literal("mode").then(botArg()
                .then(Commands.literal("personal").executes(c -> {
                    var player=c.getSource().getPlayerOrException();
                    if(!dev.autisnautics.npc.network.Personal.supported(player)) return reply(c,Component.literal("Install the matching NPC client."));
                    var r=resolve(c,true).get(0);
                    if(!r.isOwner(player)) return reply(c,Component.literal("Not your NPC."));
                    BotManager.get().resetConversation(r);
                    r.personal=true;
                    r.llmMode=true;
                    return reply(c,Component.literal("Personal AI selected. Configure it with F8."));
                }))
                .then(Commands.literal("script").executes(c -> mode(c, false)))
                .then(Commands.literal("llm").executes(c -> mode(c, true)))))
            .then(Commands.literal("tts").then(botArg()
                .then(Commands.literal("on").executes(c -> tts(c, true)))
                .then(Commands.literal("off").executes(c -> tts(c, false)))))
            .then(Commands.literal("skill").then(botArg().then(Commands.argument("operation",StringArgumentType.greedyString()).executes(c -> {
                var r=resolve(c,true).get(0);
                if(r.entity==null) throw NO_BOT.create();
                return reply(c,Component.literal(r.entity.brain.behavior.command(c.getSource().getPlayerOrException(),
                    StringArgumentType.getString(c,"operation"))));
            }))))
            .then(Commands.literal("teamask").then(botArg()
                .then(Commands.argument("text", StringArgumentType.string()).executes(c -> teamAsk(c,null))
                    .then(Commands.literal("deliver").then(Commands.argument("destination",BlockPosArgument.blockPos())
                        .executes(c -> teamAsk(c,deliveryTarget(c))))))))
            .then(Commands.literal("ask").then(botArg()
                .then(Commands.argument("text", StringArgumentType.greedyString()).executes(NpcCommands::ask))))
            .then(bots("forget", NpcCommands::forget))
            .then(Commands.literal("give").then(botArg()
                .then(Commands.argument("to", StringArgumentType.word()).suggests(RECEIVER_NAMES)
                    .then(Commands.argument("item", ResourceLocationArgument.id())
                        .executes(c -> give(c, 0))
                        .then(Commands.argument("count", IntegerArgumentType.integer(0, 2304)).executes(c -> give(c, IntegerArgumentType.getInteger(c, "count"))))))))
            .then(bots("follow", c -> order(c, r -> Order.follow())))
            .then(bots("stay", c -> order(c, r -> Order.stay(r.entity != null ? Ships.nativeBlock(r.entity) : r.lastPos))))
            .then(bots("stand", c -> order(c, r -> Order.follow())))
            .then(Commands.literal("sit").then(botArg()
                .executes(c -> order(c, r -> Order.sit(null)))
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                    .executes(c -> {
                        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                        if (!net.minecraft.world.level.Level.isInSpawnableBounds(pos)) throw BlockPosArgument.ERROR_OUT_OF_WORLD.create();
                        return order(c, b -> Order.sit(pos));
                    }))))
            .then(bots("come", c -> {
                BlockPos here = here(c);
                return order(c, b -> Order.goTo(here));
            }))
            .then(formation())
            .then(build())
            .then(Commands.literal("schematic").then(botArg()
                .executes(c -> schematic(c,null))
                .then(Commands.argument("source",BlockPosArgument.blockPos())
                    .executes(c -> schematic(c,BlockPosArgument.getLoadedBlockPos(c,"source"))))))
            .then(Commands.literal("goto").then(botArg().then(Commands.argument("pos", BlockPosArgument.blockPos())
                .executes(c -> {
                    BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                    if (!net.minecraft.world.level.Level.isInSpawnableBounds(pos)) throw BlockPosArgument.ERROR_OUT_OF_WORLD.create();
                    return order(c, b -> Order.goTo(pos));
                }))))
            .then(Commands.literal("guard").then(botArg()
                .executes(c -> {
                    BlockPos here = here(c);
                    return order(c, b -> Order.guard(here, 8));
                })
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                    .executes(c -> {
                        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                        if (!net.minecraft.world.level.Level.isInSpawnableBounds(pos)) throw BlockPosArgument.ERROR_OUT_OF_WORLD.create();
                        return order(c, b -> Order.guard(pos, 8));
                    })
                    .then(Commands.argument("radius", IntegerArgumentType.integer(1, 64))
                        .executes(c -> {
                            BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
                            if (!net.minecraft.world.level.Level.isInSpawnableBounds(pos)) throw BlockPosArgument.ERROR_OUT_OF_WORLD.create();
                            int r = IntegerArgumentType.getInteger(c, "radius");
                            return order(c, b -> Order.guard(pos, r));
                        })))))
            .then(Commands.literal("attack").then(botArg().then(Commands.argument("target", EntityArgument.entity())
                .executes(c -> {
                    Entity e = EntityArgument.getEntity(c, "target");
                    if (!(e instanceof LivingEntity)) throw NOT_LIVING.create();
                    return order(c, r -> Order.attack(e.getUUID(), r.order));
                }))))
            .then(Commands.literal("gather").then(botArg()
                .then(Commands.literal("wildcard").then(Commands.argument("pattern",StringArgumentType.greedyString()).suggests(BLOCK_PATTERNS).executes(NpcCommands::wildcard)))
                .then(Commands.literal("tag").then(gatherArgs("tag", true)))
                .then(gatherArgs("block", false))))
            .then(trade(false)).then(trade(true)).then(bank(false)).then(bank(true))
            .then(acquisition("craft"))
            .then(acquisition("bake"))
            .then(acquisition("harvest"))
            .then(Commands.literal("fish").then(botArg()
                .then(Commands.argument("count", IntegerArgumentType.integer(1,64)).executes(c ->
                    order(c, r -> Order.fish(r.entity == null ? r.lastPos : Ships.nativeBlock(r.entity),
                        IntegerArgumentType.getInteger(c,"count"), r.order.standing()))))))
            .then(Commands.literal("breed").then(botArg()
                .then(Commands.argument("species", ResourceLocationArgument.id())
                    .suggests((c,b) -> SharedSuggestionProvider.suggestResource(BuiltInRegistries.ENTITY_TYPE.keySet(),b))
                    .executes(c -> order(c, r -> Order.breed(ResourceLocationArgument.getId(c,"species").toString(),
                        r.entity != null ? Ships.nativeBlock(r.entity) : r.lastPos, r.order.standing()))))))
            .then(acquisition("acquire"))
            .then(acquisition("teamacquire"))
            .then(storageRules(build, false))
            .then(storageRules(build, true))
            .then(Commands.literal("recover").then(botArg().executes(c ->
                items(c, (bot, unused) -> Component.literal(bot.record.name + " " +
                    dev.autisnautics.npc.compat.Recovery.collect(bot)), null))))
            .then(Commands.literal("mefluid").then(botArg()
                .then(Commands.argument("fluid", ResourceLocationArgument.id())
                    .then(Commands.argument("amount", IntegerArgumentType.integer(1, 1000000))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                            var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                            var id = ResourceLocationArgument.getId(c, "fluid");
                            var fluid = BuiltInRegistries.FLUID.get(id);
                            if (fluid == net.minecraft.world.level.material.Fluids.EMPTY || !fluid.defaultFluidState().isSource())
                                throw new SimpleCommandExceptionType(Component.literal("Choose a registered source fluid.")).create();
                            int amount = IntegerArgumentType.getInteger(c,"amount");
                            return order(c, b -> Order.fluidJob(pos, id.toString(), amount, b.order.standing()));
                        }))))))
            .then(Commands.literal("autowaystones").then(botArg()
                .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(c -> {
                    var bot = resolve(c, true).getFirst();
                    bot.autoWaystones = BoolArgumentType.getBool(c, "enabled");
                    return reply(c, Component.literal(bot.name + (bot.autoWaystones
                        ? " may use activated waystones and spend XP on trips." : " will travel without automatic waystone use.")));
                }))))
            .then(Commands.literal("waystone").then(botArg()
                .then(Commands.argument("source", BlockPosArgument.blockPos())
                    .executes(c -> waystone(c, null))
                    .then(Commands.argument("destination", BlockPosArgument.blockPos())
                        .executes(c -> waystone(c, BlockPosArgument.getBlockPos(c, "destination")))))))
            .then(Commands.literal("installpattern").then(botArg()
                .then(Commands.argument("recipe", ResourceLocationArgument.id())
                    .then(Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                        var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                        String recipe = ResourceLocationArgument.getId(c, "recipe").toString();
                        return order(c, b -> Order.installPattern(pos, recipe, b.order.standing()));
                    }).then(Commands.literal("via").then(Commands.argument("terminal",BlockPosArgument.blockPos())
                        .then(Commands.argument("side",StringArgumentType.word()).executes(c -> {
                            var provider=BlockPosArgument.getBlockPos(c,"pos");
                            var terminal=BlockPosArgument.getLoadedBlockPos(c,"terminal");
                            var side=net.minecraft.core.Direction.byName(StringArgumentType.getString(c,"side"));
                            var face=dev.autisnautics.npc.ai.CableFace.find(c.getSource().getLevel(),terminal,side,true);
                            if (face==null) throw new SimpleCommandExceptionType(Component.literal("Choose a Pattern Access Terminal face.")).create();
                            String recipe=ResourceLocationArgument.getId(c,"recipe").toString();
                            return order(c,b -> Order.installVia(terminal,face,provider,recipe,b.order.standing()));
                        }))))))))
            .then(Commands.literal("encode").then(botArg()
                .then(Commands.argument("recipe", ResourceLocationArgument.id())
                    .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .then(Commands.argument("side", StringArgumentType.word()).executes(c -> {
                            var pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                            var side = net.minecraft.core.Direction.byName(StringArgumentType.getString(c, "side"));
                            var face = dev.autisnautics.npc.ai.CableFace.find(c.getSource().getLevel(), pos, side);
                            if (face == null || !face.part().equals("ae2:pattern_encoding_terminal"))
                                throw new SimpleCommandExceptionType(Component.literal("Choose a Pattern Encoding Terminal face.")).create();
                            String recipe = ResourceLocationArgument.getId(c, "recipe").toString();
                            return order(c, b -> Order.encode(pos, recipe, face, b.order.standing()));
                        }))))))
            .then(meBuckets("mefill",false))
            .then(meBuckets("meempty",true))
            .then(handheld(build, "enderput", true))
            .then(handheld(build, "endertake", false))
            .then(handheld(build, "meput", true))
            .then(handheld(build, "metake", false))
            .then(Commands.literal("mecraft").then(botArg().then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000))
                    .executes(c -> meCraft(c, null))
                    .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(c -> meCraft(c, BlockPosArgument.getLoadedBlockPos(c, "pos"))))))))
            .then(haul(build, "deposit", Order::deposit))
            .then(haul(build, "withdraw", Order::withdraw))
            .then(Commands.literal("autoequip").then(botArg().then(Commands.argument("enabled", BoolArgumentType.bool())
                .executes(c -> {
                    var bots = resolve(c, false);
                    boolean enabled = BoolArgumentType.getBool(c, "enabled");
                    for (BotRecord r : bots) r.autoEquip = enabled;
                    c.getSource().sendSuccess(() -> Component.literal("Automatic equipment " + (enabled ? "enabled" : "disabled") + " for " + bots.size() + " bot(s)."), false);
                    return bots.size();
                }))))
            .then(Commands.literal("breaktools").then(botArg().then(Commands.argument("enabled", BoolArgumentType.bool())
                .executes(c -> {
                    var bots = resolve(c, false);
                    boolean enabled = BoolArgumentType.getBool(c, "enabled");
                    for (BotRecord r : bots) r.preserveTools = !enabled;
                    return reply(c, Component.literal(bots.size() + " bot(s) will " + (enabled
                        ? "use tools until they break." : "stop using tools that are about to break.")));
                }))))
            .then(trainer("starter")).then(trainer("buildteam")).then(trainer("specialize"))
            .then(trainer("battle")).then(trainer("tournament")).then(trainer("team"))
            .then(Commands.literal("challenge").then(botArg().executes(c -> {
                var player = c.getSource().getPlayerOrException();
                String result = dev.autisnautics.npc.compat.Trainer.challenge(player, StringArgumentType.getString(c,"bot"));
                c.getSource().sendSuccess(() -> Component.literal(result),false);
                return 1;
            })))
            .then(Commands.literal("acceptbattle").then(botArg().executes(c -> {
                var player = c.getSource().getPlayerOrException();
                String result = dev.autisnautics.npc.compat.Trainer.accept(player, StringArgumentType.getString(c,"bot"));
                c.getSource().sendSuccess(() -> Component.literal(result),false);
                return 1;
            })))
            .then(Commands.literal("train").then(botArg().then(trainerArgs("train")).executes(c ->
                items(c, (bot, unused) -> Component.literal(bot.record.name + " " +
                    bot.brain.training.start(bot)), null))))
            .then(Commands.literal("healparty").then(botArg().executes(c ->
                items(c, (bot, unused) -> Component.literal(bot.record.name + " " +
                    dev.autisnautics.npc.compat.Cobble.heal(bot)), null))))
            .then(Commands.literal("pokemon").then(botArg().executes(c ->
                items(c, (bot, unused) -> Component.literal(bot.record.name + " " +
                    dev.autisnautics.npc.compat.Cobble.roster(bot)), null))))
            .then(Commands.literal("catch").then(botArg()
                .executes(c -> items(c,(b,w) -> Component.literal(b.record.name+" "+dev.autisnautics.npc.compat.Cobble.capture(b,null)),null))
                .then(trainerArgs("catch"))))
            .then(Commands.literal("sigils").then(botArg().executes(c -> items(c,
                (b, unused) -> Component.literal(b.record.name+" "+dev.autisnautics.npc.compat.Sigils.status(b)),null))))
            .then(scrolls())
            .then(items("harnessranged", (b, which) -> Component.literal(b.record.name + " " +
                dev.autisnautics.npc.compat.HarnessRanged.change(b, which, false))))
            .then(items("harnessunload", (b, which) -> Component.literal(b.record.name + " " +
                dev.autisnautics.npc.compat.HarnessRanged.change(b, which, true))))
            .then(items("harnessweapon", (b, which) -> Component.literal(b.record.name + " " +
                dev.autisnautics.npc.compat.HarnessStorage.weapon(b, which))))
            .then(items("toggle", (b, which) -> Component.literal(b.record.name + " " +
                dev.autisnautics.npc.compat.ArtifactActions.toggle(b, which))))
            .then(items("equip", (b, which) -> {
                List<ItemStack> on = Wearables.equip(b, which != null ? which : Wearables::automatic);
                return Component.translatable(on.isEmpty() ? "autisnautics_npc.cmd.equip_none" : "autisnautics_npc.cmd.equipped", b.getName(), names(on));
            }))
            .then(items("unequip", (b, which) -> {
                List<ItemStack> off = Wearables.unequip(b, which != null ? which : s -> true);
                return Component.translatable(off.isEmpty() ? "autisnautics_npc.cmd.unequip_none" : "autisnautics_npc.cmd.unequipped", b.getName(), names(off));
            }))
            .then(items("unpack", (b, which) -> Component.literal(b.getName().getString()+" "+Packs.unpackMedieval(b,which))))
            .then(storageItems(build, "stow", (b, which) -> Packs.has(b)
                ? Component.translatable("autisnautics_npc.cmd.stowed", b.getName(), Packs.stow(b, which != null ? which : Packs.goods(b)))
                : Component.translatable("autisnautics_npc.cmd.no_pack", b.getName())))
            .then(storageItems(build, "unstow", (b, which) -> Packs.has(b)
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

    private static ArgumentBuilder<CommandSourceStack, ?> bank(boolean deposit) {
        return Commands.literal(deposit?"bankdeposit":"bankwithdraw").then(botArg().then(Commands.argument("terminal",BlockPosArgument.blockPos())
                .then(Commands.argument("item",ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .then(Commands.argument("lot",IntegerArgumentType.integer(1,64)).executes(c -> {
                    var p=BlockPosArgument.getLoadedBlockPos(c,"terminal");
                    var r=resolve(c,true).getFirst();
                    if(r.entity==null || r.entity.level()!=c.getSource().getLevel()) throw NO_BOT.create();
                    var job=Order.bank(deposit,p,c.getSource().getLevel().dimension().location().toString(),
                        ResourceLocationArgument.getId(c,"item").toString(),IntegerArgumentType.getInteger(c,"lot"),
                        r.order.standing());
                    BotManager.get().issueOrder(r,job);
                    c.getSource().sendSuccess(job::describe,false);
                    return 1;
                })))));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> trade(boolean selling) {
        String limit=selling?"minSpurs":"maxSpurs";
        return Commands.literal(selling?"sell":"buy").then(botArg().then(Commands.argument("vendor",BlockPosArgument.blockPos())
                .then(Commands.argument("item",ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .then(Commands.argument("lot",IntegerArgumentType.integer(1,64))
                .then(Commands.argument(limit,IntegerArgumentType.integer(1)).executes(c -> {
                    var p=BlockPosArgument.getLoadedBlockPos(c,"vendor");
                    var r=resolve(c,true).getFirst();
                    if(r.entity==null || r.entity.level()!=c.getSource().getLevel()) throw NO_BOT.create();
                    var job=Order.trade(selling,p,c.getSource().getLevel().dimension().location().toString(),
                        ResourceLocationArgument.getId(c,"item").toString(),IntegerArgumentType.getInteger(c,"lot"),
                        IntegerArgumentType.getInteger(c,limit),r.order.standing());
                    BotManager.get().issueOrder(r,job);
                    c.getSource().sendSuccess(job::describe,false);
                    return 1;
                }))))));
    }

    private static dev.autisnautics.npc.ai.TeamGoal.Destination deliveryTarget(CommandContext<CommandSourceStack> c)
            throws CommandSyntaxException {
        var pos=BlockPosArgument.getLoadedBlockPos(c,"destination");
        var level=c.getSource().getLevel();
        if (level.getBlockState(pos).isAir())
            throw new SimpleCommandExceptionType(Component.literal("Choose a storage block.")).create();
        for (var r : resolve(c,false)) {
            if (r.entity==null || r.entity.level()!=level || !dev.autisnautics.npc.compat.Protection.canUse(r.entity,pos))
                throw new SimpleCommandExceptionType(Component.literal("All workers need access to the destination in this dimension.")).create();
        }
        return new dev.autisnautics.npc.ai.TeamGoal.Destination(level.dimension().location().toString(),pos.asLong());
    }

    private static int teamAsk(CommandContext<CommandSourceStack> c, dev.autisnautics.npc.ai.TeamGoal.Destination target)
            throws CommandSyntaxException {
        var owner=c.getSource().getPlayerOrException();
        if (!BotManager.get().askTeam(resolve(c,false),owner,StringArgumentType.getString(c,"text"),target))
            throw new SimpleCommandExceptionType(Component.literal("Enable LLM service and select 1-8 awake, idle bots you own in LLM mode.")).create();
        return reply(c,Component.literal("Asked for a shared acquisition target."));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> acquisition(String verb) {
        var count=Commands.argument("count",IntegerArgumentType.integer(1,2304))
            .executes(c -> craft(c,IntegerArgumentType.getInteger(c,"count"),verb,null));
        if (verb.equals("teamacquire"))
            count.then(Commands.literal("deliver").then(Commands.argument("destination",BlockPosArgument.blockPos())
                .executes(c -> craft(c,IntegerArgumentType.getInteger(c,"count"),verb,deliveryTarget(c)))));
        return Commands.literal(verb).then(botArg().then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ITEM_IDS)
                .executes(c -> craft(c, 1, verb,null)).then(count)));
    }

    private static int waystone(CommandContext<CommandSourceStack> c, @Nullable BlockPos destination) throws CommandSyntaxException {
        var bot = resolve(c, true).getFirst().entity;
        if (bot == null || !bot.isAlive()) throw NO_BOT.create();
        var source = BlockPosArgument.getLoadedBlockPos(c, "source");
        String error = dev.autisnautics.npc.ai.WaystoneTravel.use(bot, source, destination);
        if (error != null) throw new SimpleCommandExceptionType(Component.literal(error)).create();
        bot.brain.accept(Order.stay(bot.blockPosition()));
        return reply(c, Component.literal(destination == null ? "Waystone activated." : "Arrived."));
    }

    private static int craft(CommandContext<CommandSourceStack> c, int count, String verb, dev.autisnautics.npc.ai.TeamGoal.Destination target) throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(c, "item");
        if (!BuiltInRegistries.ITEM.containsKey(id) || id.toString().equals("minecraft:air")) throw BAD_ITEM.create();
        if (verb.equals("teamacquire")) {
            var bots = resolve(c, false);
            if (bots.isEmpty() || bots.size() > 8 || bots.stream().anyMatch(r ->
                    r.entity == null || !r.entity.isAlive() || !r.entity.brain.availableForTeam()))
                throw new SimpleCommandExceptionType(Component.literal("Select 1-8 awake bots on standing orders.")).create();
            var goal = new dev.autisnautics.npc.ai.TeamGoal(id.toString(), count, bots.size(), null).deliverTo(target);
            for (int i = 0; i < bots.size(); i++) bots.get(i).entity.brain.joinTeam(goal, i);
            return reply(c, Component.literal("Team goal accepted."));
        }
        return order(c, r -> Order.craft(id.toString(), count, r.entity != null ? Ships.nativeBlock(r.entity) : r.lastPos, NpcConfig.CRAFT_SEARCH_RADIUS.get(), r.order.standing()));
    }

    private static int claimNpcs(CommandContext<CommandSourceStack> c,Boolean block) throws CommandSyntaxException {
        var player=c.getSource().getPlayerOrException();
        if(!LandClaims.installed()) return reply(c,Component.literal("This needs Open Parties and Claims."));
        var claim=LandClaims.at(player.serverLevel(),player.blockPosition());
        if(claim==null) return reply(c,Component.literal("Stand in the claim you want to change."));
        var registry=BotManager.get().registry;
        if(block!=null) {
            if(!LandClaims.mayManage(player,claim))
                return reply(c,Component.literal("Only the claim owner, their party's admins and moderators, or an operator can change this."));
            registry.setNpcsBlocked(claim,block);
        }
        return reply(c,Component.literal((registry.npcsBlocked(claim)
            ? "Other players' NPCs are blocked from " : "Other players' NPCs are allowed in ")
            +(claim.sub()<0 ? "every chunk of this claim." : "every chunk of this sub-claim.")));
    }

    private static int markedOnly(CommandContext<CommandSourceStack> c,Boolean on) throws CommandSyntaxException {
        var owner=c.getSource().getPlayerOrException().getUUID();
        var registry=BotManager.get().registry;
        if(on!=null) registry.setMarkedOnly(owner,on);
        return reply(c,Component.literal(registry.markedOnly(owner)
            ? "Your NPCs take supplies only from inventories you marked with the staff or gave a supply rule."
            : NpcConfig.AUTO_PULL_NEARBY.get() ? "Your NPCs may also take supplies from nearby inventories they are allowed to use."
            : "This server only lets NPCs take supplies from marked inventories and supply rules."));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> storageRules(CommandBuildContext build, boolean supply) {
        var actions = botArg()
            .then(Commands.literal("list").executes(c -> routes(c, supply, 0, false)))
            .then(Commands.literal("remove").then(Commands.argument("filter", StringArgumentType.greedyString())
                .executes(c -> routes(c, supply, -1, false))));
        actions.then(Commands.literal("ender").then(Commands.argument("filter", ResourceOrTagArgument.resourceOrTag(build, Registries.ITEM))
            .executes(c -> routes(c,supply,4,false))));
        for (String mode : new String[]{"set", "wireless", "face"}) {
            int action = mode.equals("wireless") ? 2 : mode.equals("face") ? 3 : 1;
            var filter = Commands.argument("filter", ResourceOrTagArgument.resourceOrTag(build, Registries.ITEM))
                .executes(c -> routes(c, supply, action, false));
            if (supply) filter.then(Commands.literal("autocraft").executes(c -> routes(c, true, action, true)));
            var pos = Commands.argument("pos", BlockPosArgument.blockPos());
            if (!supply && action == 1) {
                pos.then(Commands.argument("filter", StringArgumentType.greedyString()).executes(c -> routes(c, false, 1, false)));
            } else if (action == 3) {
                pos.then(Commands.argument("side", StringArgumentType.word())
                    .suggests((c,b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                        new String[]{"north","south","east","west","up","down"}, b)).then(filter));
            } else pos.then(filter);
            actions.then(Commands.literal(mode).then(pos));
        }
        return Commands.literal(supply ? "supply" : "route").then(actions);
    }

    private static int routes(CommandContext<CommandSourceStack> c, boolean supply, int action, boolean autocraft) throws CommandSyntaxException {
        var level = c.getSource().getLevel();
        var dim = level.dimension().location();
        BlockPos pos = action == 4 ? BlockPos.ZERO : action > 0 ? BlockPosArgument.getLoadedBlockPos(c, "pos") : null;
        dev.autisnautics.npc.ai.CableFace face = null;
        if (action == 3) {
            var side = net.minecraft.core.Direction.byName(StringArgumentType.getString(c, "side"));
            face = dev.autisnautics.npc.ai.CableFace.find(level, pos, side);
            if (face == null || autocraft && face.buffer()) throw new SimpleCommandExceptionType(Component.literal(
                "Choose an ME, crafting or pattern encoding terminal face. Cable interfaces support transfers only.")).create();
        }
        String filter = action >= 2 || supply && action == 1 ? ResourceOrTagArgument.getResourceOrTag(c, "filter", Registries.ITEM).asPrintable()
            : action == 0 ? "" : StringArgumentType.getString(c, "filter").trim();
        if (action != 0) {
            boolean tag = filter.startsWith("#");
            ResourceLocation id = ResourceLocation.tryParse(tag ? filter.substring(1) : filter);
            if (id == null || (!tag && !BuiltInRegistries.ITEM.containsKey(id))) throw BAD_ITEM.create();
            filter = (tag ? "#" : "") + id;
        }
        int n = 0;
        for (BotRecord r : resolve(c, false)) {
            var rules = supply ? r.supplies : r.routes;
            if (action > 0 && !rules.set(dim, pos, filter, action == 2, autocraft, face, action==4)) throw BAD_ITEM.create();
            if (action < 0) rules.remove(dim, filter);
            c.getSource().sendSuccess(() -> Component.literal(r.name + (supply ? " supplies " : " ") + rules.describe()), false);
            n++;
        }
        return n;
    }

    private static int meCraft(CommandContext<CommandSourceStack> c, @Nullable BlockPos pos) throws CommandSyntaxException {
        var id = ResourceLocationArgument.getId(c, "item");
        if (!BuiltInRegistries.ITEM.containsKey(id) || id.equals(ResourceLocation.withDefaultNamespace("air"))) throw BAD_ITEM.create();
        int count = IntegerArgumentType.getInteger(c, "count");
        return order(c, b -> Order.meCraft(pos == null ? b.lastPos : pos, id.toString(), count, b.order.standing(), pos == null));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> scrolls() {
        var target = botArg();
        for (String action : new String[]{"store","release","off","status","explore"}) {
            var sub = Commands.literal(action).executes(c -> items(c,(bot,ignored) ->
                Component.literal(bot.record.name+" "+dev.autisnautics.npc.compat.EnigmaticScrolls.use(bot,action)),null));
            if (!action.equals("explore")) for (String variant : new String[]{"normal","cursed"})
                sub.then(Commands.literal(variant).executes(c -> items(c,(bot,ignored) ->
                    Component.literal(bot.record.name+" "+dev.autisnautics.npc.compat.EnigmaticScrolls.use(bot,action,variant)),null)));
            target.then(sub);
        }
        return Commands.literal("scroll").then(target);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> meBuckets(String name,boolean empty) {
        return Commands.literal(name).then(botArg().then(Commands.argument("item",ResourceLocationArgument.id())
            .then(Commands.argument("count",IntegerArgumentType.integer(1,100000))
                .executes(c -> meBuckets(c,empty,null))
                .then(Commands.argument("pos",BlockPosArgument.blockPos())
                    .executes(c -> meBuckets(c,empty,BlockPosArgument.getLoadedBlockPos(c,"pos")))))));
    }

    private static int meBuckets(CommandContext<CommandSourceStack> c,boolean empty,@Nullable BlockPos pos) throws CommandSyntaxException {
        var id = ResourceLocationArgument.getId(c,"item");
        if (!dev.autisnautics.npc.compat.MeTerminals.bucket(BuiltInRegistries.ITEM.get(id).getDefaultInstance())) throw BAD_ITEM.create();
        int count = IntegerArgumentType.getInteger(c,"count");
        return order(c,b -> Order.meBucket(empty,pos==null ? b.lastPos : pos,id.toString(),count,b.order.standing(),pos==null));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> handheld(CommandBuildContext build, String name, boolean deposit) {
        return Commands.literal(name).then(botArg().then(Commands.argument("item", ResourceOrTagArgument.resourceOrTag(build, Registries.ITEM))
            .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000)).executes(c -> {
                String filter = ResourceOrTagArgument.getResourceOrTag(c, "item", Registries.ITEM).asPrintable();
                int count = IntegerArgumentType.getInteger(c, "count");
                if (name.startsWith("ender")) return order(c,b -> Order.ender(deposit,b.lastPos,filter,count,b.order.standing()));
                return order(c, b -> Order.handheld(deposit, b.lastPos, filter, count, b.order.standing()));
            }))));
    }

    private interface Haul {
        Order make(BlockPos pos, String item, int count, Order resume);
    }

    /** name bot pos [item [count]] */
    private static ArgumentBuilder<CommandSourceStack, ?> haul(CommandBuildContext build, String name, Haul make) {
        return Commands.literal(name).then(botArg().then(Commands.argument("pos", BlockPosArgument.blockPos())
            .executes(c -> {
                BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
                return order(c, b -> make.make(pos, null, 0, b.order.standing()));
            })
            .then(Commands.argument("item", ResourceOrTagArgument.resourceOrTag(build, Registries.ITEM))
                .executes(c -> haul(c, make, 0))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000))
                    .executes(c -> haul(c, make, IntegerArgumentType.getInteger(c, "count")))))));
    }

    private static int haul(CommandContext<CommandSourceStack> c, Haul make, int count) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
        String filter = ResourceOrTagArgument.getResourceOrTag(c, "item", Registries.ITEM).asPrintable();
        return order(c, b -> make.make(pos, filter, count, b.order.standing()));
    }

    private interface OnItems {
        Component run(BotPlayer bot, @Nullable Predicate<ItemStack> which);
    }

    private static ArgumentBuilder<CommandSourceStack, ?> storageItems(CommandBuildContext build, String name, OnItems run) {
        return Commands.literal(name).then(botArg()
            .executes(c -> items(c, run, null))
            .then(Commands.argument("item", ResourceOrTagArgument.resourceOrTag(build, Registries.ITEM))
                .executes(c -> {
                    var filter = ResourceOrTagArgument.getResourceOrTag(c, "item", Registries.ITEM);
                    return items(c, run, stack -> filter.test(stack.getItemHolder()));
                })));
    }

    /** name bot [item]: something done at once with the bot's things. */
    private static ArgumentBuilder<CommandSourceStack, ?> trainer(String name) {
        return Commands.literal(name).then(botArg().then(trainerArgs(name)));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> trainerArgs(String name) {
        return Commands.argument("options", StringArgumentType.greedyString()).executes(c ->
            items(c,(bot,w) -> Component.literal(bot.record.name+" "+bot.brain.training.trainer.command(bot,name,
                StringArgumentType.getString(c,"options"))),null));
    }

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
        return a.executes(c -> gather(c, arg, tag, NpcConfig.CRAFT_SEARCH_RADIUS.get(), 0))
            .then(Commands.argument("radius", IntegerArgumentType.integer(1, NpcConfig.MAX_RESOURCE_RADIUS))
                .executes(c -> gather(c, arg, tag, IntegerArgumentType.getInteger(c, "radius"), 0))
                .then(Commands.argument("count", IntegerArgumentType.integer(0, 100000))
                    .executes(c -> gather(c, arg, tag, IntegerArgumentType.getInteger(c, "radius"), IntegerArgumentType.getInteger(c, "count")))));
    }

    /** Where the command's source stands; on a ship, the spot on the ship. */
    private static BlockPos here(CommandContext<CommandSourceStack> c) {
        Entity e = c.getSource().getEntity();
        return e != null && e.position().equals(c.getSource().getPosition()) ? Ships.nativeBlock(e) : BlockPos.containing(c.getSource().getPosition());
    }

    private static int wildcard(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        String[] args=StringArgumentType.getString(c,"pattern").trim().split(" +");
        String pattern=args[0];
        var kinds=args.length>3 || pattern.length()>100 ? null : Gatherer.matching(pattern);
        if(kinds==null) throw BAD_BLOCK.create();
        if(kinds.size()>Gatherer.MAX_PATTERN_BLOCKS) throw BROAD_PATTERN.create();
        try {
            int radius=args.length>1 ? Integer.parseInt(args[1]) : NpcConfig.CRAFT_SEARCH_RADIUS.get();
            int count=args.length>2 ? Integer.parseInt(args[2]) : 0;
            if(radius<1 || radius>512 || count<0 || count>100000 || Gatherer.parse(pattern)==null) throw BAD_BLOCK.create();
            return order(c,r->Order.gather(pattern,r.entity!=null?Ships.nativeBlock(r.entity):r.lastPos,radius,count));
        } catch(NumberFormatException e) { throw BAD_BLOCK.create(); }
    }

    private static int gather(CommandContext<CommandSourceStack> c, String arg, boolean tag, int radius, int count) throws CommandSyntaxException {
        String id = ResourceLocationArgument.getId(c, arg).toString();
        String spec = tag ? "#" + id : Gatherer.oreFamily(id);
        if (Gatherer.parse(spec) == null) throw BAD_BLOCK.create();
        return order(c, r -> Order.gather(spec, r.entity != null ? Ships.nativeBlock(r.entity) : r.lastPos, radius, count));
    }

    static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> botArg() {
        return Commands.argument("bot", StringArgumentType.word()).suggests(BOT_NAMES);
    }

    private interface Run {
        int run(CommandContext<CommandSourceStack> c) throws CommandSyntaxException;
    }

    /** Start a sort job: on the named bots, or on the caller's nearest one. */
    private static int sort(CommandContext<CommandSourceStack> c, List<BotRecord> named) throws CommandSyntaxException {
        BotManager m = BotManager.get();
        List<BotRecord> bots = named;
        if (bots == null) {
            ServerPlayer p = c.getSource().getPlayerOrException();
            bots = m.botsOf(p.getUUID()).stream()
                .min(java.util.Comparator.comparingDouble(r -> r.entity != null && r.entity.level() == p.level()
                    ? r.entity.distanceToSqr(p) : Double.MAX_VALUE))
                .map(List::of).orElse(List.of());
            if (bots.isEmpty()) throw NO_BOT.create();
        }
        int started = 0;
        for (BotRecord r : bots) if (m.sort(r)) started++;
        return reply(c, started == 0 ? Component.translatable("autisnautics_npc.sort.no_inbox")
            : Component.translatable("autisnautics_npc.sort.started", started));
    }

    private static ArgumentBuilder<CommandSourceStack, ?> bots(String literal, Run run) {
        return Commands.literal(literal).then(botArg().executes(run::run));
    }

    /** Bots named by the "bot" argument that the source may command. */
    static List<BotRecord> resolve(CommandContext<CommandSourceStack> c, boolean single) throws CommandSyntaxException {
        BotManager m = BotManager.get();
        String name = StringArgumentType.getString(c, "bot");
        ServerPlayer p = c.getSource().getPlayer();
        boolean op = c.getSource().hasPermission(2);
        List<BotRecord> out = new ArrayList<>();
        if (name.equalsIgnoreCase("all") && !single) {
            if (p != null) out.addAll(m.botsOf(p.getUUID()));
        } else if (!single && name.matches("[gG][1-9]")) {
            int group = name.charAt(1) - '0';
            if (p != null) {
                for (BotRecord r : m.botsOf(p.getUUID())) if (r.group == group) out.add(r);
            }
            if (out.isEmpty()) throw new SimpleCommandExceptionType(
                Component.translatable("autisnautics_npc.cmd.empty_group", group)).create();
        } else {
            BotRecord r = m.byName(name);
            if (r != null && (op || p != null && r.owner.equals(p.getUUID()))) out.add(r);
        }
        if (out.isEmpty()) throw NO_BOT.create();
        return out;
    }

    private static ArgumentBuilder<CommandSourceStack, ?> formation() {
        var targets = botArg();
        for (Formation shape : Formation.values()) {
            targets.then(Commands.literal(shape.name().toLowerCase(java.util.Locale.ROOT))
                .executes(c -> formation(c, shape, Ships.nativeBlock(c.getSource().getPlayerOrException())))
                .then(Commands.literal("follow").executes(c -> formation(c, shape, null)))
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                    .executes(c -> formation(c, shape, BlockPosArgument.getLoadedBlockPos(c, "pos")))));
        }
        return Commands.literal("formation").then(targets);
    }

    /** /npc build <bot> <name> [pos] [facing]: build a named template from what the bot carries. */
    private static ArgumentBuilder<CommandSourceStack, ?> build() {
        var facing = StringArgumentType.word();
        var withPos = Commands.argument("pos", BlockPosArgument.blockPos())
            .executes(c -> buildOrder(c, BlockPosArgument.getLoadedBlockPos(c, "pos"), null))
            .then(Commands.argument("facing", facing).executes(c -> buildOrder(c, BlockPosArgument.getLoadedBlockPos(c, "pos"), StringArgumentType.getString(c, "facing"))));
        return Commands.literal("build").then(botArg()
            .then(Commands.argument("name", StringArgumentType.word())
                .executes(c -> buildOrder(c, null, null))
                .then(Commands.literal("dry").executes(NpcCommands::buildDry))
                .then(withPos)));
    }

    private static int schematic(CommandContext<CommandSourceStack> c, @Nullable BlockPos source) throws CommandSyntaxException {
        var player=c.getSource().getPlayer();
        var bots=resolve(c,true);
        if(bots.size()!=1 || bots.getFirst().entity==null || bots.getFirst().entity.level()!=c.getSource().getLevel())
            throw new SimpleCommandExceptionType(Component.literal("Choose one active bot in this dimension.")).create();
        var bot=bots.getFirst().entity;
        ItemStack stack=player==null?ItemStack.EMPTY:player.getMainHandItem();
        if(source!=null) {
            if(player!=null && (!player.canInteractWithBlock(source,0) || !player.level().mayInteract(player,source)))
                throw new SimpleCommandExceptionType(Component.literal("Stand within reach of the schematic inventory.")).create();
            stack=CreateSchematic.fromInventory(bot,source);
        } else if(!CreateSchematic.deployed(stack)) {
            if(player!=null) stack=player.getOffhandItem();
            if(!CreateSchematic.deployed(stack))
                for(var s:bot.getInventory().items) if(CreateSchematic.deployed(s)) { stack=s; break; }
        }
        try {
            var job=CreateSchematic.order(bot.serverLevel(),stack);
            return order(c,r -> job);
        } catch(IllegalArgumentException e) {
            throw new SimpleCommandExceptionType(Component.literal(e.getMessage())).create();
        }
    }

    private static int buildOrder(CommandContext<CommandSourceStack> c, @Nullable BlockPos pos, @Nullable String facingName) throws CommandSyntaxException {
        String name = StringArgumentType.getString(c, "name");
        if (!dev.autisnautics.npc.build.TemplateStore.validName(name))
            throw new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.bad_template_name", name)).create();
        Direction facing = facingName == null ? null : Direction.byName(facingName.toLowerCase(java.util.Locale.ROOT));
        if (facingName != null && (facing == null || facing.getAxis() == Direction.Axis.Y))
            throw new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.bad_facing", facingName)).create();
        ServerPlayer player = c.getSource().getPlayerOrException();
        Direction face = facing != null ? facing : Direction.fromYRot(player.getYRot());
        return order(c, r -> Order.build(name, pos != null ? pos : (r.entity != null ? Ships.nativeBlock(r.entity) : r.lastPos), face.get2DDataValue()));
    }

    /** /npc give <bot> <to> <item> [count]: hand carried items to a player or a bot of the same owner. */
    private static int give(CommandContext<CommandSourceStack> c, int count) throws CommandSyntaxException {
        BotRecord giver = resolve(c, true).get(0);
        if (giver.entity == null || !giver.entity.isAlive()) throw NO_BOT.create();
        String toName = StringArgumentType.getString(c, "to");
        if (toName.equalsIgnoreCase(giver.name))
            throw new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.no_receiver", toName)).create();
        java.util.UUID to;
        BotRecord receiver = BotManager.get().byName(toName);
        ServerPlayer player = c.getSource().getServer().getPlayerList().getPlayerByName(toName);
        if (player != null && !(player instanceof BotPlayer)) {
            to = player.getUUID();
        } else if (receiver != null) {
            boolean op = c.getSource().hasPermission(2);
            ServerPlayer p = c.getSource().getPlayer();
            if (!op && (p == null || !receiver.owner.equals(giver.owner)))
                throw new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.msg.not_yours", receiver.name, receiver.ownerName)).create();
            to = receiver.id;
        } else {
            throw new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.no_receiver", toName)).create();
        }
        String item = ResourceLocationArgument.getId(c, "item").toString();
        BotManager.get().issueOrder(giver, Order.give(to, item, count, null));
        return reply(c, Component.translatable("autisnautics_npc.msg.give_started", giver.name));
    }

    private static int mode(CommandContext<CommandSourceStack> c, boolean llm) throws CommandSyntaxException {
        List<BotRecord> bots = resolve(c, false);
        for (BotRecord r : bots) {
            if(r.personal || !llm) BotManager.get().resetConversation(r);
            r.personal=false;
            r.llmMode=llm;
        }
        return reply(c, Component.translatable(llm ? "autisnautics_npc.msg.llm_mode_on" : "autisnautics_npc.msg.llm_mode_off", bots.size()));
    }

    private static int tts(CommandContext<CommandSourceStack> c, boolean enabled) throws CommandSyntaxException {
        List<BotRecord> bots = resolve(c, false);
        for (BotRecord r : bots) r.ttsEnabled = enabled;
        return reply(c, Component.translatable(enabled ? "autisnautics_npc.msg.tts_on" : "autisnautics_npc.msg.tts_off", bots.size()));
    }

    /** /npc ask <bot> <text>: the owner's words to one or more bots in llm mode. */
    private static int ask(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        List<BotRecord> bots = resolve(c, false);
        String text = StringArgumentType.getString(c, "text");
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\""))
            text = new com.mojang.brigadier.StringReader(text).readQuotedString();
        if (bots.size() == 1) {
            BotRecord r = bots.get(0);
            if (r.entity == null || !r.entity.isAlive()) throw NO_BOT.create();
            return switch (BotManager.get().ask(r.entity, player, text)) {
                case ASKED -> reply(c, Component.translatable("autisnautics_npc.msg.llm_asked", r.name, text));
                case MODE_OFF -> throw new SimpleCommandExceptionType(
                    Component.translatable("autisnautics_npc.msg.llm_mode_off_one", r.name, r.name)).create();
                case DOWN -> throw new SimpleCommandExceptionType(
                    Component.literal(dev.autisnautics.npc.llm.LlmService.downReason())).create();
                case NOT_YOURS -> throw new SimpleCommandExceptionType(
                    Component.translatable("autisnautics_npc.msg.not_yours", r.name, r.ownerName)).create();
            };
        }
        List<String> asked = new ArrayList<>();
        BotManager.AskResult firstFailure = null;
        BotRecord failedRecord = null;
        for (BotRecord r : bots) {
            if (r.entity == null || !r.entity.isAlive()) continue;
            BotManager.AskResult result = BotManager.get().ask(r.entity, player, text);
            if (result == BotManager.AskResult.ASKED) {
                asked.add(r.name);
            } else if (firstFailure == null) {
                firstFailure = result;
                failedRecord = r;
            }
        }
        if (asked.isEmpty()) {
            if (firstFailure != null && failedRecord != null) {
                return switch (firstFailure) {
                    case MODE_OFF -> throw new SimpleCommandExceptionType(
                        Component.translatable("autisnautics_npc.msg.llm_mode_off_one", failedRecord.name, failedRecord.name)).create();
                    case DOWN -> throw new SimpleCommandExceptionType(
                        Component.literal(dev.autisnautics.npc.llm.LlmService.downReason())).create();
                    case NOT_YOURS -> throw new SimpleCommandExceptionType(
                        Component.translatable("autisnautics_npc.msg.not_yours", failedRecord.name, failedRecord.ownerName)).create();
                    case ASKED -> 0;
                };
            }
            throw NO_BOT.create();
        }
        String askedNames = String.join(", ", asked);
        String askedText = text;
        c.getSource().sendSuccess(() -> Component.translatable("autisnautics_npc.msg.llm_asked", askedNames, askedText), false);
        return asked.size();
    }

    /** /npc build <bot> <name> dry: list what the template needs, what the bot carries, and what is missing. */
    private static int buildDry(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        String name = StringArgumentType.getString(c, "name");
        if (!dev.autisnautics.npc.build.TemplateStore.validName(name))
            throw new SimpleCommandExceptionType(Component.translatable("autisnautics_npc.cmd.bad_template_name", name)).create();
        List<BotRecord> bots = resolve(c, false);
        var source = c.getSource();
        dev.autisnautics.npc.build.TemplateStore.load(name).whenComplete((loaded, ex) ->
            source.getServer().execute(() -> {
                if (loaded == null || loaded.error() != null || loaded.template() == null) {
                    source.sendFailure(Component.translatable("autisnautics_npc.msg.build_no_template", name));
                    return;
                }
                var needed = dev.autisnautics.npc.build.BuildPlan.of(loaded.template(), loaded.byRule(), BlockPos.ZERO, Direction.SOUTH).materials();
                for (BotRecord r : bots) {
                    if (r.entity == null || !r.entity.isAlive()) {
                        source.sendSuccess(() -> Component.translatable("autisnautics_npc.msg.build_dry", r.name, "asleep", "-"), false);
                        continue;
                    }
                    StringBuilder carrying = new StringBuilder(), missing = new StringBuilder();
                    var stock = dev.autisnautics.npc.ai.CarriedSupplies.counts(r.entity);
                    for (var e : needed.entrySet()) {
                        int have = stock.getOrDefault(e.getKey(),0);
                        if (carrying.length() > 0) carrying.append(", ");
                        carrying.append(have).append("/").append(e.getValue()).append(" ").append(e.getKey().getDescription().getString());
                        if (have < e.getValue()) {
                            if (missing.length() > 0) missing.append(", ");
                            missing.append(e.getValue() - have).append("x ").append(e.getKey().getDescription().getString());
                        }
                    }
                    String missingText = missing.isEmpty() ? "nothing" : missing.toString();
                    source.sendSuccess(() -> Component.translatable("autisnautics_npc.msg.build_dry", r.name, carrying, missingText), false);
                }
            }));
        return bots.size();
    }

    private static int formation(CommandContext<CommandSourceStack> c, Formation shape, BlockPos center) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        List<BotPlayer> bots = resolve(c, false).stream().map(r -> r.entity).filter(b -> b != null && b.isAlive()).toList();
        if (center == null) return Formations.follow(player, bots, shape);
        return Formations.issue(player, bots, center, shape, 0);
    }

    private static int order(CommandContext<CommandSourceStack> c, Function<BotRecord, Order> make) throws CommandSyntaxException {
        BotManager m = BotManager.get();
        int n = 0;
        Order last = null;
        for (BotRecord r : resolve(c, false)) {
            if (r.entity != null && !r.entity.isAlive()) continue;
            last = make.apply(r);
            m.issueOrder(r, last);
            n++;
        }
        if (n == 0) throw NO_BOT.create();
        Order shown = last;
        int count = n;
        c.getSource().sendSuccess(() -> Component.translatable("autisnautics_npc.cmd.ordered", count, shown.describe()), false);
        return n;
    }

    private static int group(CommandContext<CommandSourceStack> c, int group) throws CommandSyntaxException {
        List<BotRecord> bots = resolve(c, false);
        BotManager m = BotManager.get();
        if (group != 0) {
            java.util.Map<java.util.UUID, Integer> addingByOwner = new java.util.HashMap<>();
            for (BotRecord r : bots) {
                if (r.group != group) {
                    addingByOwner.merge(r.owner, 1, Integer::sum);
                }
            }
            for (java.util.Map.Entry<java.util.UUID, Integer> e : addingByOwner.entrySet()) {
                java.util.UUID owner = e.getKey();
                int max = m.maxBotsFor(owner);
                int currentInGroup = 0;
                for (BotRecord existing : m.botsOf(owner)) {
                    if (existing.group == group) currentInGroup++;
                }
                if (currentInGroup + e.getValue() > max) {
                    c.getSource().sendFailure(Component.translatable("autisnautics_npc.msg.too_many", max));
                    return 0;
                }
            }
        }
        for (BotRecord r : bots) r.group = group;
        return reply(c, Component.translatable("autisnautics_npc.cmd.grouped", bots.size(), group));
    }

    private static int setGlobalLimit(CommandContext<CommandSourceStack> c, int max) {
        BotManager.get().limits.setGlobalLimit(max);
        return reply(c, Component.literal("Set NPC group size limit for all players to " + max));
    }

    private static int setPlayerLimit(CommandContext<CommandSourceStack> c, ServerPlayer player, int max) {
        BotManager.get().limits.setPlayerLimit(player.getUUID(), max);
        return reply(c, Component.literal("Set NPC group size limit for " + player.getGameProfile().getName() + " to " + max));
    }

    private static int getLimit(CommandContext<CommandSourceStack> c, @Nullable ServerPlayer player) {
        BotManager m = BotManager.get();
        int def = NpcConfig.MAX_BOTS_PER_PLAYER.get();
        if (player == null) {
            int limit = m.limits.getEffectiveGlobalLimit(def);
            return reply(c, Component.literal("Global NPC group size limit: " + limit));
        }
        int limit = m.maxBotsFor(player.getUUID());
        return reply(c, Component.literal("NPC group size limit for " + player.getGameProfile().getName() + ": " + limit));
    }

    private static int hire(CommandContext<CommandSourceStack> c, String skin, boolean alwaysActive) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        BotManager m = BotManager.get();
        int max = m.maxBotsFor(p.getUUID());
        if (m.botsOf(p.getUUID()).size() >= max) {
            c.getSource().sendFailure(Component.translatable("autisnautics_npc.msg.too_many", max));
            return 0;
        }
        String name = StringArgumentType.getString(c, "name");
        Component err = m.validateNewName(name);
        if (err != null) {
            c.getSource().sendFailure(err);
            return 0;
        }
        m.hire(p.getUUID(), p.getGameProfile().getName(), name, p.serverLevel(), p.position(), skin, alwaysActive);
        return reply(c, Component.translatable("autisnautics_npc.msg.hired", name));
    }

    private static int spawn(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        String ownerName = StringArgumentType.getString(c, "owner");
        String name = StringArgumentType.getString(c, "name");
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "pos");
        BotManager m = BotManager.get();
        Component err = m.validateNewName(name);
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
        int max = m.maxBotsFor(owner);
        if (m.botsOf(owner).size() >= max) {
            c.getSource().sendFailure(Component.translatable("autisnautics_npc.msg.too_many", max));
            return 0;
        }
        // the owner may be offline, so keep the bot awake: this is for admins and headless tests
        m.hire(owner, ownerName, name, c.getSource().getLevel(), net.minecraft.world.phys.Vec3.atBottomCenterOf(pos), null, true);
        return reply(c, Component.translatable("autisnautics_npc.msg.hired", name));
    }

    private static int recall(CommandContext<CommandSourceStack> c,List<BotRecord> bots) throws CommandSyntaxException {
        ServerPlayer caller = c.getSource().getPlayerOrException();
        BotManager m = BotManager.get();
        int recalled = 0, skippedDim = 0, skippedDead = 0, skippedSpot = 0;
        for (BotRecord r : bots) {
            var botDim = r.entity != null ? r.entity.level().dimension() : r.dimension;
            if (!botDim.equals(caller.level().dimension())) {
                skippedDim++;
                continue;
            }
            if (r.entity != null && !r.entity.isAlive()) {
                skippedDead++;
                continue;
            }
            var box = r.entity != null ? r.entity.getBoundingBox() : caller.getBoundingBox();
            net.minecraft.world.phys.Vec3 spot = BotManager.findSafeTeleportSpot(caller.serverLevel(), caller, box, caller.getRandom());
            if (spot == null) {
                skippedSpot++;
                continue;
            }
            var bot=r.entity!=null ? r.entity : m.wake(r,caller.serverLevel(),spot);
            if(bot==null || bot.serverLevel()!=caller.serverLevel()) {
                skippedDead++;
                continue;
            }
            // A login hook can restore a dormant bot's saved position after wake.
            bot.stopRiding();
            if(bot.isSleeping()) bot.stopSleeping();
            bot.teleportTo(spot.x,spot.y,spot.z);
            Ships.landed(bot,Ships.under(caller));
            bot.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            bot.fallDistance=0;
            bot.brain.accept(Order.follow());
            m.areas.release(r);
            recalled++;
        }
        if (skippedDim > 0 || skippedDead > 0 || skippedSpot > 0) {
            reply(c, Component.translatable("autisnautics_npc.cmd.recall_skipped", skippedDim + skippedDead + skippedSpot, skippedDim, skippedDead, skippedSpot));
        }
        return reply(c, Component.translatable("autisnautics_npc.cmd.recalled", recalled));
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

    private static int debug(CommandContext<CommandSourceStack> c, boolean enabled) throws CommandSyntaxException {
        ServerPlayer viewer = c.getSource().getPlayerOrException();
        BotManager.get().debug.set(viewer, enabled);
        return reply(c, Component.literal("NPC debug " + (enabled ? "all" : "off")));
    }

    private static int guide(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        ItemStack book = PatchouliGuide.bookStack();
        if (book.isEmpty()) {
            c.getSource().sendFailure(Component.translatable("autisnautics_npc.cmd.guide_no_patchouli"));
            return 0;
        }
        if (!player.getInventory().add(book)) player.drop(book, false);
        return reply(c, Component.translatable("autisnautics_npc.cmd.guide_given"));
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
        String state = "[" + r.areaState + (r.planSource != null && !r.planSource.isEmpty() ? ", " + r.planSource : "") + "]";
        return Component.literal(r.name).withStyle(ChatFormatting.AQUA)
            .append(Component.literal(" (" + r.ownerName + ") ").withStyle(ChatFormatting.GRAY))
            .append(Component.translatable("autisnautics_npc.staff.group", r.group)).append(" ")
            .append(Component.translatable(b != null ? "autisnautics_npc.cmd.awake" : "autisnautics_npc.cmd.asleep"))
            .append(" " + state + " " + where + " — ")
            .append(r.order.describe());
    }

    private static int forget(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        List<BotRecord> bots = resolve(c, false);
        for (BotRecord r : bots) {
            r.journal.clear();
            r.work.pause(r);
            r.chatWork.pause(r);
            r.work = new dev.autisnautics.npc.llm.WorkGoal();
            r.chatWork = new dev.autisnautics.npc.llm.WorkGoal();
            if (r.entity != null) r.entity.brain.behavior.cancel();
        }
        if (bots.size() == 1) {
            return reply(c, Component.translatable("autisnautics_npc.cmd.forget_one", bots.get(0).name));
        }
        return reply(c, Component.translatable("autisnautics_npc.cmd.forget_many", bots.size()));
    }

    private static int reply(CommandContext<CommandSourceStack> c, Component msg) {
        c.getSource().sendSuccess(() -> msg, false);
        return 1;
    }
}
