package dev.autisnautics.npc.client;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.menu.BotInventoryMenu;
import dev.autisnautics.npc.network.BotActionPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Touhou Little Maid-inspired textured container screen for BotInventoryMenu.
 */
public class BotInventoryScreen extends AbstractContainerScreen<BotInventoryMenu> {

    private static final ResourceLocation TEXTURE =
        ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "textures/gui/container/npc_inventory.png");
    private static final ResourceLocation BUTTONS =
        ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "textures/gui/container/npc_inventory_buttons.png");

    private static final int BAR_WIDTH = 70;
    private static final int BAR_HEIGHT = 9;
    private static final int BAR_INNER_WIDTH = 68;
    private static final int BAR_INNER_HEIGHT = 7;

    private TexturedButton followBtn;
    private TexturedButton stayBtn;
    private TexturedButton guardBtn;

    public BotInventoryScreen(BotInventoryMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = BotInventoryMenu.GUI_WIDTH;
        this.imageHeight = menu.playerTop() + 81;
        this.titleLabelX = 8;
        this.titleLabelY = 6;
        this.inventoryLabelX = BotInventoryMenu.GRID_X;
        this.inventoryLabelY = menu.playerTop() - 11;
    }

    @Override
    protected void init() {
        super.init();
        int bx = this.leftPos + 8;
        int by = this.topPos + 144;

        this.followBtn = addRenderableWidget(new TexturedButton(
            bx, by, 34, 16, Component.literal("Follow"),
            b -> sendAction(BotActionPayload.Action.FOLLOW), 0,
            Tooltip.create(Component.literal("Follow you"))));
        this.stayBtn = addRenderableWidget(new TexturedButton(
            bx + 36, by, 34, 16, Component.literal("Stay"),
            b -> sendAction(BotActionPayload.Action.STAY), 0,
            Tooltip.create(Component.literal("Hold current position"))));
        this.guardBtn = addRenderableWidget(new TexturedButton(
            bx, by + 18, 34, 16, Component.literal("Guard"),
            b -> sendAction(BotActionPayload.Action.GUARD), 0,
            Tooltip.create(Component.literal("Guard this area"))));
        addRenderableWidget(new TexturedButton(
            bx + 36, by + 18, 34, 16, Component.literal("Sit"),
            b -> sendAction(BotActionPayload.Action.SIT), 0,
            Tooltip.create(Component.literal("Toggle sitting"))));
        addRenderableWidget(new TexturedButton(
            bx, by + 36, 34, 16, Component.literal("Pack"),
            b -> openDismissConfirm(), 0,
            Tooltip.create(Component.literal("Dismiss the bot into a Hiring Contract"))));
        addRenderableWidget(new TexturedButton(
            bx + 36, by + 36, 34, 16, Component.literal("Recall"),
            b -> sendAction(BotActionPayload.Action.RECALL), 0,
            Tooltip.create(Component.literal("Teleport the bot to you (Touhou Little Maid style)"))));

        if(menu.pages()>1) {
            for(int dir : new int[]{-1,1}) {
                addRenderableWidget(Button.builder(Component.literal(dir<0?"<":">"), b -> menu.changePage(dir))
                    .bounds(bx+(dir<0?0:52),by+56,18,18)
                    .tooltip(Tooltip.create(Component.literal(dir<0?"Previous accessories":"Next accessories"))).build());
            }
        }
        updateOrderButtons();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateOrderButtons();
    }

    private void updateOrderButtons() {
        String order = this.menu.getOrderLabel();
        if (this.followBtn != null) this.followBtn.active = !"FOLLOW".equals(order);
        if (this.stayBtn != null) this.stayBtn.active = !"STAY".equals(order);
        if (this.guardBtn != null) this.guardBtn.active = !"GUARD".equals(order);
    }

    private void openDismissConfirm() {
        if (this.minecraft == null) return;
        this.minecraft.setScreen(new ConfirmScreen(
            confirmed -> {
                if (confirmed) {
                    sendAction(BotActionPayload.Action.DISMISS);
                    this.minecraft.setScreen(null);
                } else {
                    this.minecraft.setScreen(this);
                }
            },
            Component.translatable("autisnautics_npc.gui.dismiss_confirm_title", this.menu.getBotName()),
            Component.translatable("autisnautics_npc.gui.dismiss_confirm_body", this.menu.getBotName())));
    }

    private void sendAction(BotActionPayload.Action action) {
        if(minecraft.getConnection()==null || !net.neoforged.neoforge.network.registration.NetworkRegistry.hasChannel(minecraft.getConnection(),BotActionPayload.TYPE.id())) return;
        PacketDistributor.sendToServer(new BotActionPayload(this.menu.getBotUuid(), action));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (hoveredSlot!=null && menu.getCarried().isEmpty() && !hoveredSlot.hasItem())
            g.renderTooltip(font,Component.literal(menu.slotLabel(hoveredSlot.index)),mouseX,mouseY);
        else this.renderTooltip(g, mouseX, mouseY);
    }

    @Override
    protected java.util.List<Component> getTooltipFromContainerItem(net.minecraft.world.item.ItemStack stack) {
        var lines = new java.util.ArrayList<>(super.getTooltipFromContainerItem(stack));
        if (hoveredSlot!=null) lines.add(Component.literal(menu.slotLabel(hoveredSlot.index))
                .withStyle(net.minecraft.ChatFormatting.DARK_AQUA));
        return lines;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;

        // Extend the plain section of the sheet, keeping its beveled lower edge.
        g.blit(TEXTURE,x,y,0,0,imageWidth,200);
        g.blit(TEXTURE,x,y+200,0,160,imageWidth,imageHeight-206);
        g.blit(TEXTURE,x,y+imageHeight-6,0,220,imageWidth,6);

        // Left panel: 3D entity preview clipped to the painted 70x78 frame
        int px1 = x + 8;
        int py1 = y + 18;
        int px2 = x + 78;
        int py2 = y + 96;
        if (this.minecraft != null && this.minecraft.level != null
            && this.minecraft.level.getEntity(this.menu.getBotEntityId()) instanceof LivingEntity living) {
            g.enableScissor(px1 + 1, py1 + 1, px2 - 1, py2 - 1);
            InventoryScreen.renderEntityInInventoryFollowsMouse(
                g, px1 + 1, py1 + 1, px2 - 1, py2 - 1, 30, 0.0625f, mouseX, mouseY, living);
            g.disableScissor();
        }

        // Health, Armor, Hunger bars
        int barX = x + 8;
        drawBar(g, barX, y + 100, this.menu.getBotHealth() / this.menu.getBotMaxHealth(), 20, 238,
            String.format("HP %.0f/%.0f", this.menu.getBotHealth(), this.menu.getBotMaxHealth()));
        drawBar(g, barX, y + 111, this.menu.getBotArmor() / 20f, 20, 246,
            "Armor " + this.menu.getBotArmor());
        drawBar(g, barX, y + 122, this.menu.getBotHunger() / 20f, 92, 238,
            "FOOD " + this.menu.getBotHunger());

        // Current order readout
        g.drawString(font,font.plainSubstrByWidth(menu.getOrderLabel(),70),barX,y+133,0xFF244960,false);

        // Slot recesses from (0, 228) in the sheet
        for (Slot slot : this.menu.slots) {
            if(!slot.isActive()) continue;
            g.blit(TEXTURE, x + slot.x - 1, y + slot.y - 1, 0, 228, 18, 18);
        }
    }

    private void drawBar(GuiGraphics g, int x, int y, float ratio, int fillU, int fillV, String label) {
        float clamped = Math.max(0f, Math.min(1f, ratio));
        g.blit(TEXTURE, x, y, 20, 228, BAR_WIDTH, BAR_HEIGHT);
        int fillW = Math.round(BAR_INNER_WIDTH * clamped);
        if (fillW > 0) {
            g.blit(TEXTURE, x + 1, y + 1, fillU, fillV, fillW, BAR_INNER_HEIGHT);
        }
        g.drawString(this.font, label, x + 3, y + 1, 0xFFFFFFFF, true);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font,font.plainSubstrByWidth(menu.getBotName().getString(),70),8,6,0xFF303030,false);
        heading(g,"Equipment",86,6,0xFF344355);
        if(menu.pages()>1) g.drawCenteredString(font,(menu.page()+1)+"/"+menu.pages(),43,205,0xFFFFFFFF);
        heading(g,"Accessories",176,6,0xFF593962);
        heading(g,"Bot inventory",86,menu.bagTop()-11,0xFF204E60);
        heading(g,"Your inventory",86,inventoryLabelY,0xFF305438);
    }

    private void heading(GuiGraphics g,String text,int x,int y,int color) {
        g.fill(x-1,y,x+1,y+8,color);
        g.drawString(font,text,x+4,y,color,false);
    }

    private static final class TexturedButton extends Button {
        private final int u;

        TexturedButton(int x, int y, int width, int height, Component message, OnPress onPress, int u, Tooltip tooltip) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.u = u;
            setTooltip(tooltip);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int v = !this.active ? 32 : (this.isHoveredOrFocused() ? 16 : 0);
            g.blit(BUTTONS, this.getX(), this.getY(), this.u, v, this.width, this.height);
            int textColor = this.active ? 0xFF333333 : 0xFF202020;
            int textY = this.getY() + (this.height - 8) / 2;
            g.drawCenteredString(Minecraft.getInstance().font, this.getMessage(),
                this.getX() + this.width / 2, textY, textColor);
        }
    }
}
