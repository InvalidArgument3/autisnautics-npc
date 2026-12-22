package dev.autisnautics.npc.client;

import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.WheelPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The radial command wheel (S2): every staff mode around a centre point. The segment under the
 * mouse is selected; letting go of the wheel key (see {@link ClientMod}) confirms it, and the
 * chosen mode is sent to the server, which checks the staff is still in that hand. Escaping
 * closes without sending anything.
 */
final class WheelScreen extends Screen {


    private final CommandStaffItem.Mode[] modes = CommandStaffItem.Mode.values();
    private final int current;
    private final boolean offhand;

    WheelScreen(CommandStaffItem.Mode current, boolean offhand) {
        super(Component.translatable("autisnautics_npc.wheel.title"));
        this.current = current.ordinal();
        this.offhand = offhand;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // Opening a screen clears KeyMapping.isDown(). Wait for the actual mapped release.
    @Override
    public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (!ClientMod.WHEEL.matches(key, scanCode)) return super.keyReleased(key, scanCode, modifiers);
        var window = minecraft.getWindow();
        return confirm(minecraft.mouseHandler.xpos() * width / window.getScreenWidth(),
            minecraft.mouseHandler.ypos() * height / window.getScreenHeight());
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (ClientMod.WHEEL.matchesMouse(button)) return confirm(x, y);
        return super.mouseReleased(x, y, button);
    }

    private boolean confirm(double x, double y) {
        int selected = WheelSelection.pick(x - width / 2.0, y - height / 2.0, modes.length);
        if (selected >= 0 && minecraft.getConnection()!=null && net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(minecraft.getConnection(),WheelPayload.TYPE.id())) PacketDistributor.sendToServer(new WheelPayload(selected, offhand));
        onClose();
        return true;
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        super.render(gfx, mouseX, mouseY, partialTick);
        int selected = WheelSelection.pick(mouseX - width / 2.0, mouseY - height / 2.0, modes.length);
        int cx = width / 2, cy = height / 2;
        double step = 360.0 / modes.length;
        for (int i = 0; i < modes.length; i++) {
            int radius=Math.min(height/2-10,WheelSelection.radius(i,modes.length));
            double mid = Math.toRadians(-90 + i * step + step / 2.0);
            int lx = cx + (int) (Math.cos(mid) * radius);
            int ly = cy + (int) (Math.sin(mid) * radius);
            boolean chosen = i == selected;
            Component label = Component.translatable(
                "autisnautics_npc.wheel." + modes[i].name().toLowerCase(java.util.Locale.ROOT));
            int color = chosen ? 0xFFFFD75E : 0xFFD8D8D8;
            if (chosen) {
                for (int s = 0; s < step; s += 3) {
                    double a = Math.toRadians(-90 + i * step + s);
                    int px = cx + (int) (Math.cos(a) * (radius - 13)), py = cy + (int) (Math.sin(a) * (radius - 13));
                    gfx.fill(px - 1, py - 1, px + 2, py + 2, 0x66FFD75E);
                }
            }
            gfx.drawCenteredString(font, label, lx, ly - 4, color);
        }
        gfx.drawCenteredString(font, Component.translatable(
            "autisnautics_npc.wheel." + modes[selected < 0 ? current : selected].name().toLowerCase(java.util.Locale.ROOT)), cx, cy - 4, 0xFFFFFFFF);
    }
}
