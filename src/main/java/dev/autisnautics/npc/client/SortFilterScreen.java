package dev.autisnautics.npc.client;

import dev.autisnautics.npc.network.SortOpenPayload;
import dev.autisnautics.npc.network.SortRulePayload;
import dev.autisnautics.npc.sort.SortFilter;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact dark-styled popup editor for container sorting roles, smart-match toggle,
 * and tag/wildcard filter rules. Strictly client-side.
 */
public final class SortFilterScreen extends Screen {
    private static final int PANEL_W = 240;
    private static final int PANEL_H = 176;

    private final Screen parent;
    private final String dimension;
    private final BlockPos pos;
    private final List<String> rules = new ArrayList<>();
    private SortFilter.Role role;
    private boolean smartMatch;
    private String validationMsg = "";
    private EditBox ruleInput;
    private Button roleBtn;
    private Button smartBtn;

    public SortFilterScreen(Screen parent, SortOpenPayload open) {
        super(Component.literal("Sort Filter"));
        this.parent = parent;
        this.dimension = open.dimension();
        this.pos = BlockPos.of(open.pos());
        this.role = SortFilter.Role.byName(open.role());
        this.smartMatch = open.smartMatch();
        this.rules.addAll(open.rules());
    }

    @Override
    protected void init() {
        int left = (width - PANEL_W) / 2;
        int top = (height - PANEL_H) / 2;

        roleBtn = Button.builder(Component.literal("Role: " + role.label), b -> {
            role = role.next();
            roleBtn.setMessage(Component.literal("Role: " + role.label));
        }).bounds(left + 10, top + 24, 108, 18).build();
        addRenderableWidget(roleBtn);

        smartBtn = Button.builder(Component.literal("Smart: " + (smartMatch ? "ON" : "OFF")), b -> {
            smartMatch = !smartMatch;
            smartBtn.setMessage(Component.literal("Smart: " + (smartMatch ? "ON" : "OFF")));
        }).bounds(left + 122, top + 24, 108, 18).build();
        addRenderableWidget(smartBtn);

        ruleInput = new EditBox(font, left + 10, top + 48, 168, 18, Component.literal("Rule"));
        ruleInput.setMaxLength(SortFilter.MAX_RULE_LENGTH);
        ruleInput.setHint(Component.literal("c:gems, create:*, !#c:trash").withStyle(ChatFormatting.DARK_GRAY));
        ruleInput.setResponder(text -> {
            if (text.isBlank()) {
                validationMsg = "";
            } else {
                String err = SortFilter.validate(text);
                validationMsg = err == null ? "Valid" : err;
            }
        });
        addRenderableWidget(ruleInput);

        addRenderableWidget(Button.builder(Component.literal("Add"), b -> addCurrentRule())
            .bounds(left + 182, top + 48, 48, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Pop"), b -> {
            if (!rules.isEmpty()) rules.remove(rules.size() - 1);
        }).bounds(left + 10, top + 148, 50, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Save"), b -> saveAndClose())
            .bounds(left + 124, top + 148, 52, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
            .bounds(left + 180, top + 148, 50, 18).build());
    }

    private void addCurrentRule() {
        String text = ruleInput.getValue().trim();
        String err = SortFilter.validate(text);
        if (err != null) {
            validationMsg = err;
            return;
        }
        if (rules.size() >= SortFilter.MAX_RULES_PER_CONTAINER) {
            validationMsg = "Max " + SortFilter.MAX_RULES_PER_CONTAINER + " rules";
            return;
        }
        rules.add(text);
        ruleInput.setValue("");
        validationMsg = "Added";
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (ruleInput.isFocused() && (key == 257 || key == 335)) { // Enter
            addCurrentRule();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private void saveAndClose() {
        // A rule still in the box counts: nobody types one to have Save throw it away.
        if (!ruleInput.getValue().isBlank()) {
            addCurrentRule();
            if (!ruleInput.getValue().isBlank()) return;
        }
        PacketDistributor.sendToServer(new SortRulePayload(dimension, pos.asLong(), role.name(), smartMatch, new ArrayList<>(rules)));
        onClose();
    }

    /** The panel is part of the background: Screen.render blurs whatever was drawn before it. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        int left = (width - PANEL_W) / 2;
        int top = (height - PANEL_H) / 2;
        g.fill(left, top, left + PANEL_W, top + PANEL_H, 0xE6181A20);
        g.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF555A66);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int left = (width - PANEL_W) / 2;
        int top = (height - PANEL_H) / 2;

        g.drawString(font, "Sort Filter (" + pos.toShortString() + ")", left + 10, top + 8, 0xFFFFFFFF);

        if (!validationMsg.isEmpty()) {
            int color = "Valid".equals(validationMsg) || "Added".equals(validationMsg) ? 0xFF55FF55 : 0xFFFF6666;
            g.drawString(font, validationMsg, left + 10, top + 70, color);
        }

        int y = top + 84;
        if (rules.isEmpty()) {
            g.drawString(font, "No rules (Smart/Overflow only)", left + 10, y, 0xFF888899);
        } else {
            int start = Math.max(0, rules.size() - 5);
            for (int i = start; i < rules.size(); i++) {
                String r = rules.get(i);
                int c = r.startsWith("!") ? 0xFFFF8866 : (r.startsWith("#") ? 0xFF66CCFF : 0xFFEEEEEE);
                g.drawString(font, (i + 1) + ". " + r, left + 10, y, c);
                y += 11;
            }
        }
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
