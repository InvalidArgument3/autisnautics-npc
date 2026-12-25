package dev.autisnautics.npc;

import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.command.NpcCommands;
import dev.autisnautics.npc.compat.Compat;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.gametest.NpcGameTests;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.item.HireContractItem;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import dev.autisnautics.npc.menu.BotInventoryMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

@Mod(NpcMod.MODID)
public final class NpcMod {
    public static final String MODID = "autisnautics_npc";
    private static final Logger LOG = LogUtils.getLogger();

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    public static final DeferredItem<Item> COMMAND_STAFF = ITEMS.register("command_staff",
        () -> new CommandStaffItem(new Item.Properties().rarity(Rarity.UNCOMMON)));
    public static final DeferredItem<Item> HIRE_CONTRACT = ITEMS.register("hire_contract",
        () -> new HireContractItem(new Item.Properties().rarity(Rarity.UNCOMMON)));

    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    public static final java.util.function.Supplier<CreativeModeTab> NPC_TAB = CREATIVE_TABS.register("npc", () ->
        CreativeModeTab.builder().title(Component.translatable("itemGroup.autisnautics_npc.npc"))
            .icon(() -> COMMAND_STAFF.get().getDefaultInstance())
            .displayItems((parameters, output) -> {
                output.accept(HIRE_CONTRACT.get());
                output.accept(COMMAND_STAFF.get());
            }).build());

