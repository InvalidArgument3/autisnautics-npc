package dev.autisnautics.npc.client;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.network.LlmAdmin;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * The mod's settings menu, behind the mod list's Config button and F8. The server and personal pages need Cloth
 * Config, which is optional: only {@link ClothScreens} may name its classes, and only after {@link #cloth}.
 */
public final class SettingsScreen extends Screen {
    private static final String LANG = "autisnautics_npc.screen.";
    private final Screen parent;
    private Component status = Component.empty();

    public SettingsScreen(Screen parent) {
        super(Component.translatable(LANG + "menu.title"));
        this.parent = parent;
    }

    static boolean cloth() {
        return ModList.get().isLoaded("cloth_config");
    }

    void status(Component status) {
        this.status = status;
    }

    @Override protected void init() {
        boolean inWorld = minecraft.player != null && minecraft.getConnection() != null;
        String noServer = !cloth() ? "needs_cloth" : !inWorld ? "needs_world"
            : !minecraft.getConnection().hasChannel(LlmAdmin.Query.TYPE) ? "needs_mod" : null;
        entry(0, "server", noServer == null, noServer == null ? "server.tooltip" : noServer,
            () -> ServerSettingsClient.open(this));
        // Without Cloth Config the F8 screen is the editor, and it only works in a world.
        entry(1, "personal", cloth() || inWorld, cloth() || inWorld ? "personal.tooltip" : "needs_world",
            () -> minecraft.setScreen(cloth() ? ClothScreens.personal(this) : new PersonalScreen()));
        // NeoForge only edits server configs of a world this game is running, so elsewhere the page would be greyed out.
        boolean ownWorld = inWorld && minecraft.hasSingleplayerServer();
        entry(2, "world", ownWorld, ownWorld ? "world.tooltip" : "world.remote", () -> {
            var mod = ModList.get().getModContainerById(NpcMod.MODID).orElseThrow();
            // The old model settings are hidden: they are ignored, and editing them would do nothing.
            minecraft.setScreen(new ConfigurationScreen(mod, this,
                (context, key, element) -> context.valueSpecs().get(key) instanceof ModConfigSpec.ValueSpec spec
                    && spec.getComment() != null && spec.getComment().startsWith(NpcConfig.MOVED) ? null : element));
        });
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
            .bounds(width / 2 - 100, 148, 200, 20).build());
    }

    private void entry(int row, String name, boolean active, String tooltip, Runnable open) {
        var button = Button.builder(Component.translatable(LANG + "menu." + name), b -> open.run())
            .bounds(width / 2 - 100, 40 + row * 24, 200, 20)
            .tooltip(Tooltip.create(Component.translatable(LANG + tooltip))).build();
        button.active = active;
        addRenderableWidget(button);
    }

    @Override public void render(GuiGraphics g, int x, int y, float delta) {
        super.render(g, x, y, delta);
        g.drawCenteredString(font, title, width / 2, 18, 0xffffff);
        int line = 120;
        for (var part : font.split(status, Math.min(300, width - 20))) {
            g.drawCenteredString(font, part, width / 2, line, 0xffcc88);
            line += 10;
        }
    }

    @Override public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override public boolean isPauseScreen() {
        return false;
    }
}
