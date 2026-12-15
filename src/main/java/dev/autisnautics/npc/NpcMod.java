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
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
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

    public NpcMod(IEventBus modBus, ModContainer container) {
        ITEMS.register(modBus);
        container.registerConfig(ModConfig.Type.SERVER, NpcConfig.SPEC);
        modBus.addListener(NpcMod::creativeTab);
        modBus.addListener(NpcMod::gameTests);

        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> BotManager.start(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> BotManager.stop());
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> {
            BotManager m = BotManager.getOrNull();
            if (m != null) m.tick();
        });
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load e) -> chunk(e, true));
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload e) -> chunk(e, false));
        NeoForge.EVENT_BUS.addListener((TagsUpdatedEvent e) -> {
            BotManager m = BotManager.getOrNull();
            if (m != null && e.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) m.server.execute(m::reloaded);
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> NpcCommands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener(NpcMod::tabName);
        NeoForge.EVENT_BUS.addListener(NpcMod::ownerLoggedOut);
        Compat.init();
        LOG.info("[autisnautics_npc] loaded");
    }

    private static void chunk(ChunkEvent e, boolean loaded) {
        BotManager m = BotManager.getOrNull();
        if (m == null || !(e.getLevel() instanceof ServerLevel level)) return;
        int x = e.getChunk().getPos().x, z = e.getChunk().getPos().z;
        if (m.server.isSameThread()) m.thinking.snapshots.chunk(level, x, z, loaded);
        else m.server.execute(() -> m.thinking.snapshots.chunk(level, x, z, loaded));
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent e) {
        if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            e.accept(COMMAND_STAFF.get());
            e.accept(HIRE_CONTRACT.get());
        }
    }

    private static void gameTests(RegisterGameTestsEvent e) {
        e.register(NpcGameTests.class);
    }

    /** Bots are not listed in the tab list, but mods that list players anyway get an [NPC] tag to show. */
    private static void tabName(PlayerEvent.TabListNameFormat e) {
        if (e.getEntity() instanceof BotPlayer bot) {
            e.setDisplayName(Component.literal("[NPC] ").withStyle(ChatFormatting.DARK_AQUA)
                .append(Component.literal(bot.getGameProfile().getName()).withStyle(ChatFormatting.WHITE)));
        }
    }

    private static void ownerLoggedOut(PlayerEvent.PlayerLoggedOutEvent e) {
        BotManager m = BotManager.getOrNull();
        if (m == null || !(e.getEntity() instanceof ServerPlayer p) || p instanceof BotPlayer) return;
        if (!NpcConfig.SLEEP_WHEN_OWNER_OFFLINE.get()) return;
        // after this tick, so we are not removing players while the player list is mid-removal
        m.server.execute(() -> {
            for (BotRecord r : m.botsOf(p.getUUID())) if (!r.alwaysActive) m.sleep(r);
        });
    }
}