    public static final DeferredRegister.DataComponents DATA_COMPONENTS = DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, MODID);
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<CustomData>> BOT_DATA =
        DATA_COMPONENTS.registerComponentType("bot_data", builder -> builder.persistent(CustomData.CODEC).networkSynchronized(CustomData.STREAM_CODEC));

    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, MODID);
    public static final java.util.function.Supplier<MenuType<BotInventoryMenu>> BOT_INVENTORY =
        MENUS.register("bot_inventory", () -> IMenuTypeExtension.create(BotInventoryMenu::fromNetwork));

    public NpcMod(IEventBus modBus, ModContainer container) {
        ITEMS.register(modBus);
        DATA_COMPONENTS.register(modBus);
        CREATIVE_TABS.register(modBus);
        MENUS.register(modBus);
        container.registerConfig(ModConfig.Type.SERVER, NpcConfig.SPEC);
        modBus.addListener(NpcMod::gameTests);
        modBus.addListener(NpcMod::payloads);

        if (Boolean.getBoolean("autisnautics_npc.skillLab") || Boolean.getBoolean("autisnautics_npc.fullPackTest")
                || Boolean.getBoolean("autisnautics_npc.equipmentAudit") && net.neoforged.fml.ModList.get().isLoaded("openpartiesandclaims")) {
            NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST,
                (net.neoforged.neoforge.event.server.ServerAboutToStartEvent e) ->
                    dev.autisnautics.npc.gametest.HeadlessProfiles.install(e.getServer()));
        }
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> { dev.autisnautics.npc.ai.StorageIndex.init(); BotManager.start(e.getServer()); });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> BotManager.stop());
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, dev.autisnautics.npc.sort.SortContainers::onBreak);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, dev.autisnautics.npc.sort.SortContainers::onPlace);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST,
            (net.neoforged.neoforge.event.ServerChatEvent e) -> {
                if(BotManager.chat(e.getPlayer(),e.getRawText()))e.setCanceled(true);
            });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> {
            BotManager m = BotManager.getOrNull();
            if (Boolean.getBoolean("npc.oceanLab")) dev.autisnautics.npc.skill.OceanLab.tick(e.getServer());
            if (m != null) { m.tick(); m.debug.tick(m); dev.autisnautics.npc.bot.LandGuards.keepOut(m); dev.autisnautics.npc.bot.StaffView.tick(m); }
        });
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load e) -> chunk(e, true));
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload e) -> chunk(e, false));
        NeoForge.EVENT_BUS.addListener((TagsUpdatedEvent e) -> {
            BotManager m = BotManager.getOrNull();
            if (m != null && e.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) m.server.execute(m::reloaded);
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> NpcCommands.register(e.getDispatcher(), e.getBuildContext()));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent e) -> {
            if(!(e.getEntity() instanceof BotPlayer bot)) return;
            if(dev.autisnautics.npc.compat.Protection.protectedTerrain(bot,e.getPos())) e.setCanceled(true);
            if(e instanceof net.neoforged.neoforge.event.level.BlockEvent.EntityMultiPlaceEvent multiple)
                for(var block:multiple.getReplacedBlockSnapshots())
                    if(dev.autisnautics.npc.compat.Protection.protectedTerrain(bot,block.getPos())) e.setCanceled(true);
        });
        // Vanilla may finish a delayed STOP on a later tick, after the tool was lost.
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
            (net.neoforged.neoforge.event.level.BlockEvent.BreakEvent e) -> {
                if (!(e.getPlayer() instanceof BotPlayer bot)) return;
                // The harness applies its own tool to loot and wear, leaving the hand empty.
                var drill = bot.brain.activeDrill;
                if (dev.autisnautics.npc.compat.Protection.protectedTerrain(bot,e.getPos())
                        || e.getState().getDestroySpeed(bot.level(), e.getPos()) < 0 ||
                        !(drill == null ? e.getState().canHarvestBlock(bot.level(), e.getPos(), bot)
                            : drill.permits(bot,e.getPos(),e.getState()))) {
                    e.setCanceled(true);
                    bot.brain.miner.note(bot, "harvest denied");
                }
            });
        NeoForge.EVENT_BUS.addListener(NpcMod::tabName);
        NeoForge.EVENT_BUS.addListener(NpcMod::ownerLoggedOut);
        NeoForge.EVENT_BUS.addListener(NpcMod::startTracking);
        dev.autisnautics.npc.bot.LandGuards.init();
        Compat.init();
        LOG.info("[autisnautics_npc] loaded");
    }

    private static void chunk(ChunkEvent e, boolean loaded) {
        BotManager m = BotManager.getOrNull();
        if (m == null || !(e.getLevel() instanceof ServerLevel level)) return;
        int x = e.getChunk().getPos().x, z = e.getChunk().getPos().z;
        Runnable run = () -> {
            m.thinking.snapshots.chunk(level, x, z, loaded);
            if (loaded) m.areas.onChunkLoaded(level, x, z);
        };
        if (m.server.isSameThread()) run.run();
        else m.server.execute(run);
    }

    private static void payloads(net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent e) {
        dev.autisnautics.npc.network.LlmAdmin.register(e.registrar("1").optional());
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.Roster.TYPE,
            dev.autisnautics.npc.network.Roster.CODEC,(payload,ctx)->ctx.enqueueWork(() ->
                dev.autisnautics.npc.client.ClientMod.showRoster(payload)));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.Roster.Choose.TYPE,
            dev.autisnautics.npc.network.Roster.Choose.CODEC,(payload,ctx)->ctx.enqueueWork(()->{
                if(ctx.player() instanceof net.minecraft.server.level.ServerPlayer player) payload.apply(player);
            }));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.Roster.Bulk.TYPE,
            dev.autisnautics.npc.network.Roster.Bulk.CODEC,(payload,ctx)->ctx.enqueueWork(()->{
                if(ctx.player() instanceof net.minecraft.server.level.ServerPlayer player) payload.apply(player);
            }));
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.StaffViewPayload.TYPE,
            dev.autisnautics.npc.network.StaffViewPayload.CODEC,(payload,ctx)->ctx.enqueueWork(()->
                dev.autisnautics.npc.client.StaffViewRenderer.accept(payload)));
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.Personal.Query.TYPE,
            dev.autisnautics.npc.network.Personal.Query.CODEC,(p,c)->c.enqueueWork(()->dev.autisnautics.npc.client.PersonalScreen.receive(p)));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.Personal.Reply.TYPE,
            dev.autisnautics.npc.network.Personal.Reply.CODEC,(p,c)->c.enqueueWork(()->{
                if(c.player() instanceof net.minecraft.server.level.ServerPlayer player) BotManager.get().personal.receive(player,p);
            }));
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.DebugPayload.TYPE,
            dev.autisnautics.npc.network.DebugPayload.CODEC,
            (payload, ctx) -> dev.autisnautics.npc.client.DebugOverlay.accept(payload));
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.BotStatusPayload.TYPE,
            dev.autisnautics.npc.network.BotStatusPayload.CODEC,
            (payload, ctx) -> ctx.enqueueWork(() -> dev.autisnautics.npc.client.NpcNameTagOverlay.accept(payload)));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.WheelPayload.TYPE,
            dev.autisnautics.npc.network.WheelPayload.STREAM_CODEC,
            (payload, ctx) -> ctx.enqueueWork(() -> {
                if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer player)
                    dev.autisnautics.npc.network.WheelPayload.handle(payload, player);
            }));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.BotActionPayload.TYPE,
            dev.autisnautics.npc.network.BotActionPayload.STREAM_CODEC,
            (payload, ctx) -> ctx.enqueueWork(() -> {
                if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer player)
                    dev.autisnautics.npc.network.BotActionPayload.handle(payload, player);
            }));
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.SortOpenPayload.TYPE,
            dev.autisnautics.npc.network.SortOpenPayload.STREAM_CODEC,(payload,ctx)->ctx.enqueueWork(() ->
                dev.autisnautics.npc.client.ClientMod.showSort(payload)));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.SortRulePayload.TYPE,
            dev.autisnautics.npc.network.SortRulePayload.STREAM_CODEC,
            (payload, ctx) -> ctx.enqueueWork(() -> {
                if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer player)
                    dev.autisnautics.npc.network.SortRulePayload.handle(payload, player);
            }));
        e.registrar("1").optional().playToClient(dev.autisnautics.npc.network.TodoOpenPayload.TYPE,
            dev.autisnautics.npc.network.TodoOpenPayload.STREAM_CODEC,
            (payload, ctx) -> ctx.enqueueWork(() ->
                dev.autisnautics.npc.client.ClientMod.showTodo(payload)));
        e.registrar("1").optional().playToServer(dev.autisnautics.npc.network.TodoActionPayload.TYPE,
            dev.autisnautics.npc.network.TodoActionPayload.STREAM_CODEC,
            (payload, ctx) -> ctx.enqueueWork(() -> {
                if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer player)
                    dev.autisnautics.npc.network.TodoActionPayload.handle(payload, player);
            }));
    }

    private static void gameTests(RegisterGameTestsEvent e) {
        e.register(dev.autisnautics.npc.gametest.TeamGoalTests.class);
        if (Boolean.getBoolean("autisnautics_npc.skillLab")) {
            e.register(dev.autisnautics.npc.gametest.SkillTests.class);
        }
        if (Boolean.getBoolean("autisnautics_npc.equipmentAudit"))
            e.register(dev.autisnautics.npc.gametest.EquipmentAudit.class);
        e.register(NpcGameTests.class);
        e.register(dev.autisnautics.npc.gametest.RespawnTests.class);
        e.register(dev.autisnautics.npc.gametest.ChunkAndPlanningGameTests.class);
        if (Boolean.getBoolean("autisnautics_npc.crossHostTest")) {
            e.register(dev.autisnautics.npc.gametest.CrossHostVerifyTests.class);
        }
        e.register(dev.autisnautics.npc.gametest.CreativeTabTests.class);
        e.register(dev.autisnautics.npc.gametest.LegacyStateTests.class);
        e.register(dev.autisnautics.npc.gametest.ContractTests.class);
        e.register(dev.autisnautics.npc.gametest.SkinTests.class);
        e.register(dev.autisnautics.npc.gametest.ArmorSlotTests.class);
        e.register(dev.autisnautics.npc.gametest.BuildPlanTests.class);
        e.register(dev.autisnautics.npc.gametest.BuildTests.class);
        e.register(dev.autisnautics.npc.gametest.OrderReaderTests.class);
        e.register(dev.autisnautics.npc.gametest.LlmAskTests.class);
        e.register(dev.autisnautics.npc.gametest.CreeperTests.class);
        e.register(dev.autisnautics.npc.gametest.GiveTests.class);
        e.register(dev.autisnautics.npc.gametest.SortTests.class);
        e.register(dev.autisnautics.npc.gametest.WheelTests.class);
        e.register(dev.autisnautics.npc.gametest.IssueTests.class);
        e.register(dev.autisnautics.npc.gametest.StationTests.class);
        if(net.neoforged.fml.ModList.get().isLoaded("openpartiesandclaims")) e.register(dev.autisnautics.npc.gametest.OpacClaimTests.class);
        if(net.neoforged.fml.ModList.get().isLoaded("cobblemon")) e.register(dev.autisnautics.npc.gametest.TrainerTests.class);
        e.register(dev.autisnautics.npc.gametest.RecallAndLeashTests.class);
        if (net.neoforged.fml.ModList.get().isLoaded("simplyswords")) {
            e.register(dev.autisnautics.npc.gametest.SwordAbilityTests.class);
        }
        if (net.neoforged.fml.ModList.get().isLoaded("bettercombat")) {
            e.register(dev.autisnautics.npc.gametest.SwingTests.class);
        }
        if (net.neoforged.fml.ModList.get().isLoaded("irons_spellbooks")) {
            e.register(dev.autisnautics.npc.gametest.SpellTests.class);
        }
        if (net.neoforged.fml.ModList.get().isLoaded("irons_artifice")) {
            e.register(dev.autisnautics.npc.gametest.GunTests.class);
        }
    }

    /** Bots are not listed in the tab list, but mods that list players anyway get an [NPC] tag to show. */
    private static void tabName(PlayerEvent.TabListNameFormat e) {
        if (e.getEntity() instanceof BotPlayer bot) {
            e.setDisplayName(Component.literal("[NPC] ").withStyle(ChatFormatting.DARK_AQUA)
                .append(Component.literal(bot.getGameProfile().getName()).withStyle(ChatFormatting.WHITE)));
        }
    }

    private static void startTracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof BotPlayer bot) {
            dev.autisnautics.npc.status.NpcStatusSync.syncTo(viewer, bot);
        }
    }

    private static void ownerLoggedOut(PlayerEvent.PlayerLoggedOutEvent e) {
        BotManager m = BotManager.getOrNull();
        if (m == null || !(e.getEntity() instanceof ServerPlayer p) || p instanceof BotPlayer) return;
        m.debug.remove(p.getUUID());
        // after this tick, so we are not removing players while the player list is mid-removal
        m.server.execute(() -> {
            for (BotRecord r : m.botsOf(p.getUUID())) m.sleep(r);
        });
    }
}
