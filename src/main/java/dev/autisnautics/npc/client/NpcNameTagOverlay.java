package dev.autisnautics.npc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.autisnautics.npc.network.BotStatusPayload;
import dev.autisnautics.npc.status.NpcStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure client-side floating status indicator rendered directly above an NPC's nametag.
 * Never loaded on a dedicated server (registered only from {@link ClientMod}).
 */
public final class NpcNameTagOverlay {
    private static final Map<Integer, BotStatusPayload> STATUS_BY_ENTITY = new ConcurrentHashMap<>();

    /** Client toggle for non-thinking mode badges (and status line visibility). */
    public static volatile boolean showStatusTag = true;

    private static final int THINKING_TEXT_COLOR = 0xD0CCCCCC;
    private static final int THINKING_RING_COLOR = 0xB8B8B8B8;
    private static final int MODE_TEXT_COLOR = 0xD0DDDDDD;
    private static final int SPINNER_SEGMENTS = 18;
    private static final float SPINNER_ARC_RAD = (float) (Math.PI * 1.5); // 270 deg partial ring
    private static final float SPINNER_RADIUS = 3.4f;
    private static final float SPINNER_GAP = 4.0f;

    private NpcNameTagOverlay() {
    }

    public static void accept(BotStatusPayload payload) {
        if (payload == null) return;
        if (!payload.isActive()) {
            STATUS_BY_ENTITY.remove(payload.entityId());
        } else {
            STATUS_BY_ENTITY.put(payload.entityId(), payload);
        }
    }

    public static void clear() {
        STATUS_BY_ENTITY.clear();
    }

    static void render(RenderNameTagEvent event) {
        if (!showStatusTag) return;
        Entity entity = event.getEntity();
        BotStatusPayload status = STATUS_BY_ENTITY.get(entity.getId());
        if (status == null || !status.isActive()) return;

        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        String text = status.displayText();
        if (text.isEmpty()) return;

        PoseStack pose = event.getPoseStack();
        MultiBufferSource buffers = event.getMultiBufferSource();
        int light = LightTexture.FULL_BRIGHT;

        pose.pushPose();
        // Position directly above the standard nametag (entity height + 0.5 is MC's nametag anchor).
        pose.translate(0.0, entity.getBbHeight() + 0.78, 0.0);
        pose.mulPose(mc.getEntityRenderDispatcher().cameraOrientation());
        pose.scale(0.025F, -0.025F, 0.025F);

        float textWidth = font.width(text);
        if (status.thinking()) {
            float spinnerDiameter = SPINNER_RADIUS * 2.0f;
            float totalWidth = spinnerDiameter + SPINNER_GAP + textWidth;
            float startX = -totalWidth * 0.5f;
            float spinnerCx = startX + SPINNER_RADIUS;
            float spinnerCy = 4.0f;
            drawSpinner(buffers.getBuffer(RenderType.lines()), pose.last(), spinnerCx, spinnerCy);
            font.drawInBatch(text, startX + spinnerDiameter + SPINNER_GAP, 0.0f, THINKING_TEXT_COLOR,
                false, pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, light);
        } else {
            NpcStatus.Mode mode = status.mode();
            float dotSize = 3.5f;
            float gap = 3.5f;
            float totalWidth = dotSize + gap + textWidth;
            float startX = -totalWidth * 0.5f;
            drawDot(buffers.getBuffer(RenderType.lines()), pose.last(), startX + dotSize * 0.5f, 4.0f, mode.color());
            font.drawInBatch(text, startX + dotSize + gap, 0.0f, MODE_TEXT_COLOR,
                false, pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, light);
        }
        pose.popPose();
    }

    private static void drawSpinner(VertexConsumer out, PoseStack.Pose pose, float cx, float cy) {
        double seconds = System.currentTimeMillis() * 0.001;
        float baseAngle = (float) ((seconds * 3.8) % (Math.PI * 2.0));
        drawArc(out, pose, cx, cy, SPINNER_RADIUS, baseAngle, THINKING_RING_COLOR);
        drawArc(out, pose, cx, cy, SPINNER_RADIUS - 0.55f, baseAngle, THINKING_RING_COLOR);
    }

    private static void drawArc(VertexConsumer out, PoseStack.Pose pose, float cx, float cy,
                                float radius, float baseAngle, int color) {
        float step = SPINNER_ARC_RAD / SPINNER_SEGMENTS;
        for (int i = 0; i < SPINNER_SEGMENTS; i++) {
            float a0 = baseAngle + i * step;
            float a1 = baseAngle + (i + 1) * step;
            float x0 = cx + (float) Math.cos(a0) * radius;
            float y0 = cy + (float) Math.sin(a0) * radius;
            float x1 = cx + (float) Math.cos(a1) * radius;
            float y1 = cy + (float) Math.sin(a1) * radius;
            float dx = x1 - x0;
            float dy = y1 - y0;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            float nx = len > 1e-5f ? dx / len : 1.0f;
            float ny = len > 1e-5f ? dy / len : 0.0f;
            out.addVertex(pose, x0, y0, 0.0f).setColor(color).setNormal(pose, nx, ny, 0.0f);
            out.addVertex(pose, x1, y1, 0.0f).setColor(color).setNormal(pose, nx, ny, 0.0f);
        }
    }

    private static void drawDot(VertexConsumer out, PoseStack.Pose pose, float cx, float cy, int color) {
        float r = 1.6f;
        int segs = 8;
        float step = (float) (Math.PI * 2.0 / segs);
        for (int i = 0; i < segs; i++) {
            float a0 = i * step;
            float a1 = (i + 1) * step;
            float x0 = cx + (float) Math.cos(a0) * r;
            float y0 = cy + (float) Math.sin(a0) * r;
            float x1 = cx + (float) Math.cos(a1) * r;
            float y1 = cy + (float) Math.sin(a1) * r;
            out.addVertex(pose, x0, y0, 0.0f).setColor(color).setNormal(pose, 1.0f, 0.0f, 0.0f);
            out.addVertex(pose, x1, y1, 0.0f).setColor(color).setNormal(pose, 1.0f, 0.0f, 0.0f);
        }
    }
}
