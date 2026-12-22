package dev.autisnautics.npc.client;

import dev.autisnautics.npc.network.LlmAdmin;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;

/** The client's side of {@link LlmAdmin}. A state is only shown when this client asked for one. */
public final class ServerSettingsClient {
    private ServerSettingsClient() {}

    private static final String LANG = "autisnautics_npc.screen.";

    /** The menu a reply is expected on, or null when nothing was asked. */
    @Nullable private static SettingsScreen waiting;
    @Nullable private static LlmAdmin.Save sent;

    static void open(SettingsScreen menu) {
        waiting = menu;
        sent = null;
        menu.status(Component.translatable(LANG + "asking"));
        PacketDistributor.sendToServer(new LlmAdmin.Query());
    }

    static void save(SettingsScreen menu, LlmAdmin.Save save) {
        waiting = menu;
        sent = save;
        menu.status(Component.translatable(LANG + "saving"));
        PacketDistributor.sendToServer(save);
    }

    static void clear() {
        waiting = null;
        sent = null;
    }

    public static void receive(LlmAdmin.State state) {
        SettingsScreen menu = waiting;
        LlmAdmin.Save tried = sent;
        clear();
        if (menu == null) return;
        Component note = switch (state.outcome()) {
            case CURRENT -> null;
            case SAVED -> Component.translatable(LANG + "saved");
            case REFUSED -> Component.translatable(LANG + "refused", state.refusal());
            case STALE -> Component.translatable(LANG + "stale");
            case DENIED -> Component.translatable(LANG + "denied");
        };
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != menu) {
            // The player has moved on; a save still deserves an answer.
            if (tried != null && note != null && mc.player != null) mc.player.displayClientMessage(note, false);
            return;
        }
        if (state.outcome() == LlmAdmin.Outcome.DENIED) {
            menu.status(note);
            return;
        }
        menu.status(Component.empty());
        // A refused form comes back as typed, so the one wrong value can be fixed.
        boolean retry = state.outcome() == LlmAdmin.Outcome.REFUSED && tried != null;
        mc.setScreen(ClothScreens.server(menu, state, retry ? tried : state.settings(), note));
    }
}
