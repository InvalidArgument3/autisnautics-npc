package dev.autisnautics.npc.client;

import dev.autisnautics.npc.bot.TodoList;
import dev.autisnautics.npc.network.TodoActionPayload;
import dev.autisnautics.npc.network.TodoOpenPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Editable checklist screen for a bot's TODO list. Syncs mutations to the server via {@link TodoActionPayload};
 * the server replies with an updated {@link TodoOpenPayload}.
 */
public final class TodoScreen extends Screen {
    private static final int PANEL_W = 360;
    private static final int PANEL_H = 228;
    private static final int ROW_H = 12;
    private static final int VISIBLE_ROWS = 8;

    private final Screen parent;
    private final UUID botId;
    private final String botName;
    private boolean running;
    private final List<TodoOpenPayload.StepData> steps = new ArrayList<>();

    private int selected = -1;
    private int scroll = 0;
    private TodoList.Action editAction = TodoList.Action.GATHER;
    private String feedback = "";

    private Button actionBtn;
    private Button runBtn;
    private EditBox targetBox;
    private EditBox countBox;
    private EditBox posBox;
    private EditBox noteBox;

    public TodoScreen(Screen parent, TodoOpenPayload open) {
        super(Component.literal("Todo: " + open.botName()));
        this.parent = parent;
        this.botId = open.botId();
        this.botName = open.botName();
        apply(open);
    }

    public UUID botId() {
        return botId;
    }

    public void apply(TodoOpenPayload open) {
        this.running = open.running();
        this.steps.clear();
        this.steps.addAll(open.steps());
        if (selected >= steps.size()) selected = steps.size() - 1;
        if (runBtn != null) runBtn.setMessage(Component.literal(running ? "Stop" : "Run"));
    }

