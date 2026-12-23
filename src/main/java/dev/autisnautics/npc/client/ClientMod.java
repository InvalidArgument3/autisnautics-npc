package dev.autisnautics.npc.client;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.item.CommandStaffItem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.platform.InputConstants;

/**
 * Client entry point (S2): the wheel key (R by default), only while a command staff is held.
 * Nothing in common code may name this class; a dedicated server never loads it.
 */
@Mod(value = NpcMod.MODID, dist = Dist.CLIENT)
public final class ClientMod {
    public static final KeyMapping PERSONAL=new KeyMapping("Personal NPC provider",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_F8,"key.categories.autisnautics_npc");
    public static final KeyMapping WHEEL = new KeyMapping(
        "key.autisnautics_npc.wheel", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, "key.categories.autisnautics_npc");

    public ClientMod(IEventBus modBus, ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new SettingsScreen(parent));
        modBus.addListener((RegisterKeyMappingsEvent e) -> { e.register(WHEEL); e.register(PERSONAL); });
        modBus.addListener((RegisterMenuScreensEvent e) -> e.register(NpcMod.BOT_INVENTORY.get(), BotInventoryScreen::new));
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RegisterClientCommandsEvent event)->
            event.getDispatcher().register(net.minecraft.commands.Commands.literal("npcchat")
                .executes(c->PersonalScreen.chat(""))
                .then(net.minecraft.commands.Commands.argument("message",com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                    .executes(c->PersonalScreen.chat(com.mojang.brigadier.arguments.StringArgumentType.getString(c,"message"))))));
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST,
            (net.neoforged.neoforge.client.event.ClientChatEvent e)->{
                var address=dev.autisnautics.npc.llm.Address.parse(e.getMessage(),false);
                var connection=Minecraft.getInstance().getConnection();
                if(address==null || connection==null)return;
                for(var info:connection.getOnlinePlayers()){
                    var profile=info.getProfile();
                    if(profile.getName().equalsIgnoreCase(address.name()) &&
                        profile.getProperties().containsKey(dev.autisnautics.npc.bot.BotRecord.BOT_PROPERTY)){
                        e.setCanceled(true);
                        connection.sendCommand(address.command());
                        return;
                    }
                }
            });
        NeoForge.EVENT_BUS.addListener(ClientMod::tick);
        NeoForge.EVENT_BUS.addListener(DebugOverlay::render);
        NeoForge.EVENT_BUS.addListener(NpcNameTagOverlay::render);
        NeoForge.EVENT_BUS.addListener(StaffViewRenderer::render);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> {
            DebugOverlay.clear();
            PersonalScreen.clear();
            ServerSettingsClient.clear();
            NpcNameTagOverlay.clear();
            StaffViewRenderer.clear();
        });
    }

    public static void showRoster(dev.autisnautics.npc.network.Roster roster) {
        Minecraft.getInstance().setScreen(new RosterScreen(roster));
    }

    public static void showSort(dev.autisnautics.npc.network.SortOpenPayload open) {
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(new SortFilterScreen(mc.screen, open));
    }

    public static void showTodo(dev.autisnautics.npc.network.TodoOpenPayload open) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof TodoScreen existing && existing.botId().equals(open.botId())) {
            existing.apply(open);
        } else {
            mc.setScreen(new TodoScreen(mc.screen, open));
        }
    }

    private static void tick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if(mc.screen==null && PERSONAL.consumeClick()){mc.setScreen(new PersonalScreen());return;}
        if (mc.screen != null || !WHEEL.isDown() || !WHEEL.consumeClick()) return;
        boolean offhand = !(mc.player.getMainHandItem().getItem() instanceof CommandStaffItem)
            && mc.player.getOffhandItem().getItem() instanceof CommandStaffItem;
        ItemStack held = offhand ? mc.player.getOffhandItem() : mc.player.getMainHandItem();
        if (!(held.getItem() instanceof CommandStaffItem)) return;
        mc.setScreen(new WheelScreen(CommandStaffItem.mode(held), offhand));
    }
}
