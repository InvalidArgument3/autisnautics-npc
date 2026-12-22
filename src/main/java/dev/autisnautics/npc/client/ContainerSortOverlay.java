package dev.autisnautics.npc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.client.event.ScreenEvent;

/**
 * Adds a compact, non-intrusive "Sort" toggle button outside container GUI bounds
 * (chests, barrels, shulkers, modded storages, AE2 terminals).
 * Strictly client-side — never loaded by dedicated servers.
 */
public final class ContainerSortOverlay {
    private ContainerSortOverlay() {}

    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof AbstractContainerScreen<?> screen)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        int x = screen.getGuiLeft() + screen.getXSize() + 4;
        int y = screen.getGuiTop() + 4;
        if (x + 48 > screen.width) {
            x = Math.max(4, screen.getGuiLeft() - 52);
        }

        BlockPos target = resolveTargetPos(mc);
        String dim = mc.level.dimension().location().toString();

        Button btn = Button.builder(Component.literal("Sort"), b ->
            mc.setScreen(new SortFilterScreen(screen, dim, target))
        ).bounds(x, y, 46, 18).build();

        event.addListener(btn);
    }

    private static BlockPos resolveTargetPos(Minecraft mc) {
        if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            return bhr.getBlockPos();
        }
        return mc.player != null ? mc.player.blockPosition() : BlockPos.ZERO;
    }
}