    @Override
    protected void init() {
        int left = (width - PANEL_W) / 2;
        int top = (height - PANEL_H) / 2;

        // Top toolbar
        runBtn = Button.builder(Component.literal(running ? "Stop" : "Run"), b ->
            send(running ? "stop" : "run", selected)).bounds(left + PANEL_W - 146, top + 6, 44, 16).build();
        addRenderableWidget(runBtn);

        addRenderableWidget(Button.builder(Component.literal("Reset"), b -> send("reset", -1))
            .bounds(left + PANEL_W - 98, top + 6, 44, 16).build());

        addRenderableWidget(Button.builder(Component.literal("Clear"), b -> send("clear", -1))
            .bounds(left + PANEL_W - 50, top + 6, 42, 16).build());

        // Editor row 1: action + target + count
        int editY = top + 132;
        actionBtn = Button.builder(Component.literal(editAction.key), b -> {
            editAction = editAction.next();
            actionBtn.setMessage(Component.literal(editAction.key));
        }).bounds(left + 8, editY, 64, 18).build();
        addRenderableWidget(actionBtn);

        targetBox = new EditBox(font, left + 76, editY, 210, 18, Component.literal("Target"));
        targetBox.setMaxLength(TodoList.MAX_TARGET_LENGTH);
        targetBox.setHint(Component.literal("minecraft:oak_log or #minecraft:logs").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(targetBox);

        countBox = new EditBox(font, left + 290, editY, 62, 18, Component.literal("Count"));
        countBox.setMaxLength(5);
        countBox.setValue("16");
        addRenderableWidget(countBox);

        // Editor row 2: coords (x,y,z) + note
        int editY2 = editY + 22;
        posBox = new EditBox(font, left + 8, editY2, 136, 18, Component.literal("Pos"));
        posBox.setMaxLength(40);
        posBox.setHint(Component.literal("x,y,z (goto/chest)").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(posBox);

        noteBox = new EditBox(font, left + 148, editY2, 204, 18, Component.literal("Note"));
        noteBox.setMaxLength(TodoList.MAX_NOTE_LENGTH);
        noteBox.setHint(Component.literal("Optional note").withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(noteBox);

        // Action buttons row
        int btnY = top + PANEL_H - 26;
        addRenderableWidget(Button.builder(Component.literal("Add"), b -> submit("add"))
            .bounds(left + 8, btnY, 40, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Edit"), b -> {
            if (selected < 0) { feedback = "Select a step first."; return; }
            submit("edit");
        }).bounds(left + 52, btnY, 40, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Del"), b -> {
            if (selected >= 0) send("remove", selected);
        }).bounds(left + 96, btnY, 36, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Up"), b -> {
            if (selected > 0) { send("up", selected); selected--; }
        }).bounds(left + 136, btnY, 30, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Dn"), b -> {
            if (selected >= 0 && selected < steps.size() - 1) { send("down", selected); selected++; }
        }).bounds(left + 170, btnY, 30, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Check"), b -> {
            if (selected >= 0) send("toggle_done", selected);
        }).bounds(left + 204, btnY, 46, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
            .bounds(left + PANEL_W - 50, btnY, 42, 18).build());
    }

    private void loadSelectedIntoBoxes() {
        if (selected < 0 || selected >= steps.size()) return;
        TodoOpenPayload.StepData s = steps.get(selected);
        TodoList.Action a = TodoList.Action.parse(s.action());
        if (a != null) {
            editAction = a;
            actionBtn.setMessage(Component.literal(editAction.key));
        }
        targetBox.setValue(s.target());
        countBox.setValue(String.valueOf(s.count()));
        posBox.setValue(s.x() + "," + s.y() + "," + s.z());
        noteBox.setValue(s.note());
    }

    private void submit(String op) {
        String target = targetBox.getValue().trim();
        int count = 0;
        String rawCount = countBox.getValue().trim();
        if (!rawCount.isEmpty()) {
            try {
                count = Integer.parseInt(rawCount);
            } catch (NumberFormatException e) {
                feedback = "Invalid count number.";
                return;
            }
        }
        int x = 0, y = 0, z = 0;
        String rawPos = posBox.getValue().trim();
        if (!rawPos.isEmpty()) {
            String[] parts = rawPos.split("[,\\s]+");
            if (parts.length != 3) {
                feedback = "Pos must be x,y,z.";
                return;
            }
            try {
                x = Integer.parseInt(parts[0]);
                y = Integer.parseInt(parts[1]);
                z = Integer.parseInt(parts[2]);
            } catch (NumberFormatException e) {
                feedback = "Invalid coordinates.";
                return;
            }
        }
        String note = noteBox.getValue().trim();
        String err = TodoList.validate(editAction, target, count, TodoList.DEFAULT_RADIUS, x, y, z, note);
        if (err != null) {
            feedback = err;
            return;
        }
        feedback = "";
        PacketDistributor.sendToServer(new TodoActionPayload(
            botId, op, op.equals("edit") ? selected : -1,
            editAction.key, target, count, TodoList.DEFAULT_RADIUS, x, y, z, note
        ));
    }

    private void send(String op, int index) {
        feedback = "";
        PacketDistributor.sendToServer(new TodoActionPayload(
            botId, op, index, "", "", 0, TodoList.DEFAULT_RADIUS, 0, 0, 0, ""
        ));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        int left = (width - PANEL_W) / 2;
        int top = (height - PANEL_H) / 2;
        int listTop = top + 28;
        int listBottom = listTop + VISIBLE_ROWS * ROW_H;
        if (mx >= left + 8 && mx <= left + PANEL_W - 8 && my >= listTop && my < listBottom) {
            int row = (int) ((my - listTop) / ROW_H) + scroll;
            if (row >= 0 && row < steps.size()) {
                selected = row;
                loadSelectedIntoBoxes();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        int maxScroll = Math.max(0, steps.size() - VISIBLE_ROWS);
        if (maxScroll > 0) {
            scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(scrollY)));
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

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

        String title = "Todo: " + botName + (running ? " [RUN]" : " [PAUSED]");
        g.drawString(font, title, left + 8, top + 10, running ? 0xFF55FF55 : 0xFFFFCC66);

        int listTop = top + 28;
        g.fill(left + 8, listTop, left + PANEL_W - 8, listTop + VISIBLE_ROWS * ROW_H + 2, 0x80000000);

        if (steps.isEmpty()) {
            g.drawString(font, "(empty) Add a step below.", left + 14, listTop + 4, 0xFF888899);
        } else {
            int end = Math.min(steps.size(), scroll + VISIBLE_ROWS);
            for (int i = scroll; i < end; i++) {
                TodoOpenPayload.StepData s = steps.get(i);
                int y = listTop + 2 + (i - scroll) * ROW_H;
                if (i == selected) {
                    g.fill(left + 9, y - 1, left + PANEL_W - 9, y + ROW_H - 1, 0x604488FF);
                }
                TodoList.Status st = TodoList.Status.byName(s.status());
                int color = switch (st) {
                    case DONE -> 0xFF66FF66;
                    case ACTIVE -> 0xFF66CCFF;
                    case BLOCKED -> 0xFFFF6666;
                    case SKIPPED -> 0xFF888899;
                    default -> 0xFFEEEEEE;
                };
                String line = (i + 1) + ". " + st.mark + " " + s.action()
                    + (s.target().isEmpty() ? "" : " " + s.target())
                    + (s.count() > 0 ? " x" + s.count() : "")
                    + (s.note().isEmpty() ? "" : " (" + s.note() + ")");
                if (line.length() > 54) line = line.substring(0, 53) + "...";
                g.drawString(font, line, left + 12, y + 1, color);
            }
        }

        if (!feedback.isEmpty()) {
            g.drawString(font, feedback, left + 8, top + 180, 0xFFFF6666);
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
